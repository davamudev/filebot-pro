package dev.davamu.filebotpro.cli;

import static java.nio.charset.StandardCharsets.*;
import static dev.davamu.filebotpro.ExitCode.*;
import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.MediaTypes.*;
import static dev.davamu.filebotpro.Settings.*;
import static dev.davamu.filebotpro.util.ExceptionUtilities.*;
import static dev.davamu.filebotpro.util.FileUtilities.*;

import java.io.Console;
import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.logging.Level;
import java.util.stream.Stream;

import javax.script.Bindings;
import javax.script.SimpleBindings;

import dev.davamu.filebotpro.format.ExpressionFormat;
import dev.davamu.filebotpro.HistorySpooler;
import dev.davamu.filebotpro.RecycleBin;
import dev.davamu.filebotpro.media.ExistingFolders;
import dev.davamu.filebotpro.subtitle.SubtitleOptions;
import dev.davamu.filebotpro.ui.rename.Preset;
import dev.davamu.filebotpro.StandardRenameAction;

public class ArgumentProcessor {

	public int run(ArgumentBean args) {
		if (args.json && args.script == null) {
			output = new ArrayList<String>();
		}

		try {
			// interactive mode enables basic selection and confirmation dialogs in the CLI
			CmdlineInterface cli = createCmdlineInterface(args);

			// serve jobs until the process is stopped
			if (args.serve) {
				return ApiServer.serve(args);
			}

			// execute simple command
			if (args.script == null) {
				if (!args.json) {
					return runCommand(cli, args);
				}

				// print the result as a JSON document, whether the command succeeds or not
				int code;
				String error = null;
				try {
					code = runCommand(cli, args);

					// files that do not exist only leave the result empty
					if (code == ERROR) {
						error = args.getMissingFiles().stream().findFirst().map(f -> "File not found: " + f).orElse(null);
					}
				} catch (Throwable e) {
					code = getExitCode(e);
					error = getRootCauseMessage(e);
				}
				System.out.println(JsonReport.toJson(args, cli, output, code, error));
				return code;
			}

			// execute user script
			runScript(cli, args);

			// script finished successfully
			return finish(SUCCESS);
		} catch (Throwable e) {
			// script failed with exception -> exit with non-zero exit code (and use positive code to avoid issues with launch4j launcher)
			return finish(getExitCode(e));
		}
	}

	private CmdlineInterface createCmdlineInterface(ArgumentBean args) {
		if (!args.isInteractive()) {
			return new CmdlineOperations();
		}

		Console console = System.console();
		if (console == null || !console.isTerminal()) {
			log.warning("Interactive mode requires an interactive console: continue in non-interactive mode");
			return new CmdlineOperations();
		}

		// the full screen text UI needs a Unix-like terminal on Windows (e.g. Cygwin or MSYS), so use plain prompts in cmd.exe and PowerShell
		if (!isWindowsConsole()) {
			try {
				return new CmdlineOperationsTextUI();
			} catch (Throwable e) {
				debug.log(Level.WARNING, "Text UI not available: " + e, e);
			}
		}

		return new CmdlineOperationsConsoleUI(console);
	}

	private boolean isWindowsConsole() {
		return File.separatorChar == '\\' && System.getenv("TERM") == null;
	}

	private int finish(int code) {
		// consoles with a legacy code page (e.g. Windows cmd) would print the kaomoji as question marks
		String kaomoji = getErrorKaomoji(code);
		if (System.out.charset().newEncoder().canEncode(kaomoji)) {
			log.finest(format("%s %s", getErrorMessage(code), kaomoji));
		} else {
			log.finest(getErrorMessage(code));
		}
		return code;
	}

	private int getExitCode(Throwable e) {
		if (findCause(e, CmdlineException.class) != null) {
			log.log(Level.WARNING, findCause(e, CmdlineException.class)::getMessage);
			return FAILURE;
		}

		if (findCause(e, ScriptDeath.class) != null) {
			ScriptDeath d = findCause(e, ScriptDeath.class);
			log.log(Level.WARNING, d::getMessage);
			return d.getExitCode();
		}

		log.log(Level.SEVERE, e, e::getMessage);
		return ERROR;
	}

	public int runCommand(CmdlineInterface cli, ArgumentBean args) throws Exception {
		setOptions(cli, args);

		// print the names of the presets
		if (args.listPresets) {
			List<String> names = Preset.getStoredPresets().values().stream().filter(Objects::nonNull).map(Preset::getName).sorted(String.CASE_INSENSITIVE_ORDER).toList();
			return names.isEmpty() ? NOOP : print(names.stream());
		}

		// print episode info or rename files in linear order
		if (args.list) {
			if (args.rename) {
				// rename files in linear order
				return cli.renameLinear(args.getFiles(true), args.getEpisodeListProvider(), args.getSearchQuery(), args.getSortOrder(), args.getLanguage().getLocale(), args.getExpressionFilter(), args.getExpressionMapper(), args.getExpressionFileFormat(), args.getAbsoluteOutputFolder(), args.getRenameAction(), args.getConflictAction(), args.getExecCommand()).size() > 0 ? SUCCESS : ERROR;
			} else {
				// print episode info
				return print(cli.fetchEpisodeList(args.getEpisodeListProvider(), args.getSearchQuery(), args.getSortOrder(), args.getLanguage().getLocale(), args.getExpressionFilter(), args.getExpressionMapper(), args.getExpressionFormat(), args.isStrict()));
			}
		}

		// print media info or execute commands based on media info
		if (args.mediaInfo || args.find) {
			ExecCommand exec = args.getExecCommand();
			if (exec != null) {
				// execute command for each file
				// run the command for every file (do not stop at the first failure)
				int[] results = cli.execute(args.getFiles(true), args.getFileFilter(), args.getExpressionFormat(), exec).toArray();
				if (results.length == 0) {
					return NOOP;
				}
				return java.util.Arrays.stream(results).allMatch(r -> r == SUCCESS) ? SUCCESS : ERROR;
			} else {
				// print media info, or the file paths for -find
				ExpressionFormat format = args.getExpressionFormat() == null && args.find ? new ExpressionFormat("{f}") : args.getExpressionFormat();
				return print(cli.getMediaInfo(args.getFiles(true), args.getFileFilter(), format));
			}
		}

		// revert files
		if (args.revert) {
			return cli.revert(args.getFiles(false), args.getFileFilter(), args.getRenameAction()).size() > 0 ? SUCCESS : ERROR;
		}

		// file operations
		Set<File> files = new LinkedHashSet<File>(args.getFiles(true));

		// as in the window, the files in the input folder of a preset that have been renamed before are left alone
		if (args.isPresetInput()) {
			File folder = new File(args.arguments.get(0));
			if (!folder.isDirectory()) {
				throw new CmdlineException("Folder not found: " + folder);
			}
			files.removeIf(HistorySpooler.getInstance().isRenamed(args.getRenameAction()));
			if (files.isEmpty()) {
				log.info("No files to process in " + folder);
				return NOOP;
			}
		}

		try {
			return runCommand(cli, args, files);
		} catch (Exception e) {
			// e.g. an archive that cannot be extracted, so that the others have not even been tried
			if (cli instanceof CmdlineOperations) {
				((CmdlineOperations) cli).setFailed(files, e);
			}
			throw e;
		} finally {
			// also if one file has stopped the others
			if (args.rename && args.getRenameAction() != StandardRenameAction.TEST && args.getPostProcessFeatures().contains(PostProcess.Feature.notify) && cli instanceof CmdlineOperations) {
				Notifier.sendFailures(args.defines, ((CmdlineOperations) cli).getNotRenamed(files));
			}
		}
	}

	private int runCommand(CmdlineInterface cli, ArgumentBean args, Set<File> files) throws Exception {
		if (args.extract) {
			files.addAll(cli.extract(files, args.getOutputPath(), args.getConflictAction(), null, args.isStrict()));
		}

		if (args.getSubtitles) {
			files.addAll(cli.getMissingSubtitles(files, args.getSearchQuery(), args.getLanguage(), args.getSubtitleOutputFormat(), args.getEncoding(), args.getSubtitleNamingFormat(), args.isStrict()));
		}

		int exitCode = SUCCESS;

		if (args.rename) {
			// with --apply, run -exec after post-processing, so that commands see the final files (e.g. with embedded tags)
			boolean postProcess = args.apply.size() > 0 && args.getRenameAction() != StandardRenameAction.TEST;
			ExecCommand exec = args.getExecCommand();

			boolean onlyRename = !args.extract && !args.getSubtitles && !args.check;

			// --def animeDB=AniDB: database for the anime that are found when no --db is given
			String animeDatabase = args.defines.get("animeDB");
			if (animeDatabase != null && cli instanceof CmdlineOperations) {
				dev.davamu.filebotpro.web.EpisodeListProvider db = dev.davamu.filebotpro.WebServices.getEpisodeListProvider(animeDatabase);
				if (db == null) {
					throw new CmdlineException("Illegal anime database: " + animeDatabase);
				}
				((CmdlineOperations) cli).setAnimeDatabase(db);
			}
			List<File> destinationFiles = cli.rename(files, args.getDatasource(), args.getSearchQuery(), args.getSortOrder(), args.getLanguage().getLocale(), args.getExpressionFilter(), args.getExpressionMapper(), args.isStrict(), args.getExpressionFileFormat(), args.getAbsoluteOutputFolder(), args.getRenameAction(), args.getConflictAction(), postProcess ? null : exec);

			// post-process renamed files (e.g. --apply artwork nfo)
			if (destinationFiles.size() > 0 && postProcess) {
				// take extras along (before prune, so that emptied source folders can be deleted)
				if (args.getPostProcessFeatures().contains(PostProcess.Feature.extras)) {
					PostProcess.importExtras(cli.getRenameLog(), args.getRenameAction(), cli instanceof CmdlineOperations ? ((CmdlineOperations) cli).getAllowedFolders() : new AllowedFolders(List.of()));
				}

				PostProcess.apply(destinationFiles, args.getPostProcessFeatures(), args.getPostProcessOptions());

				// delete left-behind empty source folders
				if (args.getPostProcessFeatures().contains(PostProcess.Feature.prune) && args.getRenameAction() == StandardRenameAction.MOVE) {
					PostProcess.prune(files, args.getFiles(false));
				}

				if (exec != null) {
					long failed = cli.execute(destinationFiles, FILES, null, exec).filter(r -> r != SUCCESS).count();
					if (failed > 0) {
						log.warning(format("-exec failed for %d files", failed));
						exitCode = ERROR;
					}
				}
			} else if (cli instanceof CmdlineOperations && ((CmdlineOperations) cli).getExecFailures() > 0) {
				exitCode = ERROR;
			} else if (destinationFiles.isEmpty() && onlyRename) {
				// everything was skipped (e.g. the destination files already exist)
				exitCode = NOOP;
			}
		}

		if (args.check) {
			// check verification file
			if (containsOnly(files, VERIFICATION_FILES)) {
				if (!cli.check(files)) {
					throw new Exception("Data corruption detected"); // one or more hashes do not match
				}
			} else {
				cli.compute(files, args.getOutputHashType(), args.getOutputPath(), args.getEncoding());
			}
		}

		return exitCode;
	}

	// values of -list, -mediainfo and -find, which are part of the JSON document instead of being printed with -json
	private List<String> output = null;

	private int print(Stream<?> values) {
		if (output != null) {
			values.forEach(v -> output.add(String.valueOf(v)));
			return output.size() > 0 ? SUCCESS : ERROR;
		}
		return values.peek(System.out::println).mapToInt(v -> 1).sum() > 0 ? SUCCESS : ERROR;
	}

	private static void setOptions(CmdlineInterface cli, ArgumentBean args) throws Exception {
		if (cli instanceof CmdlineOperations) {
			// custom conflict action (e.g. --conflict "{ from, to -> 'index' }")
			((CmdlineOperations) cli).setConflictResolver(args.getConflictResolver());
			((CmdlineOperations) cli).setFileOrder(args.getFileOrder());

			// --def trash=/media/.recycle
			try {
				((CmdlineOperations) cli).setRecycleBin(RecycleBin.of(args.defines));
			} catch (IllegalArgumentException e) {
				throw new CmdlineException(e.getMessage());
			}

			// --def created=keep
			String created = args.defines.getOrDefault("created", "remove");
			if (!created.equals("keep") && !created.equals("remove")) {
				throw new CmdlineException(String.format("Invalid usage: created=%s is not one of keep or remove", created));
			}
			((CmdlineOperations) cli).setKeepCreatedFiles(created.equals("keep"));

			// --def seriesFolder=existing
			String seriesFolder = args.defines.get(ExistingFolders.DEFINE);
			if (seriesFolder != null) {
				if (!seriesFolder.equals(ExistingFolders.EXISTING) && !seriesFolder.equals(ExistingFolders.FORMAT)) {
					throw new CmdlineException(String.format("Invalid usage: %s=%s is not one of %s or %s", ExistingFolders.DEFINE, seriesFolder, ExistingFolders.EXISTING, ExistingFolders.FORMAT));
				}
				((CmdlineOperations) cli).setExistingFolders(seriesFolder.equals(ExistingFolders.EXISTING));
			}

			// --def notifyOn=failure
			try {
				Notifier.When.of(args.defines);
			} catch (IllegalArgumentException e) {
				throw new CmdlineException("Invalid usage: " + e.getMessage());
			}

			// --def rememberedChoices=y
			if (args.defines.containsKey("rememberedChoices")) {
				((CmdlineOperations) cli).setRememberedChoices(args.defines.get("rememberedChoices").matches("(?i)y|yes|true|1"));
			}

			// --def forcedSubtitles=include
			try {
				((CmdlineOperations) cli).setSubtitleOptions(SubtitleOptions.of(args.defines));
			} catch (IllegalArgumentException e) {
				throw new CmdlineException("Illegal kind of subtitles: " + e.getMessage());
			}
		}
	}

	public void runScript(CmdlineInterface cli, ArgumentBean args) throws Throwable {
		setOptions(cli, args);

		Bindings bindings = new SimpleBindings();
		bindings.put(ScriptShell.SHELL_ARGS_BINDING_NAME, args);
		// pass folders as they are, unless -r or --file-filter ask to select files before calling the script
		bindings.put(ScriptShell.ARGV_BINDING_NAME, args.getFiles(args.recursive || args.inputFileFilter != null));

		ScriptSource source = ScriptSource.findScriptProvider(args.script);
		ScriptShell shell = new ScriptShell(source.getScriptProvider(args.script), cli, args.defines);
		shell.runScript(source.accept(args.script), bindings);
	}

}

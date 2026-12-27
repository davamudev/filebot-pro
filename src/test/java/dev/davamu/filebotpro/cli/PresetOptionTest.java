package dev.davamu.filebotpro.cli;

import static java.nio.charset.StandardCharsets.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.kohsuke.args4j.CmdLineException;

import dev.davamu.filebotpro.ExitCode;
import dev.davamu.filebotpro.Language;
import dev.davamu.filebotpro.StandardRenameAction;
import dev.davamu.filebotpro.WebServices;
import dev.davamu.filebotpro.cli.PostProcess.Feature;
import dev.davamu.filebotpro.format.ExpressionFilter;
import dev.davamu.filebotpro.format.ExpressionFormat;
import dev.davamu.filebotpro.media.LocalDatasource;
import dev.davamu.filebotpro.ui.rename.Preset;
import dev.davamu.filebotpro.web.SortOrder;

/**
 * Presets of the window in the command line
 */
public class PresetOptionTest {

	@TempDir
	Path folder;

	@BeforeEach
	@AfterEach
	public void clear() {
		Preset.getStoredPresets().clear();
	}

	private Preset store(Preset preset) {
		Preset.getStoredPresets().put(preset.getName(), preset);
		return preset;
	}

	private Preset files(Path input, String includes, Path output) throws Exception {
		return store(new Preset("Files", input == null ? null : input.toFile(), includes == null ? null : new ExpressionFilter(includes), new ExpressionFormat("done-{fn}"), LocalDatasource.FILE, null, null, null, StandardRenameAction.MOVE).withOutputFolder(output == null ? null : output.toString()));
	}

	private static ArgumentBean parse(Object... args) throws Exception {
		return new ArgumentBean(Stream.of(args).map(String::valueOf).toArray(String[]::new));
	}

	private Path file(String path) throws Exception {
		Path file = folder.resolve(path);
		Files.createDirectories(file.getParent());
		return Files.writeString(file, "video");
	}

	private List<String> files() throws Exception {
		try (Stream<Path> tree = Files.walk(folder)) {
			return tree.filter(Files::isRegularFile).map(f -> folder.relativize(f).toString().replace('\\', '/')).sorted().toList();
		}
	}

	@Test
	public void settingsAreDefaults() throws Exception {
		store(new Preset("TV Shows", null, null, new ExpressionFormat("{plex.id}"), WebServices.TVmaze, SortOrder.DVD, "Opportunistic", Language.getLanguage("es"), StandardRenameAction.COPY).withFileOrder("size").withOutputFolder(folder.toString()));

		ArgumentBean args = parse("-rename", "a.mkv", "--preset", "tv shows");
		assertEquals(WebServices.TVmaze, args.getDatasource());
		assertEquals(SortOrder.DVD, args.getSortOrder());
		assertEquals("es", args.getLanguage().getCode());
		assertEquals("{plex.id}", args.format);
		assertEquals(StandardRenameAction.COPY, args.getRenameAction());
		assertEquals("size", args.fileOrder);
		assertEquals(folder.toFile().getCanonicalFile(), args.getAbsoluteOutputFolder());
		assertEquals(List.of("a.mkv"), args.arguments);
		assertFalse(args.isPresetInput());

		// nobody checks the names, so this one is not taken from the preset
		assertTrue(args.isStrict());

		// everything else that is given comes first, wherever it is
		args = parse("--format", "{n}", "--db", "TheTVDB", "-rename", "a.mkv", "b.mkv", "--preset", "TV Shows", "--action", "test", "--lang", "en", "--def", "a=1", "b=2", "--apply", "nfo", "artwork");
		assertEquals(WebServices.TheTVDB, args.getDatasource());
		assertEquals("{n}", args.format);
		assertEquals("en", args.getLanguage().getCode());
		assertEquals(StandardRenameAction.TEST, args.getRenameAction());
		assertEquals(SortOrder.DVD, args.getSortOrder());
		assertEquals(List.of("a.mkv", "b.mkv"), args.arguments);
		assertEquals(List.of("nfo", "artwork"), args.apply);
		assertEquals("2", args.defines.get("b"));
	}

	@Test
	public void conflictsAndPostProcessing() throws Exception {
		files(null, null, folder);
		assertEquals(ConflictAction.SKIP, parse("-rename", "--preset", "Files").getConflictAction());
		assertEquals(Set.of(), parse("-rename", "--preset", "Files").getPostProcessFeatures());

		store(files(null, null, folder).withAutomation(ConflictAction.AUTO, Set.of(Feature.artwork, Feature.nfo), List.of(Language.getLanguage("es"))));
		ArgumentBean args = parse("-rename", "--preset", "Files");
		assertEquals(ConflictAction.AUTO, args.getConflictAction());
		assertEquals(Set.of(Feature.artwork, Feature.nfo), args.getPostProcessFeatures());

		// what is given comes first
		args = parse("-rename", "--preset", "Files", "--conflict", "fail", "--apply", "url", "prune");
		assertEquals(ConflictAction.FAIL, args.getConflictAction());
		assertEquals(Set.of(Feature.url, Feature.prune), args.getPostProcessFeatures());
	}

	@Test
	public void mistakes() throws Exception {
		store(new Preset("Empty", null, null, null, null, null, null, null, null));
		assertThrows(CmdLineException.class, () -> parse("-rename", "a.mkv", "--preset", "Other"));
		assertThrows(CmdLineException.class, () -> parse("-list", "--q", "Firefly", "-rename", "--preset", "Empty"));
		assertThrows(CmdLineException.class, () -> parse("-script", "fn:amc", "--preset", "Empty"));
		assertEquals("move", parse("-rename", "a.mkv", "--preset", "Empty").action);

		// the folder of another computer
		store(new Preset("Folder", null, null, null, null, null, null, null, null).withOutputFolder("Media"));
		assertThrows(CmdLineException.class, () -> parse("-rename", "a.mkv", "--preset", "Folder"));
		assertEquals(folder.toString(), parse("-rename", "a.mkv", "--preset", "Folder", "--output", folder).output);

		// never all files instead of some
		Preset includes = new Preset("Includes", folder.toFile(), null, null, null, null, null, null, null);
		includes.includes = "f.isVideo(";
		store(includes);
		assertThrows(CmdLineException.class, () -> parse("-rename", "--preset", "Includes"));
	}

	@Test
	public void inputFolder() throws Exception {
		Path out = folder.resolve("out");
		files(folder.resolve("in"), "ext == 'mkv'", out);
		file("in/a.mkv");
		file("in/sub/b.mkv");
		file("in/c.txt");
		assertEquals(ExitCode.SUCCESS, new ArgumentProcessor().run(parse("-rename", "--preset", "Files")));
		assertEquals(List.of("in/c.txt", "out/done-a.mkv", "out/done-b.mkv"), files());

		// nothing new
		assertEquals(ExitCode.NOOP, new ArgumentProcessor().run(parse("-rename", "--preset", "Files")));

		// other files, but still only the ones that the preset takes
		file("other/d.mkv");
		file("other/e.txt");
		assertEquals(ExitCode.SUCCESS, new ArgumentProcessor().run(parse("-rename", folder.resolve("other"), "--preset", "Files")));
		assertEquals(List.of("in/c.txt", "other/e.txt", "out/done-a.mkv", "out/done-b.mkv", "out/done-d.mkv"), files());
	}

	@Test
	public void renamedFilesInTheInputFolderAreLeftAlone() throws Exception {
		files(folder.resolve("in"), null, null);
		file("in/a.mkv");
		for (int i = 0; i < 2; i++) {
			new ArgumentProcessor().run(parse("-rename", "--preset", "Files"));
			assertEquals(List.of("in/done-a.mkv"), files());
		}
	}

	@Test
	public void originalsOfCopiesAreLeftAlone() throws Exception {
		Path in = Files.createDirectories(folder.resolve("in"));
		store(new Preset("Files", in.toFile(), null, new ExpressionFormat("done-{fn}"), LocalDatasource.FILE, null, null, null, StandardRenameAction.COPY).withOutputFolder(folder.resolve("out").toString()));
		file("in/a.mkv");
		assertEquals(ExitCode.SUCCESS, new ArgumentProcessor().run(parse("-rename", "--preset", "Files")));
		assertEquals(List.of("in/a.mkv", "out/done-a.mkv"), files());

		// the copy may have been deleted from the library since
		Files.delete(folder.resolve("out/done-a.mkv"));
		assertEquals(ExitCode.NOOP, new ArgumentProcessor().run(parse("-rename", "--preset", "Files")));
		assertEquals(List.of("in/a.mkv"), files());

		// another file with the same name
		Files.setLastModifiedTime(file("in/a.mkv"), FileTime.fromMillis(System.currentTimeMillis() + 60_000));
		assertEquals(ExitCode.SUCCESS, new ArgumentProcessor().run(parse("-rename", "--preset", "Files")));
		assertEquals(List.of("in/a.mkv", "out/done-a.mkv"), files());
	}

	@Test
	public void names() throws Exception {
		assertEquals(ExitCode.NOOP, new ArgumentProcessor().run(parse("-list-presets")));

		List<String> names = new ArrayList<String>(List.of("movies", "Anime", "TV Shows"));
		names.forEach(name -> store(new Preset(name, null, null, null, null, null, null, null, null)));

		PrintStream console = System.out;
		ByteArrayOutputStream output = new ByteArrayOutputStream();
		System.setOut(new PrintStream(output, true, UTF_8));
		try {
			assertEquals(ExitCode.SUCCESS, new ArgumentProcessor().run(parse("-list-presets")));
		} finally {
			System.setOut(console);
		}
		names.sort(String.CASE_INSENSITIVE_ORDER);
		assertEquals(names, output.toString(UTF_8).lines().filter(names::contains).toList());
	}

	@Test
	public void watcherTakesTheLargestFile() throws Exception {
		Path in = Files.createDirectories(folder.resolve("in")), out = Files.createDirectories(folder.resolve("out"));
		store(new Preset("Files", in.toFile(), null, new ExpressionFormat("same"), LocalDatasource.FILE, null, null, null, StandardRenameAction.MOVE).withOutputFolder(out.toString()).withFileOrder("size"));
		file("in/a.mkv");
		Files.writeString(file("in/b.mkv"), "a larger file");

		// -rename is what a preset is for
		ArgumentBean args = parse("-script", "fn:watcher", "--preset", "Files", "--def", "settle=1", "poll=1");
		assertTrue(args.rename);
		Thread thread = new Thread(() -> new ArgumentProcessor().run(args));
		thread.start();
		try {
			for (int i = 0; i < 600 && !Files.exists(out.resolve("same.mkv")); i++) {
				Thread.sleep(50);
			}
			assertEquals("a larger file", Files.readString(out.resolve("same.mkv")));
		} finally {
			thread.interrupt();
			thread.join(20_000);
		}
	}

	@Test
	public void watcher() throws Exception {
		Path in = Files.createDirectories(folder.resolve("in")), out = Files.createDirectories(folder.resolve("out"));
		files(in, "ext == 'mkv'", out);
		file("in/a.txt");
		ArgumentBean args = parse("-script", "fn:watcher", "-rename", "--preset", "Files", "--def", "settle=1", "poll=1");
		Thread thread = new Thread(() -> new ArgumentProcessor().run(args));
		thread.start();
		try {
			file("in/b.mkv");
			for (int i = 0; i < 600 && !Files.exists(out.resolve("done-b.mkv")); i++) {
				Thread.sleep(50);
			}
			Thread.sleep(1500);
			assertEquals(List.of("in/a.txt", "out/done-b.mkv"), files());
		} finally {
			thread.interrupt();
			thread.join(20_000);
		}
	}

	@Test
	public void filesOfAScript(@TempDir Path other) throws Exception {
		// the files of a script are the folder itself
		files(folder, "ext == 'mkv'", other);
		ArgumentBean args = parse("-script", "fn:watcher", "-rename", "--preset", "Files");
		assertEquals(List.of(folder.toString()), args.arguments);
		assertEquals(List.of(folder.toFile().toPath().toRealPath().toFile()), args.getFiles(false));
		assertTrue(args.getPresetFilter().accept(new File("a.mkv")));
		assertFalse(args.getPresetFilter().accept(new File("a.txt")));
	}

}

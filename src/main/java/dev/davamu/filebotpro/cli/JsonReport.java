package dev.davamu.filebotpro.cli;

import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.Settings.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;

import dev.davamu.filebotpro.media.MetaAttributes;
import groovy.json.JsonOutput;
import groovy.json.JsonSlurper;

/**
 * Result of a command as a single JSON document (-json), for scripts and other programs that would otherwise have to read the log messages:
 *
 * <pre>
 * {"application":"FileBot Pro","version":"1.5.0","command":"rename","exitCode":0,
 *  "files":[{"from":"...","to":"...","action":"TEST","status":"processed","match":{"@type":"Movie","name":"Avatar","year":2009}}]}
 * </pre>
 */
public final class JsonReport {

	/**
	 * @param output
	 *            lines that the command would print (-list, -mediainfo, -find), or null
	 * @param error
	 *            message of the error that has stopped the command, or null
	 */
	public static String toJson(ArgumentBean args, CmdlineInterface cli, List<String> output, int exitCode, String error) {
		Map<String, Object> json = new LinkedHashMap<String, Object>();
		json.put("application", getApplicationName());
		json.put("version", getApplicationVersion());
		json.put("command", getCommand(args));
		json.put("exitCode", exitCode);

		if (error != null) {
			json.put("error", error);
		}

		if ((args.rename || args.revert) && cli instanceof CmdlineOperations) {
			json.put("files", getFiles(((CmdlineOperations) cli).getReport()));
		}

		if (output != null && (args.list || args.mediaInfo || args.find) && !(args.list && args.rename)) {
			json.put("output", output);
		}

		return JsonOutput.toJson(json);
	}

	private static String getCommand(ArgumentBean args) {
		List<String> commands = new ArrayList<String>();
		if (args.list) {
			commands.add("list");
		}
		if (args.mediaInfo) {
			commands.add("mediainfo");
		}
		if (args.find) {
			commands.add("find");
		}
		if (args.revert) {
			commands.add("revert");
		}
		if (args.extract) {
			commands.add("extract");
		}
		if (args.getSubtitles) {
			commands.add("get-subtitles");
		}
		if (args.rename) {
			commands.add("rename");
		}
		if (args.check) {
			commands.add("check");
		}
		return String.join(" ", commands);
	}

	private static List<Map<String, Object>> getFiles(List<Map<String, Object>> report) {
		List<Map<String, Object>> files = new ArrayList<Map<String, Object>>();

		for (Map<String, Object> entry : report) {
			Map<String, Object> file = new LinkedHashMap<String, Object>(entry);
			Object match = file.get("match");
			if (match != null) {
				file.put("match", toJsonObject(match));
			}
			files.add(file);
		}
		return files;
	}

	/**
	 * The matched movie, episode or track with the same fields that are stored in the extended attributes of a renamed file
	 */
	private static Object toJsonObject(Object match) {
		try {
			return new JsonSlurper().parseText(MetaAttributes.toJson(match));
		} catch (Exception e) {
			debug.log(Level.WARNING, e, e::toString);
			return String.valueOf(match);
		}
	}

	private JsonReport() {
		throw new UnsupportedOperationException();
	}

}

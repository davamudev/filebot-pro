package dev.davamu.filebotpro;

import static dev.davamu.filebotpro.Settings.*;
import static java.nio.charset.StandardCharsets.*;
import static java.util.Comparator.*;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import dev.davamu.filebotpro.cli.SystemInfo;
import dev.davamu.filebotpro.web.WebRequest;

/**
 * Everything that is usually asked for in a bug report in a single zip file: versions, native tools and folders (as printed by fn:sysinfo), the error log, the most
 * recent log files and the user-defined system properties. API keys, passwords and the path of the home folder are removed, and the API keys, preferences and
 * rename history of the user are never included.
 */
public final class Diagnostics {

	// the end of a log file tells what went wrong, and a report must stay small enough to attach it to an issue
	private static final int MAX_LOG_BYTES = 2 * 1024 * 1024;
	private static final int MAX_LOG_FILES = 10;

	private static final Pattern SECRET_PROPERTY = Pattern.compile("(?im)^(\\s*[\\w.\\-]*(?:key|token|password|passwd|pwd|secret|login|user)[\\w.\\-]*\\s*[=:]\\s*)\\S.*$");

	public static String getDefaultFileName() {
		return getApplicationName().replace(' ', '-') + "-diagnostics-" + new SimpleDateFormat("yyyy-MM-dd-HHmm").format(new Date()) + ".zip";
	}

	public static List<String> export(File zip) throws IOException {
		List<String> entries = new ArrayList<String>();
		File data = ApplicationFolder.AppData.get();

		// find the included tools first, or else the report says that they are missing
		NativeLibraries.configure();

		try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip.toPath()))) {
			// versions, native tools and folders
			StringBuilder system = new StringBuilder();
			SystemInfo.print(line -> system.append(line).append(System.lineSeparator()));
			write(out, entries, "system.txt", anonymize(system.toString()));

			// errors of the desktop app (and the files it has rotated)
			File[] errorLogs = data.listFiles(f -> f.isFile() && f.getName().startsWith("error.log"));
			if (errorLogs != null) {
				for (File f : errorLogs) {
					write(out, entries, f.getName(), anonymize(tail(f)));
				}
			}

			// most recent log files of the command line (--log-file)
			File[] logs = new File(data, "logs").listFiles(File::isFile);
			if (logs != null) {
				List<File> recent = new ArrayList<File>(List.of(logs));
				recent.sort(comparingLong(File::lastModified).reversed());
				for (File f : recent.subList(0, Math.min(recent.size(), MAX_LOG_FILES))) {
					write(out, entries, "logs/" + f.getName(), anonymize(tail(f)));
				}
			}

			File properties = new File(data, "system.properties");
			if (properties.isFile()) {
				write(out, entries, properties.getName(), anonymize(Files.readString(properties.toPath(), UTF_8)));
			}

			write(out, entries, "README.txt", String.join(System.lineSeparator(),
					getApplicationName() + " diagnostic report, " + new Date(),
					"",
					"API keys, passwords and the path of the home folder have been removed.",
					"The log files still contain the names of the files that were processed: have a look before you share this report."));
		}

		return entries;
	}

	private static void write(ZipOutputStream out, List<String> entries, String name, String text) throws IOException {
		out.putNextEntry(new ZipEntry(name));
		out.write(text.getBytes(UTF_8));
		out.closeEntry();
		entries.add(name);
	}

	/**
	 * End of a text file, starting at a full line
	 */
	static String tail(File file) throws IOException {
		try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
			long length = in.length();
			byte[] bytes = new byte[(int) Math.min(length, MAX_LOG_BYTES)];
			in.seek(length - bytes.length);
			in.readFully(bytes);

			String text = new String(bytes, UTF_8);
			if (bytes.length < length) {
				text = "[...]" + text.substring(Math.max(text.indexOf('\n'), 0));
			}
			return text;
		}
	}

	/**
	 * Remove API keys and passwords (in request URLs and in property files) and the path of the home folder, which contains the user name
	 */
	static String anonymize(String text) {
		return anonymize(text, System.getProperty("user.home"));
	}

	static String anonymize(String text, String home) {
		text = WebRequest.redact(text);
		text = SECRET_PROPERTY.matcher(text).replaceAll("$1***");

		if (home != null && home.length() > 3) {
			// with either kind of path separator, and as written in property files (escaped backslashes)
			StringBuilder path = new StringBuilder();
			for (String name : home.split("[\\\\/]")) {
				if (path.length() > 0) {
					path.append("(?:\\\\\\\\|[\\\\/])");
				}
				path.append(Pattern.quote(name));
			}
			text = Pattern.compile(path.toString(), Pattern.CASE_INSENSITIVE).matcher(text).replaceAll(Matcher.quoteReplacement("~"));
		}
		return text;
	}

	private Diagnostics() {
		throw new UnsupportedOperationException();
	}

}

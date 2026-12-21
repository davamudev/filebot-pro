package dev.davamu.filebotpro.ui.prefs;

import static java.nio.charset.StandardCharsets.*;

import java.io.File;
import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/**
 * A properties file that is changed one value at a time: comments, blank lines and the values that are not changed stay as the user wrote them
 */
public class PropertiesFile {

	private final File file;
	private final List<String> lines = new ArrayList<String>();

	public PropertiesFile(File file) throws IOException {
		this.file = file;

		if (file.isFile()) {
			String text = Files.readString(file.toPath(), UTF_8);

			// some editors on Windows start the file with a byte order mark
			if (text.startsWith("\uFEFF")) {
				text = text.substring(1);
			}
			text.lines().forEach(lines::add);
		}
	}

	public File getFile() {
		return file;
	}

	/**
	 * @return the value, or null if the file does not set it
	 */
	public String get(String key) {
		for (String line : lines) {
			if (key.equals(getKey(line))) {
				String value = parse(line).getProperty(key);
				return value == null || value.isEmpty() ? null : value;
			}
		}
		return null;
	}

	/**
	 * @param value
	 *            the new value: the line of a value that is null or empty is removed, or kept without a value if the file lists the key that way
	 */
	public void set(String key, String value) {
		boolean empty = value == null || value.isBlank();
		String entry = key + "=" + (empty ? "" : escape(value.trim()));

		for (int i = 0; i < lines.size(); i++) {
			if (key.equals(getKey(lines.get(i)))) {
				String current = parse(lines.get(i)).getProperty(key);

				if (empty && (current == null || current.isEmpty())) {
					return; // e.g. themoviedb = in a file of keys to fill in
				}
				if (empty) {
					lines.remove(i);
				} else if (!value.trim().equals(current)) {
					lines.set(i, entry);
				}
				return;
			}
		}

		if (!empty) {
			lines.add(entry);
		}
	}

	public String getText() {
		return lines.isEmpty() ? "" : String.join(System.lineSeparator(), lines) + System.lineSeparator();
	}

	public void save() throws IOException {
		// a file that never existed and has nothing to say is not created
		if (lines.isEmpty() && !file.exists()) {
			return;
		}
		if (file.getParentFile() != null) {
			file.getParentFile().mkdirs();
		}
		Files.writeString(file.toPath(), getText(), UTF_8);
	}

	/**
	 * Key of a line, or null for comments, blank lines and lines that continue another line
	 */
	private static String getKey(String line) {
		String s = line.stripLeading();
		if (s.isEmpty() || s.startsWith("#") || s.startsWith("!")) {
			return null;
		}

		Properties p = parse(line);
		return p.size() == 1 ? p.stringPropertyNames().iterator().next() : null;
	}

	private static Properties parse(String line) {
		Properties p = new Properties();
		try {
			p.load(new StringReader(line));
		} catch (IOException | IllegalArgumentException e) {
			// not a line that the application could read either
		}
		return p;
	}

	/**
	 * Backslashes (e.g. of Windows paths) and characters outside of ASCII are written so that they are read back the same in any encoding
	 */
	static String escape(String value) {
		StringBuilder sb = new StringBuilder(value.length() + 8);
		for (int i = 0; i < value.length(); i++) {
			char c = value.charAt(i);
			if (c == '\\') {
				sb.append("\\\\");
			} else if (c == '\n') {
				sb.append("\\n");
			} else if (c == '\r') {
				sb.append("\\r");
			} else if (c == '\t') {
				sb.append("\\t");
			} else if (c < 0x20 || c > 0x7E) {
				sb.append(String.format("\\u%04X", (int) c));
			} else {
				sb.append(c);
			}
		}
		return sb.toString();
	}

}

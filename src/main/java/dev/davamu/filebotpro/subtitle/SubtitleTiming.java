package dev.davamu.filebotpro.subtitle;

import static java.nio.charset.StandardCharsets.*;
import static java.util.regex.Pattern.*;
import static dev.davamu.filebotpro.util.FileUtilities.*;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.commons.io.IOUtils;

/**
 * Changes the times of a subtitle file and nothing else: styles, positions, comments, line breaks and the text encoding stay as they are, because only the digits of the time
 * stamps are replaced. SubRip, WebVTT, SubStation Alpha, SubViewer, MicroDVD and SAMI files are supported.
 */
public final class SubtitleTiming {

	/**
	 * @param offset
	 *            milliseconds that all lines are shown later, or earlier if it is negative
	 * @param speed
	 *            factor for all times, e.g. 25 / 23.976 for subtitles that were made for a video with 25 frames per second
	 */
	public record Change(long offset, double speed) {

		public Change {
			if (!(speed > 0) || Double.isInfinite(speed)) {
				throw new IllegalArgumentException("Illegal speed: " + speed);
			}
		}

		public long apply(long time) {
			// nothing is shown before the video starts
			return Math.max(0, Math.round(time * speed) + offset);
		}

		public boolean isNone() {
			return offset == 0 && speed == 1;
		}

		/**
		 * The line that is shown at one time belongs at another one, and so does a second line
		 */
		public static Change between(long from1, long to1, long from2, long to2) {
			if (from1 == from2 || to1 == to2 || (from1 < from2) != (to1 < to2)) {
				throw new IllegalArgumentException("The two lines must be at different times and stay in the same order");
			}
			double speed = (double) (to2 - to1) / (from2 - from1);
			return new Change(to1 - Math.round(from1 * speed), speed);
		}
	}

	// not MULTILINE, because the bytes of an unknown encoding are not line breaks (e.g. 0x85)
	private static final String LINE = "(?<![^\\r\\n])";

	// some programs write 00: 00: 40, 000 or -00:00:01,000 or 00:00:20,0000
	private static final String CLOCK = "-?(?:\\d{1,3} ?: ?)?\\d{1,2} ?: ?\\d{2} ?[.,] ?\\d{1,9}";

	private static final Pattern SUBSTATION_ALPHA = compile(LINE + "(?:Dialogue|Comment|Picture|Sound|Movie|Command):[^\\r\\n]*?(?<=[:,])[ \\t]*(" + CLOCK + ")[ \\t]*,[ \\t]*(" + CLOCK + ")(?=[ \\t]*,)");
	private static final Pattern SUBRIP = compile(LINE + "[ \\t]*(" + CLOCK + ")[ \\t]*-->[ \\t]*(" + CLOCK + ")");
	private static final Pattern SUBVIEWER = compile(LINE + "(" + CLOCK + "),(" + CLOCK + ")(?=[ \\t]*(?:[\\r\\n]|\\z))");

	// a line with times that cannot be read
	private static final Pattern BROKEN_TIME = compile(LINE + "[ \\t]*-?\\d[^\\r\\n]*-->[ \\t]*-?\\d");

	// parts of a line in WebVTT
	private static final Pattern WEBVTT_TAG = compile("<(" + CLOCK + ")>");

	private static final Pattern SAMI = compile("<SYNC\\b[^>]*>", CASE_INSENSITIVE);
	private static final Pattern SAMI_TIME = compile("\\b(?:start|end)\\s*=\\s*[\"']?(\\d+)", CASE_INSENSITIVE);

	private static final Pattern MICRODVD = compile(LINE + "\\{(\\d+)\\}\\{(\\d*)\\}");
	private static final Pattern MICRODVD_FRAME_RATE = compile(LINE + "\\{1\\}\\{1\\}[ \\t]*(\\d+(?:[.,]\\d+)?)");
	private static final double MICRODVD_DEFAULT_FRAME_RATE = 23.976;

	/**
	 * @throws IOException
	 *             if there are no time stamps, e.g. a file with pictures
	 */
	public static byte[] retime(byte[] file, Change change) throws IOException {
		Encoding encoding = Encoding.of(file);
		byte[] text = retime(encoding.text, change).getBytes(encoding.charset);
		byte[] result = Arrays.copyOf(file, encoding.start + text.length); // keep the byte order mark
		System.arraycopy(text, 0, result, encoding.start, text.length);
		return result;
	}

	public static String retime(String text, Change change) throws IOException {
		checkTimes(text);
		double frameRate = getFrameRate(text);
		return replaceTimes(text, clock -> formatClock(change.apply(parseClock(clock)), clock), time -> Long.toString(change.apply(Long.parseLong(time))), frame -> Long.toString(Math.round(change.apply(Math.round(Long.parseLong(frame) * 1000 / frameRate)) * frameRate / 1000)));
	}

	/**
	 * A file is changed as a whole or not at all
	 */
	private static void checkTimes(String text) throws IOException {
		if (SUBSTATION_ALPHA.matcher(text).find() || !SUBRIP.matcher(text).find()) {
			return;
		}
		Matcher broken = BROKEN_TIME.matcher(text), time = SUBRIP.matcher(text);
		while (broken.find()) {
			if (!time.find(broken.start()) || time.start() != broken.start()) {
				throw new IOException(String.format("The time in line %d cannot be read, so the file stays as it is", text.substring(0, broken.start()).split("\\r\\n|\\r|\\n", -1).length));
			}
		}
	}

	private static String replaceTimes(String text, UnaryOperator<String> clock, UnaryOperator<String> millis, UnaryOperator<String> frame) throws IOException {
		for (Pattern pattern : new Pattern[] { SUBSTATION_ALPHA, SUBRIP, SUBVIEWER }) {
			if (pattern.matcher(text).find()) {
				String result = replaceGroups(text, pattern.matcher(text), clock);
				return text.startsWith("WEBVTT") ? replaceGroups(result, WEBVTT_TAG.matcher(result), clock) : result;
			}
		}
		if (SAMI.matcher(text).find()) {
			return SAMI.matcher(text).replaceAll(m -> Matcher.quoteReplacement(replaceGroups(m.group(), SAMI_TIME.matcher(m.group()), millis)));
		}
		if (MICRODVD.matcher(text).find()) {
			// {1}{1}25 is the frame rate
			return MICRODVD.matcher(text).replaceAll(m -> Matcher.quoteReplacement(isFrameRate(m.group()) ? m.group() : "{" + frame.apply(m.group(1)) + "}{" + (m.group(2).isEmpty() ? "" : frame.apply(m.group(2))) + "}"));
		}
		throw new IOException("There are no times in this file that can be changed");
	}

	private static String replaceGroups(String text, Matcher m, UnaryOperator<String> value) {
		StringBuilder result = new StringBuilder(text.length() + 16);
		int end = 0;
		while (m.find()) {
			for (int i = 1; i <= m.groupCount(); i++) {
				result.append(text, end, m.start(i)).append(value.apply(m.group(i)));
				end = m.end(i);
			}
		}
		return result.append(text, end, text.length()).toString();
	}

	private static boolean isFrameRate(String frames) {
		return frames.equals("{1}{1}");
	}

	private static double getFrameRate(String text) {
		Matcher m = MICRODVD_FRAME_RATE.matcher(text);
		double frameRate = m.find() ? Double.parseDouble(m.group(1).replace(',', '.')) : 0;
		return frameRate > 0 ? frameRate : MICRODVD_DEFAULT_FRAME_RATE;
	}

	static long parseClock(String clock) {
		if (clock.startsWith("-")) {
			return -parseClock(clock.substring(1));
		}

		String[] numbers = clock.replace(" ", "").split("[:.,]");
		long seconds = 0;
		for (int i = 0; i < numbers.length - 1; i++) {
			seconds = seconds * 60 + Long.parseLong(numbers[i]);
		}
		return seconds * 1000 + Long.parseLong((numbers[numbers.length - 1] + "00").substring(0, 3));
	}

	/**
	 * @param like
	 *            time stamp that is replaced: the new one has the same separator and as many digits
	 */
	static String formatClock(long time, String like) {
		like = like.replaceAll("^-| ", "");
		int separator = Math.max(like.lastIndexOf('.'), like.lastIndexOf(',')), digits = Math.min(3, like.length() - separator - 1);

		// 59.999 seconds are one minute if there are only two digits
		long unit = digits == 3 ? 1 : digits == 2 ? 10 : 100;
		time = (time + unit / 2) / unit * unit;

		boolean hours = like.indexOf(':') != like.lastIndexOf(':');
		StringBuilder clock = new StringBuilder();
		if (hours || time >= 3600000) {
			clock.append(String.format(Locale.ROOT, "%0" + (hours ? like.indexOf(':') : 2) + "d:", time / 3600000));
		}
		clock.append(String.format(Locale.ROOT, "%02d:%02d", time / 60000 % 60, time / 1000 % 60)).append(like.charAt(separator));
		return clock.append(String.format(Locale.ROOT, "%03d", time % 1000), 0, digits).toString();
	}

	/**
	 * Lines in the order of the file, for a preview: the lines of a file and of the same file with other times are at the same positions
	 */
	public static List<SubtitleElement> getLines(String text) throws IOException {
		checkTimes(text);
		List<SubtitleElement> lines = new ArrayList<SubtitleElement>();
		for (Pattern pattern : new Pattern[] { SUBSTATION_ALPHA, SUBRIP, SUBVIEWER }) {
			Matcher m = pattern.matcher(text);
			for (boolean more = m.find(); more;) {
				int begin = m.end();
				long start = parseClock(m.group(1)), end = parseClock(m.group(2));
				boolean shown = pattern != SUBSTATION_ALPHA || m.group().startsWith("Dialogue");
				more = m.find();
				if (shown) {
					String line;
					if (pattern == SUBSTATION_ALPHA) {
						// Style, Name, MarginL, MarginR, MarginV, Effect, Text
						line = getRest(text, begin);
						line = line.split(",", 8).length == 8 ? line.split(",", 8)[7] : line;
					} else {
						line = getBlock(text.substring(begin, more ? m.start() : Math.min(text.length(), begin + MAX_TEXT)));
					}
					lines.add(new SubtitleElement(start, end, clean(line)));
				}
			}
			if (lines.size() > 0) {
				return lines;
			}
		}

		Matcher sami = SAMI.matcher(text);
		for (boolean more = sami.find(); more;) {
			Matcher time = SAMI_TIME.matcher(sami.group());
			long start = time.find() ? Long.parseLong(time.group(1)) : 0;
			int begin = sami.end();
			more = sami.find();
			String line = clean(text.substring(begin, more ? sami.start() : text.length()).replace("&nbsp;", " "));
			if (!line.isEmpty()) {
				Matcher next = SAMI_TIME.matcher(more ? sami.group() : "");
				lines.add(new SubtitleElement(start, next.find() ? Long.parseLong(next.group(1)) : start, line));
			}
		}
		if (lines.size() > 0) {
			return lines;
		}

		double frameRate = getFrameRate(text);
		Matcher m = MICRODVD.matcher(text);
		while (m.find()) {
			if (!isFrameRate(m.group())) {
				long start = Math.round(Long.parseLong(m.group(1)) * 1000 / frameRate);
				lines.add(new SubtitleElement(start, m.group(2).isEmpty() ? start : Math.round(Long.parseLong(m.group(2)) * 1000 / frameRate), clean(getRest(text, m.end()))));
			}
		}
		if (lines.isEmpty()) {
			throw new IOException("There are no times in this file that can be changed");
		}
		return lines;
	}

	public static List<SubtitleElement> getLines(File file) throws IOException {
		byte[] bytes = read(file);
		Encoding encoding = Encoding.of(bytes);
		if (encoding.charset != ISO_8859_1) {
			return getLines(encoding.text);
		}

		// the text is shown, so the encoding matters
		try (Reader reader = createTextReader(new ByteArrayInputStream(bytes), true, UTF_8)) {
			return getLines(IOUtils.toString(reader));
		}
	}

	private static String getRest(String text, int start) {
		int end = start;
		while (end < text.length() && text.charAt(end) != '\r' && text.charAt(end) != '\n') {
			end++;
		}
		return text.substring(start, end);
	}

	/**
	 * @param text
	 *            what follows the times, until the next times
	 * @return the lines until the next empty line
	 */
	private static String getBlock(String text) {
		List<String> block = new ArrayList<String>();
		String[] lines = (text.length() > MAX_TEXT ? text.substring(0, MAX_TEXT) : text).split("\\r\\n|\\r|\\n");

		// the first one is the rest of the line with the times, and some files have two line breaks
		for (int i = 1; i < lines.length; i++) {
			if (!lines[i].isBlank()) {
				block.add(lines[i]);
			} else if (block.size() > 0) {
				return String.join("\n", block);
			}
		}

		// there is no empty line before the number of the next line
		if (block.size() > 0 && block.getLast().trim().matches("\\d+")) {
			block.removeLast();
		}
		return String.join("\n", block);
	}

	// much more than anybody can read
	private static final int MAX_TEXT = 1000;

	private static String clean(String line) {
		line = line.length() > MAX_TEXT ? line.substring(0, MAX_TEXT) : line;
		return line.replaceAll("<[^>]*>|\\{[^}]*\\}", "").replaceAll("\\\\[Nnh]|\\[br\\]|[|]|\\s+", " ").trim();
	}

	/**
	 * Text of a file with one character for each byte, because it does not matter for the times which encoding it has, unless it is UTF-16
	 */
	private record Encoding(Charset charset, int start, String text) {

		static Encoding of(byte[] file) throws IOException {
			Charset charset = ISO_8859_1;
			int start = 0;
			if (startsWith(file, 0xEF, 0xBB, 0xBF)) {
				start = 3;
			} else if (startsWith(file, 0xFF, 0xFE)) {
				start = 2;
				charset = UTF_16LE;
			} else if (startsWith(file, 0xFE, 0xFF)) {
				start = 2;
				charset = UTF_16BE;
			} else if (file.length > 1 && file[0] != 0 && file[1] == 0) {
				charset = UTF_16LE;
			} else if (file.length > 1 && file[0] == 0 && file[1] != 0) {
				charset = UTF_16BE;
			}

			byte[] bytes = Arrays.copyOfRange(file, start, file.length);
			String text = new String(bytes, charset);
			if (!Arrays.equals(bytes, text.getBytes(charset))) {
				throw new IOException("The text encoding of the file is damaged");
			}
			return new Encoding(charset, start, text);
		}

		private static boolean startsWith(byte[] file, int... bytes) {
			for (int i = 0; i < bytes.length; i++) {
				if (i >= file.length || (file[i] & 0xFF) != bytes[i]) {
					return false;
				}
			}
			return true;
		}
	}

	private static final long MAX_LENGTH = 10 * ONE_MEGABYTE;

	private static byte[] read(File file) throws IOException {
		if (file.length() > MAX_LENGTH) {
			throw new IOException("The file is too large for a subtitle with text");
		}
		return Files.readAllBytes(file.toPath());
	}

	/**
	 * Change the times of a file
	 *
	 * @param backup
	 *            keep a copy of the original, see {@link #restore(File)}
	 * @return false if there is nothing to change
	 */
	public static boolean adjust(File file, Change change, boolean backup) throws IOException {
		byte[] before = read(file), after = retime(before, change);
		if (Arrays.equals(before, after)) {
			return false;
		}
		File original = getOriginal(file);
		if (backup && original == null) {
			original = getBackup(file, 1);
			for (int i = 2; original.exists(); i++) {
				original = getBackup(file, i);
			}
			Files.copy(file.toPath(), original.toPath());
		}

		// the same file, so that it keeps its permissions and the match that is stored on it
		Files.write(file.toPath(), after);

		// the copy has the date of the file that it belongs to: if the file is replaced, e.g. by another download, it has another date
		if (original != null) {
			Files.setLastModifiedTime(original.toPath(), Files.getLastModifiedTime(file.toPath()));
		}
		return true;
	}

	// not named after the video, or else it would be renamed together with it
	private static File getBackup(File file, int number) {
		return new File(file.getParentFile(), "~" + file.getName() + (number == 1 ? "" : "." + number) + ".bak");
	}

	private static List<File> getBackups(File file) {
		Pattern name = compile(quote("~" + file.getName()) + "(?:[.]\\d+)?[.]bak");
		return getChildren(file.getAbsoluteFile().getParentFile(), f -> name.matcher(f.getName()).matches() && f.isFile());
	}

	// not all file systems keep the time as exactly as others
	private static final long SAME_TIME = 2000;

	/**
	 * @return the copy of the file as it was before its times were changed for the first time, or null
	 */
	public static File getOriginal(File file) throws IOException {
		String text = null;
		for (File backup : getBackups(file)) {
			if (Math.abs(backup.lastModified() - file.lastModified()) > SAME_TIME) {
				continue;
			}
			if (text == null) {
				text = getTextWithoutTimes(file);
			}
			if (text.equals(getTextWithoutTimes(backup))) {
				return backup;
			}
		}
		return null;
	}

	private static String getTextWithoutTimes(File file) throws IOException {
		return replaceTimes(Encoding.of(read(file)).text, clock -> "", time -> "", frame -> "");
	}

	/**
	 * Undo all changes
	 *
	 * @return false if there is no copy of the original
	 */
	public static boolean restore(File file) throws IOException {
		File original = getOriginal(file);
		if (original == null) {
			return false;
		}
		Files.write(file.toPath(), Files.readAllBytes(original.toPath()));
		Files.delete(original.toPath());
		return true;
	}

	/**
	 * @param speed
	 *            e.g. 1.0427, or 25/23.976 for subtitles that were made for 25 frames per second
	 */
	public static double parseSpeed(String speed) {
		String[] rates = speed.trim().split("/", 2);
		double value = rates.length == 1 ? Double.parseDouble(rates[0]) : getExactFrameRate(rates[0]) / getExactFrameRate(rates[1]);
		return new Change(0, value).speed();
	}

	/**
	 * 23.976 is short for 24000 / 1001
	 */
	private static double getExactFrameRate(String rate) {
		double value = Double.parseDouble(rate.trim());
		for (int fps : new int[] { 24, 30, 60 }) {
			if (Math.abs(value - fps * 1000 / 1001d) < 0.005) {
				return fps * 1000 / 1001d;
			}
		}
		return value;
	}

	/**
	 * @param time
	 *            seconds with an optional fraction, e.g. 12.5, or 00:21:04.5
	 * @return milliseconds
	 */
	public static long parseTime(String time) {
		if (!time.trim().matches("(?:\\d{1,3}:){0,2}\\d{1,5}(?:[.,]\\d{1,3})?")) {
			throw new IllegalArgumentException("Illegal time: " + time);
		}
		return parseClock(time.trim().matches(".*[.,]\\d+") ? time.trim() : time.trim() + ".0");
	}

	private SubtitleTiming() {
		throw new UnsupportedOperationException();
	}

}

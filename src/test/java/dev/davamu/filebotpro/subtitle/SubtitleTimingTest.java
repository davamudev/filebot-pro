package dev.davamu.filebotpro.subtitle;

import static java.nio.charset.StandardCharsets.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import dev.davamu.filebotpro.subtitle.SubtitleTiming.Change;
import dev.davamu.filebotpro.util.FileUtilities;

/**
 * Subtitles that are shown earlier, later, or at another speed: only their times change
 */
public class SubtitleTimingTest {

	private static final String SUBRIP = "1\r\n00:00:01,000 --> 00:00:03,500  X1:100 X2:200\r\n<i>¿Qué</i>\r\n<font color=\"red\">tal?</font>\r\n\r\nafter an empty line\r\n\r\n2\r\n00:59:59.900 --> 01:00:01.000\r\n5:00 --> not a time\r\n";
	private static final String WEBVTT = "WEBVTT - 00:00.000\n\nSTYLE\n::cue { color: red }\n\nintro\n00:01.000 --> 00:03.500 line:0 position:20%\nHello <00:02.000>there\n\nNOTE 00:01.000\n\n59:59.500 --> 01:00:02.000\nEnd\n";
	private static final String SUBSTATION_ALPHA = "[Script Info]\nTitle: 0:00:01.00,0:00:02.00\n\n[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\nDialogue: 0,0:00:01.00,0:00:03.50,Default,,0,0,0,,{\\pos(1,2)}Hello, there\\Nyou, 0:00:09.00\nComment: 0,0:00:59.99,0:01:02.00,Default,,0,0,0,,nothing\nDialogue: Marked=0,0:00:05.00,0:00:06.00,Default,,0,0,0,,End\n\n[Fonts]\nfontname: x.ttf\n0:00:01.00,0:00:02.00\n";
	private static final String SUBVIEWER = "[INFORMATION]\n[TITLE]Movie\n[END INFORMATION]\n00:00:01.00,00:00:03.50\nHello[br]there\n\n00:00:05.00,00:00:06.00\nEnd\n";
	private static final String MICRODVD = "{1}{1}25\n{25}{88}Hello|there\n{125}{}{y:i}End\n";
	private static final String SAMI = "<SAMI><BODY>\n<SYNC Start=1000 End=\"3500\"><P Class=ENCC>Hello<br>there\n<SYNC Start=3500><P Class=ENCC>&nbsp;\n<sync start='5000'><P>End 1000\n</BODY></SAMI>";

	static List<String> formats() {
		return List.of(SUBRIP, WEBVTT, SUBSTATION_ALPHA, SUBVIEWER, MICRODVD, SAMI);
	}

	private static byte[] bytes(String text, Charset charset, int... mark) {
		byte[] bytes = text.getBytes(charset), file = new byte[mark.length + bytes.length];
		for (int i = 0; i < mark.length; i++) {
			file[i] = (byte) mark[i];
		}
		System.arraycopy(bytes, 0, file, mark.length, bytes.length);
		return file;
	}

	@ParameterizedTest
	@MethodSource("formats")
	public void nothingElseChanges(String text) throws Exception {
		Change none = new Change(0, 1), later = new Change(2000, 1), earlier = new Change(-2000, 1);
		for (byte[] file : List.of(bytes(text, UTF_8), bytes(text, UTF_8, 0xEF, 0xBB, 0xBF), bytes(text, Charset.forName("windows-1252")), bytes(text, UTF_16LE), bytes(text, UTF_16LE, 0xFF, 0xFE), bytes(text, UTF_16BE, 0xFE, 0xFF))) {
			assertArrayEquals(file, SubtitleTiming.retime(file, none));

			byte[] changed = SubtitleTiming.retime(file, later);
			assertFalse(java.util.Arrays.equals(file, changed));
			// an hour that has been added stays
			if (text != WEBVTT) {
				assertArrayEquals(file, SubtitleTiming.retime(changed, earlier));
			}
		}
	}

	@Test
	public void subRip() throws Exception {
		assertEquals(SUBRIP.replace("00:00:01,000 --> 00:00:03,500", "00:00:02,500 --> 00:00:05,000").replace("00:59:59.900 --> 01:00:01.000", "01:00:01.400 --> 01:00:02.500"), SubtitleTiming.retime(SUBRIP, new Change(1500, 1)));

		// nothing is shown before the video
		assertTrue(SubtitleTiming.retime(SUBRIP, new Change(-2000, 1)).contains("00:00:00,000 --> 00:00:01,500  X1:100"));
	}

	@Test
	public void webVtt() throws Exception {
		assertEquals(WEBVTT.replace("00:01.000 --> 00:03.500", "00:02.500 --> 00:05.000").replace("<00:02.000>", "<00:03.500>").replace("59:59.500 --> 01:00:02.000", "01:00:01.000 --> 01:00:03.500"), SubtitleTiming.retime(WEBVTT, new Change(1500, 1)));
	}

	@Test
	public void subStationAlpha() throws Exception {
		// also the comments, and 59.99 seconds are a minute later on
		assertEquals(SUBSTATION_ALPHA.replace("0,0:00:01.00,0:00:03.50,", "0,0:00:01.01,0:00:03.51,").replace("0:00:59.99,0:01:02.00", "0:01:00.00,0:01:02.01").replace("0:00:05.00,0:00:06.00", "0:00:05.01,0:00:06.01"), SubtitleTiming.retime(SUBSTATION_ALPHA, new Change(10, 1)));
	}

	@Test
	public void otherFormats() throws Exception {
		assertEquals(SUBVIEWER.replace("00:00:01.00,00:00:03.50", "00:00:02.00,00:00:04.50").replace("00:00:05.00,00:00:06.00", "00:00:06.00,00:00:07.00"), SubtitleTiming.retime(SUBVIEWER, new Change(1000, 1)));
		assertEquals("{1}{1}25\n{50}{113}Hello|there\n{150}{}{y:i}End\n", SubtitleTiming.retime(MICRODVD, new Change(1000, 1)));
		assertEquals(SAMI.replace("Start=1000 End=\"3500\"", "Start=2000 End=\"4500\"").replace("Start=3500", "Start=4500").replace("start='5000'", "start='6000'"), SubtitleTiming.retime(SAMI, new Change(1000, 1)));

		// without the frame rate
		assertEquals("{48}{72}Hello", SubtitleTiming.retime("{24}{48}Hello", new Change(1001, 1)));
	}

	@Test
	public void speed() throws Exception {
		assertEquals("1\n01:02:33,750 --> 01:02:34,793\nEnd\n", SubtitleTiming.retime("1\n01:00:00,000 --> 01:00:01,000\nEnd\n", new Change(0, SubtitleTiming.parseSpeed("25/23.976"))));
		assertEquals(1, SubtitleTiming.parseSpeed("23.976/23.976"));
		assertEquals(25 / (24000 / 1001d), SubtitleTiming.parseSpeed(" 25 / 23.98 "));
		assertEquals(1.05, SubtitleTiming.parseSpeed("1.05"));
		for (String illegal : List.of("0", "-1", "25/0", "0/25", "fast", "")) {
			assertThrows(IllegalArgumentException.class, () -> SubtitleTiming.parseSpeed(illegal), illegal);
		}
	}

	@Test
	public void twoLines() {
		// one second late at the beginning, and three seconds late after 1000 seconds
		Change change = Change.between(11_000, 10_000, 1_013_000, 1_010_000);
		assertEquals(10_000, change.apply(11_000));
		assertEquals(1_010_000, change.apply(1_013_000));

		assertThrows(IllegalArgumentException.class, () -> Change.between(1000, 1000, 1000, 2000));
		assertThrows(IllegalArgumentException.class, () -> Change.between(1000, 2000, 5000, 2000));
		assertThrows(IllegalArgumentException.class, () -> Change.between(5000, 2000, 1000, 2000));
		assertThrows(IllegalArgumentException.class, () -> Change.between(1000, 5000, 2000, 4000));
	}

	@ParameterizedTest
	@CsvSource({ "12.5, 12500", "12, 12000", "'12,25', 12250", "00:21:04.5, 1264500", "1:02, 62000", "0:00:01.001, 1001" })
	public void times(String text, long time) {
		assertEquals(time, SubtitleTiming.parseTime(text));
	}

	@Test
	public void digitsOfOtherLanguages() throws Exception {
		Locale locale = Locale.getDefault();
		Locale.setDefault(Locale.forLanguageTag("ar-EG-u-nu-arab"));
		try {
			assertEquals("1\n00:00:02,500 --> 00:00:03,000\nEnd\n", SubtitleTiming.retime("1\n00:00:01,500 --> 00:00:02,000\nEnd\n", new Change(1000, 1)));
		} finally {
			Locale.setDefault(locale);
		}
	}

	@Test
	public void preview() throws Exception {
		for (Map.Entry<String, List<String>> it : Map.of( //
				SUBRIP, List.of("[1000, 3500] ¿Qué tal?", "[3599900, 3601000] 5:00 --> not a time"), //
				WEBVTT, List.of("[1000, 3500] Hello there", "[3599500, 3602000] End"), //
				SUBSTATION_ALPHA, List.of("[1000, 3500] Hello, there you, 0:00:09.00", "[5000, 6000] End"), //
				SUBVIEWER, List.of("[1000, 3500] Hello there", "[5000, 6000] End"), //
				MICRODVD, List.of("[1000, 3520] Hello there", "[5000, 5000] End"), //
				SAMI, List.of("[1000, 3500] Hellothere", "[5000, 5000] End 1000")).entrySet()) {
			assertEquals(it.getValue(), SubtitleTiming.getLines(it.getKey()).stream().map(String::valueOf).toList());

			// the same lines with their new times
			List<SubtitleElement> before = SubtitleTiming.getLines(it.getKey()), after = SubtitleTiming.getLines(SubtitleTiming.retime(it.getKey(), new Change(2000, 1)));
			assertEquals(before.stream().map(SubtitleElement::getText).toList(), after.stream().map(SubtitleElement::getText).toList());
			for (int i = 0; i < before.size(); i++) {
				assertEquals(before.get(i).getStart() + 2000, after.get(i).getStart());
			}
		}
	}

	@ParameterizedTest
	@ValueSource(strings = { "", "no times at all", "[00:12.00]lyrics", "00:00:01:000 --> 00:00:02:000\nNo" })
	public void noTimes(String text) {
		assertThrows(IOException.class, () -> SubtitleTiming.retime(text, new Change(1000, 1)));
		assertThrows(IOException.class, () -> SubtitleTiming.getLines(text));
	}

	@Test
	public void originalIsKept(@TempDir Path folder) throws Exception {
		Path file = Files.writeString(folder.resolve("Avatar.eng.srt"), SUBRIP), backup = folder.resolve("~Avatar.eng.srt.bak");
		assertFalse(SubtitleTiming.adjust(file.toFile(), new Change(0, 1), true));
		assertFalse(Files.exists(backup));
		assertFalse(SubtitleTiming.restore(file.toFile()));

		// the one before the first change, also if a line starts later than an hour by now
		assertTrue(SubtitleTiming.adjust(file.toFile(), new Change(5000, 1), true));
		assertTrue(SubtitleTiming.adjust(file.toFile(), new Change(0, 1.04), true));
		assertEquals(SUBRIP, Files.readString(backup));
		assertTrue(Files.readString(file).contains("00:00:06,240 --> "));

		// it is not renamed together with the video
		assertFalse(FileUtilities.isDerived(backup.toFile(), new File("Avatar.mkv")));

		// another subtitle that gets the same name
		Files.writeString(file, "1\n00:00:01,000 --> 00:00:02,000\nOther\n");
		assertNull(SubtitleTiming.getOriginal(file.toFile()));
		assertTrue(SubtitleTiming.adjust(file.toFile(), new Change(1000, 1), true));
		assertEquals("1\n00:00:01,000 --> 00:00:02,000\nOther\n", Files.readString(folder.resolve("~Avatar.eng.srt.2.bak")));
		assertTrue(SubtitleTiming.restore(file.toFile()));
		assertEquals("1\n00:00:01,000 --> 00:00:02,000\nOther\n", Files.readString(file));
		assertEquals(SUBRIP, Files.readString(backup));
		assertFalse(Files.exists(folder.resolve("~Avatar.eng.srt.2.bak")));

		// without a copy
		assertTrue(SubtitleTiming.adjust(file.toFile(), new Change(1000, 1), false));
		assertNull(SubtitleTiming.getOriginal(file.toFile()));
	}

	@Test
	public void anotherDownloadIsNotMistakenForTheOriginal(@TempDir Path folder) throws Exception {
		String first = "1\n00:00:01,000 --> 00:00:02,000\nHello\n", second = "1\n00:00:05,000 --> 00:00:06,000\nHello\n";
		Path file = Files.writeString(folder.resolve("Avatar.eng.srt"), first);
		assertTrue(SubtitleTiming.adjust(file.toFile(), new Change(1000, 1), true));
		assertNotNull(SubtitleTiming.getOriginal(file.toFile()));

		// the same text with other times, a while later
		File copy = folder.resolve("~Avatar.eng.srt.bak").toFile();
		assertTrue(copy.setLastModified(copy.lastModified() - 60000));
		Files.writeString(file, second);
		assertNull(SubtitleTiming.getOriginal(file.toFile()));
		assertFalse(SubtitleTiming.restore(file.toFile()));

		assertTrue(SubtitleTiming.adjust(file.toFile(), new Change(1000, 1), true));
		assertTrue(SubtitleTiming.restore(file.toFile()));
		assertEquals(second, Files.readString(file));
		assertEquals(first, Files.readString(copy.toPath()));

		// the first copy is not there any more
		assertTrue(SubtitleTiming.adjust(file.toFile(), new Change(1000, 1), true));
		Files.delete(copy.toPath());
		assertTrue(SubtitleTiming.restore(file.toFile()));
		assertEquals(second, Files.readString(file));
	}

	@Test
	public void linesWithoutAnEmptyLineBetweenThem() throws Exception {
		assertEquals(List.of("[1000, 2000] One two", "[3000, 4000] 1984", "[5000, 6000] "), SubtitleTiming.getLines("1\n00:00:01,000 --> 00:00:02,000\nOne\ntwo\n2\n00:00:03,000 --> 00:00:04,000\n1984\n3\n00:00:05,000 --> 00:00:06,000\n").stream().map(String::valueOf).toList());

		// two line breaks after each line
		assertEquals(List.of("[1000, 2000] One", "[3000, 4000] Two"), SubtitleTiming.getLines("1\r\r\n00:00:01,000 --> 00:00:02,000\r\r\nOne\r\r\n\r\r\n2\r\r\n00:00:03,000 --> 00:00:04,000\r\r\nTwo\r\r\n").stream().map(String::valueOf).toList());

		// a whole movie
		StringBuilder text = new StringBuilder();
		for (int i = 0; i < 20000; i++) {
			text.append(i + 1).append("\n").append(SubtitleTiming.formatClock(i * 1000L, "00:00:00,000")).append(" --> ").append(SubtitleTiming.formatClock(i * 1000L + 900, "00:00:00,000")).append("\n<i>Line</i> of text\n");
		}
		assertTimeout(Duration.ofSeconds(10), () -> assertEquals(20000, SubtitleTiming.getLines(text.toString()).size()));
	}

	@ParameterizedTest
	@ValueSource(strings = { "UTF-8", "windows-1252", "UTF-16LE", "UTF-16BE" })
	public void previewInTheEncodingOfTheFile(String charset, @TempDir Path folder) throws Exception {
		String line = "¿Qué tal, señor? Mañana será otro día, y después también habrá más canción.";
		Path file = Files.write(folder.resolve("Avatar.srt"), ("1\n00:00:01,000 --> 00:00:02,000\n" + line + "\n\n2\n00:00:03,000 --> 00:00:04,000\n" + line + "\n").getBytes(Charset.forName(charset)));
		assertEquals(line, SubtitleTiming.getLines(file.toFile()).get(0).getText());
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = { //
			"00:00:30, 000 --> 00:00:31, 000 | 00:00:35,000 --> 00:00:36,000", //
			"00: 00: 40,000 --> 00: 00: 41,000 | 00:00:45,000 --> 00:00:46,000", //
			"00:00:20,0000 --> 00:00:21,5000 | 00:00:25,000 --> 00:00:26,500", //
			"-00:00:01,000 --> 00:00:01,000 | 00:00:04,000 --> 00:00:06,000", //
			"-00:00:09,000 --> 00:00:01,000 | 00:00:00,000 --> 00:00:06,000" //
	})
	public void timesOfOtherPrograms(String before, String after) throws Exception {
		assertEquals("1\n" + after + "\nText\n\n2\n00:01:05,000 --> 00:01:06,000\nEnd\n", SubtitleTiming.retime("1\n" + before + "\nText\n\n2\n00:01:00,000 --> 00:01:01,000\nEnd\n", new Change(5000, 1)));
	}

	@Test
	public void allLinesOrNone() {
		String text = "1\n00:00:01,000 --> 00:00:02,000\nOne --> two\n\n2\n00:00:03:000 --> 00:00:04:000\nTwo\n";
		assertTrue(assertThrows(IOException.class, () -> SubtitleTiming.retime(text, new Change(1000, 1))).getMessage().contains("line 6"));
		assertThrows(IOException.class, () -> SubtitleTiming.getLines(text));
	}

	@Test
	public void picturesAreNotChanged(@TempDir Path folder) throws Exception {
		byte[] pictures = { 0, 0, 1, (byte) 0xBA, 0x44, 2, (byte) 0xC4, 0x72 };
		Path file = Files.write(folder.resolve("Avatar.sub"), pictures);
		assertThrows(IOException.class, () -> SubtitleTiming.adjust(file.toFile(), new Change(1000, 1), true));
		assertArrayEquals(pictures, Files.readAllBytes(file));
		assertFalse(Files.exists(folder.resolve("~Avatar.sub.bak")));
	}

}

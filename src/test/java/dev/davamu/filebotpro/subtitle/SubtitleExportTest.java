package dev.davamu.filebotpro.subtitle;

import static java.nio.charset.StandardCharsets.*;
import static org.junit.jupiter.api.Assertions.*;

import java.nio.ByteBuffer;
import java.nio.charset.Charset;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import dev.davamu.filebotpro.vfs.MemoryFile;

/**
 * Subtitles that are saved with another format or text encoding
 */
public class SubtitleExportTest {

	private static String subtitles(int lines) {
		StringBuilder srt = new StringBuilder();
		for (int i = 1; i <= lines; i++) {
			srt.append(String.format("%d\r\n00:%02d:%02d,000 --> 00:%02d:%02d,500\r\n¿Qué tal? <i>%d</i>\r\n\r\n", i, i / 60, i % 60, i / 60, i % 60, i));
		}
		return srt.toString();
	}

	@Test
	public void offsetWithoutConversion() throws Exception {
		assertEquals(subtitles(1).replace("00:00:01,000 --> 00:00:01,500", "00:00:03,000 --> 00:00:03,500"), export(subtitles(1), null, 2000, UTF_8));
		assertTrue(export(subtitles(1), SubtitleFormat.SubRip, 2000, UTF_8).contains("00:00:03,000 --> 00:00:03,500"));
	}

	private static String export(String text, SubtitleFormat format, Charset encoding) throws Exception {
		return export(text, format, 0, encoding);
	}

	private static String export(String text, SubtitleFormat format, long offset, Charset encoding) throws Exception {
		ByteBuffer data = SubtitleUtilities.exportSubtitles(new MemoryFile("Avatar.srt", ByteBuffer.wrap(text.getBytes(UTF_8))), format, offset, encoding);
		byte[] bytes = new byte[data.remaining()];
		data.get(bytes);
		return new String(bytes, encoding);
	}

	@ParameterizedTest
	@ValueSource(ints = { 1, 100, 1500 })
	public void theWholeFileIsWritten(int lines) throws Exception {
		String text = subtitles(lines);
		assertEquals(text, export(text, null, UTF_8));
		assertEquals(text, export(text, null, UTF_16LE));
		assertTrue(export(text, SubtitleFormat.SubRip, UTF_8).contains(String.format("%d\r\n00:%02d:%02d,000", lines, lines / 60, lines % 60)));
	}

}

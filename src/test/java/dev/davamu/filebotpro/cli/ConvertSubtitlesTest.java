package dev.davamu.filebotpro.cli;

import static java.nio.charset.StandardCharsets.*;
import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.davamu.filebotpro.cli.PostProcess.Feature;

/**
 * Subtitles that are converted with --apply srt
 */
public class ConvertSubtitlesTest {

	@Test
	public void onlyTheTextEncodingOfSubRipFiles(@TempDir Path folder) throws Exception {
		StringBuilder text = new StringBuilder();
		for (int i = 1; i < 60; i++) {
			text.append(String.format("%d\r\n00:00:%02d,000 --> 00:00:%02d,500  X1:100 Y1:50\r\n<i>¿Qué tal, señor?</i>\r\n\r\nMás texto en español.\r\n\r\n", i, i, i));
		}
		Path file = Files.write(folder.resolve("Avatar.spa.srt"), text.toString().getBytes(ISO_8859_1));
		PostProcess.apply(List.of(file.toFile()), Set.of(Feature.srt));
		assertEquals(text.toString(), Files.readString(file));
	}

	@Test
	public void otherFormats(@TempDir Path folder) throws Exception {
		Path file = Files.writeString(folder.resolve("Avatar.eng.sub"), "{1}{1}25\n{25}{50}Hello|there\n");
		PostProcess.apply(List.of(file.toFile()), Set.of(Feature.srt));
		assertTrue(Files.readString(folder.resolve("Avatar.eng.srt")).contains("00:00:01,000 --> 00:00:02,000"));
		assertTrue(Files.exists(file));
	}

}

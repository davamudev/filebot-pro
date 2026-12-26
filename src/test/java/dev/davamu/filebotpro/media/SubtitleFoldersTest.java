package dev.davamu.filebotpro.media;

import static java.util.stream.Collectors.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import dev.davamu.filebotpro.media.SubtitleFolders.Track;

/**
 * Subtitles in Subs folders: the video that they belong to and what their names tell
 */
public class SubtitleFoldersTest {

	@TempDir
	Path folder;

	private File file(String path) throws Exception {
		return file(path, "text");
	}

	private File file(String path, String text) throws Exception {
		Path file = folder.resolve(path);
		Files.createDirectories(file.getParent());
		return Files.writeString(file, text).toFile();
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', nullValues = "-", value = { //
			"2_English | eng | -", //
			"English | eng | -", //
			"eng | eng | -", //
			"en | eng | -", //
			"English 2 | eng | -", //
			"3_English(SDH) | eng | SDH", //
			"English [SDH] | eng | SDH", //
			"English - Forced | eng | forced", //
			"SDH.eng.HI | eng | SDH", //
			"Forced.eng | eng | forced", //
			"4_Spanish | spa | -", //
			"Español | spa | -", //
			"Castilian.spa | spa | -", //
			"European.spa | spa | -", //
			"Latin American.spa | es-419 | -", //
			"Spanish (Latin America) | es-419 | -", //
			"Brazilian.por | pt-BR | -", //
			"Portuguese (Brazil) | pt-BR | -", //
			"European.por | por | -", //
			"Canadian.fre | fr-CA | -", //
			"Parisian.fre | fre | -", //
			"Français | fre | -", //
			"Deutsch | ger | -", //
			"Simplified.chi | chi | -", //
			"Traditional.chi | zh-TW | -", //
			"Chinese (Traditional) | zh-TW | -", //
			"English (US) | eng | -", //
			"Estonian | est | -", //
			"Hindi | hin | -", //
			"hi | hin | -", //
			"Forced | - | forced", //
			"SDH | - | SDH", //
			"3 | - | -" //
	})
	public void tracks(String name, String language, String category) {
		Track track = SubtitleFolders.parse(name);
		assertNotNull(track);
		assertEquals(language, track.language());
		assertEquals(category, track.getCategory());
	}

	@ParameterizedTest
	@ValueSource(strings = { "Alien", "Alien.1979.eng", "Firefly.S01E01.eng", "2001 A Space Odyssey", "The English Patient", "Making Of", "S01E02" })
	public void titles(String name) {
		assertNull(SubtitleFolders.parse(name));
	}

	@Test
	public void onlyVideoOfTheFolder() throws Exception {
		File video = file("Alien/Alien.1979.mkv"), sample = file("Alien/alien-sample.mkv"), subtitle = file("Alien/Subs/2_English.srt"), other = file("Alien/Subs/Aliens.1986.eng.srt");
		assertEquals(video, SubtitleFolders.getVideo(subtitle));
		assertNull(SubtitleFolders.getVideo(other));
		assertFalse(SubtitleFolders.isTrack(other));
		assertNull(SubtitleFolders.getVideo(video));
		assertNull(SubtitleFolders.getVideo(file("Alien/2_English.srt")));
		assertTrue(sample.exists());

		// it could be another one as well
		File second = file("Alien/Alien.1979.CD2.mkv");
		assertNull(SubtitleFolders.getVideo(subtitle));
		assertTrue(SubtitleFolders.isTrack(subtitle));
		assertEquals(second, SubtitleFolders.getVideo(file("Alien/subtitles/Alien.1979.CD2.eng.srt")));
	}

	@Test
	public void folderPerEpisode() throws Exception {
		File one = file("Firefly/Firefly.S01E01.mkv"), two = file("Firefly/Firefly.S01E02.mkv");
		File first = file("Firefly/Subs/Firefly.S01E01/3_English.srt"), second = file("Firefly/Subs/firefly.s01e02/3_English.srt"), missing = file("Firefly/Subs/Firefly.S01E03/3_English.srt");
		assertEquals(one, SubtitleFolders.getVideo(first));
		assertEquals(two, SubtitleFolders.getVideo(second));
		assertNull(SubtitleFolders.getVideo(missing));

		// only videos that are renamed as well
		Map<File, File> expected = new LinkedHashMap<File, File>();
		expected.put(first, one);
		expected.put(second, null);
		expected.put(missing, null);
		assertEquals(expected, SubtitleFolders.mapToVideos(List.of(one, first, second, missing)));
		assertEquals(Map.of(first, one), CompanionFiles.mapToMediaFiles(List.of(first, second, missing), List.of(one)));
	}

	private List<String> getTags(File video) {
		return SubtitleFolders.getSubtitles(video).stream().map(f -> f.getName() + " = " + SubtitleFolders.getTags(f, video)).collect(toList());
	}

	@Test
	public void everySubtitleHasItsOwnName() throws Exception {
		File video = file("Alien/Alien.1979.mkv");
		String text = Stream.generate(() -> "long text ").limit(50).collect(joining());
		file("Alien/Subs/2_English.srt", "forced, but does not say so");
		file("Alien/Subs/3_English.srt", text);
		file("Alien/Subs/4_English(SDH).srt", text);
		file("Alien/Subs/10_Spanish.srt", text);
		file("Alien/Subs/11_Spanish.srt", text);
		file("Alien/Subs/12_Spanish.forced.srt", text);
		assertEquals(List.of("2_English.srt = .eng.2", "3_English.srt = .eng", "4_English(SDH).srt = .eng.SDH", "10_Spanish.srt = .spa", "11_Spanish.srt = .spa.2", "12_Spanish.forced.srt = .spa.forced"), getTags(video));

		// a subtitle next to the video keeps its name
		file("Alien/Alien.1979.en.srt");
		assertEquals(List.of("2_English.srt = .eng.3", "3_English.srt = .eng.2"), getTags(video).subList(0, 2));
	}

	@Test
	public void picturesAreTwoFiles() throws Exception {
		File video = file("Alien/Alien.1979.mkv");
		for (String name : List.of("2_English", "3_English")) {
			file("Alien/Subs/" + name + ".idx", name);
			file("Alien/Subs/" + name + ".sub", name.equals("2_English") ? "x" : "a lot of pictures");
		}
		assertEquals(List.of("2_English.idx = .eng.2", "2_English.sub = .eng.2", "3_English.idx = .eng", "3_English.sub = .eng"), getTags(video));
	}

	@Test
	public void turnedOff() throws Exception {
		File video = file("Alien/Alien.1979.mkv"), subtitle = file("Alien/Subs/2_English.srt");
		System.setProperty("useSubtitleFolders", "false");
		try {
			assertNull(SubtitleFolders.getVideo(subtitle));
			assertEquals(List.of(), SubtitleFolders.getSubtitles(video));
			// but still not a movie of its own
			assertTrue(SubtitleFolders.isTrack(subtitle));
		} finally {
			System.clearProperty("useSubtitleFolders");
		}
	}

}

package dev.davamu.filebotpro.media;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.davamu.filebotpro.media.MatroskaSubtitles.Track;

/**
 * Which subtitle tracks of a Matroska file are saved, and under which names
 */
public class MatroskaSubtitlesTest {

	@TempDir
	Path folder;

	private static Map<String, String> stream(String order, String codec, String language, String title, String forced) {
		Map<String, String> stream = new LinkedHashMap<String, String>();
		stream.put("StreamOrder", order);
		stream.put("CodecID", codec);
		stream.put("Language", language);
		stream.put("Title", title);
		stream.put("Forced", forced);
		return stream;
	}

	private List<Track> tracks() {
		List<Map<String, String>> streams = new ArrayList<Map<String, String>>();
		streams.add(stream("2", "S_TEXT/UTF8", "en", "English", "No"));
		streams.add(stream("3", "S_TEXT/ASS", "es", "Forzados", "No"));
		streams.add(stream("4", "S_TEXT/UTF8", "en", "English SDH", "No"));
		streams.add(stream("5", "S_HDMV/PGS", "de", "", "No"));
		streams.add(stream("6", "S_TEXT/UTF8", null, null, "Yes"));
		streams.add(stream("7", "S_TEXT/UTF8", "en", "Commentary", "No"));
		return MatroskaSubtitles.read(streams);
	}

	private static List<String> names(Map<Track, File> files) {
		List<String> names = new ArrayList<String>();
		files.forEach((track, file) -> names.add(track.id + ":" + file.getName()));
		return names;
	}

	@Test
	public void tracksAreNamedByLanguage() {
		File video = folder.resolve("Movie (2020).mkv").toFile();

		// text tracks only: the German track is made of pictures
		assertEquals(List.of("2:Movie (2020).eng.srt", "3:Movie (2020).spa.forced.ass", "4:Movie (2020).eng.SDH.srt", "6:Movie (2020).forced.srt", "7:Movie (2020).eng.2.srt"), names(MatroskaSubtitles.plan(video, tracks(), List.of())));
	}

	@Test
	public void onlyTheLanguagesAskedFor() {
		File video = folder.resolve("Movie (2020).mkv").toFile();

		assertEquals(List.of("3:Movie (2020).spa.forced.ass"), names(MatroskaSubtitles.plan(video, tracks(), List.of("spa"))));
		assertEquals(List.of("2:Movie (2020).eng.srt", "4:Movie (2020).eng.SDH.srt", "7:Movie (2020).eng.2.srt"), names(MatroskaSubtitles.plan(video, tracks(), List.of("English", "fr"))));
	}

	@Test
	public void existingFilesAreKept() throws Exception {
		File video = folder.resolve("Movie (2020).mkv").toFile();
		Files.createFile(folder.resolve("Movie (2020).eng.srt"));

		assertEquals(List.of("3:Movie (2020).spa.forced.ass", "4:Movie (2020).eng.SDH.srt", "6:Movie (2020).forced.srt", "7:Movie (2020).eng.2.srt"), names(MatroskaSubtitles.plan(video, tracks(), List.of())));
	}

	@Test
	public void filesOfAnEarlierVersionAreKept() throws Exception {
		File video = folder.resolve("Movie (2020).mkv").toFile();
		for (String name : List.of("eng.srt", "spa.forced.ass", "eng.2.srt", "forced.srt", "eng.3.srt")) {
			Files.createFile(folder.resolve("Movie (2020)." + name));
		}
		assertEquals(List.of(), names(MatroskaSubtitles.plan(video, tracks(), List.of())));

		// one of them is not there any more
		Files.delete(folder.resolve("Movie (2020).spa.forced.ass"));
		assertTrue(names(MatroskaSubtitles.plan(video, tracks(), List.of())).contains("3:Movie (2020).spa.forced.ass"));

		List<Track> brazilian = MatroskaSubtitles.read(List.of(stream("2", "S_TEXT/UTF8", "pt-BR", "", "No")));
		assertEquals(List.of("2:Movie (2020).pt-BR.srt"), names(MatroskaSubtitles.plan(video, brazilian, List.of())));
		Files.createFile(folder.resolve("Movie (2020).pob.srt"));
		assertEquals(List.of(), names(MatroskaSubtitles.plan(video, brazilian, List.of())));
	}

	@Test
	public void trackNumberWhenThePositionIsNotKnown() {
		Map<String, String> stream = new LinkedHashMap<String, String>();
		stream.put("ID", "3");
		stream.put("CodecID", "S_TEXT/WEBVTT");

		Track track = MatroskaSubtitles.read(List.of(stream)).get(0);
		assertEquals(2, track.id);
		assertEquals("vtt", track.getExtension());
		assertNull(track.getLanguageCode());
	}


}

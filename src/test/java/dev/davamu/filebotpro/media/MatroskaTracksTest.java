package dev.davamu.filebotpro.media;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.davamu.filebotpro.media.MatroskaTracks.Track;

/**
 * Which track flags --apply tracks changes: only what is needed, so a file that is already right is never touched
 */
public class MatroskaTracksTest {

	private static final List<Track> TRACKS = List.of(
			new Track('a', 1, "en", "Surround 5.1", true, false),
			new Track('a', 2, "es", "Castellano", false, false),
			new Track('s', 1, "en", "English", true, false),
			new Track('s', 2, "es", "Forzados", false, false),
			new Track('s', 3, "es", "Completos", false, false));

	private static String plan(List<Track> tracks, String audio, String subtitles) {
		return String.join(" ", MatroskaTracks.plan(tracks, audio.isEmpty() ? List.of() : List.of(audio.split(",")), subtitles.isEmpty() ? List.of() : List.of(subtitles.split(","))));
	}

	@Test
	public void preferredLanguages() {
		// Spanish audio and full Spanish subtitles by default, and the forced track gets its flag
		assertEquals("--edit track:a1 --set flag-default=0 --edit track:a2 --set flag-default=1 --edit track:s1 --set flag-default=0 --edit track:s2 --set flag-forced=1 --edit track:s3 --set flag-default=1", plan(TRACKS, "spa,eng", "spa"));
	}

	@Test
	public void languageCodes() {
		// languages are given as es, spa or Spanish
		assertEquals(plan(TRACKS, "spa", ""), plan(TRACKS, "es", ""));
		assertEquals(plan(TRACKS, "spa", ""), plan(TRACKS, "Spanish", ""));
	}

	@Test
	public void secondChoice() {
		// no German audio: English is next
		assertEquals("--edit track:s2 --set flag-forced=1", plan(TRACKS, "deu,eng", ""));
	}

	@Test
	public void noSubtitles() {
		assertEquals("--edit track:s1 --set flag-default=0 --edit track:s2 --set flag-forced=1", plan(TRACKS, "", "none"));
	}

	@Test
	public void unknownLanguage() {
		// nothing in that language: the default tracks stay as they are
		assertEquals("--edit track:s2 --set flag-forced=1", plan(TRACKS, "jpn", "jpn"));
	}

	@Test
	public void nothingToDo() {
		List<Track> tracks = List.of(new Track('a', 1, "es", "", true, false), new Track('a', 2, "en", "", false, false), new Track('s', 1, "es", "Forced", false, true), new Track('s', 2, "es", "", true, false));
		assertEquals("", plan(tracks, "spa", "spa"));
		assertEquals("", plan(List.of(), "spa", "spa"));
	}

}

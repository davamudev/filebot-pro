package dev.davamu.filebotpro.ui.rename;

import static java.util.stream.Collectors.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import dev.davamu.filebotpro.web.Episode;
import dev.davamu.filebotpro.web.MultiEpisode;
import dev.davamu.filebotpro.web.SimpleDate;

/**
 * Finding an episode in the list of a series by number or by title
 */
public class EpisodeDialogTest {

	private static final List<Episode> EPISODES = List.of( //
			new Episode("Show", 1, 1, "Pilot", 1, null, new SimpleDate(2002, 9, 20), 1, null), //
			new Episode("Show", 1, 5, "Out of Gas", 5, null, new SimpleDate(2002, 10, 25), 2, null), //
			new Episode("Show", 1, 15, "Señal", 15, null, null, 3, null), //
			new Episode("Show", 2, 5, "Catch 22", 20, null, new SimpleDate(2003, 1, 1), 4, null), //
			new Episode("Show", 3, 10, "The End", 30, null, null, 5, null), //
			new Episode("Show", null, null, "Making Of", null, 1, null, 6, null) //
	);

	private static String find(String text) {
		List<String> words = Stream.of(text.toLowerCase().split(" ")).collect(toList());
		return EPISODES.stream().filter(e -> words.stream().allMatch(w -> EpisodeDialog.matches(e, w))).map(e -> String.valueOf(e.getId())).collect(joining(","));
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', nullValues = "-", value = { //
			// a number is a number, and not part of another one
			"5 | 2,4", //
			"1 | 1,6", //
			"15 | 3", //
			"1x05 | 2", //
			"1x5 | 2", //
			"s01e05 | 2", //
			"S1E5 | 2", //
			"e5 | 2,4", //
			"s3 | 5", //
			// not complete yet
			"3x | 5", //
			"3x0 | 5", //
			// absolute numbers, years and numbers in a title
			"20 | 4", //
			"2002 | 1,2", //
			"22 | 4", //
			// specials
			"0x1 | 6", //
			"s0 | 6", //
			"special | 6", //
			// titles
			"gas | 2", //
			"senal | 3", //
			"out gas | 2", //
			"5 gas | 2", //
			"nothing | -" //
	})
	public void filter(String text, String ids) {
		assertEquals(ids == null ? "" : ids, find(text));
	}

	@Test
	public void labels() {
		assertEquals("1x05  ·  Out of Gas  ·  2002-10-25  ·  #5", EpisodeDialog.getLabel(EPISODES.get(1)));
		assertEquals("Special 1  ·  Making Of", EpisodeDialog.getLabel(EPISODES.get(5)));
		assertEquals("07  ·  Title", EpisodeDialog.getLabel(new Episode("Show", null, 7, "Title")));
		assertEquals("Title", EpisodeDialog.getLabel(new Episode("Show", null, null, "Title")));
	}

	@Test
	public void severalEpisodes() {
		// one episode is the one of the list
		assertSame(EPISODES.get(1), EpisodeDialog.join(EPISODES.subList(1, 2)));

		Episode episode = EpisodeDialog.join(EPISODES.subList(0, 2));
		assertEquals(new MultiEpisode(EPISODES.get(0), EPISODES.get(1)), episode);
		assertEquals("Show - 1x01 & 1x05 - Pilot & Out of Gas", episode.toString());

		// the dialog starts with all of them
		assertEquals(EPISODES.subList(0, 2), EpisodeDialog.select(EPISODES, episode));
		assertEquals(EPISODES.subList(3, 4), EpisodeDialog.select(EPISODES, EPISODES.get(3)));
	}

	@Test
	public void currentEpisode() {
		assertEquals(3, EpisodeDialog.indexOf(EPISODES, EPISODES.get(3).clone()));

		// a match without id
		assertEquals(1, EpisodeDialog.indexOf(EPISODES, new Episode("Show", 1, 5, "Sin gasolina")));
		assertEquals(0, EpisodeDialog.indexOf(EPISODES, new Episode("Show", 9, 9, "Unknown")));
	}

}

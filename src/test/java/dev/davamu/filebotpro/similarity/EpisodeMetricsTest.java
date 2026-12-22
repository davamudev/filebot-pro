package dev.davamu.filebotpro.similarity;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;

import org.junit.jupiter.api.Test;

import dev.davamu.filebotpro.web.Episode;

/**
 * How well a file fits its match, which decides if the match is shown as one to check
 */
public class EpisodeMetricsTest {

	private static float verify(Episode episode, String name) {
		return new EpisodeMetrics().verification().getSimilarity(episode, new File("/media/" + name));
	}

	@Test
	public void absoluteNumbersAreAGoodMatch() {
		Episode bebop = new Episode("Cowboy Bebop", null, 5, "Ballad of Fallen Angels", 5, null, null, 1, null);
		Episode naruto = new Episode("Naruto", null, 105, "A Fierce Battle of Rolling Thunder", 105, null, null, 1, null);

		assertEquals(1, verify(bebop, "Cowboy Bebop - 05.mkv"));
		assertEquals(1, verify(bebop, "[Group] Cowboy Bebop - 05 [1080p].mkv"));
		assertEquals(1, verify(naruto, "Naruto - 105.mkv"));

		// numbered by season in the database, and by absolute number in the file name
		assertEquals(1, verify(new Episode("Naruto", 3, 20, "Title", 105, null, null, 1, null), "Naruto - 105.mkv"));
	}

	@Test
	public void otherNumbersAreNot() {
		Episode naruto = new Episode("Naruto", null, 105, "A Fierce Battle of Rolling Thunder", 105, null, null, 1, null);

		assertTrue(verify(naruto, "Naruto - 106.mkv") < 1);
		assertTrue(verify(new Episode("Cowboy Bebop", null, 5, "Title", 5, null, null, 1, null), "Cowboy Bebop S02E05.mkv") < 1);
		assertTrue(verify(new Episode("Firefly", 1, 2, "Bushwhacked"), "Firefly S01E03.mkv") < 1);
	}

	@Test
	public void seasonAndEpisodeStillMatch() {
		assertEquals(1, verify(new Episode("Firefly", 1, 2, "Bushwhacked"), "Firefly S01E02.mkv"));
	}

}

package dev.davamu.filebotpro.web;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;

import org.junit.jupiter.api.Test;

import dev.davamu.filebotpro.web.NameAssistant.Guess;
import dev.davamu.filebotpro.web.NameAssistant.Kind;

/**
 * Answers of the file name assistant, without asking the model
 */
public class NameAssistantTest {

	@Test
	public void readAnswer() {
		Guess movie = Guess.of(Map.of("kind", "movie", "title", " Terminator 2: Judgment Day ", "year", 1991, "season", 0, "episode", 0));
		assertEquals(Kind.movie, movie.kind());
		assertTrue(movie.isKnown());
		assertEquals("Terminator 2: Judgment Day 1991", movie.getQuery());

		// anything the model gets wrong counts as unknown
		assertFalse(Guess.of(Map.of("kind", "documentary", "title", "Something")).isKnown());
		assertFalse(Guess.of(Map.of("kind", "episode", "title", "")).isKnown());
		assertEquals(0, Guess.of(Map.of("kind", "episode", "title", "Lost", "year", -5)).year());
	}

	@Test
	public void cachedAnswer() {
		Guess episode = new Guess(Kind.episode, "Breaking\tBad", 2008, 1, 3);
		Guess read = Guess.decode(episode.encode());
		assertEquals(Kind.episode, read.kind());
		assertEquals("Breaking Bad", read.title());
		assertEquals(2008, read.year());
		assertEquals(3, read.episode());
	}

	@Test
	public void offWithoutSwitchOrKey() {
		System.clearProperty(NameAssistant.ENABLED);
		assertFalse(NameAssistant.isEnabled());
		assertTrue(NameAssistant.get().isEmpty());
	}

}

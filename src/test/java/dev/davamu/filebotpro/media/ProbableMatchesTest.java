package dev.davamu.filebotpro.media;

import static dev.davamu.filebotpro.media.MediaDetection.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.davamu.filebotpro.web.SearchResult;

/**
 * Which search results are picked for a query without asking. Nothing is looked up online.
 */
public class ProbableMatchesTest {

	// search results of TheMovieDB for "Firefly"
	private final List<SearchResult> firefly = List.of(
			new SearchResult(1437, "Firefly", new String[] { "Firefly (2002)" }),
			new SearchResult(72879, "Ateşböceği", new String[] { "Ateşböceği (2017)", "Firefly" }),
			new SearchResult(91000, "Jugnoo", new String[] { "Firefly" }),
			new SearchResult(108451, "Firefly Lane", new String[] { "Firefly Lane (2021)" }),
			new SearchResult(120000, "Firefly Wedding"));

	@Test
	public void primaryNameWinsOverAlias() {
		assertEquals(List.of(firefly.get(0)), getProbableMatches("Firefly", firefly, true, false));
		assertEquals(List.of(firefly.get(0)), getProbableMatches("Firefly", firefly, true, true));
	}

	@Test
	public void aliasStillMatchesAlone() {
		List<SearchResult> options = List.of(firefly.get(1), firefly.get(3));
		assertEquals(List.of(firefly.get(1)), getProbableMatches("Firefly", options, true, false));
	}

}

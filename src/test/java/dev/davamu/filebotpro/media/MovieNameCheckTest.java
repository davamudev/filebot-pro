package dev.davamu.filebotpro.media;

import static java.util.stream.Collectors.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import dev.davamu.filebotpro.Corpus;
import dev.davamu.filebotpro.web.Movie;
import dev.davamu.filebotpro.web.MoviePart;

/**
 * Which matches are marked as ones to check
 */
public class MovieNameCheckTest {

	static Stream<Arguments> matches() {
		return Corpus.read("movie-matches.tsv", 3);
	}

	private static Movie movie(String value) {
		String[] s = value.split("\\|");
		List<String> aliases = Stream.of(s).skip(2).filter(it -> !it.equals("CD2")).collect(toList());
		Movie movie = new Movie(s[0], aliases.toArray(new String[0]), Integer.parseInt(s[1]), 0, 0, Locale.ENGLISH);
		return value.endsWith("|CD2") ? new MoviePart(movie, 2, 2) : movie;
	}

	private static boolean isDoubtful(Movie movie, String path) throws Exception {
		return MovieNameCheck.isDoubtful(movie, movie.getEffectiveNamesWithoutYear(), new File("/media/Movies/" + path));
	}

	@ParameterizedTest(name = "{1} = {2}")
	@MethodSource("matches")
	public void matches(String expected, String path, String movie) throws Exception {
		assertEquals(expected.equals("check"), isDoubtful(movie(movie), path));
	}

	@Test
	public void everyOtherMovieIsDoubtful() throws Exception {
		List<Object[]> rows = matches().map(Arguments::get).filter(row -> row[0].equals("ok")).collect(toList());
		List<String> missed = new java.util.ArrayList<String>();
		int count = 0;

		for (Object[] file : rows) {
			// a file that does not say which movie it is fits all of them
			if (!isDoubtful(new Movie("Casablanca", 1942), file[1].toString())) {
				continue;
			}
			for (Object[] other : rows) {
				Movie movie = movie(other[2].toString());
				if (!movie.getName().split("[ :,]")[0].equals(movie(file[2].toString()).getName().split("[ :,]")[0])) {
					count++;
					if (!isDoubtful(movie, file[1].toString())) {
						missed.add(file[1] + " = " + movie);
					}
				}
			}
		}

		assertTrue(count > 1000, "pairs: " + count);
		assertEquals(List.of(), missed);
	}

	@Test
	public void idsAreBetterThanNames() throws Exception {
		Movie inception = new Movie("Inception", new String[0], 2010, 1375666, 27205, Locale.ENGLISH);
		assertTrue(isDoubtful(inception, "Unknown name.mkv"));
		assertFalse(isDoubtful(inception, "Unknown name {tmdb-27205}.mkv"));
		assertFalse(isDoubtful(inception, "Unknown name tt1375666/movie.mkv"));
		assertTrue(isDoubtful(inception, "Unknown name {tmdb-603}.mkv"));
	}

	@Test
	public void translatedTitlesOfTheBundledIndex() throws Exception {
		// the movie as an online database returns it, without the title in the language of the file
		Movie labyrinth = new Movie("Pan's Labyrinth", new String[0], 2006, 0, 1417, Locale.ENGLISH);
		File file = new File("/media/Movies/El.laberinto.del.fauno.2006.1080p.mkv");
		assertTrue(MovieNameCheck.isDoubtful(labyrinth, labyrinth.getEffectiveNamesWithoutYear(), file));
		assertFalse(MovieNameCheck.isDoubtful(labyrinth, file));
	}

}

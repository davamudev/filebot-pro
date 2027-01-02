package dev.davamu.filebotpro.media;

import static dev.davamu.filebotpro.media.MediaDetection.*;
import static java.util.stream.Collectors.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import dev.davamu.filebotpro.Corpus;
import dev.davamu.filebotpro.web.Movie;

/**
 * What is read from file names alone: episode numbers, dates, release information and the series and movies of the bundled indexes. Nothing is looked up online.
 */
public class NameDetectionTest {

	static Stream<Arguments> episodeNumbers() {
		return Corpus.read("episode-numbers.tsv", 3);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("episodeNumbers")
	public void episodeNumbers(String name, String strict, String nonStrict) {
		assertEquals(Corpus.list(strict), numbers(name, true), "strict");

		if (!Corpus.ANY.equals(nonStrict)) {
			assertEquals(Corpus.list(nonStrict), numbers(name, false), "non-strict");
		}
	}

	private static List<String> numbers(String name, boolean strict) {
		List<?> numbers = parseEpisodeNumber(name, strict);
		return numbers == null ? List.of() : numbers.stream().map(Object::toString).collect(toList());
	}

	@Test
	public void yearsOfMovies() throws Exception {
		assertEquals("Dune 2021", reduceMovieName("Dune.2021.1080p", false));
		assertEquals("Dune 2021", reduceMovieName("Dune2021", false));

		// a part of a longer number is not a year
		assertNull(reduceMovieName("download-5842021773", false));
		assertNull(reduceMovieName("download-2021773583794141", false));
	}

	@Test
	public void airdate() {
		assertEquals("2019-03-15", String.valueOf(parseDate("Show.2019.03.15.Title")));
		assertTrue(isEpisode("Show.2019.03.15.Title", true));
		assertNull(parseDate("Inception.2010.1080p.BluRay"));
		assertFalse(isEpisode("Inception.2010.1080p.BluRay", true));
	}

	static Stream<Arguments> releaseNames() {
		return Corpus.read("release-names.tsv", 5);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("releaseNames")
	public void releaseNames(String name, String stripped, String years, String source, String group) throws Exception {
		assertEquals(stripped, stripReleaseInfo(name), "name");
		assertEquals(Corpus.list(years), parseMovieYear(name).stream().map(Object::toString).collect(toList()), "years");
		assertEquals(Corpus.value(source), releaseInfo.getVideoSource(name), "source");
		assertEquals(Corpus.value(group), releaseInfo.getReleaseGroup(name), "group");
	}

	static Stream<Arguments> movieNames() {
		return Corpus.read("movie-names.tsv", 2);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("movieNames")
	public void movieNames(String name, String movie, @TempDir Path folder) throws Exception {
		File file = createFile(folder, name);

		// no service: only the bundled movie index is used
		List<Movie> options = detectMovie(file, null, Locale.ENGLISH, true);
		assertFalse(options.isEmpty(), "no movie detected");
		assertEquals(movie, options.get(0).toString());

		assertTrue(isMovie(file, true), "movie");
		assertFalse(isEpisode(file, true), "episode");
	}

	static Stream<Arguments> seriesNames() {
		return Corpus.read("series-names.tsv", 3);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("seriesNames")
	public void seriesNames(String name, String index, String series, @TempDir Path folder) throws Exception {
		File file = createFile(folder, name);

		List<String> names = detectSeriesNames(List.of(file), index.equals("anime"), Locale.ENGLISH);
		assertEquals(lower(List.of(series.split(" \\| "))), lower(names));
	}

	/**
	 * The folder name is read as well, so the file goes into a folder with a name that says nothing
	 */
	private static File createFile(Path folder, String name) throws Exception {
		return Files.createFile(Files.createDirectory(folder.resolve("0")).resolve(name)).toFile();
	}

	private static List<String> lower(List<String> names) {
		return names.stream().map(String::toLowerCase).collect(toList());
	}

}

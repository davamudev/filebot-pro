package dev.davamu.filebotpro.media;

import static java.util.stream.Collectors.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import dev.davamu.filebotpro.Corpus;
import dev.davamu.filebotpro.web.Movie;

/**
 * Several files of the same movie: their editions, and which of them are parts of the same version
 */
public class MovieVersionsTest {

	@TempDir
	Path folder;

	static Stream<Arguments> editions() {
		return Corpus.read("movie-editions.tsv", 4);
	}

	@ParameterizedTest(name = "{0}: {3}")
	@MethodSource("editions")
	public void editions(String file, String title, String year, String edition) {
		assertEquals(edition.isEmpty() ? null : edition, MovieVersions.getEdition(new Movie(title, Integer.parseInt(year)), new File(file)));
	}

	@Test
	public void folderWithSeveralEditions() throws Exception {
		Path movies = Files.createDirectory(folder.resolve("Avatar (2009) Extended"));
		File avatar = Files.createFile(movies.resolve("avatar.mkv")).toFile();
		assertEquals("Extended", MovieVersions.getEdition(new Movie("Avatar", 2009), avatar));

		Files.createFile(movies.resolve("avatar.extended.mkv"));
		assertNull(MovieVersions.getEdition(new Movie("Avatar", 2009), avatar));
	}

	static Stream<Arguments> parts() {
		return Corpus.read("movie-parts.tsv", 4);
	}

	@ParameterizedTest(name = "{0}: {3}")
	@MethodSource("parts")
	public void parts(String file, String title, String year, String part) {
		assertEquals(part.isEmpty() ? null : Integer.valueOf(part), MovieVersions.getPartNumber(new Movie(title, Integer.parseInt(year)), new File(file)));
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = { //
			"Avatar.2009.avi | Avatar (2009)", //
			"Avatar.2009.CD1.avi, Avatar.2009.CD2.avi | Avatar (2009) [CD1], Avatar (2009) [CD2]", //
			"Avatar.2009.CD10.avi, Avatar.2009.CD2.avi | Avatar (2009) [CD2], Avatar (2009) [CD10]", //
			"Avatar.2009.CD2.avi, Avatar.2009.CD3.avi | Avatar (2009) [CD2], Avatar (2009) [CD3]", //
			"Avatar.2009.CD1.avi, Avatar.2009.CD1.srt | Avatar (2009), Avatar (2009)", //
			// the names do not tell, so these are parts because they look the same
			"Avatar.2009.a.avi, Avatar.2009.b.avi | Avatar (2009) [CD1], Avatar (2009) [CD2]", //
			"Avatar.2009.CD1.avi, Avatar.2009.avi | Avatar (2009) [CD1], Avatar (2009) [CD2]", //
			"Avatar.2009.CD1.avi, Avatar.2009.part1.avi | Avatar (2009) [CD1], Avatar (2009) [CD2]" //
	})
	public void groups(String files, String movies) {
		Movie movie = new Movie("Avatar", 2009);
		List<String> names = new ArrayList<String>();
		for (List<File> group : MovieVersions.groupMovieFiles(movie, Stream.of(files.split(", ")).map(f -> folder.resolve(f).toFile()).collect(toList()))) {
			MovieVersions.getMovieParts(movie, group).forEach(part -> names.add(part.toString()));
		}
		assertEquals(movies, String.join(", ", names));
	}

}

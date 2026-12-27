package dev.davamu.filebotpro;

import static java.util.stream.Collectors.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import dev.davamu.filebotpro.RememberedChoices.Choice;
import dev.davamu.filebotpro.RememberedChoices.Key;
import dev.davamu.filebotpro.web.Movie;
import dev.davamu.filebotpro.web.SearchResult;
import dev.davamu.filebotpro.web.TheTVDBSearchResult;

/**
 * What the user picks for a name is kept in a file of its own
 */
public class RememberedChoicesTest {

	@TempDir
	Path folder;

	private Path file() {
		return folder.resolve(RememberedChoices.FILE_NAME);
	}

	private RememberedChoices choices() {
		return new RememberedChoices(file().toFile());
	}

	@Test
	public void choicesAreKept() throws Exception {
		Key dune = new Key("dune", "2021");
		choices().put("TheMovieDB", dune, new Movie("Dune", new String[0], 2021, 1160419, 438631, null));

		Choice choice = choices().get("TheMovieDB", dune);
		assertEquals(438631, choice.id());
		assertEquals("Dune (2021)", choice.title());
		assertNull(choices().get("TheMovieDB", new Key("dune", "")));
		assertNull(choices().get("OMDb", dune));
		assertNull(choices().get("TheMovieDB", null));

		// only one of the movies that the database has found now
		assertEquals("Dune (2021)", choice.select(List.of(new Movie("Dune", new String[0], 1984, 87182, 841, null), new Movie("Dune", new String[0], 2021, 1160419, 438631, null))).toString());
		assertNull(choice.select(List.of(new Movie("Dune", new String[0], 1984, 87182, 841, null))));

		// another choice for the same name
		choices().put("TheMovieDB", dune, new Movie("Dune Drifter", new String[0], 2020, 0, 747059, null));
		assertEquals(List.of(747059), choices().list().stream().map(Choice::id).collect(toList()));

		choices().remove(choices().list());
		assertEquals(List.of(), choices().list());
		assertTrue(Files.readString(file()).startsWith("#"));
	}

	@Test
	public void linesByHand() throws Exception {
		Files.writeString(file(), "\uFEFF# my choices\r\nTheTVDB\tcosmos\t\t260586\r\nsomething else\r\nTheTVDB\tcosmos\t1980\tx\r\n");
		assertEquals(260586, choices().get("TheTVDB", new Key("cosmos", "")).id());

		// what is not a choice is left alone
		choices().put("TheTVDB", new Key("v", ""), new SearchResult(77151, "V\t(1984)\n"));
		List<String> lines = Files.readAllLines(file());
		assertEquals(List.of("# my choices", "TheTVDB\tcosmos\t\t260586", "something else", "TheTVDB\tcosmos\t1980\tx"), lines.subList(0, 4));
		assertTrue(lines.get(4).startsWith("TheTVDB\tv\t\t77151\tV (1984) \t20"), lines.get(4));
	}

	@Test
	public void unreadableFilesAreNotReplaced() throws Exception {
		byte[] data = { 'T', 'V', '\t', (byte) 0xE9, (byte) 0xFF };
		Files.write(file(), data);
		choices().put("TheTVDB", new Key("cosmos", ""), new SearchResult(260586, "Cosmos"));
		assertEquals(List.of(), choices().list());
		assertArrayEquals(data, Files.readAllBytes(file()));
	}

	@Test
	public void severalAtTheSameTime() throws Exception {
		// each one is a process of its own that only shares the file, except for the lock, which is by process
		RememberedChoices choices = choices();
		IntStream.range(0, 100).parallel().forEach(i -> choices.put("TheTVDB", new Key("series " + i, ""), new SearchResult(i + 1, "Series " + i)));
		assertEquals(100, choices.list().size());
	}

	@ParameterizedTest
	@CsvSource({ //
			"Dune.mkv, dune, ''", //
			"Dune.2021.1080p.BluRay.x264-GRP.mkv, dune, 2021", //
			"Dune (2021)/Dune.mkv, dune, 2021", //
			"Dune (2021)/01.mkv, dune, 2021", //
			"Dune (2021)/movie.mkv, dune, 2021", //
			"Dune Part Two/movie.mkv, dune part two, ''", //
			"Saw II/film.mkv, saw ii, ''", //
			"Cars 2 (2011)/The Movie.mkv, cars 2, 2011", //
			"Cars 2 (2011)/title_t00.mkv, cars 2, 2011", //
			"Saw II/Main Feature.mkv, saw ii, ''", //
			"The Lego Movie/The.Lego.Movie.mkv, the lego movie, ''", //
			"Dune (2021) 2160p/Dune.2021.mkv, dune, 2021", //
			"Blade.Runner.2049.2017.1080p.mkv, blade runner 2049, 2017", //
			"1917.mkv, 1917, ''", //
			"My Stuff/1917.mkv, 1917, ''", //
			"My Stuff/2012.mkv, 2012, 2012", //
			"My Stuff/movie.mkv, my stuff, ''", //
			"1917.2019.1080p.mkv, 1917, 2019", //
			"2001.A.Space.Odyssey.1968.mkv, 2001 a space odyssey, 1968", //
			"2012.2009.mkv, 2012, 2009", //
			"Dune (2021)/B1_t00.mkv, dune, 2021", //
			"Saw II/B1_t00.mkv, saw ii, ''", //
			"Dune (2021)/00800.m2ts, dune, 2021", //
			"Dune (2021)/VTS_01_1.vob, dune, 2021", //
			"U2 (2010)/U2 (2010).mkv, u2, 2010", //
			"National.Theatre.Live.2019.Fleabag.1080p.mkv, national theatre live fleabag, 2019", //
	})
	public void nameOfAMovie(String path, String name, String year) throws Exception {
		// the name of the temporary folder is a different one on each system
		assertEquals(new Key(name, year), Key.movie(folder.resolve("Movies").resolve(path).toFile()));
	}

	@ParameterizedTest
	@ValueSource(strings = { "movie.mkv", "film.mkv", "title_t00.mkv", "01.mkv" })
	public void nameThatCouldBeAnyMovie(String name) throws Exception {
		assertNull(Key.movie(folder.resolve("Movies").resolve(name).toFile()));
	}

	@ParameterizedTest
	@CsvSource({ //
			"Doctor Who, Doctor.Who.S01E01.mkv, doctor who, ''", //
			"Doctor Who, Doctor.Who.2005.S01E01.mkv, doctor who, 2005", //
			"doctor who 2005, Doctor.Who.2005.S01E01.mkv, doctor who, 2005", //
			"Doctor Who, Doctor Who (2005)/Season 1/01x01.mkv, doctor who, 2005", //
			"The Daily Show, The.Daily.Show.2024.03.01.mkv, the daily show, ''", //
			"Grey's Anatomy, Grey\u2019s.Anatomy.2005.S01E01.mkv, greys anatomy, 2005", //
			"M*A*S*H, M_A_S_H.1972.S01E01.mkv, m a s h, 1972", //
			"a|b, a.b.2005.S01E01.mkv, a|b, ''", //
			"V, V.S01E01.mkv, v, ''", //
			"1923, 1923.S01E01.mkv, 1923, ''", //
			"Cosmos, Other/2014/S01E01.mkv, cosmos, ''", //
			"\u9032\u6483\u306E\u5DE8\u4EBA, \u9032\u6483\u306E\u5DE8\u4EBA.S01E01.mkv, \u9032\u6483\u306E\u5DE8\u4EBA, ''", //
	})
	public void nameOfASeries(String query, String path, String name, String year) {
		assertEquals(new Key(name, year), Key.series(query, List.of(new File(path))));
	}

	@Test
	public void seriesOfDifferentYears() {
		List<File> files = Stream.of("Doctor Who (1963)/01x01.mkv", "Doctor Who (2005)/01x01.mkv").map(File::new).collect(toList());
		assertNull(Key.series("Doctor Who", files));
		assertEquals(new Key("doctor who", ""), Key.series("Doctor Who", List.of()));
		assertNull(Key.series("...", List.of()));
	}

	@Test
	public void choicesOfEarlierVersions() throws Exception {
		// two copies of the application had a cache of their own
		Path cache = folder.resolve("cache");
		DiskCache first = new DiskCache(cache.resolve("0/series_selection_thetvdb_0"), CacheType.Persistent.getTimeToLive());
		first.put(new Cache.Entry("Doctor Who", new SearchResult(76107, "Doctor Who"), 0));
		first.put(new Cache.Entry("cosmos 2014", new TheTVDBSearchResult(260586, "Cosmos (2014)", new String[0], null, null, null, null, null), 0));
		Thread.sleep(20);
		new DiskCache(cache.resolve("1/series_selection_thetvdb_0"), CacheType.Persistent.getTimeToLive()).put(new Cache.Entry("doctor who", new SearchResult(78804, "Doctor Who (2005)"), 0));
		new DiskCache(cache.resolve("1/series_selection_themoviedb_0"), CacheType.Persistent.getTimeToLive()).put(new Cache.Entry("Doctor Who", new SearchResult(57243, "Doctor Who"), 0));

		RememberedChoices choices = choices();
		choices.importCache(cache.toFile());
		assertEquals(List.of("TheMovieDB::TV doctor who * 57243", "TheTVDB cosmos 2014 260586", "TheTVDB doctor who * 78804"), choices.list().stream().map(it -> String.join(" ", it.database(), it.name(), it.year(), String.valueOf(it.id()))).sorted().collect(toList()));

		// for any year, but only if nothing else tells which one it is
		Key key = new Key("doctor who", "2005");
		assertNull(choices.get("TheTVDB", key));
		assertEquals(78804, choices.getForAnyYear("TheTVDB", key).id());

		// they are still in the cache after they have been removed
		choices.remove(choices.list());
		choices.importCache(cache.toFile());
		assertEquals(List.of(), choices.list());
	}

	@Test
	public void nothingToImport() {
		choices().importCache(folder.resolve("missing").toFile());
		choices().importCache(folder.toFile());
		assertFalse(Files.exists(file()));
	}

}

package dev.davamu.filebotpro.cli;

import static java.nio.charset.StandardCharsets.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.*;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.davamu.filebotpro.Cache;
import dev.davamu.filebotpro.CacheType;
import dev.davamu.filebotpro.WebServices;
import dev.davamu.filebotpro.media.XattrMetaInfo;
import dev.davamu.filebotpro.web.Episode;
import dev.davamu.filebotpro.web.EpisodeCache;
import dev.davamu.filebotpro.web.Movie;
import dev.davamu.filebotpro.web.SeriesInfo;
import dev.davamu.filebotpro.web.SimpleDate;
import dev.davamu.filebotpro.web.SortOrder;

/**
 * Built-in scripts on small libraries, without looking up anything online
 */
public class ScriptsTest {

	@TempDir
	Path library;

	private static SeriesInfo series(int id, String name) {
		SeriesInfo series = new SeriesInfo(WebServices.TVmaze, SortOrder.Airdate, Locale.ENGLISH, id, SeriesInfo.TYPE_SERIES);
		series.setName(name);
		return series;
	}

	private static Episode episode(SeriesInfo series, int season, int episode, String title) {
		return new Episode(series.getName(), season, episode, title, null, null, null, 1000 * season + episode, series);
	}

	/**
	 * A video as it is left by an earlier rename, with its match stored on the file
	 */
	private File video(String path, Object match) throws Exception {
		return video(path, match, new File(path).getName());
	}

	private File video(String path, Object match, String originalName) throws Exception {
		Path file = library.resolve(path);
		Files.createDirectories(file.getParent());
		Files.writeString(file, "video");
		XattrMetaInfo.xattr.setMetaInfo(file.toFile(), match, originalName);
		assumeTrue(XattrMetaInfo.xattr.getMetaInfo(file.toFile()) != null, "extended attributes are not supported here");
		return file.toFile();
	}

	private String run(String script, String... defines) throws Throwable {
		return run(script, List.of(), defines);
	}

	private String run(String script, List<String> options, String... defines) throws Throwable {
		List<String> arguments = new ArrayList<String>(List.of(library.toString(), "-script", script));
		arguments.addAll(options);
		if (defines.length > 0) {
			arguments.add("--def");
			arguments.addAll(List.of(defines));
		}

		PrintStream console = System.out;
		ByteArrayOutputStream output = new ByteArrayOutputStream();
		System.setOut(new PrintStream(output, true, UTF_8));
		try {
			new ArgumentProcessor().runScript(new CmdlineOperations(), new ArgumentBean(arguments.toArray(new String[0])));
		} finally {
			System.setOut(console);
		}
		return output.toString(UTF_8);
	}

	@Test
	public void missListsTheEpisodesThatAreNotThere() throws Throwable {
		SeriesInfo firefly = series(180, "Firefly");
		List<Episode> episodes = List.of(episode(firefly, 1, 1, "The Train Job"), episode(firefly, 1, 2, "Bushwhacked"), episode(firefly, 1, 3, "Our Mrs. Reynolds"));
		EpisodeCache.put(WebServices.TVmaze, firefly, episodes);

		video("Firefly/Season 01/Firefly - S01E02.mkv", episodes.get(1));

		// without the log messages
		assertEquals(List.of("Firefly - 1x01 - The Train Job", "Firefly - 1x03 - Our Mrs. Reynolds"), run("fn:miss").lines().filter(line -> line.startsWith("Firefly")).toList());
	}

	@Test
	public void missLeavesOutEpisodesThatHaveNotBeenAired() throws Throwable {
		SeriesInfo show = series(181, "New Show");
		SimpleDate past = new SimpleDate(LocalDateTime.now().minusDays(20)), today = new SimpleDate(LocalDateTime.now()), future = new SimpleDate(LocalDateTime.now().plusDays(20));
		List<Episode> episodes = List.of(aired(show, 1, null), aired(show, 2, past), aired(show, 3, null), aired(show, 4, today), aired(show, 5, null), aired(show, 6, future));
		EpisodeCache.put(WebServices.TVmaze, show, episodes);
		video("New Show/New Show - S01E02.mkv", episodes.get(1));

		// one without a date has been aired if a later one has
		assertEquals(List.of("New Show - 1x01 - Title 1", "New Show - 1x03 - Title 3", "New Show - 1x04 - Title 4"), run("fn:miss").lines().filter(line -> line.startsWith("New Show")).toList());
		assertEquals(5, run("fn:miss", "unaired=y").lines().filter(line -> line.startsWith("New Show")).count());

		// nothing to tell by
		EpisodeCache.put(WebServices.TVmaze, show, List.of(aired(show, 1, null), aired(show, 2, null), aired(show, 3, null)));
		assertEquals(2, run("fn:miss").lines().filter(line -> line.startsWith("New Show")).count());
	}

	private static Episode aired(SeriesInfo show, int episode, SimpleDate date) {
		return new Episode(show.getName(), 1, episode, "Title " + episode, null, null, date, 1000 + episode, show);
	}

	@Test
	public void missNeedsToKnowThatMoviesAreMeant() throws Throwable {
		video("Avatar (2009)/Avatar (2009).mkv", new Movie("Avatar", 2009));
		assertTrue(assertThrows(ScriptDeath.class, () -> run("fn:miss")).getMessage().contains("collections=y"));

		// nothing is looked up without an id
		run("fn:miss", "collections=y");
	}

	/**
	 * As if TheMovieDB had been asked before
	 */
	private static void answer(String resource, String json) {
		Cache.getCache(WebServices.TheMovieDB.getName() + "_en", CacheType.Monthly).put(resource, json.replace('\'', '"'));
	}

	@Test
	public void missListsTheMoviesOfACollection() throws Throwable {
		int year = LocalDate.now().getYear();
		answer("movie/603", "{'id': 603, 'title': 'The Matrix', 'belongs_to_collection': {'id': 2344}}");
		answer("movie/tt0234215", "{'id': 604, 'imdb_id': 'tt0234215', 'title': 'The Matrix Reloaded', 'release_date': '2003-05-15', 'belongs_to_collection': {'id': 2344}}");
		answer("movie/604", "{'id': 604, 'title': 'The Matrix Reloaded', 'belongs_to_collection': {'id': 2344}}");
		answer("movie/9001", "{'id': 9001, 'title': 'The Matrix Today', 'release_date': '" + LocalDate.now() + "'}");
		answer("movie/9002", "{'id': 9002, 'title': 'The Matrix Tomorrow', 'release_date': '" + year + "-12-32'}");
		answer("movie/680", "{'id': 680, 'title': 'Pulp Fiction', 'belongs_to_collection': null}");
		answer("collection/2344", "{'id': 2344, 'parts': [" //
				+ "{'id': 603, 'title': 'The Matrix', 'release_date': '1999-03-31'}, " //
				+ "{'id': 604, 'title': 'The Matrix Reloaded', 'release_date': '2003-05-15'}, " //
				+ "{'id': 605, 'title': 'The Matrix Revolutions', 'release_date': '2003-11-05'}, " //
				+ "{'id': 9001, 'title': 'The Matrix Today', 'release_date': '" + LocalDate.now() + "'}, " //
				+ "{'id': 9002, 'title': 'The Matrix Tomorrow', 'release_date': '" + year + "-12-32'}, " //
				+ "{'id': 9003, 'title': 'The Matrix Next Year', 'release_date': '" + (year + 1) + "-01-01'}, " //
				+ "{'id': 9004, 'title': 'The Matrix Someday', 'release_date': ''}]}");

		video("The Matrix (1999)/The Matrix (1999).mkv", new Movie("The Matrix", null, 1999, 133093, 603, Locale.ENGLISH));
		video("The Matrix Reloaded (2003)/The Matrix Reloaded (2003).mkv", new Movie("The Matrix Reloaded", 2003, 234215));
		video("Pulp Fiction (1994)/Pulp Fiction (1994).mkv", new Movie("Pulp Fiction", null, 1994, 110912, 680, Locale.ENGLISH));

		assertEquals(List.of("The Matrix Revolutions (2003)", "The Matrix Today (" + year + ")"), run("fn:miss", "collections=y").lines().filter(line -> line.startsWith("The Matrix")).toList());
	}

	@Test
	public void missTellsIfMoviesCannotBeLookedUp() throws Throwable {
		answer("movie/77", "this is not what TheMovieDB answers");
		video("Memento (2000)/Memento (2000).mkv", new Movie("Memento", null, 2000, 209144, 77, Locale.ENGLISH));
		String message = assertThrows(ScriptDeath.class, () -> run("fn:miss", "collections=y")).getMessage();
		assertTrue(message.startsWith("There may be more: 1 movie could not be looked up"), message);
	}

	@Test
	public void editionsOfAMovieAreNotDuplicates() throws Throwable {
		Movie avatar = new Movie("Avatar", 2009, 499549);
		video("Avatar (2009)/Avatar (2009).mkv", avatar);
		video("Avatar (2009) {edition-Extended}/Avatar (2009) {edition-Extended}.mkv", avatar);
		video("Old/Avatar (2009).mkv", avatar, "Avatar.2009.UNCUT.1080p.mkv");
		assertEquals("0 duplicates", assertThrows(ScriptDeath.class, () -> run("fn:duplicates")).getMessage());

		video("Old/Avatar (2009) - Copy.mkv", avatar);
		String output = run("fn:duplicates");
		assertTrue(output.contains("1 duplicates"), output);

		// deleted files can be kept in a folder, where they are no duplicates
		run("fn:duplicates", List.of("--action", "delete"), "trash=" + library.resolve("bin"));
		assertEquals(List.of("Avatar (2009) - Copy.mkv"), recycled());
		assertFalse(Files.exists(library.resolve("Old/Avatar (2009) - Copy.mkv")));
		assertThrows(ScriptDeath.class, () -> run("fn:duplicates"));
	}

	private List<String> recycled() throws Exception {
		try (var files = Files.walk(library.resolve("bin"))) {
			return files.filter(Files::isRegularFile).map(f -> f.getFileName().toString()).sorted().toList();
		}
	}

	@Test
	public void watcherStopsIfAnOptionIsNotValid() throws Throwable {
		Files.createDirectories(library.resolve("in"));
		for (List<String> options : List.of(List.of("--lang", "xx"), List.of("--db", "nope"), List.of("--order", "nope"), List.of("--conflict", "nope"), List.of("--action", "nope"), List.of("--format", "{n"), List.of("--filter", "{ y > }"), List.of("--mapper", "{ y > }"))) {
			List<String> arguments = new ArrayList<String>(List.of("-rename", "--output", library.toString()));
			arguments.addAll(options);
			Throwable error = assertTimeoutPreemptively(Duration.ofSeconds(30), () -> assertThrows(Throwable.class, () -> run("fn:watcher", arguments), options.toString()));
			assertTrue(error instanceof ScriptDeath || error instanceof CmdlineException, options + ": " + error);
		}
	}

	@Test
	public void clutterCanBeKept() throws Throwable {
		for (String options : new String[] { "", "trash=" + library.resolve("bin") }) {
			Files.createDirectories(library.resolve("Avatar/Empty"));
			Files.writeString(library.resolve("Avatar/readme.txt"), "text");
			run("fn:cleaner", options.isEmpty() ? new String[0] : new String[] { options });
			assertFalse(Files.exists(library.resolve("Avatar")));
		}
		assertEquals(List.of("readme.txt"), recycled());
	}

	@Test
	public void timesOfSubtitles() throws Throwable {
		String original = "[Events]\nDialogue: 0,0:00:10.00,0:00:11.00,Default,,0,0,0,,{\\\\i1}First\nDialogue: 0,0:01:40.00,0:01:41.00,Default,,0,0,0,,Second\n";
		Path file = Files.writeString(library.resolve("Movie.eng.ass"), original), backup = library.resolve("~Movie.eng.ass.bak");

		String output = run("fn:subshift", List.of("--action", "test"), "offset=-1.5s");
		assertTrue(output.contains("00:00:10,000 => 00:00:08,500 First"), output);
		assertEquals(original, Files.readString(file));

		run("fn:subshift", "offset=-1500");
		assertEquals(original.replace("0:00:10.00,0:00:11.00", "0:00:08.50,0:00:09.50").replace("0:01:40.00,0:01:41.00", "0:01:38.50,0:01:39.50"), Files.readString(file));
		assertEquals(original, Files.readString(backup));

		run("fn:subshift", "restore=y");
		assertEquals(original, Files.readString(file));
		assertFalse(Files.exists(backup));

		// the first line is right, and the second one is late
		run("fn:subshift", "sync=1@10,2@0:01:31", "backup=n");
		assertTrue(Files.readString(file).contains("0,0:00:10.00,0:00:10.90,"), Files.readString(file));
		assertTrue(Files.readString(file).contains("0,0:01:31.00,0:01:31.90,"), Files.readString(file));
		assertFalse(Files.exists(backup));

		run("fn:subshift", "speed=25/23.976");
		assertTrue(Files.readString(file).contains("0,0:00:10.43,"), Files.readString(file));

		assertThrows(ScriptDeath.class, () -> run("fn:subshift", "backup=n"));
		assertThrows(ScriptDeath.class, () -> run("fn:subshift", "speed=0"));
		assertThrows(ScriptDeath.class, () -> run("fn:subshift", "sync=9@10"));
		assertThrows(ScriptDeath.class, () -> run("fn:subshift", "sync=1@x"));
		assertThrows(ScriptDeath.class, () -> run("fn:subshift", "sync=1@20,2@10"));
	}

	@Test
	public void forcedSubtitlesAreNotTheSubtitlesOfAVideo() throws Throwable {
		for (String name : List.of("None", "Forced.eng.forced", "Full.eng", "Impaired.eng.SDH", "Short.en", "Other.spa", "Region.es-419")) {
			Files.writeString(library.resolve(name.replaceFirst("[.].*", "") + ".mkv"), "video");
			Files.writeString(library.resolve(name + ".srt"), "subtitles");
		}
		Files.delete(library.resolve("None.srt"));

		assertEquals(List.of("Forced.mkv", "None.mkv", "Other.mkv", "Region.mkv"), videosWithoutSubtitles("eng"));
		assertEquals(List.of("Forced.mkv", "Full.mkv", "Impaired.mkv", "None.mkv", "Other.mkv", "Short.mkv"), videosWithoutSubtitles("es-419"));
		assertEquals(List.of("Forced.mkv", "Full.mkv", "Impaired.mkv", "None.mkv", "Short.mkv"), videosWithoutSubtitles("spa"));
		assertEquals(List.of("Forced.mkv", "None.mkv"), videosWithoutSubtitles("any"));
	}

	private List<String> videosWithoutSubtitles(String language) throws Throwable {
		return run("fn:health", "check=subtitles", "subtitles=" + language).lines().filter(line -> line.endsWith(".mkv")).map(line -> new File(line.trim()).getName()).sorted().toList();
	}

	@Test
	public void nfoOfASeriesGoesIntoTheFolderOfTheSeries() throws Throwable {
		video("TV/Firefly/Season 01/Firefly - S01E01.mkv", episode(series(180, "Firefly"), 1, 1, "The Train Job"));
		video("TV/Severance/Severance - S01E01.mkv", episode(series(44933, "Severance"), 1, 1, "Good News About Hell"));
		video("TV/Chernobyl/Chernobyl - S01E01.mkv", episode(series(30770, "Chernobyl"), 1, 1, "1:23:45"));

		run("fn:nfo");

		for (String name : List.of("Firefly", "Severance", "Chernobyl")) {
			String nfo = Files.readString(library.resolve("TV").resolve(name).resolve("tvshow.nfo"));
			assertTrue(nfo.contains("<title>" + name + "</title>"), nfo);
		}
		assertFalse(Files.exists(library.resolve("TV/tvshow.nfo")));

		// what is missing is found where it is written
		assertFalse(run("fn:health", "check=nfo").contains("NFO"), "nothing is missing");
		Files.delete(library.resolve("TV/Severance/tvshow.nfo"));
		String missing = run("fn:health", "check=nfo");
		assertTrue(missing.contains(library.resolve("TV/Severance").toString()), missing);
		assertFalse(missing.contains("Firefly"), missing);
	}

	@Test
	public void aCrossoverDoesNotTakeTheFolderAway() throws Throwable {
		video("TV/Arrow/Arrow - S01E01.mkv", episode(series(4, "Arrow"), 1, 1, "Pilot"));
		video("TV/Arrow/The Flash - S01E01.mkv", episode(series(13, "The Flash"), 1, 1, "Pilot"));

		// the same series with its name in another language
		video("TV/Mis Dragones/1.mkv", episode(series(82, "Game of Thrones"), 1, 1, "Winter Is Coming"));
		video("TV/Mis Dragones/2.mkv", episode(series(82, "Juego de tronos"), 1, 2, "El camino real"));

		run("fn:nfo");

		assertTrue(Files.readString(library.resolve("TV/Arrow/tvshow.nfo")).contains("<title>Arrow</title>"));
		assertTrue(Files.exists(library.resolve("TV/Mis Dragones/tvshow.nfo")));
	}

	@Test
	public void theRootOfALibraryBelongsToNoSeries() throws Throwable {
		// a library with a name that is not known, and an episode that is not in a folder
		video("Mis Series/Firefly/Season 01/Firefly - S01E01.mkv", episode(series(180, "Firefly"), 1, 1, "The Train Job"));
		video("Mis Series/Severance - S01E01.mkv", episode(series(44933, "Severance"), 1, 1, "Good News About Hell"));
		video("Mis Series/Season 01/Chernobyl - S01E01.mkv", episode(series(30770, "Chernobyl"), 1, 1, "1:23:45"));

		run("fn:nfo");

		assertTrue(Files.exists(library.resolve("Mis Series/Firefly/tvshow.nfo")));
		assertFalse(Files.exists(library.resolve("Mis Series/tvshow.nfo")));
	}

	@Test
	public void seasonsWithAnyName() throws Throwable {
		SeriesInfo series = series(27436, "Money Heist");
		video("Mis Series/La casa de papel/El atraco/1.mkv", episode(series, 1, 1, "Efectuar lo acordado"));
		video("Mis Series/La casa de papel/La fuga/1.mkv", episode(series, 2, 1, "Se acabaron las máscaras"));

		run("fn:nfo");

		assertTrue(Files.exists(library.resolve("Mis Series/La casa de papel/tvshow.nfo")));
		assertFalse(Files.exists(library.resolve("Mis Series/La casa de papel/La fuga/tvshow.nfo")));
	}

	@Test
	public void seriesWithoutAFolderGetNoNfo() throws Throwable {
		video("Downloads/Severance - S01E01.mkv", episode(series(44933, "Severance"), 1, 1, "Good News About Hell"));
		video("New/Severance - S01E01.mkv", episode(series(44933, "Severance"), 1, 1, "Good News About Hell"));
		video("New/Chernobyl - S01E01.mkv", episode(series(30770, "Chernobyl"), 1, 1, "1:23:45"));

		run("fn:nfo");

		try (var files = Files.walk(library)) {
			assertEquals(List.of(), files.filter(f -> f.toString().endsWith(".nfo")).toList());
		}
		assertFalse(run("fn:health", "check=nfo,artwork").contains("Series folders"));
	}

}

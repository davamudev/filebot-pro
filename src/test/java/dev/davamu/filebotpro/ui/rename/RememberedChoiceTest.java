package dev.davamu.filebotpro.ui.rename;

import static java.util.Collections.*;
import static java.util.stream.Collectors.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.*;

import java.io.File;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.davamu.filebotpro.RememberedChoices;
import dev.davamu.filebotpro.RememberedChoices.Key;
import dev.davamu.filebotpro.media.XattrMetaInfo;
import dev.davamu.filebotpro.similarity.Match;
import dev.davamu.filebotpro.web.Episode;
import dev.davamu.filebotpro.web.EpisodeListProvider;
import dev.davamu.filebotpro.web.Movie;
import dev.davamu.filebotpro.web.MovieIdentificationService;
import dev.davamu.filebotpro.web.SearchResult;
import dev.davamu.filebotpro.web.SeriesInfo;
import dev.davamu.filebotpro.web.SimpleDate;
import dev.davamu.filebotpro.web.SortOrder;

/**
 * The window picks again what the user has picked for a name, without asking: a dialog would fail, because there is no screen
 */
public class RememberedChoiceTest {

	private static final String DATABASE = "RememberedChoiceTest";

	@TempDir
	Path folder;

	private final RememberedChoices choices = RememberedChoices.getInstance();

	@AfterEach
	public void forget() {
		choices.remove(choices.list().stream().filter(it -> it.database().equals(DATABASE)).collect(toList()));
	}

	private File file(String name) throws Exception {
		Files.createDirectories(folder.resolve(name).getParent());
		return Files.writeString(folder.resolve(name), name).toFile();
	}

	private static <T> T database(Class<T> type, List<?> options) {
		return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, (proxy, method, args) -> {
			switch (method.getName()) {
			case "searchMovie":
			case "search":
				return options;
			case "getMovieDescriptor":
				return args[0];
			case "getEpisodeList":
				SearchResult show = (SearchResult) args[0];
				SeriesInfo info = new SeriesInfo((EpisodeListProvider) proxy, SortOrder.Airdate, Locale.ENGLISH, show.getId(), SeriesInfo.TYPE_SERIES);
				return List.of(new Episode(show.getName(), 1, 1, "Title", 1, null, null, 1000 + show.getId(), info), new Episode(show.getName(), 1, 2, "Title", 2, null, null, 2000 + show.getId(), info));
			case "getIdentifier":
			case "getName":
				return DATABASE;
			default:
				return null;
			}
		}));
	}

	private static final Movie FIRST = new Movie("Zorblax", new String[0], 1984, 0, 841, Locale.ENGLISH);
	private static final Movie SECOND = new Movie("Zorblax", new String[0], 2021, 0, 438631, Locale.ENGLISH);

	private static MovieMatcher movies() {
		return new MovieMatcher(database(MovieIdentificationService.class, List.of(FIRST, SECOND)));
	}

	private static Movie select(MovieMatcher matcher, File file, boolean strict, boolean autodetect) throws Exception {
		return matcher.selectMovie(file, strict, null, autodetect, List.of(FIRST, SECOND), null);
	}

	@Test
	public void movieIsPickedAgain() throws Exception {
		File file = file("Zorblax.1080p.mkv");
		assertThrows(Exception.class, () -> select(movies(), file, false, true));
		assertNull(select(movies(), file, true, true));

		choices.put(DATABASE, new Key("zorblax", ""), SECOND);
		for (boolean strict : new boolean[] { true, false }) {
			MovieMatcher matcher = movies();
			assertSame(SECOND, select(matcher, file, strict, true));
			assertEquals("zorblax", matcher.getRemembered(file, SECOND).name());
			assertFalse(matcher.isChosenByUser(file));
		}

		// another copy of the movie, but not one of another year
		assertSame(SECOND, select(movies(), file("other/Zorblax.720p.mkv"), true, true));
		MovieMatcher matcher = movies();
		assertSame(FIRST, select(matcher, file("Zorblax (1984)/Zorblax.mkv"), true, true));
		assertNull(matcher.getRemembered(folder.resolve("Zorblax (1984)/Zorblax.mkv").toFile(), FIRST));
	}

	@Test
	public void movieIsNotPickedAgain() throws Exception {
		File file = file("Zorblax.1080p.mkv");
		choices.put(DATABASE, new Key("zorblax", ""), SECOND);

		// Shift
		assertNull(select(movies(), file, true, false));

		// the file tells which movie it is
		assertNull(select(movies(), file("Zorblax {tmdb-841}.mkv"), true, true));

		// not found now
		assertNull(movies().selectMovie(file, true, null, true, List.of(FIRST, new Movie("Zorblax", new String[0], 1990, 0, 5, Locale.ENGLISH)), null));
	}

	private static List<String> match(EpisodeListMatcher matcher, boolean strict, File... files) throws Exception {
		return matcher.match(List.of(files), strict, SortOrder.Airdate, Locale.ENGLISH, true, null).stream().map(Match::getCandidate).map(it -> ((Episode) it).getSeriesInfo().getId() + " " + matcher.getRemembered(null, it)).map(it -> it.replaceAll("Choice.*", "remembered")).collect(toList());
	}

	private static EpisodeListMatcher series(SearchResult... options) {
		return new EpisodeListMatcher(database(EpisodeListProvider.class, List.of(options)), false);
	}

	@Test
	public void seriesIsPickedAgain() throws Exception {
		SearchResult classic = new SearchResult(1, "Zorblax Files"), revival = new SearchResult(2, "Zorblax Files");
		File file = file("Zorblax.Files.S01E01.mkv"), episode = file("Zorblax Files (2005)/Season 1/Zorblax.Files.S01E02.mkv");
		assertThrows(Exception.class, () -> match(series(classic, revival), false, file));

		choices.put(DATABASE, new Key("zorblax files", ""), classic);
		choices.put(DATABASE, new Key("zorblax files", "2005"), revival);
		assertEquals(List.of("1 remembered"), match(series(classic, revival), false, file));
		assertEquals(List.of("2 remembered"), match(series(classic, revival), false, episode));
		assertEquals(List.of("1 remembered", "2 remembered"), match(series(classic, revival), true, file, episode));

		// the only one, or not found now
		assertEquals(List.of("2 null"), match(series(revival), false, file));
		assertThrows(Exception.class, () -> match(series(new SearchResult(3, "Zorblax Files"), revival), false, file));
	}

	@Test
	public void filesThatTellTheirSeriesComeFirst() throws Exception {
		SearchResult classic = new SearchResult(1, "Zorblax Files"), revival = new SearchResult(2, "Zorblax Files");
		choices.put(DATABASE, new Key("zorblax files", ""), classic);

		EpisodeListMatcher matcher = series(classic, revival);
		File file = file("Zorblax.Files.S01E01.mkv");
		SeriesInfo info = new SeriesInfo(database(EpisodeListProvider.class, List.of()), SortOrder.Airdate, Locale.ENGLISH, 2, SeriesInfo.TYPE_SERIES);
		XattrMetaInfo.xattr.setMetaInfo(file, new Episode("Zorblax Files", 1, 1, "Title", 1, null, null, 2001, info), null);
		assertEquals(List.of("2 null"), match(matcher, false, file));
	}

	private File episode(String name, int series, SimpleDate start) throws Exception {
		File file = file(name);
		SeriesInfo info = new SeriesInfo(database(EpisodeListProvider.class, List.of()), SortOrder.Airdate, Locale.ENGLISH, series, SeriesInfo.TYPE_SERIES);
		info.setStartDate(start);
		XattrMetaInfo.xattr.setMetaInfo(file, new Episode("Zorblax Files", 1, 1, "Title", 1, null, null, 1000 * series + 1, info), null);
		assumeTrue(XattrMetaInfo.xattr.getMetaInfo(file) != null, "extended attributes are not supported here");
		return file;
	}

	@Test
	public void filesDoNotTellTheSeriesOfOthers() throws Exception {
		SearchResult classic = new SearchResult(1, "Zorblax Files"), revival = new SearchResult(2, "Zorblax Files");
		choices.put(DATABASE, new Key("zorblax files", ""), classic);
		choices.put(DATABASE, new Key("zorblax files", "2005"), revival);

		// a new episode of another series with the same name
		File old = episode("TV/Zorblax.Files.S01E01.mkv", 1, new SimpleDate(1963, 11, 23));
		assertEquals(List.of("1 null", "2 remembered"), match(series(classic, revival), false, old, file("TV/Zorblax.Files.2005.S01E02.mkv")));

		// the next episode of the same series, also in the folder of another season
		File known = episode("Show/Season 1/Zorblax.Files.S01E01.mkv", 2, new SimpleDate(2005, 3, 26));
		assertEquals(List.of("2 null", "2 null"), match(series(classic, revival), false, known, file("Show/Season 1/Zorblax.Files.S01E02.mkv")));
		assertEquals(List.of("2 remembered", "2 remembered"), match(series(classic, revival), false, known, file("Show/Season 2/Zorblax.Files.2005.S01E02.mkv")));

		// a folder that says nothing
		assertEquals(List.of("2 null", "1 remembered"), match(series(classic, revival), false, known, file("New/Zorblax.Files.S01E02.mkv")));
	}

	@Test
	public void nfoFilesTellTheMovie() throws Exception {
		File file = file("Zorblax/Zorblax.mkv");
		choices.put(DATABASE, Key.movie(file), SECOND);
		assertSame(SECOND, select(movies(), file, true, true));
		Files.writeString(folder.resolve("Zorblax/movie.nfo"), "https://www.imdb.com/title/tt0087182/");
		assertNull(select(movies(), file, true, true));
	}

	@Test
	public void eachFolderIsAMovieOfItsOwn() throws Exception {
		Movie dune = new Movie("Zorblax", new String[0], 2021, 0, 1, Locale.ENGLISH), sequel = new Movie("Zorblax Part Two", new String[0], 2024, 0, 2, Locale.ENGLISH);
		choices.put(DATABASE, Key.movie(file("Zorblax/movie.mkv")), dune);
		MovieMatcher matcher = movies();
		assertSame(dune, matcher.selectMovie(file("Zorblax/movie.mkv"), true, null, true, List.of(sequel, dune), null));
		assertSame(sequel, matcher.selectMovie(file("Zorblax Part Two/movie.mkv"), false, null, true, List.of(dune, sequel), null));
	}

	@Test
	public void rowsTellThatTheyAreRemembered() throws Exception {
		RenameModel model = new RenameModel();
		File file = file("Zorblax.mkv"), other = file("Other.mkv");
		model.addAll(List.of(new Match<Object, File>(SECOND, file), new Match<Object, File>(FIRST, other)));

		choices.put(DATABASE, new Key("zorblax", ""), SECOND);
		RememberedChoices.Choice choice = choices.get(DATABASE, new Key("zorblax", ""));
		model.setRemembered(model.getMatch(0), choice);
		assertEquals(choice, model.getRemembered(0));
		assertNull(model.getRemembered(1));

		// picked by hand since
		model.confirm(model.getMatch(0));
		assertNull(model.getRemembered(0));

		model.setRemembered(model.getMatch(0), choice);
		model.values().set(0, FIRST);
		assertNull(model.getRemembered(0));

		model.setRemembered(model.getMatch(1), choice);
		model.forget(choice);
		assertEquals(emptyList(), Stream.of(0, 1).map(model::getRemembered).filter(it -> it != null).collect(toList()));
	}

}

package dev.davamu.filebotpro.ui.rename;

import static java.util.stream.Collectors.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.davamu.filebotpro.RememberedChoices;
import dev.davamu.filebotpro.RememberedChoices.Key;
import dev.davamu.filebotpro.similarity.Match;
import dev.davamu.filebotpro.web.Episode;
import dev.davamu.filebotpro.web.EpisodeListProvider;
import dev.davamu.filebotpro.web.SearchResult;
import dev.davamu.filebotpro.web.SeriesInfo;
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
			case "search":
				return options;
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

}

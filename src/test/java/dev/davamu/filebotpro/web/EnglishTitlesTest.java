package dev.davamu.filebotpro.web;

import static dev.davamu.filebotpro.util.JsonUtilities.*;
import static dev.davamu.filebotpro.web.EpisodeUtilities.*;
import static java.util.stream.Collectors.*;
import static org.junit.jupiter.api.Assertions.*;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Episodes without a translation take their English title, read from answers like the ones of the databases
 */
public class EnglishTitlesTest {

	private static final Locale SPANISH = Locale.forLanguageTag("es");

	@AfterEach
	public void restore() {
		System.clearProperty("useEnglishTitles");
	}

	@ParameterizedTest
	@ValueSource(strings = { "Episodio 3", "Épisode 3", "Folge 3", "Episódio 3", "Odcinek 3", "Эпизод 3", "3. epizoda", "3. Bölüm", "3 серия", "Епізод 3", "Επεισόδιο 3", "Epizóda 3", "Aflevering 3", "Avsnitt 3", "Jakso 3", "EPISODIO 3", "第3話", "第 3 集", "第３話", "エピソード3", "에피소드 3", "3화", "제3화", "ตอนที่ 3", "الحلقة 3", "פרק 3", "Tập 3", "Ep. 3", "Episode #3", "TBA", " " })
	public void titlesThatOnlyHaveTheNumber(String title) {
		assertTrue(isGenericTitle(title, 3));
	}

	@ParameterizedTest
	@CsvSource({ "Episodio 4, 3", "Episodio 3: La caída, 3", "Capítulo tercero, 3", "3, 3", "1984, 3", "Apolo 13, 3", "12 Monos, 12", "3 Days, 3", "Day 3 Morning, 3", "Se7en, 7", "Piloto, 1", "Episodio 3,", "Capítulo 3, 3", "Parte 3, 3", "Día 3, 3", "Noche 3, 3", "Trampa 22, 22" })
	public void titles(String title, Integer number) {
		assertFalse(isGenericTitle(title, number));
	}

	@Test
	public void translatedTitlesAreKept() {
		assertEquals("The Trap", getTranslatedTitle("Episodio 3", "The Trap", 3));
		assertEquals("Capítulo 3", getTranslatedTitle("Capítulo 3", "Chapter Three", 3));
		assertEquals("Parte 2", getTranslatedTitle("Parte 2", "Part II", 2));
		assertEquals("La trampa", getTranslatedTitle("La trampa", "The Trap", 3));

		// not better than the title in the language of the user
		for (String title : new String[] { "Episode 3", "Episode Three", "Episode III", "TBA", "", null }) {
			assertEquals("Episodio 3", getTranslatedTitle("Episodio 3", title, 3));
		}
	}

	private static String episode(int id, int season, int number, String title) {
		return String.format("{\"id\":%d,\"season_number\":%d,\"episode_number\":%d,\"seasonNumber\":%d,\"number\":%d%s}", id, season, number, season, number, title == null ? "" : ",\"name\":\"" + title + "\"");
	}

	private static class TMDb extends TMDbClient {

		final List<String> requests = new ArrayList<String>();

		TMDb() {
			super("key");
		}

		@Override
		protected Object request(String resource, Map<String, Object> parameters, Locale locale) {
			boolean spanish = locale.getLanguage().equals("es");
			requests.add(resource + " " + locale.getLanguage());
			switch (resource.replaceFirst("^tv/\\d+", "tv/1")) {
			case "tv/1":
				return readJson("{\"id\":1,\"name\":\"Serie\",\"original_name\":\"Series\",\"original_language\":\"en\",\"seasons\":[{\"season_number\":1},{\"season_number\":2}]}");
			case "tv/1/season/1":
				return readJson("{\"episodes\":[" + String.join(",", episode(11, 1, 1, spanish ? "Piloto" : "Pilot"), episode(12, 1, 2, spanish ? "Episodio 2" : "The Trap"), episode(13, 1, 3, spanish ? "Episodio 3" : "Episode 3"), episode(14, 1, 4, spanish ? null : "Home")) + "]}");
			case "tv/1/season/2":
				return readJson("{\"episodes\":[" + episode(21, 2, 1, spanish ? "Episodio 1" : "Return") + "]}");
			case "tv/1/season/1/episode/2":
				return readJson(episode(12, 1, 2, spanish ? "Episodio 2" : "The Trap"));
			case "tv/1/season/1/episode/1":
				return readJson(episode(11, 1, 1, spanish ? "Piloto" : "Pilot"));
			default:
				return readJson("{}");
			}
		}
	}

	private static List<String> titles(AbstractEpisodeListProvider db, SortOrder order) throws Exception {
		return db.fetchSeriesData(new SearchResult(1, "Series"), order, SPANISH).getEpisodeList().stream().map(Episode::getTitle).collect(toList());
	}

	@Test
	public void theMovieDatabase() throws Exception {
		TMDbTVClient db = new TMDbTVClient(new TMDb());
		assertEquals(List.of("Piloto", "The Trap", "Episodio 3", "Home", "Return"), titles(db, SortOrder.Airdate));
		// numbered from the first episode of the series, and not by season like the titles
		assertEquals(List.of("Piloto", "The Trap", "Episodio 3", "Home", "Return"), titles(db, SortOrder.Absolute));

		System.setProperty("useEnglishTitles", "false");
		List<Episode> episodes = db.fetchSeriesData(new SearchResult(1, "Series"), SortOrder.Airdate, SPANISH).getEpisodeList();
		assertEquals("Episodio 2", episodes.get(1).getTitle());
		assertEquals("The Trap", episodes.get(1).getEnglishTitle());
	}

	@Test
	public void detailsHaveTheSameTitle() throws Exception {
		TMDb requests = new TMDb();
		TMDbTVClient db = new TMDbTVClient(requests);
		assertEquals("The Trap", db.getEpisodeInfo(1, new Episode("Serie", 1, 2, "The Trap"), SPANISH).getTitle());
		assertEquals(2, requests.requests.size());

		// a translated title needs no other request
		assertEquals("Piloto", db.getEpisodeInfo(1, new Episode("Serie", 1, 1, "Piloto"), SPANISH).getTitle());
		assertEquals(3, requests.requests.size());
	}

	private static class TVDB extends TheTVDBClient {

		TVDB() {
			super("key");
		}

		@Override
		protected Object requestJson(String path, Duration expirationTime) {
			if (!path.contains("/episodes/")) {
				return readJson("{\"data\":{\"id\":1,\"name\":\"Series\"}}");
			}
			boolean spanish = path.contains("/spa"), english = path.contains("/eng");
			String[] titles = spanish ? new String[] { "Piloto", "Episodio 2", "" } : english ? new String[] { "Pilot", "The Trap", "Home" } : new String[] { "A", "B", "C" };
			return readJson("{\"data\":{\"episodes\":[" + String.join(",", episode(1, 1, 1, titles[0]), episode(2, 1, 2, titles[1]), episode(3, 1, 3, titles[2])) + "]}}");
		}
	}

	@Test
	public void theTVDB() throws Exception {
		assertEquals(List.of("Piloto", "The Trap", "Home"), titles(new TVDB(), SortOrder.Airdate));

		System.setProperty("useEnglishTitles", "false");
		assertEquals(List.of("Piloto", "Episodio 2", "Home"), titles(new TVDB(), SortOrder.Airdate));
	}

	@Test
	public void episodeListsAreKeptForEachSetting() throws Exception {
		TMDbTVClient db = new TMDbTVClient(new TMDb());
		int id = 1 + (int) (System.nanoTime() & 0xFFFFFFF); // not in the cache of an earlier test
		for (String value : new String[] { "true", "false", "true" }) {
			System.setProperty("useEnglishTitles", value);
			assertEquals(value.equals("true") ? "The Trap" : "Episodio 2", db.getEpisodeList(id, SortOrder.Airdate, SPANISH).get(1).getTitle(), value);
		}
	}

}

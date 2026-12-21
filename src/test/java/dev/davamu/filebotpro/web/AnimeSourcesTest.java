package dev.davamu.filebotpro.web;

import static dev.davamu.filebotpro.util.JsonUtilities.*;
import static java.util.stream.Collectors.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * AniList and Kitsu answers as they come from the services, read without a network
 */
public class AnimeSourcesTest {

	private static final String ANILIST_SEARCH = "{\"data\":{\"Page\":{\"media\":[" + "{\"id\":1,\"title\":{\"romaji\":\"Cowboy Bebop\",\"english\":\"Cowboy Bebop\",\"native\":\"カウボーイビバップ\"},\"synonyms\":[\"Kowboj Bebop\"],\"format\":\"TV\"}," + "{\"id\":154587,\"title\":{\"romaji\":\"Sousou no Frieren\",\"english\":\"Frieren: Beyond Journey’s End\",\"native\":\"葬送のフリーレン\"},\"synonyms\":[],\"format\":\"TV\"}," + "{\"id\":9,\"title\":{\"romaji\":\"Some Song\",\"english\":null,\"native\":null},\"synonyms\":[],\"format\":\"MUSIC\"}]}}}";

	private static final String ANILIST_MEDIA = "{\"data\":{\"Media\":{\"id\":154587,\"title\":{\"romaji\":\"Sousou no Frieren\",\"english\":\"Frieren: Beyond Journey’s End\",\"native\":\"葬送のフリーレン\"},\"synonyms\":[\"Frieren\"],\"format\":\"TV\",\"status\":\"RELEASING\",\"episodes\":null,\"duration\":24,\"averageScore\":90,\"genres\":[\"Adventure\",\"Drama\"],\"startDate\":{\"year\":2023,\"month\":9,\"day\":29},\"nextAiringEpisode\":{\"episode\":5},"
			+ "\"streamingEpisodes\":[{\"title\":\"Episode 2 - It Didn't Have to Be Magic...\"},{\"title\":\"Episode 1 - The Journey's End\"},{\"title\":\"Trailer\"}],\"airingSchedule\":{\"pageInfo\":{\"hasNextPage\":true},\"nodes\":[{\"episode\":3,\"airingAt\":1696600800},{\"episode\":9,\"airingAt\":99999999999}]}}}}";

	private static final String ANILIST_MEDIA_PAGE_2 = "{\"data\":{\"Media\":{\"id\":154587,\"airingSchedule\":{\"pageInfo\":{\"hasNextPage\":false},\"nodes\":[{\"episode\":4,\"airingAt\":1697205600}]}}}}";

	private static class AniList extends AniListClient {

		final List<String> requests = new ArrayList<String>();

		@Override
		protected Object request(String query, Map<String, Object> variables) {
			requests.add(variables.toString());
			if (variables.containsKey("q")) {
				return readJson(ANILIST_SEARCH);
			}
			return readJson(Integer.valueOf(2).equals(variables.get("page")) ? ANILIST_MEDIA_PAGE_2 : ANILIST_MEDIA);
		}
	}

	@Test
	public void aniListSearchNamesFollowTheLanguage() throws Exception {
		AniList db = new AniList();

		List<SearchResult> romaji = db.fetchSearchResult("frieren", Locale.GERMAN);
		assertEquals(List.of("Cowboy Bebop", "Sousou no Frieren"), romaji.stream().map(SearchResult::getName).collect(toList()));
		assertEquals(List.of("Frieren: Beyond Journey’s End", "葬送のフリーレン"), List.of(romaji.get(1).getAliasNames()));
		assertEquals(154587, romaji.get(1).getId());

		assertEquals("Frieren: Beyond Journey’s End", db.fetchSearchResult("frieren", Locale.ENGLISH).get(1).getName());
		assertEquals("葬送のフリーレン", db.fetchSearchResult("frieren", Locale.JAPANESE).get(1).getName());
	}

	@Test
	public void aniListEpisodesAreNumberedWithTitlesAndAirDates() throws Exception {
		AniList db = new AniList();
		AbstractEpisodeListProvider.SeriesData data = db.fetchSeriesData(new SearchResult(154587, "Frieren"), SortOrder.Absolute, Locale.ENGLISH);

		SeriesInfo info = data.getSeriesInfo();
		assertEquals("Frieren: Beyond Journey’s End", info.getName());
		assertEquals("AniList", info.getDatabase());
		assertEquals(SeriesInfo.TYPE_ANIME, info.getType());
		assertEquals("Continuing", info.getStatus());
		assertEquals(9.0, info.getRating());
		assertEquals(24, info.getRuntime());
		assertEquals(List.of("Adventure", "Drama"), info.getGenres());
		assertEquals(new SimpleDate(2023, 9, 29), info.getStartDate());

		// the anime is still airing: episodes up to the one before the next
		List<Episode> episodes = data.getEpisodeList();
		assertEquals(List.of(1, 2, 3, 4), episodes.stream().map(Episode::getEpisode).collect(toList()));
		assertEquals(List.of(1, 2, 3, 4), episodes.stream().map(Episode::getAbsolute).collect(toList()));
		assertEquals(List.of("The Journey's End", "It Didn't Have to Be Magic...", "Episode 3", "Episode 4"), episodes.stream().map(Episode::getTitle).collect(toList()));
		assertNull(episodes.get(0).getSeason());
		assertTrue(episodes.get(0).isAnime());

		// first episode on the start date, the others from the schedule (2 pages)
		assertEquals(new SimpleDate(2023, 9, 29), episodes.get(0).getAirdate());
		assertNull(episodes.get(1).getAirdate());
		assertNotNull(episodes.get(2).getAirdate());
		assertNotNull(episodes.get(3).getAirdate());
		assertEquals(2, db.requests.size());
	}

	private static final String KITSU_SEARCH = "{\"data\":[{\"id\":\"1\",\"type\":\"anime\",\"attributes\":{\"canonicalTitle\":\"Cowboy Bebop\",\"titles\":{\"en\":\"Cowboy Bebop\",\"en_jp\":\"Cowboy Bebop\",\"ja_jp\":\"カウボーイビバップ\"},\"abbreviatedTitles\":[\"COWBOY BEBOP\"],\"subtype\":\"TV\"}},{\"id\":\"2\",\"type\":\"anime\",\"attributes\":{\"canonicalTitle\":\"Cowboy Bebop: Tengoku no Tobira\",\"titles\":{\"en\":\"Cowboy Bebop: The Movie\",\"en_jp\":\"Cowboy Bebop: Tengoku no Tobira\"},\"abbreviatedTitles\":[],\"subtype\":\"movie\"}}]}";

	private static final String KITSU_ANIME = "{\"data\":{\"id\":\"1\",\"type\":\"anime\",\"attributes\":{\"canonicalTitle\":\"Cowboy Bebop\",\"titles\":{\"en\":\"Cowboy Bebop\",\"en_jp\":\"Cowboy Bebop\",\"ja_jp\":\"カウボーイビバップ\"},\"abbreviatedTitles\":[],\"startDate\":\"1998-04-03\",\"episodeCount\":26,\"episodeLength\":25,\"status\":\"finished\",\"subtype\":\"TV\",\"averageRating\":\"82.28\"}},\"included\":[{\"id\":\"3\",\"type\":\"genres\",\"attributes\":{\"name\":\"Comedy\"}},{\"id\":\"5\",\"type\":\"genres\",\"attributes\":{\"name\":\"Sci-Fi\"}}]}";

	private static String kitsuEpisodes(int from, int to) {
		List<String> episodes = new ArrayList<String>();
		for (int i = from; i <= to; i++) {
			String titles = i == 1 ? "{\"en_us\":\"Asteroid Blues\",\"ja_jp\":\"アステロイド・ブルース\"}" : "{}";
			String canonical = i == 22 ? "null" : "\"Session " + i + "\"";
			episodes.add("{\"id\":\"" + (1000 + i) + "\",\"type\":\"episodes\",\"attributes\":{\"canonicalTitle\":" + canonical + ",\"titles\":" + titles + ",\"number\":" + i + ",\"airdate\":\"1998-10-23\",\"length\":24}}");
		}
		return "{\"data\":[" + String.join(",", episodes) + "]}";
	}

	private static class Kitsu extends KitsuClient {

		final List<String> requests = new ArrayList<String>();

		@Override
		protected Object request(String resource) {
			requests.add(resource);
			if (resource.startsWith("anime?")) {
				return readJson(KITSU_SEARCH);
			}
			if (resource.contains("/episodes?")) {
				return readJson(resource.contains("page[offset]=0&") ? kitsuEpisodes(1, 20) : kitsuEpisodes(21, 22));
			}
			return readJson(KITSU_ANIME);
		}
	}

	@Test
	public void kitsuSearchNamesFollowTheLanguage() throws Exception {
		Kitsu db = new Kitsu();

		List<SearchResult> results = db.fetchSearchResult("cowboy bebop", Locale.GERMAN);
		assertEquals(List.of("Cowboy Bebop", "Cowboy Bebop: Tengoku no Tobira"), results.stream().map(SearchResult::getName).collect(toList()));
		assertEquals(List.of("Cowboy Bebop: The Movie"), List.of(results.get(1).getAliasNames()));
		assertTrue(db.requests.get(0).startsWith("anime?filter[text]=cowboy+bebop&") || db.requests.get(0).startsWith("anime?filter[text]=cowboy%20bebop&"), db.requests.get(0));

		assertEquals("Cowboy Bebop: The Movie", db.fetchSearchResult("cowboy bebop", Locale.ENGLISH).get(1).getName());
		assertEquals("カウボーイビバップ", db.fetchSearchResult("cowboy bebop", Locale.JAPANESE).get(0).getName());
	}

	@Test
	public void kitsuEpisodesComeFromAllPages() throws Exception {
		Kitsu db = new Kitsu();
		AbstractEpisodeListProvider.SeriesData data = db.fetchSeriesData(new SearchResult(1, "Cowboy Bebop"), SortOrder.Absolute, Locale.ENGLISH);

		SeriesInfo info = data.getSeriesInfo();
		assertEquals("Cowboy Bebop", info.getName());
		assertEquals("Kitsu", info.getDatabase());
		assertEquals("Ended", info.getStatus());
		assertEquals(8.2, info.getRating());
		assertEquals(List.of("Comedy", "Sci-Fi"), info.getGenres());
		assertEquals(new SimpleDate(1998, 4, 3), info.getStartDate());

		List<Episode> episodes = data.getEpisodeList();
		assertEquals(22, episodes.size());
		assertEquals("Asteroid Blues", episodes.get(0).getTitle());
		assertEquals("Session 2", episodes.get(1).getTitle());
		assertEquals("Episode 22", episodes.get(21).getTitle());
		assertEquals(22, episodes.get(21).getEpisode());
		assertEquals(22, episodes.get(21).getAbsolute());
		assertNull(episodes.get(21).getSeason());
		assertEquals(new SimpleDate(1998, 10, 23), episodes.get(0).getAirdate());
		assertEquals(1001, episodes.get(0).getId());

		// anime, first page of 20 episodes, second page with the rest
		assertEquals(3, db.requests.size());
	}

	@Test
	public void kitsuFiltersAreEscapedInTheAddress() throws Exception {
		assertEquals("https://kitsu.io/api/edge/anime?filter%5Btext%5D=x&page%5Blimit%5D=20", new KitsuClient().getResource("anime?filter[text]=x&page[limit]=20").toString());
	}

}

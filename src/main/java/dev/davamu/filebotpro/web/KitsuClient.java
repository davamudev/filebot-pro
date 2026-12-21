package dev.davamu.filebotpro.web;

import static dev.davamu.filebotpro.util.JsonUtilities.*;
import static dev.davamu.filebotpro.web.WebRequest.*;
import static java.nio.charset.StandardCharsets.*;
import static java.util.stream.Collectors.*;

import java.net.URI;
import java.net.URL;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import javax.swing.Icon;

import dev.davamu.filebotpro.ResourceManager;

/**
 * Anime from Kitsu (JSON:API, no key). Each entry is one season of an anime, with its episodes numbered from 1.
 */
public class KitsuClient extends AbstractEpisodeListProvider {

	// no published limit: stay well below what a browser would request
	private static final FloodLimit REQUEST_LIMIT = new FloodLimit(8, 1, TimeUnit.SECONDS);

	private static final String ANIME_FIELDS = "fields[anime]=canonicalTitle,titles,abbreviatedTitles,startDate,episodeCount,episodeLength,status,subtype,averageRating";
	private static final String EPISODE_FIELDS = "fields[episodes]=canonicalTitle,titles,number,airdate,length";

	// episodes come 20 at a time
	private static final int PAGE_SIZE = 20;
	private static final int MAX_PAGES = 150;

	@Override
	public String getIdentifier() {
		return "Kitsu";
	}

	@Override
	public Icon getIcon() {
		return ResourceManager.getIcon("search.kitsu");
	}

	@Override
	public boolean hasSeasonSupport() {
		return false;
	}

	@Override
	public SortOrder vetoRequestParameter(SortOrder order) {
		return SortOrder.Absolute;
	}

	@Override
	protected List<SearchResult> fetchSearchResult(String query, Locale locale) throws Exception {
		Object response = request("anime?filter[text]=" + encode(query, true) + "&page[limit]=20&" + ANIME_FIELDS);

		return streamJsonObjects(response, "data").filter(it -> !"music".equals(getString(getMap(it, "attributes"), "subtype"))).map(it -> {
			List<String> names = getNames(getMap(it, "attributes"), locale);
			return new SearchResult(getInteger(it, "id"), names.get(0), names.subList(1, names.size()));
		}).filter(it -> !it.getName().isEmpty()).collect(toList());
	}

	@Override
	protected SeriesData fetchSeriesData(SearchResult anime, SortOrder sortOrder, Locale locale) throws Exception {
		Object response = request("anime/" + anime.getId() + "?include=genres&fields[genres]=name&" + ANIME_FIELDS);
		Map<?, ?> attributes = getMap(getMap(response, "data"), "attributes");
		if (attributes.isEmpty()) {
			throw new IllegalArgumentException(String.format("%s has no anime %d", getName(), anime.getId()));
		}

		List<String> names = getNames(attributes, locale);

		SeriesInfo seriesInfo = new SeriesInfo(this, sortOrder, locale, anime.getId(), SeriesInfo.TYPE_ANIME);
		seriesInfo.setName(names.get(0));
		seriesInfo.setAliasNames(names.subList(1, names.size()).toArray(new String[0]));
		seriesInfo.setStartDate(getStringValue(attributes, "startDate", SimpleDate::parse));
		seriesInfo.setRuntime(getInteger(attributes, "episodeLength"));
		seriesInfo.setStatus(getStatus(getString(attributes, "status")));
		seriesInfo.setGenres(streamJsonObjects(response, "included").filter(it -> "genres".equals(getString(it, "type"))).map(it -> getString(getMap(it, "attributes"), "name")).filter(Objects::nonNull).collect(toList()));

		// 0 to 100
		Double rating = getDouble(attributes, "averageRating");
		if (rating != null) {
			seriesInfo.setRating(Math.round(rating) / 10d);
		}

		List<Episode> episodes = new ArrayList<Episode>();
		boolean movie = "movie".equals(getString(attributes, "subtype"));

		for (int page = 0; page < MAX_PAGES; page++) {
			Object list = request("anime/" + anime.getId() + "/episodes?sort=number&page[limit]=" + PAGE_SIZE + "&page[offset]=" + (page * PAGE_SIZE) + "&" + EPISODE_FIELDS);
			Map<?, ?>[] data = getMapArray(list, "data");

			for (Map<?, ?> it : data) {
				Map<?, ?> episode = getMap(it, "attributes");
				Integer number = getInteger(episode, "number");
				if (number == null) {
					continue;
				}

				String title = getTitle(episode, locale);
				if (title == null) {
					title = movie && number == 1 ? "Complete Movie" : "Episode " + number;
				}

				Integer runtime = getInteger(episode, "length");
				episodes.add(new Episode(seriesInfo.getName(), null, number, title, number, null, getStringValue(episode, "airdate", SimpleDate::parse), getInteger(it, "id"), new SeriesInfo(seriesInfo), runtime != null ? runtime : seriesInfo.getRuntime()));
			}

			if (data.length < PAGE_SIZE) {
				break;
			}
		}

		// entries without episodes of their own (e.g. movies) are a single episode
		Integer count = getInteger(attributes, "episodeCount");
		if (episodes.isEmpty() && count != null) {
			for (int i = 1; i <= count; i++) {
				episodes.add(new Episode(seriesInfo.getName(), null, i, movie && count == 1 ? "Complete Movie" : "Episode " + i, i, null, null, null, new SeriesInfo(seriesInfo), seriesInfo.getRuntime()));
			}
		}

		return new SeriesData(seriesInfo, episodes);
	}

	/**
	 * Name in the given language first: the English title, the Japanese title in Japanese, or else the Japanese title in Latin letters
	 */
	protected static List<String> getNames(Map<?, ?> attributes, Locale locale) {
		Map<?, ?> titles = getMap(attributes, "titles");
		Set<String> names = new LinkedHashSet<String>();

		String title = getTitle(attributes, locale);
		if (title != null) {
			names.add(title);
		}

		Stream.of("en_jp", "en", "en_us", "ja_jp").map(it -> getString(titles, it)).forEach(names::add);
		names.add(getString(attributes, "canonicalTitle"));
		Stream.of(getArray(attributes, "abbreviatedTitles")).map(Objects::toString).forEach(names::add);

		names.removeIf(it -> it == null || it.isBlank());
		if (names.isEmpty()) {
			names.add("");
		}
		return new ArrayList<String>(names);
	}

	protected static String getTitle(Map<?, ?> attributes, Locale locale) {
		Map<?, ?> titles = getMap(attributes, "titles");
		String language = locale == null ? "" : locale.getLanguage();

		Stream<String> keys = language.equals("ja") ? Stream.of("ja_jp") : language.equals("en") ? Stream.of("en", "en_us", "en_jp") : Stream.of("en_jp", "en", "en_us");
		return Stream.concat(keys.map(it -> getString(titles, it)), Stream.of(getString(attributes, "canonicalTitle"))).filter(Objects::nonNull).findFirst().orElse(null);
	}

	protected static String getStatus(String status) {
		if (status == null) {
			return null;
		}
		switch (status) {
		case "finished":
			return "Ended";
		case "current":
			return "Continuing";
		default:
			return "Upcoming";
		}
	}

	protected Object request(String resource) throws Exception {
		Map<String, String> headers = new LinkedHashMap<String, String>();
		headers.put("Accept", "application/vnd.api+json");

		REQUEST_LIMIT.acquirePermit();
		return readJson(UTF_8.decode(fetch(getResource(resource), 0, null, headers, null)));
	}

	protected URL getResource(String resource) throws Exception {
		// square brackets are not allowed in a URL as they are
		return new URL("https://kitsu.io/api/edge/" + resource.replace("[", "%5B").replace("]", "%5D"));
	}

	@Override
	public URI getEpisodeListLink(SearchResult searchResult) {
		return URI.create("https://kitsu.io/anime/" + searchResult.getId());
	}

}

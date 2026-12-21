package dev.davamu.filebotpro.web;

import static dev.davamu.filebotpro.util.JsonUtilities.*;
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
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import javax.swing.Icon;

import dev.davamu.filebotpro.ResourceManager;
import groovy.json.JsonOutput;

/**
 * Anime from AniList (GraphQL API, no key). Episodes are numbered from 1 without seasons; AniList knows the titles of the episodes that a streaming service lists
 * and the air dates of recent anime, so other episodes are called "Episode N".
 */
public class AniListClient extends AbstractEpisodeListProvider {

	// the API allows 30 requests per minute
	private static final FloodLimit REQUEST_LIMIT = new FloodLimit(25, 1, TimeUnit.MINUTES);

	private static final String SEARCH = "query($q:String){Page(perPage:25){media(search:$q,type:ANIME){id title{romaji english native} synonyms format}}}";
	private static final String MEDIA = "query($id:Int,$page:Int){Media(id:$id,type:ANIME){id title{romaji english native} synonyms format status episodes duration averageScore genres startDate{year month day} nextAiringEpisode{episode} streamingEpisodes{title} airingSchedule(page:$page,perPage:50){pageInfo{hasNextPage} nodes{episode airingAt}}}}";

	// at most 1000 air dates, so that the longest anime need 20 requests
	private static final int MAX_SCHEDULE_PAGES = 20;

	@Override
	public String getIdentifier() {
		return "AniList";
	}

	@Override
	public Icon getIcon() {
		return ResourceManager.getIcon("search.anilist");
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
		Map<String, Object> variables = new LinkedHashMap<String, Object>();
		variables.put("q", query);

		Object response = request(SEARCH, variables);

		return streamJsonObjects(getMap(getMap(response, "data"), "Page"), "media").filter(it -> !"MUSIC".equals(getString(it, "format"))).map(it -> {
			List<String> names = getNames(it, locale);
			return new SearchResult(getInteger(it, "id"), names.get(0), names.subList(1, names.size()));
		}).collect(toList());
	}

	@Override
	protected SeriesData fetchSeriesData(SearchResult anime, SortOrder sortOrder, Locale locale) throws Exception {
		Map<?, ?> media = requestMedia(anime.getId(), 1);
		if (media.isEmpty()) {
			throw new IllegalArgumentException(String.format("%s has no anime %d", getName(), anime.getId()));
		}

		List<String> names = getNames(media, locale);

		SeriesInfo seriesInfo = new SeriesInfo(this, sortOrder, locale, anime.getId(), SeriesInfo.TYPE_ANIME);
		seriesInfo.setName(names.get(0));
		seriesInfo.setAliasNames(names.subList(1, names.size()).toArray(new String[0]));
		seriesInfo.setStartDate(getDate(getMap(media, "startDate")));
		seriesInfo.setRuntime(getInteger(media, "duration"));
		seriesInfo.setStatus(getStatus(getString(media, "status")));
		seriesInfo.setGenres(Stream.of(getArray(media, "genres")).map(Objects::toString).collect(toList()));

		Integer score = getInteger(media, "averageScore");
		if (score != null) {
			seriesInfo.setRating(score / 10d);
		}

		return new SeriesData(seriesInfo, getEpisodes(media, seriesInfo, anime.getId()));
	}

	protected List<Episode> getEpisodes(Map<?, ?> media, SeriesInfo seriesInfo, int id) throws Exception {
		// titles of the episodes that a streaming service lists, e.g. Episode 5 - Ballad of Fallen Angels
		Map<Integer, String> titles = new TreeMap<Integer, String>();
		streamJsonObjects(media, "streamingEpisodes").map(it -> getString(it, "title")).filter(Objects::nonNull).forEach(it -> {
			Matcher m = STREAMING_EPISODE.matcher(it);
			if (m.matches() && !m.group(2).isBlank()) {
				titles.putIfAbsent(Integer.parseInt(m.group(1)), m.group(2).trim());
			}
		});

		// air dates
		Map<Integer, SimpleDate> airdates = new TreeMap<Integer, SimpleDate>();
		Map<?, ?> schedule = getMap(media, "airingSchedule");
		long now = System.currentTimeMillis() / 1000;

		for (int page = 1; schedule != null; page++) {
			streamJsonObjects(schedule, "nodes").forEach(it -> {
				Integer episode = getInteger(it, "episode");
				Double airingAt = getDouble(it, "airingAt");
				if (episode != null && airingAt != null && airingAt <= now) {
					airdates.putIfAbsent(episode, new SimpleDate(airingAt.longValue() * 1000));
				}
			});

			if (!Boolean.TRUE.equals(getMap(schedule, "pageInfo").get("hasNextPage")) || page >= MAX_SCHEDULE_PAGES) {
				break;
			}

			Map<?, ?> next = requestMedia(id, page + 1);
			schedule = next.isEmpty() ? null : getMap(next, "airingSchedule");
		}

		// number of episodes: known for anime that have ended, otherwise up to the episode that has aired last
		Integer count = getInteger(media, "episodes");
		if (count == null) {
			Integer next = getInteger(getMap(media, "nextAiringEpisode"), "episode");
			count = next != null ? next - 1 : 0;
			count = Stream.concat(titles.keySet().stream(), airdates.keySet().stream()).reduce(count, Math::max);
		}

		// the first episode airs on the day the anime starts
		if (seriesInfo.getStartDate() != null) {
			airdates.putIfAbsent(1, seriesInfo.getStartDate());
		}

		boolean movie = "MOVIE".equals(getString(media, "format")) && count == 1;

		List<Episode> episodes = new ArrayList<Episode>(count);
		for (int i = 1; i <= count; i++) {
			String title = titles.getOrDefault(i, movie ? "Complete Movie" : "Episode " + i);
			episodes.add(new Episode(seriesInfo.getName(), null, i, title, i, null, airdates.get(i), null, new SeriesInfo(seriesInfo), seriesInfo.getRuntime()));
		}
		return episodes;
	}

	private static final Pattern STREAMING_EPISODE = Pattern.compile("(?:Episode|Ep\\.?)\\s*(\\d+)\\s*[-:]\\s*(.*)", Pattern.CASE_INSENSITIVE);

	/**
	 * Name in the given language first: the English title, the Japanese title in Japanese, or else the Japanese title in Latin letters
	 */
	protected static List<String> getNames(Map<?, ?> media, Locale locale) {
		Map<?, ?> title = getMap(media, "title");
		String romaji = getString(title, "romaji");
		String english = getString(title, "english");
		String japanese = getString(title, "native");

		Set<String> names = new LinkedHashSet<String>();
		String language = locale == null ? "" : locale.getLanguage();

		if (language.equals("ja")) {
			names.add(japanese);
		} else if (language.equals("en")) {
			names.add(english);
		}

		Stream.of(romaji, english, japanese).forEach(names::add);
		Stream.of(getArray(media, "synonyms")).map(Objects::toString).forEach(names::add);

		names.removeIf(it -> it == null || it.isBlank());
		if (names.isEmpty()) {
			names.add(String.valueOf(getInteger(media, "id")));
		}
		return new ArrayList<String>(names);
	}

	protected static SimpleDate getDate(Map<?, ?> date) {
		Integer year = getInteger(date, "year");
		Integer month = getInteger(date, "month");
		Integer day = getInteger(date, "day");
		return year == null ? null : new SimpleDate(year, month == null ? 1 : month, day == null ? 1 : day);
	}

	protected static String getStatus(String status) {
		if (status == null) {
			return null;
		}
		switch (status) {
		case "FINISHED":
			return "Ended";
		case "CANCELLED":
			return "Cancelled";
		case "RELEASING":
		case "HIATUS":
			return "Continuing";
		default:
			return "Upcoming";
		}
	}

	protected Map<?, ?> requestMedia(int id, int page) throws Exception {
		Map<String, Object> variables = new LinkedHashMap<String, Object>();
		variables.put("id", id);
		variables.put("page", page);
		return getMap(getMap(request(MEDIA, variables), "data"), "Media");
	}

	protected Object request(String query, Map<String, Object> variables) throws Exception {
		Map<String, Object> body = new LinkedHashMap<String, Object>();
		body.put("query", query);
		body.put("variables", variables);

		Map<String, String> headers = new LinkedHashMap<String, String>();
		headers.put("Accept", "application/json");

		REQUEST_LIMIT.acquirePermit();
		return readJson(UTF_8.decode(WebRequest.post(getEndpoint(), JsonOutput.toJson(body).getBytes(UTF_8), "application/json", headers)));
	}

	protected URL getEndpoint() throws Exception {
		return new URL("https://graphql.anilist.co");
	}

	@Override
	public URI getEpisodeListLink(SearchResult searchResult) {
		return URI.create("https://anilist.co/anime/" + searchResult.getId());
	}

}

package dev.davamu.filebotpro.web;

import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.util.JsonUtilities.*;
import static java.nio.charset.StandardCharsets.*;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

import groovy.json.JsonOutput;

/**
 * Trakt: sign in and add movies and episodes to the collection of the user.
 *
 * The user signs in with a code: the application shows a short code and an address, the user enters the code there, and the application asks until the code has
 * been accepted. That needs no browser of its own and no secret, only the client id of the application. Sessions last a week and are renewed with a token
 * that can be used once.
 */
public class TraktClient {

	public static final String AUTH = "https://auth.trakt.tv";
	public static final String API = "https://api.trakt.tv";

	// as registered for the application: sessions are renewed with the same value
	public static final String REDIRECT_URI = "urn:ietf:wg:oauth:2.0:oob";

	private final String clientId;
	private final String userAgent;
	private final String auth;
	private final String api;

	public TraktClient(String clientId, String userAgent) {
		this(clientId, userAgent, AUTH, API);
	}

	TraktClient(String clientId, String userAgent, String auth, String api) {
		this.clientId = clientId;
		this.userAgent = userAgent;
		this.auth = auth;
		this.api = api;
	}

	public boolean hasClientId() {
		return clientId != null && !clientId.isBlank();
	}

	/**
	 * A code for the user to enter at the given address
	 */
	public static class DeviceCode {

		public final String deviceCode;
		public final String userCode;
		public final String verificationUrl;
		public final int expiresIn; // seconds
		public final int interval; // seconds between two questions

		DeviceCode(String deviceCode, String userCode, String verificationUrl, int expiresIn, int interval) {
			this.deviceCode = deviceCode;
			this.userCode = userCode;
			this.verificationUrl = verificationUrl;
			this.expiresIn = expiresIn;
			this.interval = interval;
		}
	}

	/**
	 * A session of the user
	 */
	public static class Token {

		public final String accessToken;
		public final String refreshToken;
		public final long expires; // milliseconds since 1970

		public Token(String accessToken, String refreshToken, long expires) {
			this.accessToken = accessToken;
			this.refreshToken = refreshToken;
			this.expires = expires;
		}

		public boolean isExpired() {
			// renew a day early, so that a run that starts now does not fail halfway
			return System.currentTimeMillis() > expires - Duration.ofDays(1).toMillis();
		}
	}

	public static class TraktException extends IOException {

		private final int status;

		public TraktException(int status, String message) {
			super(message);
			this.status = status;
		}

		public int getStatus() {
			return status;
		}
	}

	public DeviceCode requestDeviceCode() throws IOException, InterruptedException {
		Map<String, Object> body = new LinkedHashMap<String, Object>();
		body.put("client_id", requireClientId());

		Response response = send(auth + "/oauth/device/code", body, null);
		if (response.status != 200) {
			throw new TraktException(response.status, "Trakt did not give a code: " + response.describe());
		}

		Integer expires = getInteger(response.json, "expires_in");
		Integer interval = getInteger(response.json, "interval");
		return new DeviceCode(getString(response.json, "device_code"), getString(response.json, "user_code"), getString(response.json, "verification_url"), expires == null ? 600 : expires, interval == null ? 5 : interval);
	}

	/**
	 * Ask until the user has entered the code
	 *
	 * @param cancelled
	 *            true to stop asking
	 * @return the session, or null if cancelled
	 */
	public Token awaitToken(DeviceCode code, BooleanSupplier cancelled) throws IOException, InterruptedException {
		Map<String, Object> body = new LinkedHashMap<String, Object>();
		body.put("code", code.deviceCode);
		body.put("client_id", requireClientId());

		long deadline = System.currentTimeMillis() + code.expiresIn * 1000L;
		long interval = code.interval * 1000L;

		while (System.currentTimeMillis() < deadline) {
			if (cancelled.getAsBoolean()) {
				return null;
			}

			Response response = send(auth + "/oauth/device/token", body, null);
			switch (response.status) {
			case 200:
				return getToken(response.json);
			case 400:
				break; // not entered yet
			case 429:
				interval += 1000; // asking too often
				break;
			case 418:
				throw new TraktException(418, "The code was denied");
			case 410:
				throw new TraktException(410, "The code has expired");
			case 409:
				throw new TraktException(409, "The code has been used already");
			case 404:
				throw new TraktException(404, "Trakt does not know the code");
			default:
				throw new TraktException(response.status, "Trakt sign in failed: " + response.describe());
			}

			// in short steps, so that cancelling does not have to wait
			for (long waited = 0; waited < interval && !cancelled.getAsBoolean(); waited += 100) {
				Thread.sleep(Math.min(100, interval));
			}
		}

		throw new TraktException(410, "The code has expired");
	}

	/**
	 * A new session for one that is about to end. The token that renews a session works once: store the new one.
	 */
	public Token refresh(Token token) throws IOException, InterruptedException {
		Map<String, Object> body = new LinkedHashMap<String, Object>();
		body.put("refresh_token", token.refreshToken);
		body.put("client_id", requireClientId());
		body.put("redirect_uri", REDIRECT_URI);
		body.put("grant_type", "refresh_token");

		Response response = send(auth + "/oauth/token", body, null);
		if (response.status != 200) {
			throw new TraktException(response.status, "The Trakt session could not be renewed (" + response.describe() + "): sign in again");
		}
		return getToken(response.json);
	}

	public void revoke(Token token) throws IOException, InterruptedException {
		Map<String, Object> body = new LinkedHashMap<String, Object>();
		body.put("token", token.accessToken);
		body.put("client_id", requireClientId());

		send(auth + "/oauth/revoke", body, null);
	}

	private static Token getToken(Object json) throws IOException {
		String access = getString(json, "access_token");
		String refresh = getString(json, "refresh_token");
		if (access == null || refresh == null) {
			throw new TraktException(200, "Trakt answered without a session");
		}

		Integer created = getInteger(json, "created_at");
		Integer expires = getInteger(json, "expires_in");
		long start = created == null ? System.currentTimeMillis() : created * 1000L;
		return new Token(access, refresh, start + (expires == null ? Duration.ofDays(7).toSeconds() : expires) * 1000L);
	}

	/**
	 * @return the name of the user that is signed in
	 */
	public String getUsername(Token token) throws IOException, InterruptedException {
		Response response = send(api + "/users/settings", null, token);
		if (response.status != 200) {
			throw new TraktException(response.status, "Trakt did not say who is signed in: " + response.describe());
		}
		return getString(getMap(response.json, "user"), "username");
	}

	/**
	 * What has been added to the collection
	 */
	public static class Result {

		public int addedMovies, addedEpisodes, existingMovies, existingEpisodes, updatedMovies, updatedEpisodes, notFound;

		// matches that Trakt cannot take (e.g. anime without season numbers)
		public int skipped;

		public String describe() {
			List<String> parts = new ArrayList<String>();
			parts.add(String.format("%d %s and %d %s added", addedMovies, addedMovies == 1 ? "movie" : "movies", addedEpisodes, addedEpisodes == 1 ? "episode" : "episodes"));
			if (existingMovies + existingEpisodes + updatedMovies + updatedEpisodes > 0) {
				parts.add(String.format("%d already there", existingMovies + existingEpisodes + updatedMovies + updatedEpisodes));
			}
			if (notFound > 0) {
				parts.add(String.format("%d not found", notFound));
			}
			if (skipped > 0) {
				parts.add(String.format("%d without the ids that Trakt needs", skipped));
			}
			return String.join(", ", parts);
		}
	}

	/**
	 * @param matches
	 *            Movie and Episode objects, anything else is skipped
	 */
	public Result addToCollection(Token token, Collection<?> matches) throws IOException, InterruptedException {
		Result result = new Result();
		Map<String, Object> body = getCollection(matches, result);

		if (body.isEmpty()) {
			return result;
		}

		Response response = send(api + "/sync/collection", body, token);
		if (response.status != 201 && response.status != 200) {
			throw new TraktException(response.status, "Trakt did not take the collection: " + response.describe());
		}

		Map<?, ?> added = getMap(response.json, "added");
		Map<?, ?> existing = getMap(response.json, "existing");
		Map<?, ?> updated = getMap(response.json, "updated");
		Map<?, ?> missing = getMap(response.json, "not_found");

		result.addedMovies = count(added, "movies");
		result.addedEpisodes = count(added, "episodes");
		result.existingMovies = count(existing, "movies");
		result.existingEpisodes = count(existing, "episodes");
		result.updatedMovies = count(updated, "movies");
		result.updatedEpisodes = count(updated, "episodes");

		for (String kind : new String[] { "movies", "shows", "seasons", "episodes" }) {
			result.notFound += getArray(missing, kind).length;
		}
		return result;
	}

	private static int count(Map<?, ?> counts, String key) {
		Integer n = getInteger(counts, key);
		return n == null ? 0 : n;
	}

	/**
	 * Movies by their TheMovieDB or IMDb id, and episodes by series, season and number. Episodes need a series from TheTVDB or TheMovieDB and a season number;
	 * what has neither is counted as skipped.
	 */
	static Map<String, Object> getCollection(Collection<?> matches, Result result) {
		List<Object> movies = new ArrayList<Object>();
		Map<String, Map<String, Object>> shows = new LinkedHashMap<String, Map<String, Object>>();

		for (Object match : matches) {
			if (match instanceof Movie) {
				Movie movie = (Movie) match;
				Map<String, Object> ids = new LinkedHashMap<String, Object>();
				if (movie.getTmdbId() > 0) {
					ids.put("tmdb", movie.getTmdbId());
				}
				if (movie.getImdbId() > 0) {
					ids.put("imdb", String.format("tt%07d", movie.getImdbId()));
				}
				if (ids.isEmpty()) {
					result.skipped++;
					continue;
				}

				Map<String, Object> item = new LinkedHashMap<String, Object>();
				item.put("ids", ids);
				item.put("title", movie.getName());
				if (movie.getYear() > 0) {
					item.put("year", movie.getYear());
				}
				item.put("media_type", "digital");
				movies.add(item);
			} else if (match instanceof Episode) {
				List<Episode> episodes = match instanceof MultiEpisode ? List.of(((MultiEpisode) match).getEpisodes()) : List.of((Episode) match);
				for (Episode episode : episodes) {
					if (!addEpisode(shows, episode)) {
						result.skipped++;
					}
				}
			} else if (match != null) {
				result.skipped++;
			}
		}

		Map<String, Object> body = new LinkedHashMap<String, Object>();
		if (!movies.isEmpty()) {
			body.put("movies", movies);
		}
		if (!shows.isEmpty()) {
			body.put("shows", new ArrayList<Object>(shows.values()));
		}
		return body;
	}

	@SuppressWarnings("unchecked")
	private static boolean addEpisode(Map<String, Map<String, Object>> shows, Episode episode) {
		SeriesInfo series = episode.getSeriesInfo();
		if (series == null || series.getId() == null || series.getDatabase() == null) {
			return false;
		}

		// the id of the series, as the database of the match knows it
		String database = series.getDatabase();
		String idName = database.equalsIgnoreCase("TheTVDB") ? "tvdb" : database.toLowerCase().startsWith("themoviedb") ? "tmdb" : null;

		// specials are season 0
		Integer season = episode.getSpecial() != null ? Integer.valueOf(0) : episode.getSeason();
		Integer number = episode.getSpecial() != null ? episode.getSpecial() : episode.getEpisode();

		if (idName == null || season == null || number == null) {
			return false;
		}

		Map<String, Object> show = shows.computeIfAbsent(idName + ":" + series.getId(), key -> {
			Map<String, Object> ids = new LinkedHashMap<String, Object>();
			ids.put(idName, series.getId());

			Map<String, Object> item = new LinkedHashMap<String, Object>();
			item.put("ids", ids);
			item.put("title", series.getName());
			item.put("seasons", new ArrayList<Object>());
			return item;
		});

		List<Object> seasons = (List<Object>) show.get("seasons");
		Map<String, Object> seasonItem = null;
		for (Object it : seasons) {
			if (season.equals(((Map<String, Object>) it).get("number"))) {
				seasonItem = (Map<String, Object>) it;
			}
		}
		if (seasonItem == null) {
			seasonItem = new LinkedHashMap<String, Object>();
			seasonItem.put("number", season);
			seasonItem.put("episodes", new ArrayList<Object>());
			seasons.add(seasonItem);
		}

		Map<String, Object> episodeItem = new LinkedHashMap<String, Object>();
		episodeItem.put("number", number);
		episodeItem.put("media_type", "digital");
		((List<Object>) seasonItem.get("episodes")).add(episodeItem);
		return true;
	}

	private String requireClientId() {
		return ApiKeys.require("Trakt", "trakt.id", clientId);
	}

	private static class Response {

		final int status;
		final Object json;
		final String text;

		Response(int status, String text) {
			this.status = status;
			this.text = text == null ? "" : text;

			Object parsed = null;
			try {
				parsed = this.text.isBlank() ? null : readJson(this.text);
			} catch (Exception e) {
				// an error page instead of JSON
			}
			this.json = parsed;
		}

		String describe() {
			String error = json == null ? null : getString(json, "error_description");
			if (error == null && json != null) {
				error = getString(json, "error");
			}
			return error != null ? status + " " + error : String.valueOf(status);
		}
	}

	/**
	 * @param body
	 *            sent as JSON with POST, or null for GET
	 * @param token
	 *            the session, for requests on behalf of the user
	 */
	private Response send(String url, Map<String, Object> body, Token token) throws IOException, InterruptedException {
		HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(60));
		request.header("Content-Type", "application/json");
		request.header("Accept", "application/json");
		request.header("User-Agent", userAgent);
		request.header("trakt-api-version", "2");
		request.header("trakt-api-key", requireClientId());

		if (token != null) {
			request.header("Authorization", "Bearer " + token.accessToken);
		}

		if (body != null) {
			request.POST(BodyPublishers.ofString(JsonOutput.toJson(body), UTF_8));
		} else {
			request.GET();
		}

		HttpResponse<String> response = HttpClients.get().send(request.build(), BodyHandlers.limiting(BodyHandlers.ofString(UTF_8), WebRequest.MAX_RESPONSE_BYTES));
		debug.finest(() -> String.format("[Trakt] %s %s => %d", body == null ? "GET" : "POST", URI.create(url).getPath(), response.statusCode()));
		return new Response(response.statusCode(), response.body());
	}

}

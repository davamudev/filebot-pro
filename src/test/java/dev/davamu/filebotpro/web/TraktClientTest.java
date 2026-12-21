package dev.davamu.filebotpro.web;

import static dev.davamu.filebotpro.util.JsonUtilities.*;
import static java.nio.charset.StandardCharsets.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import dev.davamu.filebotpro.web.TraktClient.DeviceCode;
import dev.davamu.filebotpro.web.TraktClient.Result;
import dev.davamu.filebotpro.web.TraktClient.Token;
import dev.davamu.filebotpro.web.TraktClient.TraktException;

/**
 * Trakt as the application talks to it, against a server on this computer that answers like Trakt
 */
public class TraktClientTest {

	private HttpServer server;
	private TraktClient trakt;

	// what the server has been asked: "METHOD path | header values | body"
	private final List<String> requests = new CopyOnWriteArrayList<String>();
	private final AtomicInteger polls = new AtomicInteger();

	private volatile int pollStatus = 200;
	private volatile int collectionStatus = 201;

	private static final String TOKEN = "{\"access_token\":\"access-1\",\"token_type\":\"bearer\",\"expires_in\":604800,\"refresh_token\":\"refresh-1\",\"scope\":\"public\",\"created_at\":1800000000}";

	@BeforeEach
	public void start() throws IOException {
		server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);

		server.createContext("/oauth/device/code", exchange -> respond(exchange, 200, "{\"device_code\":\"device-1\",\"user_code\":\"AB12CD34\",\"verification_url\":\"https://auth.trakt.tv/activate\",\"expires_in\":600,\"interval\":0}"));
		server.createContext("/oauth/device/token", exchange -> {
			// the user needs a moment to enter the code
			if (polls.incrementAndGet() < 3 && pollStatus == 200) {
				respond(exchange, 400, "");
			} else {
				respond(exchange, pollStatus, pollStatus == 200 ? TOKEN : "");
			}
		});
		server.createContext("/oauth/token", exchange -> respond(exchange, 200, TOKEN.replace("access-1", "access-2").replace("refresh-1", "refresh-2")));
		server.createContext("/oauth/revoke", exchange -> respond(exchange, 200, ""));
		server.createContext("/users/settings", exchange -> respond(exchange, 200, "{\"user\":{\"username\":\"sean\",\"name\":\"Sean\",\"ids\":{\"slug\":\"sean\"}},\"account\":{}}"));
		server.createContext("/sync/collection", exchange -> respond(exchange, collectionStatus, collectionStatus == 201 ? "{\"added\":{\"movies\":1,\"episodes\":2},\"updated\":{\"movies\":0,\"episodes\":1},\"existing\":{\"movies\":1,\"episodes\":0},\"not_found\":{\"movies\":[{\"ids\":{\"imdb\":\"tt0000111\"}}],\"shows\":[],\"seasons\":[],\"episodes\":[]}}" : "{\"error\":\"invalid_token\",\"error_description\":\"The access token expired\"}"));

		server.start();

		String address = "http://127.0.0.1:" + server.getAddress().getPort();
		trakt = new TraktClient("client-1", "FileBot Pro/test", address, address);
	}

	@AfterEach
	public void stop() {
		server.stop(0);
	}

	private void respond(HttpExchange exchange, int status, String body) throws IOException {
		String headers = exchange.getRequestHeaders().getFirst("trakt-api-key") + " " + exchange.getRequestHeaders().getFirst("trakt-api-version") + " " + exchange.getRequestHeaders().getFirst("Authorization") + " " + exchange.getRequestHeaders().getFirst("User-Agent");
		requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath() + " | " + headers + " | " + new String(exchange.getRequestBody().readAllBytes(), UTF_8));

		byte[] bytes = body.getBytes(UTF_8);
		exchange.getResponseHeaders().add("Content-Type", "application/json");
		exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
		if (bytes.length > 0) {
			exchange.getResponseBody().write(bytes);
		}
		exchange.close();
	}

	@Test
	public void signInWithACode() throws Exception {
		DeviceCode code = trakt.requestDeviceCode();

		assertEquals("AB12CD34", code.userCode);
		assertEquals("https://auth.trakt.tv/activate", code.verificationUrl);
		assertEquals(600, code.expiresIn);

		// only the client id is sent: there is no secret
		assertEquals("POST /oauth/device/code | client-1 2 null FileBot Pro/test | {\"client_id\":\"client-1\"}", requests.get(0));

		Token token = trakt.awaitToken(code, () -> false);

		assertEquals(3, polls.get());
		assertEquals("access-1", token.accessToken);
		assertEquals("refresh-1", token.refreshToken);
		assertEquals((1800000000L + 604800) * 1000, token.expires);
		assertEquals("POST /oauth/device/token | client-1 2 null FileBot Pro/test | {\"code\":\"device-1\",\"client_id\":\"client-1\"}", requests.get(1));

		assertEquals("sean", trakt.getUsername(token));
		assertEquals("GET /users/settings | client-1 2 Bearer access-1 FileBot Pro/test | ", requests.get(requests.size() - 1));
	}

	@Test
	public void codesThatAreDeniedExpiredOrCancelled() throws Exception {
		DeviceCode code = trakt.requestDeviceCode();

		pollStatus = 418;
		assertEquals("The code was denied", assertThrows(TraktException.class, () -> trakt.awaitToken(code, () -> false)).getMessage());

		pollStatus = 410;
		assertEquals("The code has expired", assertThrows(TraktException.class, () -> trakt.awaitToken(code, () -> false)).getMessage());

		pollStatus = 409;
		assertEquals(409, assertThrows(TraktException.class, () -> trakt.awaitToken(code, () -> false)).getStatus());

		// the user closes the window
		int asked = polls.get();
		assertNull(trakt.awaitToken(code, () -> true));
		assertEquals(asked, polls.get());

		// a code that is not valid for any time at all
		assertEquals("The code has expired", assertThrows(TraktException.class, () -> trakt.awaitToken(new DeviceCode("d", "u", "url", 0, 0), () -> false)).getMessage());
	}

	@Test
	public void sessionsAreRenewedWithTheTokenThatWorksOnce() throws Exception {
		Token renewed = trakt.refresh(new Token("access-1", "refresh-1", 0));

		assertEquals("access-2", renewed.accessToken);
		assertEquals("refresh-2", renewed.refreshToken);
		assertEquals("POST /oauth/token | client-1 2 null FileBot Pro/test | {\"refresh_token\":\"refresh-1\",\"client_id\":\"client-1\",\"redirect_uri\":\"urn:ietf:wg:oauth:2.0:oob\",\"grant_type\":\"refresh_token\"}", requests.get(0));

		assertTrue(new Token("a", "r", System.currentTimeMillis() + 3600_000).isExpired(), "renew a day early");
		assertFalse(new Token("a", "r", System.currentTimeMillis() + 3 * 24 * 3600_000L).isExpired());

		trakt.revoke(renewed);
		assertEquals("POST /oauth/revoke | client-1 2 null FileBot Pro/test | {\"token\":\"access-2\",\"client_id\":\"client-1\"}", requests.get(1));
	}

	private static Episode episode(String database, int seriesId, String series, Integer season, Integer number, Integer special) {
		SeriesInfo info = new SeriesInfo();
		info.setDatabase(database);
		info.setId(seriesId);
		info.setName(series);
		return new Episode(series, season, number, "Title", null, special, null, 1, info);
	}

	private static List<Object> matches() {
		List<Object> matches = new ArrayList<Object>();
		matches.add(new Movie("Avatar", new String[0], 2009, 499549, 19995, Locale.ENGLISH));
		matches.add(new Movie("Old Movie", 1950, 111));
		matches.add(new Movie("Unknown Movie", 2000));
		matches.add(episode("TheTVDB", 78874, "Firefly", 1, 1, null));
		matches.add(episode("TheTVDB", 78874, "Firefly", 1, 2, null));
		matches.add(episode("TheTVDB", 78874, "Firefly", null, null, 3));
		matches.add(episode("TheMovieDB::TV", 1437, "Firefly", 1, 5, null));
		matches.add(new MultiEpisode(episode("TheTVDB", 81189, "Breaking Bad", 2, 1, null), episode("TheTVDB", 81189, "Breaking Bad", 2, 2, null)));
		matches.add(episode("AniList", 1, "Cowboy Bebop", null, 5, null));
		matches.add(new AudioTrack("Queen", "Bohemian Rhapsody", "A Night at the Opera", "MusicBrainz"));
		return matches;
	}

	@Test
	public void moviesByIdAndEpisodesBySeriesSeasonAndNumber() {
		Result result = new Result();
		Map<String, Object> body = TraktClient.getCollection(matches(), result);

		assertEquals("{\"movies\":[{\"ids\":{\"tmdb\":19995,\"imdb\":\"tt0499549\"},\"title\":\"Avatar\",\"year\":2009,\"media_type\":\"digital\"},{\"ids\":{\"imdb\":\"tt0000111\"},\"title\":\"Old Movie\",\"year\":1950,\"media_type\":\"digital\"}]," //
				+ "\"shows\":[{\"ids\":{\"tvdb\":78874},\"title\":\"Firefly\",\"seasons\":[{\"number\":1,\"episodes\":[{\"number\":1,\"media_type\":\"digital\"},{\"number\":2,\"media_type\":\"digital\"}]},{\"number\":0,\"episodes\":[{\"number\":3,\"media_type\":\"digital\"}]}]}," //
				+ "{\"ids\":{\"tmdb\":1437},\"title\":\"Firefly\",\"seasons\":[{\"number\":1,\"episodes\":[{\"number\":5,\"media_type\":\"digital\"}]}]}," //
				+ "{\"ids\":{\"tvdb\":81189},\"title\":\"Breaking Bad\",\"seasons\":[{\"number\":2,\"episodes\":[{\"number\":1,\"media_type\":\"digital\"},{\"number\":2,\"media_type\":\"digital\"}]}]}]}", groovy.json.JsonOutput.toJson(body));

		// a movie without ids, an anime episode without a season and a song
		assertEquals(3, result.skipped);

		assertTrue(TraktClient.getCollection(List.of(), new Result()).isEmpty());
	}

	@Test
	public void theCollectionIsSentInOneRequest() throws Exception {
		Result result = trakt.addToCollection(new Token("access-1", "refresh-1", Long.MAX_VALUE), matches());

		assertEquals(1, requests.size());
		assertTrue(requests.get(0).startsWith("POST /sync/collection | client-1 2 Bearer access-1 FileBot Pro/test | {\"movies\":["), requests.get(0));

		assertEquals(1, result.addedMovies);
		assertEquals(2, result.addedEpisodes);
		assertEquals(1, result.notFound);
		assertEquals(3, result.skipped);
		assertEquals("1 movie and 2 episodes added, 2 already there, 1 not found, 3 without the ids that Trakt needs", result.describe());

		// nothing that Trakt could take: nothing is sent
		Result nothing = trakt.addToCollection(new Token("access-1", "refresh-1", Long.MAX_VALUE), List.of(new Movie("Unknown Movie", 2000)));
		assertEquals(1, requests.size());
		assertEquals(1, nothing.skipped);
	}

	@Test
	public void aSessionThatHasEndedSaysSo() {
		collectionStatus = 401;

		TraktException error = assertThrows(TraktException.class, () -> trakt.addToCollection(new Token("old", "refresh-1", Long.MAX_VALUE), matches()));
		assertEquals(401, error.getStatus());
		assertEquals("Trakt did not take the collection: 401 The access token expired", error.getMessage());
	}

	@Test
	public void withoutAClientIdNothingIsAsked() {
		TraktClient unknown = new TraktClient("", "test", "http://127.0.0.1:" + server.getAddress().getPort(), "http://127.0.0.1:" + server.getAddress().getPort());

		assertFalse(unknown.hasClientId());
		assertThrows(IllegalStateException.class, unknown::requestDeviceCode);
		assertTrue(requests.isEmpty());
	}

}

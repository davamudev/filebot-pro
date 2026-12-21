package dev.davamu.filebotpro.web;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

import dev.davamu.filebotpro.web.NameAssistant.Guess;
import dev.davamu.filebotpro.web.NameAssistant.Kind;
import dev.davamu.filebotpro.web.NameAssistant.Provider;
import groovy.json.JsonOutput;

/**
 * Answers of the file name assistant, from a local server that stands in for the providers
 */
public class NameAssistantTest {

	@Test
	public void readAnswer() {
		Guess movie = Guess.of(Map.of("kind", "movie", "title", " Terminator 2: Judgment Day ", "year", 1991, "season", 0, "episode", 0));
		assertEquals(Kind.movie, movie.kind());
		assertTrue(movie.isKnown());
		assertEquals("Terminator 2: Judgment Day 1991", movie.getQuery());

		// anything the model gets wrong counts as unknown
		assertFalse(Guess.of(Map.of("kind", "documentary", "title", "Something")).isKnown());
		assertFalse(Guess.of(Map.of("kind", "episode", "title", "")).isKnown());
		assertEquals(0, Guess.of(Map.of("kind", "episode", "title", "Lost", "year", -5)).year());
	}

	@Test
	public void cachedAnswer() {
		Guess episode = new Guess(Kind.episode, "Breaking\tBad", 2008, 1, 3);
		Guess read = Guess.decode(episode.encode());
		assertEquals(Kind.episode, read.kind());
		assertEquals("Breaking Bad", read.title());
		assertEquals(2008, read.year());
		assertEquals(3, read.episode());
	}

	@Test
	public void offWithoutSwitchOrKey() {
		System.clearProperty(NameAssistant.ENABLED);
		assertFalse(NameAssistant.isEnabled());
		assertTrue(NameAssistant.get().isEmpty());
		assertEquals(Provider.anthropic, Provider.forName("something else"));
		assertEquals(Provider.openai, Provider.forName("OpenAI"));
	}

	private static final String ANSWER = JsonOutput.toJson(Map.of("files", List.of( //
			Map.of("kind", "movie", "title", "Jurassic Park", "year", 1993, "season", 0, "episode", 0), //
			Map.of("kind", "unknown", "title", "", "year", 0, "season", 0, "episode", 0))));

	private static final List<File> FILES = List.of(new File("dinos/la.peli.de.los.dinos.1993.mkv"), new File("x/zzz.mkv"));

	/**
	 * A server that answers with the given status and body, one after the other, and keeps the key and body of each request
	 */
	private static HttpServer server(List<String> requests, String path, Object[]... responses) throws Exception {
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext(path, exchange -> {
			String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
			String auth = exchange.getRequestHeaders().getFirst("Authorization");
			String apiKey = exchange.getRequestHeaders().getFirst("x-api-key");
			requests.add((auth != null ? auth : "x-api-key " + apiKey) + " " + body);

			Object[] response = responses[Math.min(requests.size(), responses.length) - 1];
			byte[] bytes = JsonOutput.toJson(response[1]).getBytes(StandardCharsets.UTF_8);
			exchange.sendResponseHeaders((Integer) response[0], bytes.length);
			try (OutputStream out = exchange.getResponseBody()) {
				out.write(bytes);
			}
		});
		server.start();
		return server;
	}

	private static String url(HttpServer server, String path) {
		return "http://127.0.0.1:" + server.getAddress().getPort() + path;
	}

	@Test
	public void claude() throws Exception {
		List<String> requests = new ArrayList<String>();
		Map<String, Object> message = Map.of("stop_reason", "end_turn", "content", List.of(Map.of("type", "thinking", "thinking", ""), Map.of("type", "text", "text", ANSWER)));
		HttpServer server = server(requests, "/v1/messages", new Object[] { 200, message });
		try {
			NameAssistant assistant = new NameAssistant(Provider.anthropic, "key-a", "claude-haiku-5-5", url(server, ""), null, null);
			Map<File, Guess> guesses = assistant.identify(FILES);

			assertEquals(1, guesses.size());
			assertEquals("Jurassic Park 1993", guesses.get(FILES.get(0)).getQuery());
			assertTrue(requests.get(0).startsWith("x-api-key key-a "));
			assertTrue(requests.get(0).contains("\"json_schema\""));
			assertTrue(requests.get(0).contains("\"effort\":\"low\""));
			assertTrue(requests.get(0).contains("la.peli.de.los.dinos.1993.mkv   (folder: dinos)"));
		} finally {
			server.stop(0);
		}
	}

	@Test
	public void claudeDeclines() throws Exception {
		List<String> requests = new ArrayList<String>();
		HttpServer server = server(requests, "/v1/messages", new Object[] { 200, Map.of("stop_reason", "refusal", "content", List.of()) });
		try {
			assertTrue(new NameAssistant(Provider.anthropic, "key-a", "m", url(server, ""), null, null).identify(FILES).isEmpty());
		} finally {
			server.stop(0);
		}
	}

	@Test
	public void openAiCompatible() throws Exception {
		List<String> requests = new ArrayList<String>();
		Map<String, Object> completion = Map.of("choices", List.of(Map.of("message", Map.of("role", "assistant", "content", ANSWER))));
		HttpServer server = server(requests, "/v1/chat/completions", new Object[] { 200, completion });
		try {
			NameAssistant assistant = new NameAssistant(Provider.openai, "key-o", "some-model", url(server, "/v1"), "high", null);
			Map<File, Guess> guesses = assistant.identify(FILES);

			assertEquals(Kind.movie, guesses.get(FILES.get(0)).kind());
			assertTrue(requests.get(0).startsWith("Bearer key-o "));
			assertTrue(requests.get(0).contains("\"response_format\""));
			assertTrue(requests.get(0).contains("\"model\":\"some-model\""));
			assertTrue(requests.get(0).contains("\"reasoning_effort\":\"high\""));
		} finally {
			server.stop(0);
		}
	}

	@Test
	public void openAiCompatibleWithoutSchema() throws Exception {
		// a local server that rejects response_format, then answers with the JSON in a code block
		List<String> requests = new ArrayList<String>();
		Map<String, Object> error = Map.of("error", Map.of("message", "response_format is not supported"));
		Map<String, Object> completion = Map.of("choices", List.of(Map.of("message", Map.of("role", "assistant", "content", "```json\n" + ANSWER + "\n```"))));
		HttpServer server = server(requests, "/v1/chat/completions", new Object[] { 400, error }, new Object[] { 200, completion });
		try {
			NameAssistant assistant = new NameAssistant(Provider.openai, null, "llama3.2", url(server, "/v1/"), "low", null);
			Map<File, Guess> guesses = assistant.identify(FILES);

			assertEquals(2, requests.size());
			assertFalse(requests.get(1).contains("\"response_format\""));
			assertTrue(requests.get(0).contains("\"reasoning_effort\""));
			assertFalse(requests.get(1).contains("\"reasoning_effort\""), "the second try leaves out what the server may not know");
			assertTrue(requests.get(1).contains("Answer only with JSON"));
			assertTrue(requests.get(0).startsWith("x-api-key null "), "no key for a local server");
			assertEquals("Jurassic Park", guesses.get(FILES.get(0)).title());
		} finally {
			server.stop(0);
		}
	}

	@Test
	public void rejectedKey() throws Exception {
		List<String> requests = new ArrayList<String>();
		HttpServer server = server(requests, "/v1/chat/completions", new Object[] { 401, Map.of("error", Map.of("message", "bad key")) });
		try {
			NameAssistant assistant = new NameAssistant(Provider.openai, "key-o", "some-model", url(server, "/v1"), null, null);
			assertTrue(assistant.identify(FILES).isEmpty());

			// no more requests in this run after a rejected key
			assertTrue(assistant.identify(FILES).isEmpty());
			assertEquals(1, requests.size());
		} finally {
			server.stop(0);
		}
	}

}

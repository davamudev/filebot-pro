package dev.davamu.filebotpro.web;

import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.Settings.*;
import static dev.davamu.filebotpro.util.JsonUtilities.*;
import static java.nio.charset.StandardCharsets.*;

import java.io.File;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Level;

import dev.davamu.filebotpro.Cache;
import dev.davamu.filebotpro.CacheType;
import groovy.json.JsonOutput;

/**
 * Asks a Claude model what movie or episode a file is, for file names that the detection does not recognize. Off by default, and only with a personal key: the
 * names of the files and of their folder are sent to Anthropic. What it proposes is only a query: the online database still decides the match.
 */
public final class NameAssistant {

	public static final String ENABLED = "dev.davamu.filebotpro.assistant";
	public static final String MODEL = "dev.davamu.filebotpro.assistant.model";
	public static final String URL = "dev.davamu.filebotpro.assistant.url";

	/** name of the personal key in api-keys.properties (never embedded) */
	public static final String API_KEY = "anthropic";

	public static final String DEFAULT_MODEL = "claude-haiku-5-5";
	public static final String DEFAULT_URL = "https://api.anthropic.com";

	private static final String API_VERSION = "2026-10-21";

	// file names per request, and requests per run (a large folder of unknown files must not turn into hundreds of requests)
	private static final int BATCH_SIZE = 20;
	private static final int MAX_REQUESTS = 25;

	public enum Kind {
		movie, episode, unknown
	}

	/**
	 * What the model thinks a file is. Numbers are 0 when they are not known.
	 */
	public record Guess(Kind kind, String title, int year, int season, int episode) {

		public boolean isKnown() {
			return kind != Kind.unknown && title != null && !title.isBlank();
		}

		/**
		 * @return the title, with the year if it is known, as a search query
		 */
		public String getQuery() {
			return year > 0 ? title + " " + year : title;
		}

		String encode() {
			return String.join("\t", kind.name(), title == null ? "" : title.replace('\t', ' '), String.valueOf(year), String.valueOf(season), String.valueOf(episode));
		}

		static Guess decode(String value) {
			String[] f = value.split("\t", -1);
			return new Guess(Kind.valueOf(f[0]), f[1], Integer.parseInt(f[2]), Integer.parseInt(f[3]), Integer.parseInt(f[4]));
		}

		static Guess of(Map<?, ?> json) {
			Kind kind;
			try {
				kind = Kind.valueOf(getString(json, "kind"));
			} catch (Exception e) {
				kind = Kind.unknown;
			}
			String title = getString(json, "title");
			return new Guess(kind, title == null ? "" : title.trim(), number(json, "year"), number(json, "season"), number(json, "episode"));
		}

		private static int number(Map<?, ?> json, String key) {
			Integer n = getInteger(json, key);
			return n == null || n < 0 ? 0 : n;
		}
	}

	private static final String INSTRUCTIONS = """
			You identify movies and TV episodes from the names of video files, for a program that renames them. For each file \
			you get its name and the name of its folder. Release tags (resolution, codec, source, group) are noise. Give the \
			title as it is listed in TheMovieDB, in the original title or the common English title, without the year or season \
			in it. Use the folder name when the file name alone says too little. If a file is not a movie or an episode, or you \
			cannot tell which one it is, answer kind unknown with an empty title. Never invent a title you do not recognize.""";

	// the answer: one entry per file, in the order of the files
	private static final Map<String, Object> SCHEMA = Map.of( //
			"type", "object", //
			"properties", Map.of("files", Map.of("type", "array", "items", Map.of( //
					"type", "object", //
					"properties", Map.of( //
							"kind", Map.of("type", "string", "enum", List.of("movie", "episode", "unknown")), //
							"title", Map.of("type", "string", "description", "Title as listed in TheMovieDB, without release tags, empty if unknown"), //
							"year", Map.of("type", "integer", "description", "Year of the movie, or of the first season of the series, 0 if unknown"), //
							"season", Map.of("type", "integer", "description", "Season number, 0 if unknown or not an episode"), //
							"episode", Map.of("type", "integer", "description", "Episode number, 0 if unknown or not an episode")), //
					"required", List.of("kind", "title", "year", "season", "episode"), //
					"additionalProperties", false))), //
			"required", List.of("files"), //
			"additionalProperties", false);

	private static volatile NameAssistant instance;

	private final String key;
	private final String model;
	private final URI endpoint;
	private final Cache cache = Cache.getCache("assistant", CacheType.Persistent);
	private int requests = 0;
	private boolean failed = false;

	private NameAssistant(String key, String model, URI endpoint) {
		this.key = key;
		this.model = model;
		this.endpoint = endpoint;
	}

	/**
	 * @return true if the assistant is turned on and has a key
	 */
	public static boolean isEnabled() {
		return Boolean.parseBoolean(System.getProperty(ENABLED)) && getKey() != null;
	}

	private static String getKey() {
		String key = getApiKey(API_KEY);
		return key == null || key.isBlank() ? null : key.trim();
	}

	private static String getProperty(String name, String defaultValue) {
		String value = System.getProperty(name);
		return value == null || value.isBlank() ? defaultValue : value.trim();
	}

	/**
	 * @return the assistant, or nothing if it is off
	 */
	public static Optional<NameAssistant> get() {
		if (!isEnabled()) {
			return Optional.empty();
		}
		if (instance == null) {
			synchronized (NameAssistant.class) {
				if (instance == null) {
					String url = getProperty(URL, DEFAULT_URL).replaceAll("/+$", "");
					instance = new NameAssistant(getKey(), getProperty(MODEL, DEFAULT_MODEL), URI.create(url + "/v1/messages"));
				}
			}
		}
		return Optional.of(instance);
	}

	/**
	 * @return what each file is, in the order of the files; files the model cannot identify are left out
	 */
	public synchronized Map<File, Guess> identify(List<File> files) {
		Map<File, Guess> guesses = new LinkedHashMap<File, Guess>();
		List<File> unknown = new ArrayList<File>();

		for (File file : files) {
			Object cached = cache.get(key(file));
			if (cached instanceof String) {
				Guess guess = Guess.decode((String) cached);
				if (guess.isKnown()) {
					guesses.put(file, guess);
				}
			} else {
				unknown.add(file);
			}
		}

		for (int i = 0; i < unknown.size() && !failed && requests < MAX_REQUESTS; i += BATCH_SIZE) {
			List<File> batch = unknown.subList(i, Math.min(unknown.size(), i + BATCH_SIZE));
			List<Guess> answers = ask(batch);
			if (answers == null) {
				break;
			}
			for (int j = 0; j < batch.size() && j < answers.size(); j++) {
				Guess guess = answers.get(j);
				cache.put(key(batch.get(j)), guess.encode());
				if (guess.isKnown()) {
					guesses.put(batch.get(j), guess);
				}
			}
		}

		return guesses;
	}

	private static String key(File file) {
		File folder = file.getParentFile();
		return file.getName() + "/" + (folder == null ? "" : folder.getName());
	}

	/**
	 * @return the answers, or null if the assistant cannot be used in this run
	 */
	private List<Guess> ask(List<File> files) {
		StringBuilder prompt = new StringBuilder("Files:\n");
		for (int i = 0; i < files.size(); i++) {
			File folder = files.get(i).getParentFile();
			prompt.append(i + 1).append(". ").append(files.get(i).getName()).append("   (folder: ").append(folder == null ? "" : folder.getName()).append(")\n");
		}

		Map<String, Object> body = new LinkedHashMap<String, Object>();
		body.put("model", model);
		body.put("max_tokens", 4000);
		body.put("system", INSTRUCTIONS);
		body.put("messages", List.of(Map.of("role", "user", "content", prompt.toString())));
		body.put("output_config", Map.of("effort", "low", "format", Map.of("type", "json_schema", "schema", SCHEMA)));

		requests++;
		try {
			HttpResponse<String> response = send(JsonOutput.toJson(body));

			// one more try when the service is busy, after the time it asks for
			if (response.statusCode() == 429 || response.statusCode() == 529 || response.statusCode() >= 500) {
				long wait = response.headers().firstValueAsLong("retry-after").orElse(2);
				Thread.sleep(Math.min(10, Math.max(1, wait)) * 1000L);
				response = send(JsonOutput.toJson(body));
			}

			int status = response.statusCode();
			Object json = readJson(response.body());

			if (status == 401 || status == 403) {
				return fail("The Anthropic API key was not accepted: check the anthropic key in the API keys", response.body());
			}
			if (status == 429) {
				return fail("The Anthropic API asks to slow down: files that were not recognized are left as they are", response.body());
			}
			if (status != 200) {
				String message = getString(getMap(json, "error"), "message");
				return fail(String.format("The file name assistant failed (%d): %s", status, message == null ? "no answer" : message), response.body());
			}

			// a request that the model declines has no answer for these files
			if ("refusal".equals(getString(json, "stop_reason"))) {
				debug.fine("Assistant declined to answer");
				return List.of();
			}

			for (Map<?, ?> block : getMapArray(json, "content")) {
				if ("text".equals(getString(block, "type"))) {
					List<Guess> answers = new ArrayList<Guess>();
					for (Map<?, ?> file : getMapArray(readJson(getString(block, "text")), "files")) {
						answers.add(Guess.of(file));
					}
					debug.fine(() -> String.format("Assistant [%s]: %s", model, answers));
					return answers;
				}
			}
			return List.of();
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return null;
		} catch (Exception e) {
			return fail("The file name assistant could not reach the Anthropic API: " + e.getMessage(), e.toString());
		}
	}

	private HttpResponse<String> send(String json) throws Exception {
		HttpRequest request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(60)) //
				.header("Content-Type", "application/json") //
				.header("x-api-key", key) //
				.header("anthropic-version", API_VERSION) //
				.header("User-Agent", getApplicationName() + "/" + getApplicationVersion()) //
				.POST(BodyPublishers.ofString(json, UTF_8)) //
				.build();
		return HttpClients.get().send(request, BodyHandlers.limiting(BodyHandlers.ofString(UTF_8), WebRequest.MAX_RESPONSE_BYTES));
	}

	private List<Guess> fail(String message, String details) {
		// one message per run: later files go on without the assistant
		failed = true;
		log.warning(message);
		debug.log(Level.FINE, details);
		return null;
	}

}

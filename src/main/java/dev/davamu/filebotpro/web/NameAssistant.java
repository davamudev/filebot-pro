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
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Level;

import dev.davamu.filebotpro.Cache;
import dev.davamu.filebotpro.CacheType;
import groovy.json.JsonOutput;

/**
 * Asks a language model what movie or episode a file is, for file names that the detection does not recognize: Claude through the Anthropic API, or any model
 * behind an OpenAI compatible API (OpenAI, OpenRouter, Groq, Mistral, a local server such as Ollama or LM Studio). Off by default: the names of the files and
 * of their folder are sent to the provider. What it proposes is only a query: the online database still decides the match.
 */
public final class NameAssistant {

	public static final String ENABLED = "dev.davamu.filebotpro.assistant";
	public static final String PROVIDER = "dev.davamu.filebotpro.assistant.provider";
	public static final String MODEL = "dev.davamu.filebotpro.assistant.model";
	public static final String URL = "dev.davamu.filebotpro.assistant.url";
	public static final String EFFORT = "dev.davamu.filebotpro.assistant.effort";

	/**
	 * The two kinds of API, with the name of the personal key of each in api-keys.properties (never embedded)
	 */
	public enum Provider {

		anthropic("anthropic", "https://api.anthropic.com", "claude-haiku-5-5"),

		openai("openai", "https://api.openai.com/v1", null);

		public final String keyName;
		public final String defaultUrl;
		public final String defaultModel;

		Provider(String keyName, String defaultUrl, String defaultModel) {
			this.keyName = keyName;
			this.defaultUrl = defaultUrl;
			this.defaultModel = defaultModel;
		}

		public static Provider forName(String name) {
			try {
				return name == null || name.isBlank() ? anthropic : valueOf(name.trim().toLowerCase(Locale.ROOT));
			} catch (IllegalArgumentException e) {
				return anthropic;
			}
		}
	}

	private static final String ANTHROPIC_VERSION = "2026-10-21";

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
			try {
				Integer n = getInteger(json, key);
				return n == null || n < 0 ? 0 : n;
			} catch (Exception e) {
				return 0;
			}
		}
	}

	private static final String INSTRUCTIONS = """
			You identify movies and TV episodes from the names of video files, for a program that renames them. For each file \
			you get its name and the name of its folder. Release tags (resolution, codec, source, group) are noise. Give the \
			title as it is listed in TheMovieDB, in the original title or the common English title, without the year or season \
			in it. Use the folder name when the file name alone says too little. If a file is not a movie or an episode, or you \
			cannot tell which one it is, answer kind unknown with an empty title. Never invent a title you do not recognize.""";

	// for servers that cannot hold the answer to a schema: the same shape, in words
	private static final String JSON_INSTRUCTIONS = """
			Answer only with JSON, without any other text, in this shape: {"files": [{"kind": "movie", "title": "...", \
			"year": 0, "season": 0, "episode": 0}]}, one entry per file in the order of the files. kind is movie, episode or \
			unknown, and numbers are 0 when they are not known.""";

	// the answer: one entry per file, in the order of the files
	static final Map<String, Object> SCHEMA = Map.of( //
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

	private final Provider provider;
	private final String key;
	private final String model;
	private final URI endpoint;
	private final String effort;
	private final Cache cache;
	private int requests = 0;
	private boolean failed = false;

	NameAssistant(Provider provider, String key, String model, String url, String effort, Cache cache) {
		this.provider = provider;
		this.key = key;
		this.model = model;
		this.effort = effort == null || effort.isBlank() ? null : effort.trim().toLowerCase(Locale.ROOT);
		this.cache = cache;

		String base = url.replaceAll("/+$", "");
		this.endpoint = URI.create(provider == Provider.anthropic ? base + "/v1/messages" : base + "/chat/completions");
	}

	public static Provider getProvider() {
		return Provider.forName(System.getProperty(PROVIDER));
	}

	/**
	 * @return true if the assistant is turned on and has what it needs: a key for Claude; a model, and a key or the address of a local server, for an
	 *         OpenAI compatible API
	 */
	public static boolean isEnabled() {
		if (!Boolean.parseBoolean(System.getProperty(ENABLED))) {
			return false;
		}
		Provider provider = getProvider();
		if (provider == Provider.anthropic) {
			return getKey(provider) != null;
		}
		return getModel(provider) != null && (getKey(provider) != null || System.getProperty(URL) != null && !System.getProperty(URL).isBlank());
	}

	private static String getKey(Provider provider) {
		String key = getApiKey(provider.keyName);
		return key == null || key.isBlank() ? null : key.trim();
	}

	private static String getModel(Provider provider) {
		String model = System.getProperty(MODEL);
		return model == null || model.isBlank() ? provider.defaultModel : model.trim();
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
					Provider provider = getProvider();
					String url = System.getProperty(URL);
					instance = new NameAssistant(provider, getKey(provider), getModel(provider), url == null || url.isBlank() ? provider.defaultUrl : url.trim(), System.getProperty(EFFORT), Cache.getCache("assistant", CacheType.Persistent));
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
			Object cached = cache == null ? null : cache.get(key(file));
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
				if (cache != null) {
					cache.put(key(batch.get(j)), guess.encode());
				}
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

	static String prompt(List<File> files) {
		StringBuilder prompt = new StringBuilder("Files:\n");
		for (int i = 0; i < files.size(); i++) {
			File folder = files.get(i).getParentFile();
			prompt.append(i + 1).append(". ").append(files.get(i).getName()).append("   (folder: ").append(folder == null ? "" : folder.getName()).append(")\n");
		}
		return prompt.toString();
	}

	/**
	 * @return the answers, or null if the assistant cannot be used in this run
	 */
	private List<Guess> ask(List<File> files) {
		String prompt = prompt(files);
		requests++;

		try {
			HttpResponse<String> response = send(request(prompt, true));

			// a server that does not know schemas for the answer (or reasoning effort) gets the shape in words instead
			if (provider == Provider.openai && response.statusCode() == 400) {
				debug.fine("Assistant: answer without a schema: " + response.body());
				response = send(request(prompt, false));
			}

			int status = response.statusCode();
			if (status == 401 || status == 403) {
				return fail(String.format("The %s API key was not accepted: check the %s key in the API keys", getProviderName(), provider.keyName), response.body());
			}
			if (status == 429) {
				return fail(String.format("The %s API asks to slow down: files that were not recognized are left as they are", getProviderName()), response.body());
			}
			if (status != 200) {
				return fail(String.format("The file name assistant failed (%d): %s", status, getErrorMessage(response.body())), response.body());
			}

			List<Guess> answers = read(response.body());
			debug.fine(() -> String.format("Assistant [%s]: %s", model, answers));
			return answers;
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return null;
		} catch (Exception e) {
			return fail(String.format("The file name assistant could not reach the %s API: %s", getProviderName(), e.getMessage()), e.toString());
		}
	}

	private String getProviderName() {
		return provider == Provider.anthropic ? "Anthropic" : "OpenAI compatible";
	}

	private static String getErrorMessage(String body) {
		try {
			Object error = getMap(readJson(body), "error");
			String message = getString(error, "message");
			return message == null ? "no answer" : message;
		} catch (Exception e) {
			return "no answer";
		}
	}

	String request(String prompt, boolean schema) {
		Map<String, Object> body = new LinkedHashMap<String, Object>();
		body.put("model", model);

		if (provider == Provider.anthropic) {
			body.put("max_tokens", 4000);
			body.put("system", INSTRUCTIONS);
			body.put("messages", List.of(Map.of("role", "user", "content", prompt)));
			// naming a few files needs little thought: low effort unless another one is chosen
			body.put("output_config", Map.of("effort", effort == null ? "low" : effort, "format", Map.of("type", "json_schema", "schema", SCHEMA)));
		} else {
			body.put("messages", List.of(Map.of("role", "system", "content", schema ? INSTRUCTIONS : INSTRUCTIONS + "\n\n" + JSON_INSTRUCTIONS), Map.of("role", "user", "content", prompt)));
			if (schema) {
				body.put("response_format", Map.of("type", "json_schema", "json_schema", Map.of("name", "files", "strict", true, "schema", SCHEMA)));
				if (effort != null) {
					body.put("reasoning_effort", effort);
				}
			}
		}
		return JsonOutput.toJson(body);
	}

	/**
	 * @return the answers in a response of the API, or none if the model declined
	 */
	List<Guess> read(String body) {
		Object json = readJson(body);
		String text = null;

		if (provider == Provider.anthropic) {
			if ("refusal".equals(getString(json, "stop_reason"))) {
				return List.of();
			}
			for (Map<?, ?> block : getMapArray(json, "content")) {
				if ("text".equals(getString(block, "type"))) {
					text = getString(block, "text");
					break;
				}
			}
		} else {
			Map<?, ?> message = getMap(getFirstMap(json, "choices"), "message");
			if (getString(message, "refusal") != null) {
				return List.of();
			}
			text = getString(message, "content");
		}

		if (text == null || text.indexOf('{') < 0) {
			return List.of();
		}

		// models without a schema may wrap the JSON in text or a code block
		Object answer = readJson(text.substring(text.indexOf('{'), text.lastIndexOf('}') + 1));
		List<Guess> guesses = new ArrayList<Guess>();
		for (Map<?, ?> file : getMapArray(answer, "files")) {
			guesses.add(Guess.of(file));
		}
		return guesses;
	}

	private HttpResponse<String> send(String json) throws Exception {
		HttpRequest.Builder request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(120)) //
				.header("Content-Type", "application/json") //
				.header("User-Agent", getApplicationName() + "/" + getApplicationVersion()) //
				.POST(BodyPublishers.ofString(json, UTF_8));

		if (provider == Provider.anthropic) {
			request.header("x-api-key", key).header("anthropic-version", ANTHROPIC_VERSION);
		} else if (key != null) {
			request.header("Authorization", "Bearer " + key);
		}

		HttpResponse<String> response = HttpClients.get().send(request.build(), BodyHandlers.limiting(BodyHandlers.ofString(UTF_8), WebRequest.MAX_RESPONSE_BYTES));

		// one more try when the service is busy, after the time it asks for
		if (response.statusCode() == 429 || response.statusCode() == 529 || response.statusCode() >= 500) {
			long wait = response.headers().firstValueAsLong("retry-after").orElse(2);
			Thread.sleep(Math.min(10, Math.max(1, wait)) * 1000L);
			response = HttpClients.get().send(request.build(), BodyHandlers.limiting(BodyHandlers.ofString(UTF_8), WebRequest.MAX_RESPONSE_BYTES));
		}
		return response;
	}

	private List<Guess> fail(String message, String details) {
		// one message per run: later files go on without the assistant
		failed = true;
		log.warning(message);
		debug.log(Level.FINE, details);
		return null;
	}

}

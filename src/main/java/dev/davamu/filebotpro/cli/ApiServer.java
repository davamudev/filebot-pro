package dev.davamu.filebotpro.cli;

import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.Settings.*;
import static dev.davamu.filebotpro.util.JsonUtilities.*;
import static java.nio.charset.StandardCharsets.*;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.regex.Pattern;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import dev.davamu.filebotpro.ApplicationFolder;
import dev.davamu.filebotpro.ExitCode;
import dev.davamu.filebotpro.HistorySpooler;
import dev.davamu.filebotpro.RecycleBin;
import dev.davamu.filebotpro.StandardRenameAction;
import dev.davamu.filebotpro.format.PlainExpression;
import dev.davamu.filebotpro.media.ExistingFolders;
import dev.davamu.filebotpro.ui.rename.Preset;
import groovy.json.JsonOutput;
import groovy.json.JsonSlurper;

/**
 * A small HTTP API for other programs on this computer or network: they send rename jobs, ask how the jobs went, and Sonarr and Radarr can call it when they have
 * imported a file. Every request needs the token; jobs can rename files inside the folders of the server but cannot run scripts or commands, unless the server is
 * started with --def expressions=y, since expressions are code.
 *
 * <pre>
 * filebot-pro -serve --def port=8642
 * </pre>
 */
public class ApiServer implements Closeable {

	public static final int DEFAULT_PORT = 8642;
	public static final String TOKEN_FILE = "api-token.txt";
	public static final String TOKEN_VARIABLE = "FILEBOT_PRO_API_TOKEN";

	private static final int MAX_REQUEST_BYTES = 1024 * 1024;
	private static final int MAX_JOBS = 200;

	/**
	 * Runs the arguments of a job like the command line would
	 */
	public interface Runner {

		/**
		 * @return the result as a JSON document
		 */
		String run(List<String> arguments) throws Exception;

		/**
		 * @param operation
		 *            what a job has renamed, see {@link HistorySpooler#startSession()}
		 * @param keepCreatedFiles
		 *            true to leave the artwork, NFO files and subtitles alone that have been made for the files
		 */
		default String revert(String operation, boolean keepCreatedFiles) throws Exception {
			throw new UnsupportedOperationException();
		}
	}

	public static class Job {

		public final String id;
		public final long created = System.currentTimeMillis();
		public final List<String> arguments;

		private final List<String> log = new ArrayList<String>();

		private volatile String operation;
		private volatile String reverts;

		private volatile String status = "queued";
		private volatile long finished;
		private volatile String result;
		private volatile String error;

		Job(String id, List<String> arguments) {
			this.id = id;
			this.arguments = arguments;
		}

		public String getStatus() {
			return status;
		}

		void log(String message) {
			synchronized (log) {
				log.add(message);
			}
		}

		Map<String, Object> toMap(boolean details) {
			Map<String, Object> map = new LinkedHashMap<String, Object>();
			map.put("id", id);
			map.put("status", status);
			map.put("created", created);
			if (finished > 0) {
				map.put("finished", finished);
			}
			if (reverts != null) {
				map.put("reverts", reverts);
			}
			if (error != null) {
				map.put("error", error);
			}
			if (details) {
				map.put("arguments", arguments);
				synchronized (log) {
					map.put("log", new ArrayList<String>(log));
				}
				if (result != null) {
					// as it is, with the type of each match
					map.put("result", new JsonSlurper().parseText(result));
				}
			}
			return map;
		}
	}

	private final HttpServer server;
	private final byte[] token;
	private final Runner runner;
	private final AllowedFolders folders;
	private final boolean expressions;

	Supplier<Map<String, Preset>> presets = Preset::getStoredPresets;

	private final Map<String, Job> jobs = new ConcurrentHashMap<String, Job>();
	private final List<String> order = new CopyOnWriteArrayList<String>();
	private final AtomicLong counter = new AtomicLong();

	private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
		Thread thread = new Thread(r, "ApiServer-job");
		thread.setDaemon(true);
		return thread;
	});

	/**
	 * @param folders
	 *            folders that jobs may work in
	 * @param expressions
	 *            jobs may use any expression, i.e. run any code, instead of only the values and simple functions of {@link PlainExpression}
	 */
	public ApiServer(InetSocketAddress address, String token, AllowedFolders folders, boolean expressions, Runner runner) throws IOException {
		if (token == null || token.length() < 16) {
			throw new IllegalArgumentException("The token must have at least 16 characters");
		}

		this.token = token.getBytes(UTF_8);
		this.folders = folders;
		this.expressions = expressions;
		this.runner = runner;

		this.server = HttpServer.create(address, 0);
		this.server.setExecutor(Executors.newCachedThreadPool(r -> {
			Thread thread = new Thread(r, "ApiServer-request");
			thread.setDaemon(true);
			return thread;
		}));
		this.server.createContext("/", this::handle);
	}

	public void start() {
		server.start();
	}

	public int getPort() {
		return server.getAddress().getPort();
	}

	@Override
	public void close() {
		server.stop(0);
		worker.shutdownNow();
	}

	private void handle(HttpExchange exchange) throws IOException {
		try {
			if (!isAuthorized(exchange)) {
				exchange.getResponseHeaders().add("WWW-Authenticate", "Bearer");
				respond(exchange, 401, error("A valid token is required"));
				return;
			}

			String method = exchange.getRequestMethod();
			String path = exchange.getRequestURI().getPath().replaceAll("/+$", "");

			if (path.equals("/api/v1/status") && method.equals("GET")) {
				respond(exchange, 200, getStatus());
			} else if (path.equals("/api/v1/jobs") && method.equals("GET")) {
				List<Object> list = new ArrayList<Object>();
				for (int i = order.size() - 1; i >= 0; i--) {
					Job job = jobs.get(order.get(i));
					if (job != null) {
						list.add(job.toMap(false));
					}
				}
				respond(exchange, 200, Map.of("jobs", list));
			} else if (path.equals("/api/v1/jobs") && method.equals("POST")) {
				Job job = submit(getArguments(getRequest(readText(exchange), getQuery(exchange))));
				respond(exchange, 202, job.toMap(false));
			} else if (path.matches("/api/v1/jobs/[^/]+/revert") && method.equals("POST")) {
				Job job = jobs.get(path.split("/")[4]);
				if (job == null) {
					respond(exchange, 404, error("No such job"));
				} else if (job.reverts != null || job.status.equals("queued") || job.status.equals("running")) {
					respond(exchange, 409, error(job.reverts != null ? "This job has undone another one" : "The job has not finished yet"));
				} else {
					respond(exchange, 202, revert(job, getQuery(exchange)).toMap(false));
				}
			} else if (path.matches("/api/v1/jobs/[^/]+") && method.equals("GET")) {
				Job job = jobs.get(path.substring("/api/v1/jobs/".length()));
				if (job == null) {
					respond(exchange, 404, error("No such job"));
				} else {
					respond(exchange, 200, job.toMap(true));
				}
			} else if (path.matches("/api/v1/webhook/(sonarr|radarr)") && method.equals("POST")) {
				respond(exchange, 200, webhook(parseJson(readBody(exchange)), getQuery(exchange)));
			} else if (path.matches("/api/v1/(status|jobs(/.*)?|webhook/(sonarr|radarr))")) {
				respond(exchange, 405, error("Method not allowed"));
			} else {
				respond(exchange, 404, error("Not found"));
			}
		} catch (IllegalArgumentException e) {
			respond(exchange, 400, error(e.getMessage()));
		} catch (Exception e) {
			debug.log(Level.WARNING, e, e::toString);
			respond(exchange, 500, error("Internal error"));
		} finally {
			exchange.close();
		}
	}

	/**
	 * The token as Authorization: Bearer, as X-Api-Key, or as the password of basic authentication (for programs that only offer a user name and password)
	 */
	private boolean isAuthorized(HttpExchange exchange) {
		List<String> candidates = new ArrayList<String>();

		String key = exchange.getRequestHeaders().getFirst("X-Api-Key");
		if (key != null) {
			candidates.add(key.trim());
		}

		String authorization = exchange.getRequestHeaders().getFirst("Authorization");
		if (authorization != null) {
			if (authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
				candidates.add(authorization.substring(7).trim());
			} else if (authorization.regionMatches(true, 0, "Basic ", 0, 6)) {
				try {
					String login = new String(Base64.getDecoder().decode(authorization.substring(6).trim()), UTF_8);
					candidates.add(login.substring(login.indexOf(':') + 1));
				} catch (IllegalArgumentException e) {
					// not base64
				}
			}
		}

		boolean authorized = false;
		for (String candidate : candidates) {
			authorized |= MessageDigest.isEqual(token, candidate.getBytes(UTF_8));
		}
		return authorized;
	}

	private Map<String, Object> getStatus() {
		Map<String, Integer> count = new LinkedHashMap<String, Integer>();
		for (String status : List.of("queued", "running", "done", "failed")) {
			count.put(status, 0);
		}
		jobs.values().forEach(job -> count.merge(job.status, 1, Integer::sum));

		Map<String, Object> status = new LinkedHashMap<String, Object>();
		status.put("application", getApplicationName());
		status.put("version", getApplicationVersion());
		status.put("jobs", count);
		return status;
	}

	private static final Pattern NAME = Pattern.compile("[A-Za-z][A-Za-z0-9:_.]*");
	private static final Pattern DEFINE = Pattern.compile("[A-Za-z][A-Za-z0-9_.]*");

	// request field -> command-line option that takes its value as it is
	private static final Map<String, String> VALUES = Map.of("format", "--format", "output", "--output", "query", "--q", "filter", "--filter", "mapper", "--mapper");

	// request field -> command-line option that takes a plain name (e.g. no closures)
	private static final Map<String, String> NAMES = Map.of("db", "--db", "action", "--action", "conflict", "--conflict", "order", "--order", "lang", "--lang");

	// the command line also takes programs and .groovy files as action
	private static final Map<String, List<String>> CHOICES = Map.of("action", StandardRenameAction.names(), "conflict", ConflictAction.names());

	/**
	 * The command-line arguments of a rename job. Only what is listed here can be asked for: no scripts and no commands, and no other code either unless the server
	 * allows expressions.
	 */
	List<String> getArguments(Map<?, ?> request) {
		List<String> arguments = new ArrayList<String>();
		arguments.add("-rename");

		// files and folders
		List<String> files = new ArrayList<String>();
		for (Object file : asArray(request.get("files"))) {
			files.add(String.valueOf(file));
		}
		if (request.get("path") instanceof String) {
			files.add((String) request.get("path"));
		}
		if (files.isEmpty()) {
			throw new IllegalArgumentException("files: no files");
		}
		for (String file : files) {
			arguments.add(checkPath("files", file));
		}

		request.forEach((k, v) -> {
			String name = String.valueOf(k);
			if (v == null || name.equals("files") || name.equals("path")) {
				return;
			}

			if (name.equals("preset")) {
				if (!(v instanceof String) || ((String) v).isBlank()) {
					throw new IllegalArgumentException(name + ": name expected");
				}
				// presets belong to the user who has started the server, so their formats may be any expression
				Preset preset = Preset.find(presets.get(), (String) v);
				if (preset.outputFolder != null && request.get("output") == null) {
					checkPath(name, preset.outputFolder);
				}
				arguments.add("--preset");
				arguments.add(preset.getName());
			} else if (VALUES.containsKey(name)) {
				if (!(v instanceof String) || ((String) v).isBlank()) {
					throw new IllegalArgumentException(name + ": text expected");
				}
				arguments.add(VALUES.get(name));
				arguments.add(name.equals("output") ? checkPath(name, (String) v) : name.equals("query") ? (String) v : checkExpression(name, (String) v));
			} else if (NAMES.containsKey(name)) {
				if (!(v instanceof String) || !NAME.matcher((String) v).matches()) {
					throw new IllegalArgumentException(name + ": name expected");
				}
				if (CHOICES.containsKey(name) && CHOICES.get(name).stream().noneMatch(((String) v)::equalsIgnoreCase)) {
					throw new IllegalArgumentException(name + ": " + v + " is not one of " + String.join(", ", CHOICES.get(name)).toLowerCase());
				}
				arguments.add(NAMES.get(name));
				arguments.add((String) v);
			} else if (name.equals("strict")) {
				if (Boolean.FALSE.equals(v)) {
					arguments.add("-non-strict");
				}
			} else if (name.equals("recursive")) {
				if (Boolean.TRUE.equals(v)) {
					arguments.add("-r");
				}
			} else if (name.equals("apply")) {
				List<String> features = new ArrayList<String>();
				for (Object feature : v instanceof String ? new Object[] { v } : asArray(v)) {
					// features by name only, e.g. chmod=644
					String f = String.valueOf(feature);
					if (!f.matches("[A-Za-z]+(=[A-Za-z0-9-]+)?") || !PostProcess.Feature.isName(f)) {
						throw new IllegalArgumentException("apply: " + f + " is not a feature");
					}
					features.add(f);
				}
				if (!features.isEmpty()) {
					arguments.add("--apply");
					arguments.addAll(features);
				}
			} else if (name.equals("def")) {
				if (!(v instanceof Map)) {
					throw new IllegalArgumentException(name + ": object expected");
				}
				List<String> defines = new ArrayList<String>();
				asMap(v).forEach((key, value) -> {
					if (!DEFINE.matcher(String.valueOf(key)).matches() || value == null) {
						throw new IllegalArgumentException("def: " + key + " is not a name");
					}
					// the command line reads such a value from a file
					if (String.valueOf(value).startsWith("@")) {
						throw new IllegalArgumentException("def: " + key + ": a value cannot start with @");
					}
					// files that are replaced only go where the owner of the server wants them
					if (String.valueOf(key).equals(RecycleBin.DEFINE)) {
						throw new IllegalArgumentException("def: " + key + " is only taken when the server is started");
					}
					defines.add(key + "=" + value);
				});
				if (!defines.isEmpty()) {
					arguments.add("--def");
					arguments.addAll(defines);
				}
			} else {
				throw new IllegalArgumentException(name + ": unknown field");
			}
		});

		return arguments;
	}

	/**
	 * A job as a JSON object, or as the fields of a form, which any program can send that is able to run curl. Options in the address are for both of them.
	 */
	private static Map<String, Object> getRequest(String body, Map<String, String> query) {
		Map<String, Object> request = getOptions(query);
		if (body.startsWith("{")) {
			parseJson(body).forEach((name, value) -> request.put(String.valueOf(name), value));
			return request;
		}

		// one field for each file
		List<String> files = new ArrayList<String>();
		Map<String, String> fields = new LinkedHashMap<String, String>();
		for (String field : body.split("&")) {
			parseQuery(field).forEach((name, value) -> {
				if (name.equals("path") || name.equals("files")) {
					files.add(value);
				} else if (fields.put(name, value) != null) {
					throw new IllegalArgumentException(name + ": only one value expected");
				}
			});
		}
		request.putAll(getOptions(fields));
		if (!files.isEmpty()) {
			request.remove("path");
			request.put("files", files.toArray());
		}
		return request;
	}

	private static Map<?, ?> parseJson(String body) {
		try {
			return asMap(readJson(body));
		} catch (Exception e) {
			debug.fine(e::toString);
			throw new IllegalArgumentException("JSON object expected");
		}
	}

	/**
	 * The fields of a request from values that are plain text, e.g. strict=false&amp;apply=artwork,nfo
	 */
	private static Map<String, Object> getOptions(Map<String, String> query) {
		Map<String, Object> request = new LinkedHashMap<String, Object>(query);
		for (String name : List.of("strict", "recursive")) {
			request.computeIfPresent(name, (k, v) -> {
				if (!v.equals("true") && !v.equals("false")) {
					throw new IllegalArgumentException(k + ": true or false expected");
				}
				return Boolean.valueOf((String) v);
			});
		}
		request.computeIfPresent("apply", (k, v) -> ((String) v).trim().split("[ ,]+"));
		return request;
	}

	/**
	 * Formats, filters and mappers are code: without --def expressions=y only the ones that put values together are taken, e.g. {plex.id} or {n} - {absolute.pad(3)}
	 */
	private String checkExpression(String name, String value) {
		if (expressions) {
			return value;
		}

		// the command line reads @format.txt and format.groovy from a file
		boolean file = value.startsWith("@") || value.endsWith(".groovy");
		if (file || !(name.equals("format") ? PlainExpression.isPlainFormat(value) : PlainExpression.isPlainExpression(value))) {
			throw new IllegalArgumentException(name + ": only values and simple functions such as {plex.id} or {n} - {absolute.pad(3)} are allowed (start the server with --def expressions=y to allow any expression): " + value);
		}
		return value;
	}

	/**
	 * Paths are absolute, so that they cannot be read as options, and inside the folders that the server was started for
	 */
	private String checkPath(String name, String path) {
		File file = new File(path);
		if (path.isBlank() || !file.isAbsolute() || path.startsWith("-") || path.startsWith("@")) {
			throw new IllegalArgumentException(name + ": absolute path expected: " + path);
		}

		if (!folders.contains(file)) {
			throw new IllegalArgumentException(name + ": not in a folder that this server works in: " + path);
		}
		return path;
	}

	/**
	 * Sonarr and Radarr call their webhook when they have imported a file ("On File Import"), Sonarr also when it has imported all files of a download ("On Import
	 * Complete"). The files are renamed with the options in the address of the webhook, e.g. /api/v1/webhook/sonarr?db=TheTVDB&amp;format={plex}&amp;output=/media
	 */
	Map<String, Object> webhook(Map<?, ?> payload, Map<String, String> query) {
		String event = String.valueOf(payload.get("eventType"));
		Map<String, Object> response = new LinkedHashMap<String, Object>();
		response.put("event", event);

		if (!event.equals("Download")) {
			// e.g. the Test button, or events that have no file yet
			response.put("status", "ignored");
			return response;
		}

		// Sonarr: series and episodeFile (episodeFiles if a download is complete), Radarr: movie and movieFile
		List<Map<?, ?>> imported = new ArrayList<Map<?, ?>>(List.of(asMapArray(payload.get("episodeFiles"))));
		if (imported.isEmpty()) {
			imported.add(payload.containsKey("episodeFile") ? getMap(payload, "episodeFile") : getMap(payload, "movieFile"));
		}
		String folder = payload.containsKey("series") ? getString(getMap(payload, "series"), "path") : getString(getMap(payload, "movie"), "folderPath");

		List<String> files = new ArrayList<String>();
		for (Map<?, ?> file : imported) {
			String path = getString(file, "path");
			if (path == null && folder != null && getString(file, "relativePath") != null) {
				path = new File(folder, getString(file, "relativePath")).getPath();
			}
			if (path != null) {
				files.add(path);
			}
		}
		if (files.isEmpty()) {
			throw new IllegalArgumentException("No file in the " + event + " event");
		}

		Map<String, Object> request = getOptions(query);
		request.put("files", files.toArray());
		request.remove("path");

		Job job = submit(getArguments(request));
		response.put("status", job.status);
		response.put("id", job.id);
		return response;
	}

	Job submit(List<String> arguments) {
		return submit(new Job(Long.toString(counter.incrementAndGet()), arguments), () -> runner.run(arguments));
	}

	/**
	 * Undo what the given job has renamed, as a job of its own
	 */
	private Job revert(Job job, Map<String, String> query) {
		String created = query.getOrDefault("created", "remove");
		if (!created.equals("keep") && !created.equals("remove")) {
			throw new IllegalArgumentException("created: keep or remove expected");
		}

		Job undo = new Job(Long.toString(counter.incrementAndGet()), List.of("-revert"));
		undo.reverts = job.id;
		return submit(undo, () -> runner.revert(job.operation, created.equals("keep")));
	}

	private Job submit(Job job, Callable<String> task) {
		jobs.put(job.id, job);
		order.add(job.id);
		while (order.size() > MAX_JOBS) {
			jobs.remove(order.remove(0));
		}

		worker.submit(() -> {
			job.status = "running";
			JobLogHandler.CURRENT.set(job);
			job.operation = HistorySpooler.getInstance().startSession();
			try {
				job.result = task.call();
				job.status = "done";
			} catch (Throwable e) {
				job.error = e.getMessage() != null ? e.getMessage() : e.toString();
				job.status = "failed";
			} finally {
				JobLogHandler.CURRENT.remove();
				job.finished = System.currentTimeMillis();
			}
		});
		return job;
	}

	public Job getJob(String id) {
		return jobs.get(id);
	}

	private static Map<String, String> getQuery(HttpExchange exchange) {
		String query = exchange.getRequestURI().getRawQuery();
		return parseQuery(query == null ? "" : query);
	}

	private static Map<String, String> parseQuery(String text) {
		Map<String, String> query = new LinkedHashMap<String, String>();
		for (String pair : text.split("&")) {
			int i = pair.indexOf('=');
			if (i > 0) {
				query.put(URLDecoder.decode(pair.substring(0, i), UTF_8), URLDecoder.decode(pair.substring(i + 1), UTF_8));
			}
		}
		return query;
	}

	private static String readText(HttpExchange exchange) throws IOException {
		try (InputStream in = exchange.getRequestBody()) {
			byte[] bytes = in.readNBytes(MAX_REQUEST_BYTES + 1);
			if (bytes.length > MAX_REQUEST_BYTES) {
				throw new IllegalArgumentException("Request too large");
			}
			return new String(bytes, UTF_8).trim();
		}
	}

	private static String readBody(HttpExchange exchange) throws IOException {
		String body = readText(exchange);
		if (!body.startsWith("{")) {
			throw new IllegalArgumentException("JSON object expected");
		}
		return body;
	}

	private static Map<String, Object> error(String message) {
		return Map.of("error", String.valueOf(message));
	}

	private static void respond(HttpExchange exchange, int status, Object body) throws IOException {
		byte[] bytes = JsonOutput.toJson(body).getBytes(UTF_8);
		exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
		exchange.getResponseHeaders().set("Cache-Control", "no-store");
		exchange.sendResponseHeaders(status, bytes.length);
		exchange.getResponseBody().write(bytes);
	}

	private static class JobLogHandler extends Handler {

		static final ThreadLocal<Job> CURRENT = new ThreadLocal<Job>();

		@Override
		public void publish(LogRecord record) {
			Job job = CURRENT.get();
			if (job != null && record.getMessage() != null && record.getLevel().intValue() >= Level.INFO.intValue()) {
				job.log(record.getMessage());
			}
		}

		@Override
		public void flush() {
		}

		@Override
		public void close() {
		}
	}

	static Runner createRunner(AllowedFolders folders, Map<String, String> services) {
		return new Runner() {

			@Override
			public String run(List<String> arguments) throws Exception {
				return runArguments(arguments, folders, services);
			}

			@Override
			public String revert(String operation, boolean keepCreatedFiles) throws Exception {
				CmdlineOperations cli = new CmdlineOperations();
				cli.setAllowedFolders(folders);
				cli.setKeepCreatedFiles(keepCreatedFiles);
				return report(new ArgumentBean(new String[] { "-revert" }), cli, () -> cli.revert(operation).size() > 0 ? ExitCode.SUCCESS : ExitCode.ERROR);
			}
		};
	}

	/**
	 * Run the arguments like the command line does, and report like -json
	 *
	 * @param services
	 *            servers and services for --apply refresh and --apply notify that the server has been started with, for the jobs that do not name their own
	 */
	static String runArguments(List<String> arguments, AllowedFolders folders, Map<String, String> services) throws Exception {
		ArgumentBean args = new ArgumentBean(arguments.toArray(new String[0]));

		// not as arguments, because anyone who can ask for a job sees its arguments
		services.forEach(args.defines::putIfAbsent);

		CmdlineOperations cli = new CmdlineOperations();
		cli.setAllowedFolders(folders);

		return report(args, cli, () -> {
			// most often a container that has the folder at another path
			List<File> files = args.getFiles(false);
			if (files.size() > 0 && files.stream().noneMatch(File::exists)) {
				throw new CmdlineException("File not found: " + files.get(0));
			}

			return new ArgumentProcessor().runCommand(cli, args);
		});
	}

	private static String report(ArgumentBean args, CmdlineOperations cli, Callable<Integer> command) throws Exception {
		int code;
		String error = null;
		try {
			code = command.call();
		} catch (CmdlineException e) {
			code = ExitCode.FAILURE;
			error = e.getMessage();
			log.warning(error);
		} catch (Exception e) {
			code = ExitCode.ERROR;
			error = e.getMessage() != null ? e.getMessage() : e.toString();
			log.log(Level.SEVERE, e, e::toString);
		}
		return JsonReport.toJson(args, cli, null, code, error);
	}

	/**
	 * The token from --def token, from the environment, or else from a file in the user data folder, which is written with a new token the first time
	 */
	static String getToken(Map<String, String> defines) throws IOException {
		String token = defines.get("token");
		if (token == null || token.isBlank()) {
			token = System.getenv(TOKEN_VARIABLE);
		}
		if (token != null && !token.isBlank()) {
			return token.trim();
		}

		File file = ApplicationFolder.AppData.resolve(TOKEN_FILE);
		if (file.isFile()) {
			token = Files.readString(file.toPath(), UTF_8).trim();
			if (token.length() >= 16) {
				return token;
			}
		}

		byte[] random = new byte[24];
		new SecureRandom().nextBytes(random);
		token = Base64.getUrlEncoder().withoutPadding().encodeToString(random);

		Files.writeString(file.toPath(), token + System.lineSeparator(), UTF_8);
		try {
			// only the user that runs the server needs it
			Files.setPosixFilePermissions(file.toPath(), java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
		} catch (UnsupportedOperationException | IOException e) {
			// not a POSIX file system
		}
		log.info(String.format("New API token written to %s", file));
		return token;
	}

	/**
	 * The folders of --def allow, separated by commas only since folders may have spaces in their names (e.g. TV Shows)
	 */
	static AllowedFolders getAllowedFolders(Map<String, String> defines) {
		List<File> folders = new ArrayList<File>();
		if (defines.containsKey("allow")) {
			for (String folder : defines.get("allow").split(",")) {
				if (!folder.isBlank()) {
					folders.add(new File(folder.trim()).getAbsoluteFile());
				}
			}
			// no folder would mean any folder
			if (folders.isEmpty()) {
				throw new CmdlineException("Invalid usage: --def allow needs one folder at least");
			}
		}
		for (File folder : folders) {
			if (!folder.isDirectory()) {
				log.warning(String.format("Folder not found: %s", folder));
			}
		}
		return new AllowedFolders(folders);
	}

	/**
	 * Serve until the process is stopped
	 */
	public static int serve(ArgumentBean args) throws Exception {
		Map<String, String> defines = args.defines;

		int port = defines.containsKey("port") ? Integer.parseInt(defines.get("port")) : DEFAULT_PORT;
		InetAddress bind = defines.containsKey("bind") ? InetAddress.getByName(defines.get("bind")) : InetAddress.getLoopbackAddress();

		AllowedFolders folders = getAllowedFolders(defines);

		// expressions are code, so whoever has the token could run anything
		boolean expressions = defines.containsKey("expressions") && defines.get("expressions").matches("(?i)y|yes|true|1");

		if (defines.containsKey(RecycleBin.DEFINE)) {
			System.setProperty(RecycleBin.PROPERTY, defines.get(RecycleBin.DEFINE));
		}

		// for the jobs that do not say it themselves, e.g. of webhooks
		if (defines.containsKey("rememberedChoices")) {
			System.setProperty("useRememberedChoices", String.valueOf(defines.get("rememberedChoices").matches("(?i)y|yes|true|1")));
		}

		if (defines.containsKey(ExistingFolders.DEFINE)) {
			System.setProperty(ExistingFolders.PROPERTY, defines.get(ExistingFolders.DEFINE));
		}

		Map<String, String> services = new LinkedHashMap<String, String>(defines);
		services.keySet().removeIf(it -> !LibraryRefresh.SERVERS.contains(it) && !Notifier.SERVICES.contains(it) && !it.equals(Notifier.NOTIFY_ON));
		try {
			Notifier.When.of(services);
		} catch (IllegalArgumentException e) {
			throw new CmdlineException("Invalid usage: " + e.getMessage());
		}

		log.addHandler(new JobLogHandler());

		ApiServer server = new ApiServer(new InetSocketAddress(bind, port), getToken(defines), folders, expressions, createRunner(folders, services));
		server.start();

		log.info(String.format("Listening on http://%s:%d/api/v1 (every request needs the token)", bind.getHostAddress(), server.getPort()));
		if (!bind.isLoopbackAddress()) {
			log.warning("The API is reachable from other computers: use it on networks you trust, the connection is not encrypted");
		}
		if (expressions) {
			log.warning("Jobs may use any expression: whoever has the token can run programs on this computer");
		}

		new CountDownLatch(1).await();
		return ExitCode.SUCCESS;
	}

}

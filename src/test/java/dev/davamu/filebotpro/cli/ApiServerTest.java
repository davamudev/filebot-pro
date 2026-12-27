package dev.davamu.filebotpro.cli;

import static dev.davamu.filebotpro.util.JsonUtilities.*;
import static java.nio.charset.StandardCharsets.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.sun.net.httpserver.HttpServer;

import dev.davamu.filebotpro.HistorySpooler;
import dev.davamu.filebotpro.ui.rename.Preset;

/**
 * Requests against the API on this computer, with jobs that only record their arguments
 */
public class ApiServerTest {

	private static final String TOKEN = "0123456789abcdef-test";

	@TempDir
	Path folder;

	private ApiServer server;
	private String video;
	private final List<List<String>> runs = new CopyOnWriteArrayList<List<String>>();
	private final HttpClient client = HttpClient.newHttpClient();

	@BeforeEach
	public void start() throws Exception {
		video = folder.resolve("in").resolve("Movie.mkv").toString();

		start(false);
	}

	private void start(boolean expressions) throws Exception {
		server = new ApiServer(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), TOKEN, new AllowedFolders(List.of(folder.toFile())), expressions, arguments -> {
			runs.add(arguments);
			if (arguments.contains("fail")) {
				throw new IllegalStateException("Failed to match files");
			}
			return "{\"exitCode\":0,\"files\":[]}";
		});
		server.start();
	}

	@AfterEach
	public void stop() {
		server.close();
	}

	private HttpResponse<String> send(String method, String path, String body, String... headers) throws Exception {
		HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.getPort() + path));
		request.method(method, body == null ? BodyPublishers.noBody() : BodyPublishers.ofString(body, UTF_8));
		for (int i = 0; i + 1 < headers.length; i += 2) {
			request.header(headers[i], headers[i + 1]);
		}
		return client.send(request.build(), BodyHandlers.ofString(UTF_8));
	}

	private HttpResponse<String> get(String path) throws Exception {
		return send("GET", path, null, "Authorization", "Bearer " + TOKEN);
	}

	private HttpResponse<String> post(String path, String body) throws Exception {
		return send("POST", path, body, "Authorization", "Bearer " + TOKEN);
	}

	private static String json(String path) {
		return '"' + path.replace("\\", "\\\\") + '"';
	}

	private Map<?, ?> awaitJob(String id) throws Exception {
		for (int i = 0; i < 100; i++) {
			Map<?, ?> job = asMap(readJson(get("/api/v1/jobs/" + id).body()));
			if (!"queued".equals(job.get("status")) && !"running".equals(job.get("status"))) {
				return job;
			}
			Thread.sleep(50);
		}
		throw new AssertionError("job " + id + " did not finish");
	}

	@Test
	public void everyRequestNeedsTheToken() throws Exception {
		assertEquals(401, send("GET", "/api/v1/status", null).statusCode());
		assertEquals(401, send("GET", "/api/v1/status", null, "Authorization", "Bearer wrong").statusCode());
		assertEquals(401, send("POST", "/api/v1/jobs", "{}", "X-Api-Key", TOKEN.substring(1)).statusCode());
		assertEquals(401, send("GET", "/nothing", null).statusCode());

		// as a bearer token, as a key, or as the password of basic authentication
		assertEquals(200, send("GET", "/api/v1/status", null, "Authorization", "Bearer " + TOKEN).statusCode());
		assertEquals(200, send("GET", "/api/v1/status", null, "X-Api-Key", TOKEN).statusCode());
		assertEquals(200, send("GET", "/api/v1/status", null, "Authorization", "Basic " + Base64.getEncoder().encodeToString(("sonarr:" + TOKEN).getBytes(UTF_8))).statusCode());

		assertTrue(runs.isEmpty());
	}

	@Test
	public void shortTokensAreRefused() {
		assertThrows(IllegalArgumentException.class, () -> new ApiServer(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), "short", new AllowedFolders(List.of()), false, a -> ""));
	}

	@Test
	public void jobsRunWithTheArgumentsOfTheCommandLine() throws Exception {
		String out = folder.resolve("out").toString();
		String body = "{\"files\":[" + json(video) + "],\"db\":\"TheMovieDB\",\"format\":\"{plex}\",\"output\":" + json(out) + ",\"action\":\"hardlink\",\"conflict\":\"skip\",\"lang\":\"es\",\"strict\":false,\"recursive\":true,\"apply\":[\"artwork\",\"chmod=644\"],\"def\":{\"animeDB\":\"AniList\"}}";

		HttpResponse<String> created = post("/api/v1/jobs", body);
		assertEquals(202, created.statusCode());
		String id = getString(readJson(created.body()), "id");

		Map<?, ?> job = awaitJob(id);
		assertEquals("done", job.get("status"));
		assertEquals(0, getInteger(getMap(job, "result"), "exitCode"));

		assertEquals(List.of("-rename", video, "--db", "TheMovieDB", "--format", "{plex}", "--output", out, "--action", "hardlink", "--conflict", "skip", "--lang", "es", "-non-strict", "-r", "--apply", "artwork", "chmod=644", "--def", "animeDB=AniList"), runs.get(0));

		// the arguments are read like the command line reads them
		ArgumentBean args = new ArgumentBean(runs.get(0).toArray(new String[0]));
		assertTrue(args.rename);
		assertNull(args.script);
		assertEquals("{plex}", args.format);
		assertEquals(Map.of("animeDB", "AniList"), args.defines);

		assertEquals(200, get("/api/v1/jobs").statusCode());
		assertEquals(1, getInteger(getMap(readJson(get("/api/v1/status").body()), "jobs"), "done"));
	}

	@Test
	public void presets() throws Exception {
		Preset preset = new Preset("TV Shows", null, null, null, null, null, null, null, null).withOutputFolder(folder.resolve("out").toString());
		Preset other = new Preset("Elsewhere", null, null, null, null, null, null, null, null).withOutputFolder(folder.resolveSibling("elsewhere").toString());
		server.presets = () -> Map.of("TV Shows", preset, "Elsewhere", other);

		awaitJob(getString(readJson(post("/api/v1/jobs", "{\"path\":" + json(video) + ",\"preset\":\"tv shows\",\"lang\":\"es\"}").body()), "id"));
		assertEquals(List.of("-rename", video, "--preset", "TV Shows", "--lang", "es"), runs.get(0));

		// a preset that is not there, and one with a folder that the server does not work in
		assertEquals(400, post("/api/v1/jobs", "{\"path\":" + json(video) + ",\"preset\":\"Movies\"}").statusCode());
		assertEquals(400, post("/api/v1/jobs", "{\"path\":" + json(video) + ",\"preset\":\"Elsewhere\"}").statusCode());
		assertEquals(400, post("/api/v1/jobs", "{\"path\":" + json(video) + ",\"def\":{\"trash\":\"delete\"}}").statusCode());

		// Sonarr
		String event = "{\"eventType\":\"Download\",\"series\":{\"path\":" + json(folder.toString()) + "},\"episodeFile\":{\"path\":" + json(video) + "}}";
		assertEquals(200, post("/api/v1/webhook/sonarr?preset=TV%20Shows", event).statusCode());
		assertEquals(400, post("/api/v1/webhook/sonarr?preset=Movies", event).statusCode());
	}

	@Test
	public void failedJobsSayWhy() throws Exception {
		String id = getString(readJson(post("/api/v1/jobs", "{\"path\":" + json(video) + ",\"query\":\"fail\"}").body()), "id");

		Map<?, ?> job = awaitJob(id);
		assertEquals("failed", job.get("status"));
		assertEquals("Failed to match files", job.get("error"));
	}

	@Test
	public void onlyRenameJobsCanBeAskedFor() throws Exception {
		String file = json(video);

		for (String body : new String[] { //
				"{}", // no files
				"[1]", // not an object
				"{\"files\":[\"-script\"]}", // an option instead of a path
				"{\"files\":[\"relative/Movie.mkv\"]}", //
				"{\"files\":[\"@" + video.replace("\\", "\\\\") + "\"]}", // a file of arguments
				"{\"files\":[" + json(new File(folder.toFile().getParentFile(), "elsewhere.mkv").getPath()) + "]}", // not in a folder of the server
				"{\"files\":[" + file + "],\"output\":\"relative\"}", //
				"{\"files\":[" + file + "],\"script\":\"fn:sysinfo\"}", //
				"{\"files\":[" + file + "],\"exec\":\"rm -rf\"}", //
				"{\"files\":[" + file + "],\"conflict\":\"{ a, b -> 'override' }\"}", //
				"{\"files\":[" + file + "],\"db\":\"-script\"}", //
				"{\"files\":[" + file + "],\"apply\":[\"{ f -> f.delete() }\"]}", //
				"{\"files\":[" + file + "],\"apply\":[\"script.groovy\"]}", //
				"{\"files\":[" + file + "],\"def\":{\"-script\":\"x\"}}", //
				"{\"files\":[" + file + "],\"format\":\"\"}", //
				"{\"files\":[" + file + "],\"action\":\"rm\"}", // a program
				"{\"files\":[" + file + "],\"action\":\"action.groovy\"}", //
				"{\"files\":[" + file + "],\"conflict\":\"conflict.groovy\"}", //
				"{\"files\":[" + file + "],\"format\":\"{'calc'.execute()}\"}", // code
				"{\"files\":[" + file + "],\"format\":\"@format.txt\"}", // code in a file
				"{\"files\":[" + file + "],\"format\":\"format.groovy\"}", //
				"{\"files\":[" + file + "],\"filter\":\"'calc'.execute()\"}", //
				"{\"files\":[" + file + "],\"mapper\":\"'calc'.execute()\"}", //
				"{\"files\":[" + file + "],\"def\":{\"x\":\"@secret.txt\"}}", // the contents of a file
		}) {
			HttpResponse<String> response = post("/api/v1/jobs", body);
			assertEquals(400, response.statusCode(), body + " => " + response.body());
			assertNotNull(getString(readJson(response.body()), "error"), body);
		}

		assertTrue(runs.isEmpty());
		assertEquals(404, get("/api/v1/jobs/1").statusCode());
		assertEquals(405, send("DELETE", "/api/v1/jobs", null, "X-Api-Key", TOKEN).statusCode());
		assertEquals(404, get("/api/v2/status").statusCode());
	}

	@Test
	public void expressionsAreAllowedIfTheServerIsStartedForThem() throws Exception {
		Map<String, Object> request = new LinkedHashMap<String, Object>(Map.of("path", video, "format", "{n.toUpperCase().reverse()}", "filter", "y > 2000"));
		assertThrows(IllegalArgumentException.class, () -> server.getArguments(request));

		server.close();
		start(true);
		assertTrue(server.getArguments(request).containsAll(List.of("{n.toUpperCase().reverse()}", "y > 2000")));

		// programs and scripts are no actions either way
		assertThrows(IllegalArgumentException.class, () -> server.getArguments(new LinkedHashMap<String, Object>(Map.of("path", video, "action", "rm"))));
	}

	@Test
	public void filesStayInTheFoldersOfTheServer() throws Exception {
		File allowed = Files.createDirectories(folder.resolve("allowed")).toFile();
		File elsewhere = Files.createDirectories(folder.resolve("elsewhere")).toFile();
		File file = Files.writeString(allowed.toPath().resolve("Movie.mkv"), "x").toFile();

		AllowedFolders folders = new AllowedFolders(List.of(allowed));
		for (String format : List.of(new File(elsewhere, "{fn}").getPath(), "../elsewhere/{fn}", "New/../{fn}")) {
			Map<?, ?> result = asMap(readJson(ApiServer.runArguments(List.of("-rename", file.getPath(), "--db", "file", "--format", format), folders, Map.of())));
			assertNotEquals(0, getInteger(result, "exitCode"), format);
			assertTrue(getString(result, "error").contains("is not in a folder that this server works in"), getString(result, "error"));
		}
		assertTrue(file.exists());
		assertEquals(0, elsewhere.list().length);

		// a file that is not in the folders
		File other = Files.writeString(elsewhere.toPath().resolve("Other.mkv"), "x").toFile();
		Map<?, ?> refused = asMap(readJson(ApiServer.runArguments(List.of("-rename", other.getPath(), "--db", "file", "--format", new File(allowed, "{fn}").getPath()), folders, Map.of())));
		assertNotEquals(0, getInteger(refused, "exitCode"));
		assertTrue(other.exists());

		// another container may have it at another path
		String missing = new File(allowed, "Missing.mkv").getPath();
		Map<?, ?> nothing = asMap(readJson(ApiServer.runArguments(List.of("-rename", missing, "--db", "file", "--format", "Movies/{fn}"), folders, Map.of())));
		assertEquals("File not found: " + missing, getString(nothing, "error"));

		Map<?, ?> result = asMap(readJson(ApiServer.runArguments(List.of("-rename", file.getPath(), missing, "--db", "file", "--format", "Movies/{fn}"), folders, Map.of())));
		assertEquals(0, getInteger(result, "exitCode"));
		assertTrue(new File(allowed, "Movies/Movie.mkv").exists());
	}

	@Test
	public void eachJobIsAnOperationOfItsOwn() throws Exception {
		Files.createDirectories(folder.resolve("in"));
		Files.writeString(folder.resolve("in/Movie.mkv"), "x");

		stop();
		server = new ApiServer(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), TOKEN, new AllowedFolders(List.of(folder.toFile())), false, arguments -> ApiServer.runArguments(arguments, new AllowedFolders(List.of(folder.toFile())), Map.of()));
		server.start();

		for (String name : List.of("one", "two")) {
			String file = name.equals("one") ? video : folder.resolve("in/one.mkv").toString();
			awaitJob(getString(asMap(readJson(post("/api/v1/jobs", "{\"path\":" + json(file) + ",\"db\":\"file\",\"format\":\"" + name + "\"}").body())), "id"));
		}

		// -revert after the second one leaves the first one alone
		List<String> last = HistorySpooler.getInstance().getSessionHistory().getLastOperation().stream().flatMap(s -> s.elements().stream()).map(e -> e.from()).toList();
		assertEquals(List.of("one.mkv"), last);
	}

	@Test
	public void jobsCanBeUndone() throws Exception {
		Files.createDirectories(folder.resolve("in"));
		Files.writeString(folder.resolve("in/Movie.mkv"), "x");
		Files.writeString(folder.resolve("in/Other.mkv"), "y");

		stop();
		AllowedFolders folders = new AllowedFolders(List.of(folder.toFile()));
		server = new ApiServer(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), TOKEN, folders, false, ApiServer.createRunner(folders, Map.of()));
		server.start();

		String output = json(folder.resolve("out").toString()), other = json(folder.resolve("in/Other.mkv").toString());
		String first = getString(asMap(readJson(post("/api/v1/jobs", "{\"path\":" + json(video) + ",\"db\":\"file\",\"format\":\"one/new\",\"output\":" + output + "}").body())), "id");
		awaitJob(getString(asMap(readJson(post("/api/v1/jobs", "{\"path\":" + other + ",\"db\":\"file\",\"format\":\"two/new\",\"output\":" + output + "}").body())), "id"));
		assertTrue(Files.exists(folder.resolve("out/one/new.mkv")));

		// any job, and not only the last one
		HttpResponse<String> response = post("/api/v1/jobs/" + first + "/revert", "");
		assertEquals(202, response.statusCode());
		Map<?, ?> undo = awaitJob(getString(asMap(readJson(response.body())), "id"));
		assertEquals("done", undo.get("status"));
		assertEquals(first, undo.get("reverts"));
		assertTrue(get("/api/v1/jobs/" + undo.get("id")).body().contains("\"action\":\"REVERT\""));
		assertTrue(Files.exists(folder.resolve("in/Movie.mkv")));
		assertFalse(Files.exists(folder.resolve("out/one")));
		assertTrue(Files.exists(folder.resolve("out/two/new.mkv")));

		// there is nothing to undo twice, and nothing to undo about an undo
		Map<?, ?> again = awaitJob(getString(asMap(readJson(post("/api/v1/jobs/" + first + "/revert", "").body())), "id"));
		assertEquals(1, ((Number) asMap(again.get("result")).get("exitCode")).intValue());
		assertEquals(409, post("/api/v1/jobs/" + undo.get("id") + "/revert", "").statusCode());
		assertEquals(404, post("/api/v1/jobs/999/revert", "").statusCode());
		assertEquals(405, get("/api/v1/jobs/" + first + "/revert").statusCode());
		assertEquals(400, post("/api/v1/jobs/" + first + "/revert?created=maybe", "").statusCode());
	}

	@Test
	public void servicesOfTheServerAreForItsJobs() throws Exception {
		List<String> requests = new CopyOnWriteArrayList<String>();
		HttpServer service = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		service.createContext("/", exchange -> {
			requests.add(exchange.getRequestURI() + " " + new String(exchange.getRequestBody().readAllBytes(), UTF_8));
			exchange.sendResponseHeaders(200, -1);
			exchange.close();
		});
		service.start();

		try {
			String address = "http://127.0.0.1:" + service.getAddress().getPort();
			Files.createDirectories(folder.resolve("in"));
			Files.writeString(folder.resolve("in/Movie.mkv"), "x");
			Files.writeString(folder.resolve("in/taken.mkv"), "y");

			stop();
			server = new ApiServer(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), TOKEN, new AllowedFolders(List.of(folder.toFile())), false, arguments -> ApiServer.runArguments(arguments, new AllowedFolders(List.of(folder.toFile())), Map.of("ntfy", address + "/SECRET", "notifyOn", "failure")));
			server.start();

			// nobody can read the address of the service from the job
			Map<?, ?> job = awaitJob(getString(asMap(readJson(post("/api/v1/jobs", "{\"path\":" + json(video) + ",\"db\":\"file\",\"format\":\"taken\",\"apply\":[\"notify\"]}").body())), "id"));
			assertEquals(List.of("/SECRET 1 file not renamed\nMovie.mkv: destination already exists"), requests);
			assertFalse(get("/api/v1/jobs/" + job.get("id")).body().contains("SECRET"));

			// a job that names its own
			awaitJob(getString(asMap(readJson(post("/api/v1/jobs", "{\"path\":" + json(video) + ",\"db\":\"file\",\"format\":\"new\",\"apply\":[\"notify\"],\"def\":{\"ntfy\":\"" + address + "/other\",\"notifyOn\":\"success\"}}").body())), "id"));
			assertEquals("/other 1 file processed\nnew.mkv", requests.get(1));
		} finally {
			service.stop(0);
		}
	}

	@Test
	public void foldersAreSeparatedByCommas() throws Exception {
		File shows = Files.createDirectories(folder.resolve("TV Shows")).toFile();
		File movies = Files.createDirectories(folder.resolve("Movies")).toFile();

		AllowedFolders folders = ApiServer.getAllowedFolders(Map.of("allow", shows + ", " + movies));
		assertTrue(folders.contains(new File(shows, "a.mkv")));
		assertTrue(folders.contains(new File(movies, "a.mkv")));
		assertFalse(folders.contains(folder.resolve("TV").toFile()));
		assertFalse(folders.contains(new File("Shows")));

		// anywhere only if nothing is said about folders
		assertTrue(ApiServer.getAllowedFolders(Map.of()).contains(new File("Shows")));
		assertThrows(CmdlineException.class, () -> ApiServer.getAllowedFolders(Map.of("allow", " , ")));
	}

	@Test
	public void optionValuesAreNeverReadAsOptions() throws Exception {
		// a format that looks like an option stays the format
		List<String> arguments = server.getArguments(new LinkedHashMap<String, Object>(Map.of("path", video, "format", "-script")));
		ArgumentBean args = new ArgumentBean(arguments.toArray(new String[0]));

		assertEquals("-script", args.format);
		assertNull(args.script);
	}

	@Test
	public void jobsOfDownloadClients() throws Exception {
		// curl --data-urlencode "path=..." -d "format={plex}" -d "strict=false": the braces are sent as they are
		String download = folder.resolve("in").resolve("Película & más + 100% [1080p]").toString();
		HttpResponse<String> response = post("/api/v1/jobs", "path=" + URLEncoder.encode(download, UTF_8) + "&format={plex}&action=hardlink&strict=false&recursive=true&apply=artwork,nfo");
		assertEquals(202, response.statusCode(), response.body());
		awaitJob(getString(readJson(response.body()), "id"));
		assertEquals(List.of("-rename", download, "--format", "{plex}", "--action", "hardlink", "-non-strict", "-r", "--apply", "artwork", "nfo"), runs.get(0));

		// the same options in the address
		for (String body : List.of("path=" + URLEncoder.encode(video, UTF_8), "{\"path\":" + json(video) + "}")) {
			response = post("/api/v1/jobs?action=copy&strict=true", body);
			assertEquals(202, response.statusCode(), response.body());
			awaitJob(getString(readJson(response.body()), "id"));
			assertEquals(List.of("-rename", video, "--action", "copy"), runs.get(runs.size() - 1));
		}

		// several files
		String other = folder.resolve("in").resolve("Other.mkv").toString();
		for (String name : List.of("path", "files")) {
			response = post("/api/v1/jobs", name + "=" + URLEncoder.encode(video, UTF_8) + "&" + name + "=" + URLEncoder.encode(other, UTF_8) + "&action=copy");
			assertEquals(202, response.statusCode(), response.body());
			awaitJob(getString(readJson(response.body()), "id"));
			assertEquals(List.of("-rename", video, other, "--action", "copy"), runs.get(runs.size() - 1));
		}

		int count = runs.size();
		for (String body : List.of("", "nonsense", "{bad", "{\"path\": \"x\"", "path=" + URLEncoder.encode(video, UTF_8) + "&action=copy&action=move", "action=copy", "path=relative.mkv", "path=" + URLEncoder.encode(video, UTF_8) + "&strict=perhaps", "path=" + URLEncoder.encode(video, UTF_8) + "&def=a", "path=%zz")) {
			assertEquals(400, post("/api/v1/jobs", body).statusCode(), body);
		}
		assertEquals(count, runs.size());
	}

	@Test
	public void sonarrAndRadarrImportsBecomeJobs() throws Exception {
		String series = folder.resolve("tv").resolve("Show").toString();
		String sonarr = "{\"eventType\":\"Download\",\"series\":{\"id\":1,\"title\":\"Show\",\"path\":" + json(series) + "},\"episodeFile\":{\"id\":7,\"relativePath\":\"Season 01/Show - S01E01.mkv\"}}";

		HttpResponse<String> response = post("/api/v1/webhook/sonarr?db=TheTVDB&format=%7Bplex%7D&action=hardlink&apply=artwork,nfo&strict=false", sonarr);
		assertEquals(200, response.statusCode(), response.body());
		awaitJob(getString(readJson(response.body()), "id"));

		assertEquals(List.of("-rename", new File(series, "Season 01/Show - S01E01.mkv").getPath(), "--db", "TheTVDB", "--format", "{plex}", "--action", "hardlink", "--apply", "artwork", "nfo", "-non-strict"), runs.get(0));

		// all files of a download (On Import Complete) are one job
		String download = "{\"eventType\":\"Download\",\"series\":{\"path\":" + json(series) + "},\"episodeFiles\":[{\"relativePath\":\"Season 01/Show - S01E01.mkv\"},{\"path\":" + json(new File(series, "Season 01/Show - S01E02.mkv").getPath()) + "}]}";
		response = post("/api/v1/webhook/sonarr?format=%7Bplex%7D", download);
		assertEquals(200, response.statusCode(), response.body());
		awaitJob(getString(readJson(response.body()), "id"));
		assertEquals(List.of("-rename", new File(series, "Season 01/Show - S01E01.mkv").getPath(), new File(series, "Season 01/Show - S01E02.mkv").getPath(), "--format", "{plex}"), runs.remove(1));

		String movie = folder.resolve("movies").resolve("Movie (2020)").resolve("Movie.mkv").toString();
		String radarr = "{\"eventType\":\"Download\",\"movie\":{\"id\":1,\"folderPath\":" + json(new File(movie).getParent()) + "},\"movieFile\":{\"relativePath\":\"Movie.mkv\",\"path\":" + json(movie) + "}}";

		response = post("/api/v1/webhook/radarr", radarr);
		assertEquals(200, response.statusCode(), response.body());
		awaitJob(getString(readJson(response.body()), "id"));
		assertEquals(List.of("-rename", movie), runs.get(1));

		// the Test button and events without a file do nothing
		response = post("/api/v1/webhook/sonarr", "{\"eventType\":\"Test\"}");
		assertEquals(200, response.statusCode());
		assertEquals("ignored", getString(readJson(response.body()), "status"));
		assertEquals("ignored", getString(readJson(post("/api/v1/webhook/radarr", "{\"eventType\":\"Grab\"}").body()), "status"));
		assertEquals(2, runs.size());

		// a file outside of the folders of the server
		assertEquals(400, post("/api/v1/webhook/radarr", "{\"eventType\":\"Download\",\"movieFile\":{\"path\":" + json(new File(folder.toFile().getParentFile(), "x.mkv").getPath()) + "}}").statusCode());
	}

}

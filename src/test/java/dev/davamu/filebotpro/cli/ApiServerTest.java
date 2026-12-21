package dev.davamu.filebotpro.cli;

import static dev.davamu.filebotpro.util.JsonUtilities.*;
import static java.nio.charset.StandardCharsets.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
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

		server = new ApiServer(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), TOKEN, List.of(folder.toFile()), arguments -> {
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
		assertThrows(IllegalArgumentException.class, () -> new ApiServer(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), "short", List.of(), a -> ""));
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
	public void optionValuesAreNeverReadAsOptions() throws Exception {
		// a format that looks like an option stays the format
		List<String> arguments = server.getArguments(new LinkedHashMap<String, Object>(Map.of("path", video, "format", "-script")));
		ArgumentBean args = new ArgumentBean(arguments.toArray(new String[0]));

		assertEquals("-script", args.format);
		assertNull(args.script);
	}

	@Test
	public void sonarrAndRadarrImportsBecomeJobs() throws Exception {
		String series = folder.resolve("tv").resolve("Show").toString();
		String sonarr = "{\"eventType\":\"Download\",\"series\":{\"id\":1,\"title\":\"Show\",\"path\":" + json(series) + "},\"episodeFile\":{\"id\":7,\"relativePath\":\"Season 01/Show - S01E01.mkv\"}}";

		HttpResponse<String> response = post("/api/v1/webhook/sonarr?db=TheTVDB&format=%7Bplex%7D&action=hardlink&apply=artwork,nfo&strict=false", sonarr);
		assertEquals(200, response.statusCode(), response.body());
		awaitJob(getString(readJson(response.body()), "id"));

		assertEquals(List.of("-rename", new File(series, "Season 01/Show - S01E01.mkv").getPath(), "--db", "TheTVDB", "--format", "{plex}", "--action", "hardlink", "--apply", "artwork", "nfo", "-non-strict"), runs.get(0));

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

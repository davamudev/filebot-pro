package dev.davamu.filebotpro.cli;

import static dev.davamu.filebotpro.Logging.*;
import static java.nio.charset.StandardCharsets.*;
import static java.util.stream.Collectors.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.sun.net.httpserver.HttpServer;

import dev.davamu.filebotpro.StoredServices;
import dev.davamu.filebotpro.cli.LibraryRefresh.Server;
import dev.davamu.filebotpro.web.WebRequest;

/**
 * --apply refresh and --apply notify against a server on this computer that records what it is asked
 */
public class RemoteServicesTest {

	private static HttpServer server;
	private static String address;

	private static final List<String> requests = new ArrayList<String>();
	private static final List<String> authorization = new ArrayList<String>();

	private static final List<File> FILES = List.of(new File("/data/Movies/Avatar (2009)/Avatar (2009).mkv"), new File("/data/TV Shows/Firefly/Season 01/Firefly - S01E01 - Serenity.mkv"));

	@BeforeAll
	public static void startServer() throws IOException {
		server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		server.createContext("/", exchange -> {
			String body = new String(exchange.getRequestBody().readAllBytes(), UTF_8);
			String token = exchange.getRequestHeaders().getFirst("X-Emby-Token");
			String title = exchange.getRequestHeaders().getFirst("Title");

			synchronized (requests) {
				authorization.add(exchange.getRequestHeaders().getFirst("Authorization"));
				requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI() + (token == null ? "" : " [" + token + "]") + (title == null ? "" : " [" + title + "]") + (body.isEmpty() ? "" : " " + body));
			}

			byte[] response = new byte[0];
			if (exchange.getRequestURI().getPath().equals("/library/sections")) {
				response = "<MediaContainer><Directory key=\"1\" title=\"Movies\"><Location id=\"1\" path=\"/media/Movies\"/></Directory><Directory key=\"2\" title=\"TV\"><Location id=\"2\" path=\"/media/TV Shows\"/></Directory></MediaContainer>".getBytes(UTF_8);
			}
			if (exchange.getRequestURI().getPath().equals("/missing")) {
				exchange.sendResponseHeaders(404, -1);
			} else if (exchange.getRequestURI().toString().contains("SECRET")) {
				exchange.sendResponseHeaders(403, -1);
			} else {
				exchange.sendResponseHeaders(200, response.length == 0 ? -1 : response.length);
				if (response.length > 0) {
					exchange.getResponseBody().write(response);
				}
			}
			exchange.close();
		});
		server.start();

		address = server.getAddress().getAddress().getHostAddress() + ":" + server.getAddress().getPort();
	}

	@AfterAll
	public static void stopServer() {
		server.stop(0);
	}

	@BeforeEach
	public void reset() {
		requests.clear();
		authorization.clear();
	}

	@Test
	public void servers() {
		Server plex = Server.parse("192.168.1.2:TOKEN", true, 32400, 32400);
		assertEquals("http://192.168.1.2:32400 TOKEN", plex.protocol + "://" + plex + " " + plex.token);

		Server remote = Server.parse("plex.example.org:32401:TOKEN", true, 32400, 32400);
		assertEquals("https://plex.example.org:32401 TOKEN", remote.protocol + "://" + remote + " " + remote.token);

		Server jellyfin = Server.parse("media.example.org:KEY", true, 8096, 8920);
		assertEquals("https://media.example.org:8920 KEY", jellyfin.protocol + "://" + jellyfin + " " + jellyfin.token);

		Server address = Server.parse("http://nas:8096:KEY", true, 8096, 8920);
		assertEquals("http://nas:8096 KEY", address.protocol + "://" + address + " " + address.token);

		Server kodi = Server.parse("htpc:8081", false, 8080, 0);
		assertEquals("http://htpc:8081 null", kodi.protocol + "://" + kodi + " " + kodi.token);
		assertEquals(8080, Server.parse("htpc", false, 8080, 0).port);

		Server login = Server.parse("kodi:1234@htpc:8081", false, 8080, 0);
		assertEquals("http://htpc:8081 kodi:1234", login.protocol + "://" + login + " " + login.user);

		assertEquals("kodi:p@ss", Server.parse("kodi:p@ss@htpc:8081", false, 8080, 0).user);

		// e.g. an empty variable in a script
		Server local = Server.parse("localhost:", true, 32400, 32400);
		assertEquals("http://localhost:32400 null", local.protocol + "://" + local + " " + local.token);

		Server ipv6 = Server.parse("[::1]:8096:KEY", true, 8096, 8920);
		assertEquals("http://[::1]:8096 KEY", ipv6.protocol + "://" + ipv6 + " " + ipv6.token);

		IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> Server.parse("host:abc:SECRET", true, 8096, 8920));
		assertFalse(e.getMessage().contains("SECRET"), e.getMessage());
	}

	/**
	 * The preferences have a field for the address and another one for the token
	 */
	@Test
	public void addressAndToken() throws Exception {
		for (String value : List.of("https://example.org/jellyfin:TOKEN", "https://example.org:8443/jellyfin", "192.168.1.2:TOKEN", "plex.example.org:32401:TOKEN", "http://nas:32400:TOKEN", "https://plex.example.org", "[::1]:32400:TOKEN", "192.168.1.2:1234", "192.168.1.2:32400:")) {
			String[] parts = LibraryRefresh.split("plex", value);
			assertEquals(value, LibraryRefresh.join("plex", parts[0], parts[1]));
		}
		assertEquals(List.of("plex.example.org:32401", "TOKEN"), List.of(LibraryRefresh.split("plex", "plex.example.org:32401:TOKEN")));

		// a port without a token is not taken for the token
		Server local = LibraryRefresh.parse("plex", LibraryRefresh.join("plex", "192.168.1.2:32401", ""));
		assertEquals("192.168.1.2:32401 null", local + " " + local.token);

		// as it is in the browser
		assertEquals("http://192.168.1.2:32400:TOKEN", LibraryRefresh.join("plex", " http://192.168.1.2:32400/web/index.html#!/ ", "TOKEN "));
		assertEquals("", LibraryRefresh.join("plex", " ", "TOKEN"));
		assertEquals("https://example.org/jellyfin:KEY", LibraryRefresh.join("jellyfin", "https://example.org/jellyfin/web/#/home", "KEY"));
		assertEquals("nas:8096:KEY", LibraryRefresh.join("jellyfin", "nas:8096/", "KEY"));
		assertEquals("https://example.org:8920/jellyfin", LibraryRefresh.parse("jellyfin", "https://example.org/jellyfin:KEY").url("").toString());

		for (String value : List.of("htpc", "htpc:8081", "kodi:1234@htpc:8081", "http://kodi:p@ss@htpc:8081", "kodi:a b/c,d@htpc")) {
			String[] parts = LibraryRefresh.split("kodi", value);
			assertEquals(value, LibraryRefresh.join("kodi", parts[0], parts[1]));
		}
		assertEquals(List.of("http://htpc:8081", "kodi:p@ss"), List.of(LibraryRefresh.split("kodi", "http://kodi:p@ss@htpc:8081")));

		assertTrue(LibraryRefresh.isValid("jellyfin", "nas:8096:KEY"));
		assertFalse(LibraryRefresh.isValid("jellyfin", "my nas:KEY"));
		assertTrue(Notifier.isValid("ntfy", "https://ntfy.sh/topic"));
		assertFalse(Notifier.isValid("ntfy", "my topic"));
		assertTrue(Notifier.isValid("telegram", "123:ABC:-100"));
		assertFalse(Notifier.isValid("telegram", "123"));
	}

	@Test
	public void serversAreAskedWhetherTheyAreThere() throws Exception {
		LibraryRefresh.check("plex", address + ":TOKEN");
		LibraryRefresh.check("jellyfin", address + ":KEY");
		LibraryRefresh.check("kodi", address);
		assertEquals(List.of("GET /library/sections?X-Plex-Token=TOKEN", "GET /System/Info [KEY]", "POST /jsonrpc {\"jsonrpc\":\"2.0\",\"method\":\"JSONRPC.Ping\",\"id\":1}"), requests);

		Exception e = assertThrows(IOException.class, () -> LibraryRefresh.check("plex", address + ":SECRET"));
		assertEquals("the token or password is not accepted", Notifier.describe(e));

		reset();
		Notifier.check("ntfy", "http://" + address + "/topic");
		assertEquals(List.of("POST /topic [FileBot Pro] This is a test"), requests);
	}

	/**
	 * Services of the preferences are for --apply refresh and notify without --def
	 */
	@Test
	public void servicesOfThePreferences() {
		try {
			assertEquals(Map.of(), StoredServices.load());
			assertEquals(0, LibraryRefresh.refresh(Map.of(), FILES));
			assertEquals(List.of(), requests);

			StoredServices.save(Map.of("jellyfin", address + ":STORED", "ntfy", "http://" + address + "/stored", "notifyOn", "failure", "kodi", " "));
			assertEquals(Map.of("jellyfin", address + ":STORED", "ntfy", "http://" + address + "/stored", "notifyOn", "failure"), StoredServices.load());

			assertEquals(1, LibraryRefresh.refresh(Map.of("db", "TheMovieDB"), FILES));
			assertEquals(List.of("POST /Library/Refresh [STORED]"), requests);

			// only about files that are not renamed
			assertEquals(0, Notifier.send(Map.of(), FILES));
			assertEquals(1, Notifier.send(Map.of("notifyOn", "always"), FILES));

			// none of them is used if the command line has its own
			reset();
			assertEquals(1, LibraryRefresh.refresh(Map.of("emby", address + ":GIVEN"), FILES));
			assertEquals(1, Notifier.send(Map.of("ntfy", "http://" + address + "/given"), FILES));
			assertTrue(requests.stream().allMatch(it -> it.contains("[GIVEN]") || it.contains("/given")), requests.toString());
			assertEquals(2, requests.size());
		} finally {
			StoredServices.save(Map.of());
		}
		assertEquals(Map.of(), StoredServices.load());
	}

	/**
	 * The test in the preferences and the real thing send the same
	 */
	@Test
	public void valuesOfThePreferencesAreTakenAsTheyAre() throws Exception {
		try {
			StoredServices.save(Map.of("kodi", "kodi:pa,ss w;rd@" + address, "ntfy", "http://" + address + "/topic?tags=warning,skull"));
			LibraryRefresh.check("kodi", StoredServices.load().get("kodi"));
			Notifier.check("ntfy", StoredServices.load().get("ntfy"));
			List<String> logins = List.copyOf(authorization.subList(0, 1));
			reset();

			assertEquals(1, LibraryRefresh.refresh(Map.of(), FILES));
			assertEquals(logins, authorization);
			assertEquals(1, Notifier.send(Map.of(), FILES));
			assertTrue(requests.get(1).startsWith("POST /topic?tags=warning,skull "), requests.toString());

			// several of them are only possible on the command line
			reset();
			assertEquals(2, LibraryRefresh.refresh(Map.of("kodi", address + "," + address), FILES));
		} finally {
			StoredServices.save(Map.of());
		}
	}

	@Test
	public void refreshKodiEmbyJellyfin() {
		assertEquals(3, LibraryRefresh.refresh(Map.of("kodi", address, "emby", address + ":EMBY", "jellyfin", address + ":JELLY"), FILES));

		assertTrue(requests.contains("POST /jsonrpc {\"jsonrpc\":\"2.0\",\"method\":\"VideoLibrary.Scan\",\"id\":1}"), requests.toString());
		assertTrue(requests.contains("POST /Library/Refresh [EMBY]"), requests.toString());
		assertTrue(requests.contains("POST /Library/Refresh [JELLY]"), requests.toString());

		// Jellyfin 12 only takes this header
		assertTrue(authorization.contains("MediaBrowser Token=\"JELLY\""), authorization.toString());
	}

	@Test
	public void kodiWithMessageAndPassword() {
		assertEquals(1, LibraryRefresh.refresh(Map.of("kodi", "kodi:pw@" + address), FILES, "Title", "Message"));
		assertEquals(List.of("POST /jsonrpc {\"jsonrpc\":\"2.0\",\"method\":\"GUI.ShowNotification\",\"params\":{\"title\":\"Title\",\"message\":\"Message\",\"image\":\"info\"},\"id\":1}", "POST /jsonrpc {\"jsonrpc\":\"2.0\",\"method\":\"VideoLibrary.Scan\",\"id\":1}"), requests);
		assertEquals(List.of("Basic a29kaTpwdw==", "Basic a29kaTpwdw=="), authorization);
	}

	@Test
	public void refreshPlex() {
		assertEquals(1, LibraryRefresh.refresh(Map.of("plex", address + ":TOKEN"), FILES));

		// only the folders of the files, by the path the library folder has on the server
		assertEquals(List.of(
				"GET /library/sections?X-Plex-Token=TOKEN",
				"GET /library/sections/1/refresh?path=%2Fmedia%2FMovies%2FAvatar+%282009%29&X-Plex-Token=TOKEN",
				"GET /library/sections/2/refresh?path=%2Fmedia%2FTV+Shows%2FFirefly%2FSeason+01&X-Plex-Token=TOKEN"), requests);
	}

	@Test
	public void refreshPlexEverything() {
		// files outside of the library folders the server knows
		assertEquals(1, LibraryRefresh.refresh(Map.of("plex", address + ":TOKEN"), List.of(new File("/downloads/a.mkv"))));
		assertEquals("GET /library/sections/all/refresh?X-Plex-Token=TOKEN", requests.get(requests.size() - 1));
	}

	@Test
	public void nothingToRefresh() {
		assertEquals(0, LibraryRefresh.refresh(Map.of("format", "{plex}"), FILES));
		assertTrue(requests.isEmpty());
	}

	@Test
	public void message() {
		assertEquals("2 files processed\nAvatar (2009).mkv\nFirefly - S01E01 - Serenity.mkv", Notifier.getMessage(FILES));

		List<File> many = new ArrayList<File>();
		for (int i = 1; i <= 12; i++) {
			many.add(new File("file" + i + ".mkv"));
		}
		assertTrue(Notifier.getMessage(many).endsWith("file10.mkv\n… and 2 more"), Notifier.getMessage(many));
	}

	@Test
	public void notifyServices() {
		String url = "http://" + address;
		Notifier.telegramEndpoint = url;
		Notifier.pushoverEndpoint = url;

		Map<String, String> defines = Map.of("ntfy", url + "/topic", "gotify", url + "/message?token=GOTIFY", "discord", url + "/api/webhooks/1/DISCORD", "telegram", "123:ABC:-1001", "pushover", "USER:APP", "webhook", url + "/hook");
		assertEquals(6, Notifier.send(defines, FILES.subList(0, 1)));

		String all = String.join("\n", requests);
		assertTrue(all.contains("POST /topic [FileBot Pro] 1 file processed\nAvatar (2009).mkv"), all);
		assertTrue(all.contains("POST /message?token=GOTIFY {"), all);
		assertTrue(all.contains("\"message\":\"1 file processed\\nAvatar (2009).mkv\""), all);
		assertTrue(all.contains("POST /api/webhooks/1/DISCORD {\"content\":\"**FileBot Pro**\\n1 file processed\\nAvatar (2009).mkv\"}"), all);
		assertTrue(all.contains("POST /bot123:ABC/sendMessage chat_id=-1001&text=FileBot+Pro%0A1+file+processed%0AAvatar+%282009%29.mkv"), all);
		assertTrue(all.contains("POST /1/messages.json user=USER&token=APP&title=FileBot+Pro&message=1+file+processed%0AAvatar+%282009%29.mkv"), all);
		assertTrue(all.contains("POST /hook {\"application\":\"FileBot Pro\""), all);
	}

	@Test
	public void filesThatAreNotRenamed(@TempDir Path folder) throws Exception {
		String url = "http://" + address;
		File file = Files.writeString(folder.resolve("Movie.mkv"), "video").toFile();
		Map<File, String> failures = Map.of(file, "destination already exists");

		// nobody is told unless it is asked for
		assertEquals(0, Notifier.sendFailures(Map.of("ntfy", url + "/topic"), failures));
		assertEquals(0, Notifier.sendFailures(Map.of("ntfy", url + "/topic", "notifyOn", "success"), failures));
		assertEquals(0, Notifier.send(Map.of("ntfy", url + "/topic", "notifyOn", "failure"), FILES));
		assertEquals(List.of(), requests);

		// if a service cannot be reached, it is told the next time
		Map<String, String> defines = Map.of("ntfy", url + "/topic", "notifyOn", "failure");
		assertEquals(0, Notifier.sendFailures(Map.of("ntfy", url + "/missing", "notifyOn", "failure"), failures));
		assertEquals(1, Notifier.sendFailures(defines, failures));
		assertEquals("POST /topic [FileBot Pro] 1 file not renamed\nMovie.mkv: destination already exists", requests.get(1));

		// only once, unless the reason or the file is another one
		assertEquals(0, Notifier.sendFailures(defines, failures));
		assertEquals(1, Notifier.sendFailures(defines, Map.of(file, "no match found")));
		Files.writeString(file.toPath(), "a longer video");
		assertEquals(1, Notifier.sendFailures(defines, failures));

		// addresses may have keys in them
		requests.clear();
		assertEquals(1, Notifier.sendFailures(Map.of("webhook", url + "/hook", "notifyOn", "Always"), Map.of(file, "Server returned HTTP response code: 500 for URL: https://example.org/3/search?api_key=SECRET")));
		String json = requests.get(0);
		assertTrue(json.contains("\"files\":[],\"event\":\"failure\",\"failures\":[{") && json.contains("500 for URL: example.org\""), json);
		assertFalse(json.contains("SECRET"), json);

		assertThrows(IllegalArgumentException.class, () -> Notifier.sendFailures(Map.of("notifyOn", "sometimes"), failures));
	}

	private static int run(CmdlineOperations cli, String... arguments) throws Exception {
		return new ArgumentProcessor().runCommand(cli, new ArgumentBean(arguments));
	}

	@Test
	public void renameTellsAboutFailures(@TempDir Path folder) throws Exception {
		String input = Files.createDirectories(folder.resolve("in")).toString(), service = "ntfy=http://" + address + "/topic";
		Files.writeString(folder.resolve("in/a.mkv"), "a");
		Files.writeString(folder.resolve("in/b.mkv"), "b");
		Files.writeString(folder.resolve("in/notes.txt"), "not a video");
		Files.writeString(folder.resolve("in/a-new.mkv"), "taken");

		// a test changes nothing, so there is nothing to tell
		run(new CmdlineOperations(), "-rename", input, "--db", "file", "--format", "{fn}-new", "--action", "test", "--apply", "notify", "--def", service, "notifyOn=always");
		assertEquals(List.of(), requests);

		run(new CmdlineOperations(), "-rename", folder.resolve("in/a.mkv").toString(), folder.resolve("in/b.mkv").toString(), "--db", "file", "--format", "{fn}-new", "--apply", "notify", "--def", service, "notifyOn=always");
		assertEquals(List.of("POST /topic [FileBot Pro] 1 file processed\nb-new.mkv", "POST /topic [FileBot Pro] 1 file not renamed\na.mkv: destination already exists"), requests);

		// one file that stops the others
		requests.clear();
		Files.writeString(folder.resolve("in/c.mkv"), "c");
		assertThrows(CmdlineException.class, () -> run(new CmdlineOperations(), "-rename", folder.resolve("in/b-new.mkv").toString(), folder.resolve("in/c.mkv").toString(), "--db", "file", "--format", "a-new", "--conflict", "fail", "--apply", "notify", "--def", service, "notifyOn=failure"));
		assertEquals(1, requests.size());
		assertTrue(requests.get(0).startsWith("POST /topic [FileBot Pro] 2 files not renamed\nb-new.mkv: destination already exists\nc.mkv: Failed to process ["), requests.get(0));

		assertThrows(CmdlineException.class, () -> run(new CmdlineOperations(), "-rename", input, "--db", "file", "--apply", "notify", "--def", service, "notifyOn=never"));

		// the video has not even been tried
		requests.clear();
		Files.writeString(folder.resolve("in/damaged.zip"), "not an archive");
		Files.writeString(folder.resolve("in/d.mkv"), "d");
		assertThrows(Exception.class, () -> run(new CmdlineOperations(), "-rename", folder.resolve("in/damaged.zip").toString(), folder.resolve("in/d.mkv").toString(), "-extract", "--db", "file", "--apply", "notify", "--def", service, "notifyOn=failure"));
		assertTrue(requests.get(0).contains("damaged.zip: cannot be extracted") && !requests.get(0).contains("no match found"), requests.toString());
	}

	@Test
	public void watcherTellsAboutFailures(@TempDir Path folder) throws Throwable {
		Path in = Files.createDirectories(folder.resolve("in")), out = Files.createDirectories(folder.resolve("out"));
		Files.writeString(in.resolve("a.mkv"), "a");
		Files.writeString(in.resolve("b.mkv"), "b");
		Files.writeString(out.resolve("done-a.mkv"), "taken");

		ArgumentBean args = new ArgumentBean(new String[] { in.toString(), "-script", "fn:watcher", "--output", out.toString(), "-rename", "--db", "file", "--format", "done-{fn}", "--action", "move", "--apply", "notify", "--def", "settle=1", "poll=1", "ntfy=http://" + address + "/topic", "notifyOn=always" });
		Thread watcher = new Thread(() -> {
			try {
				new ArgumentProcessor().runScript(new CmdlineOperations(), args);
			} catch (Throwable e) {
				// it is stopped below
			}
		});
		watcher.start();
		try {
			for (int i = 0; i < 300 && requests.size() < 2; i++) {
				Thread.sleep(100);
			}

			// it tries again when another file arrives, but only tells about the new one
			Files.writeString(in.resolve("c.mkv"), "c");
			for (int i = 0; i < 300 && requests.size() < 3; i++) {
				Thread.sleep(100);
			}
			Thread.sleep(1500);
		} finally {
			watcher.interrupt();
			watcher.join(20_000);
		}

		assertEquals(3, requests.size(), requests.toString());
		assertEquals("POST /topic [FileBot Pro] 1 file processed\ndone-b.mkv", requests.get(0));
		assertEquals("POST /topic [FileBot Pro] 1 file not renamed\na.mkv: destination already exists", requests.get(1));
		assertEquals("POST /topic [FileBot Pro] 1 file processed\ndone-c.mkv", requests.get(2));
	}

	@ParameterizedTest
	@ValueSource(strings = { "success", "failure", "always" })
	public void automatedMediaCenterTellsAboutFailures(String notifyOn, @TempDir Path folder) throws Throwable {
		// nothing tells what this file is
		Path input = Files.createDirectories(folder.resolve("in")), output = Files.createDirectories(folder.resolve("out"));
		Files.writeString(input.resolve("unknown.mp3"), "music");
		ArgumentBean args = new ArgumentBean(new String[] { input.toString(), "-script", "fn:amc", "--output", output.toString(), "--action", "copy", "--def", "music=y", "musicDB=xattr", "ntfy=http://" + address + "/topic", "notifyOn=" + notifyOn });
		assertThrows(ScriptDeath.class, () -> new ArgumentProcessor().runScript(new CmdlineOperations(), args));
		assertEquals(notifyOn.equals("success") ? List.of() : List.of("POST /topic [FileBot Pro] 1 file not renamed\nunknown.mp3: Failed to identify or process any files"), requests);
	}

	/**
	 * fn:amc with a file that is not looked up online
	 */
	private String amc(Path folder, String... defines) throws Throwable {
		Path input = Files.createDirectories(folder.resolve("in"));
		Files.writeString(input.resolve("song.mp3"), "music");
		Path output = Files.createDirectories(folder.resolve("out"));

		List<String> arguments = new ArrayList<String>(List.of(input.toString(), "-script", "fn:amc", "--output", output.toString(), "--action", "copy", "--log", "all", "--def", "music=y", "unsorted=y", "minFileSize=0", "minLengthMS=0"));
		arguments.addAll(List.of(defines));
		ArgumentBean args = new ArgumentBean(arguments.toArray(new String[0]));

		StringBuffer messages = new StringBuffer();
		Handler handler = new Handler() {

			@Override
			public void publish(LogRecord record) {
				messages.append(record.getMessage()).append(record.getThrown() == null ? "" : " " + record.getThrown()).append('\n');
			}

			@Override
			public void flush() {
			}

			@Override
			public void close() {
			}
		};

		Level level = log.getLevel();
		log.addHandler(handler);
		log.setLevel(Level.ALL);
		try {
			new ArgumentProcessor().runScript(new CmdlineOperations(), args);
		} finally {
			log.removeHandler(handler);
			log.setLevel(level);
		}

		try (Stream<Path> files = Files.walk(output)) {
			assertEquals(List.of("song.mp3"), files.filter(Files::isRegularFile).map(f -> f.getFileName().toString()).collect(toList()));
		}
		return messages.toString();
	}

	@Test
	public void automatedMediaCenter(@TempDir Path folder) throws Throwable {
		String url = "http://" + address;
		amc(folder, "plex=" + address + ":PLEX", "emby=" + address + ":EMBY", "jellyfin=" + address + ":JELLY", "xbmc=" + address, "ntfy=" + url + "/topic", "webhook=" + url + "/hook");

		String all = String.join("\n", requests);
		for (String request : List.of("GET /library/sections/all/refresh?X-Plex-Token=PLEX", "POST /Library/Refresh [EMBY]", "POST /Library/Refresh [JELLY]", "\"method\":\"GUI.ShowNotification\"", "\"method\":\"VideoLibrary.Scan\"", "POST /topic [FileBot Pro] 1 file processed\nsong.mp3", "POST /hook {")) {
			assertTrue(all.contains(request), request + " in " + all);
		}
		assertFalse(all.contains("api_key"), all);
	}

	@Test
	public void automatedMediaCenterKeepsSecrets(@TempDir Path folder) throws Throwable {
		String url = "http://" + address;
		String messages = amc(folder, "plex=" + address + ":SECRET", "jellyfin=:SECRET", "discord=" + url + "/api/webhooks/1/SECRET", "ntfy=" + url + "/SECRET");
		assertTrue(messages.contains("Failed to refresh plex") && messages.contains("Failed to notify Discord") && messages.contains("Failed to send to ntfy"), messages);
		assertFalse(messages.contains("SECRET"), messages);
	}

	@ParameterizedTest
	@ValueSource(strings = { "music", "games" })
	public void automatedMediaCenterWithALabel(String label, @TempDir Path folder) throws Throwable {
		assertTrue(amc(folder, "ut_label=" + label).contains("Process as"));
	}

	@Test
	public void errorsNeverShowTheAddress() {
		assertEquals(0, Notifier.send(Map.of("discord", "http://" + address + "/missing"), FILES));

		String host = server.getAddress().getAddress().getHostAddress();
		assertEquals("address not found: " + host, Notifier.describe(new FileNotFoundException("http://" + address + "/api/webhooks/1/SECRET")));
		assertEquals("IOException: Server returned HTTP response code: 500 for URL: example.org", Notifier.describe(new IOException("Server returned HTTP response code: 500 for URL: https://example.org/bot123:SECRET/sendMessage")));
		assertEquals("http(s) address expected", Notifier.describe(assertThrows(IOException.class, () -> new URL("ntfy.sh/SECRET"))));
		assertEquals("http(s) address expected", Notifier.describe(assertThrows(IOException.class, () -> WebRequest.requireHttp(new URL("ftp://ntfy.sh/SECRET")))));
		assertEquals("IOException: example.org", Notifier.describe(new IOException("http://kodi:SECRET@example.org:8080/jsonrpc")));
		assertEquals("IOException: [::1]", Notifier.describe(new IOException("http://[::1]:8096/SECRET")));
	}

}

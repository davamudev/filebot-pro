package dev.davamu.filebotpro;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A diagnostic report is meant to be shared, so it must not give away keys, passwords or the name of the user
 */
public class DiagnosticsTest {

	@Test
	public void homeFolder() {
		assertEquals("Data: ~\\AppData\\Roaming\\FileBot Pro", Diagnostics.anonymize("Data: C:\\Users\\jane\\AppData\\Roaming\\FileBot Pro", "C:\\Users\\jane"));
		assertEquals("from [~/Downloads/a.mkv]", Diagnostics.anonymize("from [c:/users/JANE/Downloads/a.mkv]", "C:\\Users\\jane"));
		assertEquals("dir=~\\\\Media", Diagnostics.anonymize("dir=C:\\\\Users\\\\jane\\\\Media", "C:\\Users\\jane"));
		assertEquals("~/.filebot-pro/logs", Diagnostics.anonymize("/home/jane/.filebot-pro/logs", "/home/jane"));

		// other paths are left alone
		assertEquals("D:\\Media\\Movies", Diagnostics.anonymize("D:\\Media\\Movies", "C:\\Users\\jane"));
	}

	@Test
	public void secrets() {
		assertEquals("Fetch resource: https://api.example.org/3/movie/603?api_key=***", Diagnostics.anonymize("Fetch resource: https://api.example.org/3/movie/603?api_key=0123456789abcdef", "/home/jane"));
		assertEquals("apikey.themoviedb=***", Diagnostics.anonymize("apikey.themoviedb=0123456789abcdef", "/home/jane"));
		assertEquals("http.proxyPassword = ***\nhttp.proxyHost = proxy.example.org", Diagnostics.anonymize("http.proxyPassword = hunter2\nhttp.proxyHost = proxy.example.org", "/home/jane"));
		assertEquals("http.proxyUser=***", Diagnostics.anonymize("http.proxyUser=jane", "/home/jane"));

		// settings that are not secrets stay as they are
		assertEquals("threadPool=4", Diagnostics.anonymize("threadPool=4", "/home/jane"));
	}

	@Test
	public void tail(@TempDir Path folder) throws Exception {
		Path file = Files.writeString(folder.resolve("error.log"), "first line\nlast line\n");
		assertEquals("first line\nlast line\n", Diagnostics.tail(file.toFile()));
	}

}

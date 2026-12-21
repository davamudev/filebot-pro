package dev.davamu.filebotpro.web;

import static java.nio.charset.StandardCharsets.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URL;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * Requests against a server on this computer: the callers rely on these results and errors, whatever client sends the request
 */
public class WebRequestTest {

	private static HttpServer server;

	@BeforeAll
	public static void startServer() throws IOException {
		server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);

		server.createContext("/text", exchange -> respond(exchange, 200, "hello".getBytes(UTF_8), null));
		server.createContext("/gzip", exchange -> respond(exchange, 200, gzip("compressed text"), "gzip"));
		server.createContext("/missing", exchange -> respond(exchange, 404, "not here".getBytes(UTF_8), null));
		server.createContext("/gone", exchange -> respond(exchange, 410, new byte[0], null));
		server.createContext("/denied", exchange -> respond(exchange, 401, "no".getBytes(UTF_8), null));
		server.createContext("/error", exchange -> respond(exchange, 500, "oops".getBytes(UTF_8), null));
		server.createContext("/moved", exchange -> {
			exchange.getResponseHeaders().add("Location", "/text");
			respond(exchange, 302, new byte[0], null);
		});
		server.createContext("/cached", exchange -> {
			exchange.getResponseHeaders().add("ETag", "\"v1\"");
			boolean fresh = "\"v1\"".equals(exchange.getRequestHeaders().getFirst("If-None-Match")) || exchange.getRequestHeaders().getFirst("If-Modified-Since") != null;
			if (fresh) {
				exchange.sendResponseHeaders(304, -1);
				exchange.close();
			} else {
				respond(exchange, 200, "data".getBytes(UTF_8), null);
			}
		});
		server.createContext("/echo", exchange -> {
			String request = exchange.getRequestMethod() + " " + exchange.getRequestHeaders().getFirst("Content-Type") + " " + exchange.getRequestHeaders().getFirst("X-Test") + " " + new String(exchange.getRequestBody().readAllBytes(), UTF_8);
			respond(exchange, 200, request.getBytes(UTF_8), null);
		});

		server.start();
	}

	@AfterAll
	public static void stopServer() {
		server.stop(0);
	}

	private static void respond(HttpExchange exchange, int status, byte[] body, String encoding) throws IOException {
		if (encoding != null) {
			exchange.getResponseHeaders().add("Content-Encoding", encoding);
		}
		exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
		if (body.length > 0) {
			exchange.getResponseBody().write(body);
		}
		exchange.close();
	}

	private static byte[] gzip(String text) throws IOException {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (GZIPOutputStream out = new GZIPOutputStream(bytes)) {
			out.write(text.getBytes(UTF_8));
		}
		return bytes.toByteArray();
	}

	private static URL url(String path) throws IOException {
		return new URL("http", server.getAddress().getAddress().getHostAddress(), server.getAddress().getPort(), path);
	}

	private static String text(ByteBuffer data) {
		return UTF_8.decode(data).toString();
	}

	@Test
	public void fetch() throws Exception {
		assertEquals("hello", text(WebRequest.fetch(url("/text"))));
		assertEquals("compressed text", text(WebRequest.fetch(url("/gzip"))));
		assertEquals("hello", text(WebRequest.fetch(url("/moved"))), "redirect");
	}

	@Test
	public void notFound() {
		// a resource that does not exist is not an error for the callers, and is never requested again right away
		assertThrows(FileNotFoundException.class, () -> WebRequest.fetch(url("/missing")));
		assertThrows(FileNotFoundException.class, () -> WebRequest.fetch(url("/gone")));
	}

	@Test
	public void serverErrors() {
		IOException denied = assertThrows(IOException.class, () -> WebRequest.fetch(url("/denied")));
		assertTrue(denied.getMessage().contains("HTTP response code: 401"), denied.getMessage());

		IOException error = assertThrows(IOException.class, () -> WebRequest.fetch(url("/error")));
		assertTrue(error.getMessage().contains("HTTP response code: 500"), error.getMessage());
		assertFalse(error instanceof FileNotFoundException);
	}

	@Test
	public void notModified() throws Exception {
		Map<String, List<String>> headers = new HashMap<String, List<String>>();
		assertEquals("data", text(WebRequest.fetch(url("/cached"), 0, null, null, headers::putAll)));
		assertEquals("\"v1\"", WebRequest.getETag(headers).orElse(null));

		// nothing new: the caller keeps what it has
		assertNull(WebRequest.fetch(url("/cached"), 0, "\"v1\"", null, null));
		assertNull(WebRequest.fetchIfModified(url("/cached"), System.currentTimeMillis()));
	}

	@Test
	public void post() throws Exception {
		assertEquals("POST text/plain yes body", text(WebRequest.post(url("/echo"), "body".getBytes(UTF_8), "text/plain", Map.of("X-Test", "yes"))));
		assertEquals("POST application/x-www-form-urlencoded null q=x+y", text(WebRequest.post(url("/echo"), Map.of("q", "x y"), null)));
	}

	@Test
	public void requestHeaders() throws Exception {
		// headers that the client sets on its own are left out instead of failing the request
		Map<String, String> headers = Map.of("X-Test", "yes", "Content-Length", "0");
		assertEquals("GET null yes ", text(WebRequest.fetch(url("/echo"), 0, null, headers, null)));
	}

	@Test
	public void localFile(@org.junit.jupiter.api.io.TempDir java.nio.file.Path folder) throws Exception {
		// anything that is not a web address is still read
		java.nio.file.Path file = java.nio.file.Files.writeString(folder.resolve("file.txt"), "local");
		assertEquals("local", text(WebRequest.fetch(file.toUri().toURL())));
	}

}

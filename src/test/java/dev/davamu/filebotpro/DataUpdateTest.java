package dev.davamu.filebotpro;

import static java.nio.charset.StandardCharsets.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.InputStream;
import java.time.Instant;
import java.util.Map;

import org.junit.jupiter.api.Test;

import dev.davamu.filebotpro.DataUpdate.Entry;
import dev.davamu.filebotpro.DataUpdate.Manifest;

/**
 * The manifest of the detection data is read without the JSON library if the application has written it itself
 */
public class DataUpdateTest {

	private static final Manifest MANIFEST = Manifest.of(Map.of( //
			"anidb.txt.xz", new Entry("a715bda6", 1260216, Instant.parse("2026-11-08T19:17:08Z")), //
			"discdb.txt.xz", new Entry("58e75093", 951312, Instant.parse("2026-12-07T16:51:49Z"))));

	@Test
	public void asItIsWritten() {
		assertEquals(MANIFEST, Manifest.parse(MANIFEST.toJson().getBytes(UTF_8)));
		assertEquals(MANIFEST, Manifest.parse(MANIFEST.toJson().replace("\n", "\r\n").getBytes(UTF_8)));
		assertEquals(Manifest.EMPTY, Manifest.parse(Manifest.EMPTY.toJson().getBytes(UTF_8)));
	}

	@Test
	public void anyOtherLayout() {
		String json = MANIFEST.toJson();
		assertEquals(MANIFEST, Manifest.parse(json.replace("\n", "").replace("  ", " ").getBytes(UTF_8)));
		assertEquals(MANIFEST, Manifest.parse(json.replace("\"size\": 951312, \"date\": \"2026-12-07T16:51:49Z\"", "\"date\": \"2026-12-07T16:51:49Z\", \"size\": 951312").getBytes(UTF_8)));
		assertEquals(MANIFEST, Manifest.parse(json.replace("\"format\"", "\"comment\": \"new\",\n  \"format\"").getBytes(UTF_8)));
	}

	@Test
	public void mistakesAreNotIgnored() {
		assertThrows(IllegalArgumentException.class, () -> Manifest.parse(MANIFEST.toJson().replace("\"sha256\": \"a715bda6\", ", "").getBytes(UTF_8)));
		assertThrows(IllegalArgumentException.class, () -> Manifest.parse("{}".getBytes(UTF_8)));
	}

	@Test
	public void bundledData() throws Exception {
		try (InputStream in = DataUpdate.class.getResourceAsStream("data/manifest.json")) {
			String json = new String(in.readAllBytes(), UTF_8).replace("\r\n", "\n");

			// or else the application starts half a second later
			assertEquals(json, Manifest.parse(json.getBytes(UTF_8)).toJson());
		}
	}

}

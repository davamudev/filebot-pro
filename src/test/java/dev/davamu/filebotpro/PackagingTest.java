package dev.davamu.filebotpro;

import static dev.davamu.filebotpro.util.JsonUtilities.*;
import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Templates for other stores, which are only seen to be wrong after they have been published
 */
public class PackagingTest {

	private static final Path PACKAGING = Path.of("packaging");

	@Test
	public void scoop() throws Exception {
		String template = Files.readString(PACKAGING.resolve("scoop/filebot-pro.json"));
		Map<?, ?> manifest = asMap(readJson(template.replace("@{version}", "1.2.3").replace("@{sha256.x64}", "a".repeat(64)).replace("@{sha256.arm64}", "b".repeat(64))));
		assertEquals("1.2.3", manifest.get("version"));
		assertFalse(manifest.toString().contains("@{"), manifest.toString());

		// the same files as the ones of the next versions
		Map<?, ?> now = getMap(manifest, "architecture"), next = getMap(getMap(manifest, "autoupdate"), "architecture");
		assertEquals(now.keySet(), next.keySet());
		for (Object architecture : now.keySet()) {
			assertEquals(getString(getMap(now, String.valueOf(architecture)), "url"), getString(getMap(next, String.valueOf(architecture)), "url").replace("$version", "1.2.3"));
		}
	}

}

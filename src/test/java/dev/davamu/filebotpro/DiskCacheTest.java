package dev.davamu.filebotpro;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.nio.file.Path;
import java.time.Duration;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.davamu.filebotpro.mediainfo.MediaInfo.StreamKind;
import dev.davamu.filebotpro.web.Movie;

/**
 * What the application stores in its caches must be read back by the next run, and nothing else
 */
public class DiskCacheTest {

	private static Object store(Path folder, Object value) throws Exception {
		new DiskCache(folder, Duration.ofDays(1)).put(new Cache.Entry("key", value, 0));

		// another instance, like the next run of the application
		Cache.Entry entry = new DiskCache(folder, Duration.ofDays(1)).get("key");
		return entry == null ? null : entry.getObjectValue();
	}

	@Test
	public void mediaProperties(@TempDir Path folder) throws Exception {
		Map<StreamKind, List<Map<String, String>>> media = new EnumMap<StreamKind, List<Map<String, String>>>(StreamKind.class);
		media.put(StreamKind.General, List.of(Map.of("Format", "Matroska")));
		media.put(StreamKind.Audio, List.of(Map.of("Language", "es"), Map.of("Language", "en")));

		assertEquals(media, store(folder, media));
	}

	@Test
	public void lookupResults(@TempDir Path folder) throws Exception {
		Movie movie = new Movie("Avatar", 2009);
		assertEquals(movie, store(folder, movie));
		assertEquals(List.of("a", "b"), store(folder, List.of("a", "b")));
	}

	@Test
	public void otherTypesAreRejected(@TempDir Path folder) throws Exception {
		// a cache file is never trusted to hold anything but the types that are stored in caches
		assertNull(store(folder, new File("anything")));
	}

}

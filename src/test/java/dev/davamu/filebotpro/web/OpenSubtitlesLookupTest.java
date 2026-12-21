package dev.davamu.filebotpro.web;

import static java.util.Collections.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

/**
 * Looking up subtitles for many files: several at the same time, results in the order of the files, requests spaced out
 */
public class OpenSubtitlesLookupTest {

	@Test
	public void requestsStartSpacedOut() {
		OpenSubtitlesApi api = new OpenSubtitlesApi("key", "test");

		assertEquals(0, api.reserve(1000));
		assertEquals(250, api.reserve(1000));
		assertEquals(500, api.reserve(1000));

		// no wait after a pause
		assertEquals(0, api.reserve(5000));
		assertEquals(150, api.reserve(5100));
	}

	@Test
	public void filesAreLookedUpInParallelAndKeepTheirOrder() throws Exception {
		AtomicInteger running = new AtomicInteger();
		AtomicInteger peak = new AtomicInteger();

		OpenSubtitlesClient client = new OpenSubtitlesClient("key", "test") {

			@Override
			public List<SubtitleDescriptor> searchSubtitles(Map<String, Object> parameters) throws Exception {
				peak.accumulateAndGet(running.incrementAndGet(), Math::max);
				try {
					Thread.sleep(50);
					return nCopies(Integer.parseInt(parameters.get("query").toString()), null);
				} finally {
					running.decrementAndGet();
				}
			}
		};

		File[] files = new File[12];
		for (int i = 0; i < files.length; i++) {
			files[i] = new File("video" + i + ".mkv");
		}

		Map<File, List<SubtitleDescriptor>> results = client.getSubtitleList(files, f -> {
			int index = Integer.parseInt(f.getName().replaceAll("\\D", ""));
			return index == 3 ? null : singletonMap("query", index);
		});

		assertArrayEquals(files, results.keySet().toArray());

		List<Integer> sizes = new ArrayList<Integer>();
		results.values().forEach(it -> sizes.add(it.size()));
		assertEquals(List.of(0, 1, 2, 0, 4, 5, 6, 7, 8, 9, 10, 11), sizes);

		assertTrue(peak.get() > 1, "lookups ran one by one");
		assertTrue(peak.get() <= OpenSubtitlesClient.LOOKUP_THREADS, "too many lookups at once: " + peak);
	}

	@Test
	public void failedLookupFailsWithItsOwnError() {
		OpenSubtitlesClient client = new OpenSubtitlesClient("key", "test") {

			@Override
			public List<SubtitleDescriptor> searchSubtitles(Map<String, Object> parameters) throws Exception {
				throw new IOException("no network");
			}
		};

		IOException error = assertThrows(IOException.class, () -> client.getSubtitleList(new File[] { new File("a.mkv") }, f -> singletonMap("query", 1)));
		assertEquals("no network", error.getMessage());
	}

}

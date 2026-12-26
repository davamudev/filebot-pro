package dev.davamu.filebotpro.mediainfo;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Values as MediaInfo writes them, without the library itself
 */
public class MediaInfoTest {

	@ParameterizedTest
	@ValueSource(strings = { "2024-07-14 16:30:00 UTC", "UTC 2024-07-14 16:30:00", "2024-07-14 16:30:00.123 UTC", "2024-07-14 16:30:00 UTC / 2024-07-14 16:30:05 UTC" })
	public void encodedDate(String value) {
		assertEquals(Instant.parse("2024-07-14T16:30:00Z"), MediaInfo.parseDate(value));
	}

	@Test
	public void filesWithoutADate() {
		for (String value : new String[] { "", "yesterday", "2024", "2024-13-45 16:30:00 UTC", "1904-01-01 00:00:00 UTC", "1970-01-01 00:00:00 UTC" }) {
			assertNull(MediaInfo.parseDate(value), value);
		}
	}

}

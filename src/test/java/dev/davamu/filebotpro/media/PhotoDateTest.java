package dev.davamu.filebotpro.media;

import static java.nio.charset.StandardCharsets.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.TreeMap;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The date of photos is the one on the clock of the camera, wherever this computer is
 */
public class PhotoDateTest {

	private static final int MAKE = 0x010F, DATE = 0x0132, EXIF = 0x8769, ORIGINAL = 0x9003, DIGITIZED = 0x9004, OFFSET = 0x9011;

	private static final List<String> ZONES = List.of("Europe/Madrid", "America/New_York", "Asia/Tokyo", "UTC");

	private final TimeZone timeZone = TimeZone.getDefault();

	@TempDir
	Path folder;

	@AfterEach
	public void restore() {
		TimeZone.setDefault(timeZone);
	}

	@Test
	public void photosKeepTheTimeOnTheClock() throws Exception {
		File evening = photo("evening.jpg", Map.of(DATE, "2024:07:14 18:30:00"), Map.of(ORIGINAL, "2024:07:14 18:30:00"));
		File newYear = photo("new-year.jpg", Map.of(DATE, "2024:12:31 23:30:00"), Map.of());
		// a camera in another time zone
		File trip = photo("trip.jpg", Map.of(), Map.of(ORIGINAL, "2024:07:14 18:30:00", OFFSET, "+09:00"));

		for (String zone : ZONES) {
			TimeZone.setDefault(TimeZone.getTimeZone(zone));
			assertEquals(LocalDateTime.of(2024, 7, 14, 18, 30), date(evening).toLocalDateTime(), zone);
			assertEquals(LocalDateTime.of(2024, 12, 31, 23, 30), date(newYear).toLocalDateTime(), zone);
			assertEquals(OffsetDateTime.parse("2024-07-14T18:30:00+09:00"), date(trip).toOffsetDateTime(), zone);
		}
	}

	@ParameterizedTest
	@ValueSource(strings = { "2024:07:14 18:30:00", "2024-07-14 18:30:00", "2024/07/14 18:30:00", "2024-07-14T18:30:00", "2024:07:14 18:30", "2024:07:14  18:30:00", "2024:7:14 18:30:00", "2024:07:14 18:30:00.25", "2024:07:14 18:30:00,5", "2024:07:14 18:30:00 DST" })
	public void dateNotations(String date) throws Exception {
		assertEquals(LocalDateTime.of(2024, 7, 14, 18, 30), date(photo("photo.jpg", Map.of(DATE, "2025:03:01 10:00:00"), Map.of(ORIGINAL, date))).toLocalDateTime());
	}

	@Test
	public void timeZonesThatMakeNoSense() throws Exception {
		for (String offset : List.of("+25:00", "   :  ", "local")) {
			assertEquals(LocalDateTime.of(2024, 7, 14, 18, 30), date(photo("photo.jpg", Map.of(DATE, "2025:03:01 10:00:00"), Map.of(ORIGINAL, "2024:07:14 18:30:00", OFFSET, offset))).toLocalDateTime());
		}
	}

	@Test
	public void theHourThatIsSkippedInSpring() throws Exception {
		TimeZone.setDefault(TimeZone.getTimeZone("Europe/Madrid"));
		assertEquals(LocalDateTime.of(2024, 3, 31, 2, 30), date(photo("spring.jpg", Map.of(), Map.of(ORIGINAL, "2024:03:31 02:30:00"))).toLocalDateTime());
	}

	@Test
	public void theDateOfTheLastEditIsTheLastResort() throws Exception {
		Map<Integer, String> edited = Map.of(DATE, "2025:03:01 10:00:00");
		assertEquals(2024, date(photo("original.jpg", edited, Map.of(ORIGINAL, "2024:07:14 18:30:00"))).getYear());
		assertEquals(2023, date(photo("scan.jpg", edited, Map.of(DIGITIZED, "2023:07:14 18:30:00"))).getYear());
		assertEquals(2025, date(photo("edit.jpg", edited, Map.of())).getYear());

		// an unknown date does not hide the others
		assertEquals(2025, date(photo("unknown.jpg", edited, Map.of(ORIGINAL, "0000:00:00 00:00:00", DIGITIZED, "    :  :     :  :  "))).getYear());
		assertNull(date(photo("none.jpg", Map.of(DATE, "0000:00:00 00:00:00"), Map.of())));

		// raw photos may store all of them in the first directory
		File raw = file("raw.dng", tiff(Map.of(DATE, "2025:03:01 10:00:00", ORIGINAL, "2024:07:14 18:30:00"), Map.of()));
		assertEquals(2024, date(raw).getYear());
	}

	private static ZonedDateTime date(File file) throws Exception {
		return new ImageMetadata(file).getDateTaken().orElse(null);
	}

	private File file(String name, byte[] content) throws Exception {
		return Files.write(folder.resolve(name), content).toFile();
	}

	private File photo(String name, Map<Integer, String> image, Map<Integer, String> exif) throws Exception {
		byte[] tiff = tiff(image, exif);
		byte[] header = "Exif\0\0".getBytes(US_ASCII);
		return file(name, concat(new byte[] { (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE1 }, u16(2 + header.length + tiff.length), header, tiff, new byte[] { (byte) 0xFF, (byte) 0xD9 }));
	}

	/**
	 * Two directories of text tags, the second one is where cameras store the date
	 */
	private static byte[] tiff(Map<Integer, String> image, Map<Integer, String> exif) {
		Map<Integer, String> tags = new TreeMap<Integer, String>(image);
		tags.put(MAKE, "Camera Maker");
		int offset = 8 + size(tags) + 12;
		return concat("MM".getBytes(US_ASCII), u16(42), u32(8), directory(tags, 8, offset), directory(new TreeMap<Integer, String>(exif), offset, 0));
	}

	private static int size(Map<Integer, String> tags) {
		return 6 + tags.values().stream().mapToInt(s -> 12 + s.length() + 1).sum();
	}

	private static byte[] directory(Map<Integer, String> tags, int start, int exifOffset) {
		int count = tags.size() + (exifOffset > 0 ? 1 : 0);
		int position = start + 2 + 12 * count + 4;
		byte[] entries = u16(count), values = {};
		for (Map.Entry<Integer, String> it : tags.entrySet()) {
			byte[] value = (it.getValue() + '\0').getBytes(US_ASCII);
			entries = concat(entries, u16(it.getKey()), u16(2), u32(value.length), u32(position + values.length));
			values = concat(values, value);
		}
		if (exifOffset > 0) {
			entries = concat(entries, u16(EXIF), u16(4), u32(1), u32(exifOffset));
		}
		return concat(entries, u32(0), values);
	}

	private static byte[] u16(int value) {
		return ByteBuffer.allocate(2).putShort((short) value).array();
	}

	private static byte[] u32(int value) {
		return ByteBuffer.allocate(4).putInt(value).array();
	}

	private static byte[] concat(byte[]... parts) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		for (byte[] part : parts) {
			out.writeBytes(part);
		}
		return out.toByteArray();
	}

}

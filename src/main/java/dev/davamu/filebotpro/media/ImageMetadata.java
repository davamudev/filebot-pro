package dev.davamu.filebotpro.media;

import static java.nio.charset.StandardCharsets.*;
import static java.util.Arrays.*;
import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.Settings.*;
import static dev.davamu.filebotpro.util.JsonUtilities.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileFilter;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.net.MalformedURLException;
import java.net.URL;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.time.zone.ZoneRules;
import java.util.Date;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import com.drew.imaging.ImageMetadataReader;
import com.drew.imaging.ImageProcessingException;
import com.drew.lang.GeoLocation;
import com.drew.metadata.Directory;
import com.drew.metadata.Metadata;
import com.drew.metadata.Tag;
import com.drew.metadata.exif.ExifDirectoryBase;
import com.drew.metadata.exif.ExifIFD0Directory;
import com.drew.metadata.exif.GpsDirectory;
import com.drew.metadata.file.FileSystemDirectory;
import com.drew.metadata.mov.QuickTimeDirectory;
import com.drew.metadata.mov.metadata.QuickTimeMetadataDirectory;
import com.drew.metadata.mp4.Mp4Directory;

import dev.davamu.filebotpro.Cache;
import dev.davamu.filebotpro.CacheType;
import dev.davamu.filebotpro.util.FileUtilities.ExtensionFileFilter;
import dev.davamu.filebotpro.web.ApiKeys;

public class ImageMetadata {

	/** start option: what to do with the date of videos, "camera" if it is the time on the clock of the camera and "ignore" to leave videos out */
	public static final String VIDEO_DATE = "dev.davamu.filebotpro.media.videoDate";

	// 2024:07:14 18:30:00 in photos, 2024-07-14T18:30:00+0200 in videos
	private static final Pattern DATE_TIME = Pattern.compile("(\\d{4})\\D(\\d{1,2})\\D(\\d{1,2})[T\\s]+(\\d{1,2})\\D(\\d{2})(?:\\D(\\d{2}))?(?:[.,]\\d+)?\\s*(Z|[+-]\\d{2}:?\\d{2})?");

	private static final Set<String> HEADERS = Set.of("ftyp", "moov");
	private static final int MAX_HEADER_SIZE = 100_000_000;

	private final Metadata metadata;

	public ImageMetadata(File file) throws ImageProcessingException, IOException {
		if (!SUPPORTED_FILE_TYPES.accept(file)) {
			throw new IllegalArgumentException("Image type not supported: " + file);
		}

		metadata = ImageMetadataReader.readMetadata(file);

		// the library gives up on videos with more than 2 GB of pictures before the date
		if (file.length() > Integer.MAX_VALUE && VIDEO_FILE_TYPES.accept(file)) {
			ImageMetadataReader.readMetadata(new ByteArrayInputStream(readVideoHeader(file))).getDirectories().forEach(metadata::addDirectory);
		}
	}

	/**
	 * The parts of a video that describe it, without the pictures and the sound
	 */
	private static byte[] readVideoHeader(File file) throws IOException {
		ByteArrayOutputStream header = new ByteArrayOutputStream();
		try (RandomAccessFile video = new RandomAccessFile(file, "r")) {
			for (long position = 0, end = video.length(); position + 8 <= end;) {
				video.seek(position);
				long size = Integer.toUnsignedLong(video.readInt());
				byte[] type = new byte[4];
				video.readFully(type);
				if (size == 1) {
					size = video.readLong();
				} else if (size == 0) {
					size = end - position;
				}
				if (size < 8 || position + size > end) {
					break;
				}

				if (HEADERS.contains(new String(type, US_ASCII)) && size <= MAX_HEADER_SIZE) {
					byte[] data = new byte[(int) size];
					video.seek(position);
					video.readFully(data);
					header.write(data);
				}
				position += size;
			}
		}
		return header.toByteArray();
	}

	public Map<String, String> snapshot() {
		return snapshot(Tag::getTagName);
	}

	public Map<String, String> snapshot(Function<Tag, String> key) {
		return snapshot(key, d -> Stream.of("JPEG", "JFIF", "Interoperability", "Huffman", "File").noneMatch(d.getName()::equals));
	}

	public Map<String, String> snapshot(Function<Tag, String> key, Predicate<Directory> accept) {
		Map<String, String> values = new LinkedHashMap<String, String>();

		for (Directory directory : metadata.getDirectories()) {
			if (accept.test(directory)) {
				for (Tag tag : directory.getTags()) {
					String v = tag.getDescription();
					if (v != null && v.length() > 0) {
						values.put(key.apply(tag), v);
					}
				}
			}
		}

		return values;
	}

	public Optional<String> getName() {
		return extract(m -> m.getFirstDirectoryOfType(FileSystemDirectory.class)).map(d -> d.getString(FileSystemDirectory.TAG_FILE_NAME));
	}

	/**
	 * The time on the clock of the camera, which is never converted to another time zone. Only recent cameras store the time zone of their clock, for the others it is
	 * the one of this computer.
	 */
	public Optional<ZonedDateTime> getDateTaken() {
		// DateTime is the last resort, since programs change it when they edit the photo
		return getExifDate(ExifDirectoryBase.TAG_DATETIME_ORIGINAL, ExifDirectoryBase.TAG_TIME_ZONE_ORIGINAL) //
				.or(() -> getExifDate(ExifDirectoryBase.TAG_DATETIME_DIGITIZED, ExifDirectoryBase.TAG_TIME_ZONE_DIGITIZED)) //
				.or(() -> getExifDate(ExifDirectoryBase.TAG_DATETIME, ExifDirectoryBase.TAG_TIME_ZONE)) //
				.or(this::getRecordingDate);
	}

	private Optional<ZonedDateTime> getExifDate(int date, int timeZone) {
		String offset = getText(ExifDirectoryBase.class, timeZone).findFirst().orElse("");
		return getText(ExifDirectoryBase.class, date).map(s -> parseDateTime(s, offset)).filter(Objects::nonNull).findFirst();
	}

	/**
	 * The time a video was recorded. Apple devices store the time on their clock with its time zone. The field that all videos have is in UTC, but some cameras store the
	 * time on their clock there, and nothing in the file tells them apart.
	 */
	private Optional<ZonedDateTime> getRecordingDate() {
		String option = System.getProperty(VIDEO_DATE, "");
		if (option.equals("ignore")) {
			return Optional.empty();
		}

		// a video without a date says 1904 or 1970
		return getText(QuickTimeMetadataDirectory.class, QuickTimeMetadataDirectory.TAG_CREATION_DATE).map(s -> parseDateTime(s, "")).filter(d -> d != null && d.getYear() > 1970).findFirst().or(() -> {
			return Stream.concat(getInstant(QuickTimeDirectory.class, QuickTimeDirectory.TAG_CREATION_TIME), getInstant(Mp4Directory.class, Mp4Directory.TAG_CREATION_TIME)).findFirst().map(t -> {
				return option.equals("camera") ? atLocalTime(LocalDateTime.ofInstant(t, ZoneOffset.UTC)) : t.atZone(ZoneId.systemDefault());
			});
		});
	}

	private Stream<String> getText(Class<? extends Directory> type, int tag) {
		return metadata.getDirectoriesOfType(type).stream().map(d -> d.getString(tag)).filter(Objects::nonNull);
	}

	private Stream<Instant> getInstant(Class<? extends Directory> type, int tag) {
		return metadata.getDirectoriesOfType(type).stream().map(d -> d.getDate(tag)).filter(Objects::nonNull).map(Date::toInstant).filter(t -> t.isAfter(Instant.EPOCH.plus(365, ChronoUnit.DAYS)));
	}

	private static ZonedDateTime parseDateTime(String value, String offset) {
		// an unknown date is blank, e.g. "    :  :     :  :  "
		Matcher m = DATE_TIME.matcher(value.trim());
		if (!m.lookingAt()) {
			return null;
		}

		LocalDateTime time;
		try {
			int[] n = IntStream.rangeClosed(1, 6).map(i -> m.group(i) == null ? 0 : Integer.parseInt(m.group(i))).toArray();
			time = LocalDateTime.of(n[0], n[1], n[2], n[3], n[4], n[5]);
		} catch (DateTimeException e) {
			// e.g. 0000:00:00 00:00:00
			return null;
		}

		try {
			return time.atZone(ZoneOffset.of(m.group(7) != null ? m.group(7) : offset.trim()));
		} catch (DateTimeException e) {
			return atLocalTime(time);
		}
	}

	private static ZonedDateTime atLocalTime(LocalDateTime time) {
		ZoneId zone = ZoneId.systemDefault();
		ZoneRules rules = zone.getRules();
		// the hour that is skipped in spring exists on the clock of a camera that nobody has changed
		return time.atZone(rules.getValidOffsets(time).isEmpty() ? rules.getOffset(time) : zone);
	}

	public Optional<Map<CameraProperty, String>> getCameraModel() {
		return getCameraModel(ExifIFD0Directory.class, ExifIFD0Directory.TAG_MAKE, ExifIFD0Directory.TAG_MODEL) //
				.or(() -> getCameraModel(QuickTimeMetadataDirectory.class, QuickTimeMetadataDirectory.TAG_MAKE, QuickTimeMetadataDirectory.TAG_MODEL));
	}

	private Optional<Map<CameraProperty, String>> getCameraModel(Class<? extends Directory> type, int makerTag, int modelTag) {
		return extract(m -> m.getFirstDirectoryOfType(type)).map(d -> {
			String maker = d.getDescription(makerTag);
			String model = d.getDescription(modelTag);

			Map<CameraProperty, String> camera = new EnumMap<CameraProperty, String>(CameraProperty.class);
			if (maker != null) {
				camera.put(CameraProperty.maker, maker);
			}
			if (model != null) {
				camera.put(CameraProperty.model, model);
			}

			return camera;
		}).filter(m -> !m.isEmpty());
	}

	public enum CameraProperty {
		maker, model;
	}

	public Optional<Map<AddressComponent, String>> getLocationTaken() {
		return extract(m -> m.getFirstDirectoryOfType(GpsDirectory.class)).map(GpsDirectory::getGeoLocation).map(this::locate);
	}

	protected Map<AddressComponent, String> locate(GeoLocation location) {
		try {
			// e.g. https://maps.googleapis.com/maps/api/geocode/json?latlng=40.7470444,-073.9411611
			Cache cache = Cache.getCache("geocode", CacheType.Persistent);
			Object json = cache.json(location.getLatitude() + "," + location.getLongitude(), this::getGeocodeRequest).get();

			Map<AddressComponent, String> address = new EnumMap<AddressComponent, String>(AddressComponent.class);

			streamJsonObjects(json, "results").limit(1).forEach(r -> {
				streamJsonObjects(r, "address_components").forEach(a -> {
					String name = getString(a, "long_name");
					if (name != null) {
						for (Object type : getArray(a, "types")) {
							stream(AddressComponent.values()).filter(c -> c.name().equals(type)).findFirst().ifPresent(c -> {
								address.putIfAbsent(c, name);
							});
						}
					}
				});
			});

			return address;
		} catch (Exception e) {
			debug.warning(e::toString);
		}

		return null;
	}

	protected URL getGeocodeRequest(String position) throws MalformedURLException {
		// fail before the request so that an error response is not cached for this position
		return new URL("https://maps.googleapis.com/maps/api/geocode/json?latlng=" + position + "&sensor=false&key=" + ApiKeys.require("Google Geocoding", "google.geocode", getGeocodeKey()));
	}

	protected String getGeocodeKey() {
		return System.getProperty("cloud.google.geocode", getApiKey("google.geocode"));
	}

	public enum AddressComponent {
		country, administrative_area_level_1, administrative_area_level_2, administrative_area_level_3, administrative_area_level_4, sublocality, neighborhood, route;
	}

	public <T> Optional<T> extract(Function<Metadata, T> extract) {
		try {
			return Optional.ofNullable(extract.apply(metadata));
		} catch (Exception e) {
			debug.finest(format("Failed to extract image metadata: %s", e));
		}
		return Optional.empty();
	}

	/**
	 * The user does not want videos among photos
	 */
	public static boolean isIgnored(File file) {
		return "ignore".equals(System.getProperty(VIDEO_DATE)) && VIDEO_FILE_TYPES.accept(file);
	}

	public static final FileFilter VIDEO_FILE_TYPES = new ExtensionFileFilter("mov", "mp4", "m4v", "3g2", "3gp");
	public static final FileFilter SUPPORTED_FILE_TYPES = new ExtensionFileFilter("jpg", "jpeg", "png", "webp", "gif", "ico", "bmp", "tif", "tiff", "heic", "heif", "psd", "pcx", "raw", "crw", "cr2", "nef", "orf", "raf", "rw2", "rwl", "srw", "arw", "dng", "x3f", "mov", "mp4", "m4v", "3g2", "3gp");

}

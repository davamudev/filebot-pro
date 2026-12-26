package dev.davamu.filebotpro.mediainfo;

import static java.nio.charset.StandardCharsets.*;
import static java.util.stream.Collectors.*;
import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.util.RegularExpressions.*;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.lang.ref.Cleaner;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import com.sun.jna.WString;

import dev.davamu.filebotpro.media.ImageMetadata;
import dev.davamu.filebotpro.media.MediaCharacteristics;
import dev.davamu.filebotpro.mediainfo.MediaInfoLibrary.SizeT;

public class MediaInfo implements MediaCharacteristics {

	private Pointer handle;
	private Cleaner.Cleanable cleanable;

	public MediaInfo() {
		try {
			handle = MediaInfoLibrary.INSTANCE.New();
			cleanable = cleaner.register(this, new Finalizer(handle));
		} catch (LinkageError e) {
			throw new MediaInfoException(e);
		}
	}

	/**
	 * No native MediaInfo instance (see {@link CachedMediaInfo})
	 */
	protected MediaInfo(Void none) {
	}

	public synchronized MediaInfo open(File file) throws IOException, IllegalArgumentException {
		if (!file.isFile() || file.length() <= 0) {
			throw new IllegalArgumentException("Invalid media file: " + file);
		}

		String path = file.getCanonicalPath();

		if (preferOpenViaBuffer(path)) {
			try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
				if (openViaBuffer(raf)) {
					return this;
				}
				throw new IOException("Failed to initialize media info buffer: " + path);
			}
		}

		// open via file path
		if (0 != MediaInfoLibrary.INSTANCE.Open(handle, new WString(path))) {
			return this;
		}
		throw new IOException("Failed to open media file: " + path);
	}

	private boolean preferOpenViaBuffer(String path) {
		// on Windows file paths that are longer than 260 characters cannot be opened
		if (Platform.isWindows() && path.length() > 250)
			return true;

		// on Mac files that contain accents cannot be opened via JNA WString file paths due to encoding differences so we use the buffer interface instead for these files
		if (Platform.isMac() && !US_ASCII.newEncoder().canEncode(path))
			return true;

		return false;
	}

	private boolean openViaBuffer(RandomAccessFile f) throws IOException {
		byte[] buffer = new byte[BUFFER_SIZE]; // use large buffer to reduce JNA calls
		int read = -1;

		if (0 == MediaInfoLibrary.INSTANCE.Open_Buffer_Init(handle, f.length(), 0)) {
			return false;
		}

		do {
			read = f.read(buffer);
			int result = MediaInfoLibrary.INSTANCE.Open_Buffer_Continue(handle, buffer, new SizeT(Math.max(read, 0)));
			if ((result & 8) == 8) {
				break;
			}

			long gotoPos = MediaInfoLibrary.INSTANCE.Open_Buffer_Continue_GoTo_Get(handle);
			if (gotoPos >= 0) {
				f.seek(gotoPos);
				MediaInfoLibrary.INSTANCE.Open_Buffer_Init(handle, f.length(), gotoPos);
			}
		} while (read > 0);

		MediaInfoLibrary.INSTANCE.Open_Buffer_Finalize(handle);
		return true;
	}

	public synchronized String inform() {
		return MediaInfoLibrary.INSTANCE.Inform(handle).toString();
	}

	public String option(String option) {
		return option(option, "");
	}

	public synchronized String option(String option, String value) {
		return MediaInfoLibrary.INSTANCE.Option(handle, new WString(option), new WString(value)).toString();
	}

	public String get(StreamKind streamKind, int streamNumber, String parameter) {
		return get(streamKind, streamNumber, parameter, InfoKind.Text, InfoKind.Name);
	}

	public String get(StreamKind streamKind, int streamNumber, String parameter, InfoKind infoKind) {
		return get(streamKind, streamNumber, parameter, infoKind, InfoKind.Name);
	}

	public synchronized String get(StreamKind streamKind, int streamNumber, String parameter, InfoKind infoKind, InfoKind searchKind) {
		return MediaInfoLibrary.INSTANCE.Get(handle, streamKind.ordinal(), new SizeT(streamNumber), new WString(parameter), infoKind.ordinal(), searchKind.ordinal()).toString();
	}

	public String get(StreamKind streamKind, int streamNumber, int parameterIndex) {
		return get(streamKind, streamNumber, parameterIndex, InfoKind.Text);
	}

	public synchronized String get(StreamKind streamKind, int streamNumber, int parameterIndex, InfoKind infoKind) {
		return MediaInfoLibrary.INSTANCE.GetI(handle, streamKind.ordinal(), new SizeT(streamNumber), new SizeT(parameterIndex), infoKind.ordinal()).toString();
	}

	public synchronized int streamCount(StreamKind streamKind) {
		return MediaInfoLibrary.INSTANCE.Count_Get(handle, streamKind.ordinal(), SizeT.ANY);
	}

	public synchronized int parameterCount(StreamKind streamKind, int streamNumber) {
		return MediaInfoLibrary.INSTANCE.Count_Get(handle, streamKind.ordinal(), new SizeT(streamNumber));
	}

	@Override
	public String getVideoCodec() {
		return get(StreamKind.General, 0, "Video_Codec_List");
	}

	@Override
	public String getAudioCodec() {
		return get(StreamKind.General, 0, "Audio_Codec_List");
	}

	@Override
	public String getAudioLanguage() {
		return get(StreamKind.General, 0, "Audio_Language_List");
	}

	@Override
	public String getSubtitleCodec() {
		return get(StreamKind.General, 0, "Text_Codec_List");
	}

	@Override
	public String getSubtitleLanguage() {
		return get(StreamKind.General, 0, "Text_Language_List");
	}

	@Override
	public Duration getDuration() {
		long d = (long) Double.parseDouble(get(StreamKind.General, 0, "Duration"));
		return Duration.ofMillis(d);
	}

	@Override
	public Integer getWidth() {
		return Integer.parseInt(get(StreamKind.Video, 0, "Width"));
	}

	@Override
	public Integer getHeight() {
		return Integer.parseInt(get(StreamKind.Video, 0, "Height"));
	}

	public Double getBitRate() {
		return Double.parseDouble(get(StreamKind.General, 0, "OverallBitRate"));
	}

	@Override
	public Float getFrameRate() {
		return Float.parseFloat(get(StreamKind.Video, 0, "FrameRate"));
	}

	@Override
	public String getTitle() {
		return get(StreamKind.General, 0, "Title");
	}

	@Override
	public Instant getCreationTime() {
		return parseDate(get(StreamKind.General, 0, "Encoded_Date"));
	}

	// e.g. 2008-01-08 19:54:39 UTC, or UTC 2008-01-08 19:54:39 in older versions of MediaInfo
	private static final Pattern DATE = Pattern.compile("(?:UTC )?(\\d{4}-\\d{2}-\\d{2}) (\\d{2}:\\d{2}:\\d{2})");

	static Instant parseDate(String value) {
		Matcher m = DATE.matcher(value);
		if (!m.lookingAt()) {
			return null;
		}
		try {
			Instant time = LocalDateTime.parse(m.group(1) + "T" + m.group(2)).atZone(value.contains("UTC") ? ZoneOffset.UTC : ZoneId.systemDefault()).toInstant();
			// a file without a date says 1904 or 1970
			return time.isAfter(Instant.EPOCH.plus(365, ChronoUnit.DAYS)) ? time : null;
		} catch (DateTimeException e) {
			return null;
		}
	}

	public Map<StreamKind, List<Map<String, String>>> snapshot() {
		Map<StreamKind, List<Map<String, String>>> mediaInfo = new EnumMap<StreamKind, List<Map<String, String>>>(StreamKind.class);

		for (StreamKind streamKind : StreamKind.values()) {
			int streamCount = streamCount(streamKind);

			if (streamCount > 0) {
				List<Map<String, String>> streamInfoList = new ArrayList<Map<String, String>>(streamCount);

				for (int i = 0; i < streamCount; i++) {
					streamInfoList.add(snapshot(streamKind, i));
				}

				mediaInfo.put(streamKind, streamInfoList);
			}
		}

		return mediaInfo;
	}

	public Map<String, String> snapshot(StreamKind streamKind, int streamNumber) {
		Map<String, String> streamInfo = new LinkedHashMap<String, String>();

		for (int i = 0, count = parameterCount(streamKind, streamNumber); i < count; i++) {
			String value = get(streamKind, streamNumber, i, InfoKind.Text);

			if (value.length() > 0) {
				streamInfo.put(get(streamKind, streamNumber, i, InfoKind.Name), value);
			}
		}

		// MediaInfo does not support EXIF image metadata natively so we use the metadata-extractor library and implicitly merge that information in
		if (streamKind == StreamKind.Image && streamNumber == 0) {
			String path = get(StreamKind.General, 0, "CompleteName");
			try {
				Map<String, String> values = new ImageMetadata(new File(path)).snapshot(t -> {
					return Stream.of(t.getDirectoryName(), t.getTagName()).flatMap(NON_WORD::splitAsStream).distinct().collect(joining("_"));
				});
				streamInfo.putAll(values);
			} catch (IllegalArgumentException e) {
				// e.g. cover art embedded in a video file
				debug.finest(format("%s: %s", e, path));
			} catch (Throwable e) {
				debug.warning(format("%s: %s", e, path));
			}
		}

		return streamInfo;
	}

	@Override
	public synchronized void close() {
		if (cleanable != null) {
			cleanable.clean();
		}
	}

	public enum StreamKind {
		General, Video, Audio, Text, Chapters, Image, Menu;
	}

	public enum InfoKind {
		/**
		 * Unique name of parameter.
		 */
		Name,

		/**
		 * Value of parameter.
		 */
		Text,

		/**
		 * Unique name of measure unit of parameter.
		 */
		Measure,

		Options,

		/**
		 * Translated name of parameter.
		 */
		Name_Text,

		/**
		 * Translated name of measure unit.
		 */
		Measure_Text,

		/**
		 * More information about the parameter.
		 */
		Info,

		/**
		 * How this parameter is supported, could be N (No), B (Beta), R (Read only), W (Read/Write).
		 */
		HowTo,

		/**
		 * Domain of this piece of information.
		 */
		Domain;
	}

	public static String version() {
		return staticOption("Info_Version");
	}

	public static String parameters() {
		return staticOption("Info_Parameters");
	}

	public static String staticOption(String option) {
		return staticOption(option, "");
	}

	public static String staticOption(String option, String value) {
		try {
			return MediaInfoLibrary.INSTANCE.Option(null, new WString(option), new WString(value)).toString();
		} catch (LinkageError e) {
			throw new MediaInfoException(e);
		}
	}

	public static Map<StreamKind, List<Map<String, String>>> snapshot(File file) throws IOException {
		try (MediaInfo mi = new MediaInfo().open(file)) {
			return mi.snapshot();
		}
	}

	/**
	 * Use {@link Cleaner} instead of Object.finalize()
	 */
	private static final Cleaner cleaner = Cleaner.create();

	private static class Finalizer implements Runnable {

		private Pointer handle;

		public Finalizer(Pointer handle) {
			this.handle = handle;
		}

		@Override
		public void run() {
			MediaInfoLibrary.INSTANCE.Close(handle);
			MediaInfoLibrary.INSTANCE.Delete(handle);
		}
	}

	private static final int BUFFER_SIZE = 64 * 1024;

}

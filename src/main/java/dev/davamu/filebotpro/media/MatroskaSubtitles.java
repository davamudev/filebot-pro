package dev.davamu.filebotpro.media;

import static dev.davamu.filebotpro.Execute.*;
import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.util.FileUtilities.*;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import dev.davamu.filebotpro.Language;
import dev.davamu.filebotpro.mediainfo.MediaInfo;
import dev.davamu.filebotpro.mediainfo.MediaInfo.StreamKind;
import dev.davamu.filebotpro.subtitle.SubtitleNaming;

/**
 * Text subtitles inside Matroska files, saved as files next to the video with mkvextract (MKVToolNix): Movie.mkv gets Movie.eng.srt, Movie.spa.forced.ass, ...
 * Picture subtitles (PGS, VobSub) are left inside, since players cannot use them as loose files next to a video with another name.
 */
public final class MatroskaSubtitles {

	public static final String MKVEXTRACT = "dev.davamu.filebotpro.media.mkvextract";

	// --def extractLanguage=spa,eng
	public static final String LANGUAGE = "extractLanguage";

	public static String getMkvExtract() {
		return System.getProperty(MKVEXTRACT, "mkvextract");
	}

	public static class Track {

		public final int id; // as mkvextract counts the tracks of the file, from 0
		public final String codec;
		public final String language;
		public final String title;
		public final boolean isForced;

		public Track(int id, String codec, String language, String title, boolean isForced) {
			this.id = id;
			this.codec = codec == null ? "" : codec;
			this.language = language;
			this.title = title == null ? "" : title;
			this.isForced = isForced;
		}

		/**
		 * @return file extension for the subtitles of this track, or null for subtitles that are pictures
		 */
		public String getExtension() {
			switch (codec.toUpperCase()) {
			case "S_TEXT/UTF8":
			case "S_TEXT/ASCII":
				return "srt";
			case "S_TEXT/ASS":
			case "S_ASS":
				return "ass";
			case "S_TEXT/SSA":
			case "S_SSA":
				return "ssa";
			case "S_TEXT/WEBVTT":
				return "vtt";
			default:
				return null;
			}
		}

		/**
		 * @return language as in subtitle file names (e.g. eng), or null if the track has no known language
		 */
		public String getLanguageCode() {
			Language l = language == null ? null : Language.findLanguage(language);
			return l == null ? null : l.getRegionalTag() != null ? l.getRegionalTag() : l.getISO3();
		}

		public boolean isLanguage(String code) {
			Language a = language == null ? null : Language.findLanguage(language);
			Language b = Language.findLanguage(code);
			return a != null && b != null && a.getCode().equals(b.getCode());
		}
	}

	public static List<Track> read(File file) throws Exception {
		Map<StreamKind, List<Map<String, String>>> media = MediaInfo.snapshot(file);
		return read(media.get(StreamKind.Text));
	}

	// titles of tracks for the hearing impaired in a few languages
	private static final Pattern HEARING_IMPAIRED = Pattern.compile("\\bSDH\\b|\\bCC\\b|hearing.impaired|\\bsord[oa]s\\b|\\bsourds?\\b|malentendant|h(ö|oe)rgesch(ä|ae)digt|non.udenti\\b|\\bsurdos\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

	static List<Track> read(List<Map<String, String>> streams) {
		List<Track> tracks = new ArrayList<Track>();
		if (streams != null) {
			for (Map<String, String> stream : streams) {
				Integer id = getTrackId(stream);
				if (id != null) {
					tracks.add(new Track(id, stream.get("CodecID"), stream.get("Language"), stream.get("Title"), "Yes".equalsIgnoreCase(stream.get("Forced"))));
				}
			}
		}
		return tracks;
	}

	/**
	 * Position of the track in the file, or else its track number, which starts at 1
	 */
	private static Integer getTrackId(Map<String, String> stream) {
		try {
			String order = stream.get("StreamOrder");
			if (order != null && !order.isBlank()) {
				return Integer.parseInt(order.trim());
			}
			String id = stream.get("ID");
			return id == null || id.isBlank() ? null : Integer.parseInt(id.trim()) - 1;
		} catch (NumberFormatException e) {
			return null;
		}
	}

	/**
	 * @param languages
	 *            only extract the subtitles in these languages (all languages if empty)
	 * @return the file to write for each track: name.language[.forced|.SDH][.number].extension, leaving out files that already exist
	 */
	public static Map<Track, File> plan(File video, List<Track> tracks, Collection<String> languages) {
		Map<Track, File> files = new LinkedHashMap<Track, File>(), earlier = new LinkedHashMap<Track, File>();

		for (Track track : tracks) {
			String extension = track.getExtension();
			if (extension == null || (!languages.isEmpty() && languages.stream().noneMatch(track::isLanguage))) {
				continue;
			}

			String language = track.getLanguageCode();
			String forced = track.isForced || MatroskaTracks.FORCED.matcher(track.title).find() ? ".forced" : "";
			String tag = forced.isEmpty() && HEARING_IMPAIRED.matcher(track.title).find() && !"false".equals(System.getProperty(SubtitleNaming.SDH_TAG)) ? ".SDH" : forced;
			files.put(track, getTarget(video, (language == null ? "" : "." + language) + tag, extension, files.values()));

			// before 1.7.0 there was a number instead of .SDH, and .pob instead of .pt-BR
			earlier.put(track, getTarget(video, (language == null ? "" : "." + Language.findLanguage(track.language).getISO3()) + forced, extension, earlier.values()));
		}

		// leave out what has been extracted before
		Set<File> names = new HashSet<File>(files.values());
		boolean complete = earlier.values().stream().allMatch(File::exists);
		files.entrySet().removeIf(it -> {
			File before = earlier.get(it.getKey());
			return complete || it.getValue().exists() || (!names.contains(before) && before.exists());
		});
		return files;
	}

	private static File getTarget(File video, String suffix, String extension, Collection<File> others) {
		String name = getNameWithoutExtension(video.getName()) + suffix;

		// a second track of the same kind gets a number
		File target = new File(video.getParentFile(), name + "." + extension);
		for (int i = 2; others.contains(target); i++) {
			target = new File(video.getParentFile(), name + "." + i + "." + extension);
		}
		return target;
	}

	/**
	 * @return the subtitle files that have been written
	 */
	public static List<File> extract(File video, Map<Track, File> files) throws Exception {
		List<File> written = new ArrayList<File>();
		if (files.isEmpty()) {
			return written;
		}

		List<String> command = new ArrayList<String>();
		command.add(getMkvExtract());
		command.add(EmbeddedTags.argument(video));
		command.add("tracks");
		files.forEach((track, file) -> command.add(track.id + ":" + file.getPath()));

		log.fine(String.format("[subtitles] Extract %d subtitle tracks from [%s]", files.size(), video));
		execute(command, null);

		files.values().stream().filter(f -> f.isFile() && f.length() > 0).forEach(written::add);
		return written;
	}

	private MatroskaSubtitles() {
		throw new UnsupportedOperationException();
	}

}

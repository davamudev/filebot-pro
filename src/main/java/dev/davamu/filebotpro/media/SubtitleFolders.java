package dev.davamu.filebotpro.media;

import static java.util.Collections.*;
import static java.util.Comparator.*;
import static java.util.regex.Pattern.*;
import static java.util.stream.Collectors.*;
import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.MediaTypes.*;
import static dev.davamu.filebotpro.media.MediaDetection.*;
import static dev.davamu.filebotpro.subtitle.SubtitleUtilities.*;
import static dev.davamu.filebotpro.util.FileUtilities.*;

import java.io.File;
import java.text.Normalizer;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

import dev.davamu.filebotpro.Language;
import dev.davamu.filebotpro.Settings;
import dev.davamu.filebotpro.subtitle.SubtitleNaming;
import dev.davamu.filebotpro.web.Episode;
import dev.davamu.filebotpro.web.Movie;

/**
 * Subtitles that come in a folder of their own: Subs/2_English.srt next to the only video of a folder, or Subs/Firefly.S01E01/2_English.srt next to Firefly.S01E01.mkv. Their
 * names tell the language, but not which video they belong to.
 */
public final class SubtitleFolders {

	private static final Set<String> SUBTITLE_FOLDERS = Set.of("SUB", "SUBS", "SUBTITLE", "SUBTITLES");

	public static boolean isSubtitleFolder(File folder) {
		return SUBTITLE_FOLDERS.contains(folder.getName().toUpperCase(Locale.ROOT));
	}

	/**
	 * @return the folder where the video of a file in a subtitle folder is, or null if the file is not in a subtitle folder
	 */
	public static File getVideoFolder(File file) {
		File parent = file.getParentFile(), folder = parent == null ? null : parent.getParentFile();
		if (folder == null) {
			return null;
		}
		return isSubtitleFolder(parent) ? folder : isSubtitleFolder(folder) ? folder.getParentFile() : null;
	}

	/**
	 * @return the video next to the subtitle folder that a subtitle belongs to, or null if there is none or if it could be another one as well
	 */
	public static File getVideo(File subtitle) {
		File folder = Settings.useSubtitleFolders() && SUBTITLE_FILES.accept(subtitle) ? getVideoFolder(subtitle) : null;
		if (folder == null) {
			return null;
		}

		// all videos that are there, also those that are not going to be renamed
		List<File> videos = getChildren(folder, f -> VIDEO_FILES.accept(f) && f.isFile() && !f.isHidden() && !getClutterFileFilter().accept(f));

		// Subs/Firefly.S01E01/2_English.srt
		File parent = subtitle.getParentFile();
		if (!isSubtitleFolder(parent)) {
			return videos.stream().filter(f -> getName(f).equalsIgnoreCase(parent.getName())).findFirst().orElse(null);
		}

		// Subs/Firefly.S01E01.eng.srt or else Subs/2_English.srt
		return videos.stream().filter(f -> isDerived(subtitle, f)).max(comparingInt(f -> getName(f).length())).orElseGet(() -> videos.size() == 1 && isTrack(subtitle) ? videos.get(0) : null);
	}

	/**
	 * @param match
	 *            match of the subtitle: only movies and episodes have the same match as their video
	 */
	public static File getVideo(File subtitle, Object match) {
		return subtitle != null && (match instanceof Movie || match instanceof Episode) ? getVideo(subtitle) : null;
	}

	/**
	 * @return true for a file in a subtitle folder if its name only tells what kind of subtitle it is (e.g. 2_English), so that it is neither an episode nor a movie
	 */
	public static boolean isTrack(File subtitle) {
		return SUBTITLE_FILES.accept(subtitle) && getVideoFolder(subtitle) != null && parse(getName(subtitle)) != null;
	}

	/**
	 * Subtitles of the given files that are in a subtitle folder, with the video that they belong to, or null if they have to stay where they are because their video is not known
	 */
	public static Map<File, File> mapToVideos(Collection<File> files) {
		Set<File> selection = new HashSet<File>(files);
		Map<File, File> videos = new LinkedHashMap<File, File>();
		for (File file : files) {
			File video = getVideo(file);
			if (video != null && selection.contains(video)) {
				videos.put(file, video);
			} else if (isTrack(file)) {
				videos.put(file, null);
			}
		}
		return videos;
	}

	/**
	 * @return all subtitles of the video in subtitle folders
	 */
	public static List<File> getSubtitles(File video) {
		if (!Settings.useSubtitleFolders() || video.getParentFile() == null) {
			return emptyList();
		}
		return getChildren(video.getParentFile(), f -> f.isDirectory() && isSubtitleFolder(f)).stream().flatMap(folder -> {
			return Stream.concat(Stream.of(folder), getChildren(folder, f -> f.isDirectory() && f.getName().equalsIgnoreCase(getName(video))).stream());
		}).flatMap(folder -> getChildren(folder, SUBTITLE_FILES, HUMAN_NAME_ORDER).stream()).filter(f -> video.equals(getVideo(f))).collect(toList());
	}

	/**
	 * What is added to the name of the video, e.g. .eng, .eng.2, .eng.forced or .eng.SDH. It is different for each subtitle of a video, whether the others are renamed as well or not.
	 */
	public static String getTags(File subtitle, File video) {
		String tag = getTag(subtitle), extension = getExtension(subtitle);

		// names of the subtitles that are next to the video
		Set<String> taken = getChildren(video.getParentFile(), SUBTITLE_FILES).stream().filter(f -> isDerived(f, video) && extension.equalsIgnoreCase(getExtension(f))).map(f -> getTag(f).toLowerCase()).collect(toSet());

		List<File> tracks = getSubtitles(video).stream().filter(f -> extension.equalsIgnoreCase(getExtension(f)) && tag.equalsIgnoreCase(getTag(f))).collect(toList());

		// the first one is the one that is shown: not a much shorter one, which is likely to be a forced subtitle that does not say so
		long longest = tracks.stream().mapToLong(SubtitleFolders::getLength).max().orElse(0);
		tracks.sort(comparing(f -> getLength(f) * 4 < longest));

		int number = taken.contains(tag.toLowerCase()) ? 2 : 1;
		for (File track : tracks) {
			if (track.equals(subtitle)) {
				break;
			}
			number++;
		}
		return number == 1 ? tag : tag + '.' + number;
	}

	@FunctionalInterface
	public interface VideoFormat {
		String format(File video) throws Exception;
	}

	/**
	 * Add the language to the new name of a subtitle if the format does not tell it from its video, e.g. {n} ({y})
	 *
	 * @param name
	 *            new name of the subtitle
	 * @param format
	 *            new name of the video
	 */
	public static String addTags(File subtitle, Object match, String name, VideoFormat format) throws Exception {
		File video = getVideo(subtitle, match);
		return video != null && name.equals(format.format(video)) ? name + getTags(subtitle, video) : name;
	}

	// an .idx file is small, and the subtitles are in the .sub file with the same name
	private static long getLength(File file) {
		return "idx".equalsIgnoreCase(getExtension(file)) ? new File(file.getParentFile(), getName(file) + ".sub").length() : file.length();
	}

	private static String getTag(File file) {
		Track track = getTrack(file);
		String kind = track.forced ? ".forced" : track.hearingImpaired && !"false".equals(System.getProperty(SubtitleNaming.SDH_TAG)) ? ".SDH" : "";
		return (track.language == null ? "" : '.' + track.language) + kind;
	}

	/**
	 * @param language
	 *            code of the language in the names of subtitles, e.g. eng, or null
	 */
	public record Track(String language, boolean forced, boolean hearingImpaired) {

		public Language getLanguage() {
			return language == null ? null : Language.findLanguage(language);
		}

		/**
		 * @return tag as in the names of subtitles, e.g. forced, or null
		 */
		public String getCategory() {
			return forced ? "forced" : hearingImpaired ? "SDH" : null;
		}
	}

	/**
	 * What the name of a subtitle tells, or else its text
	 */
	public static Track getTrack(File file) {
		String name = getName(file);
		Track track = parse(name);
		if (track == null) {
			// Subs/Firefly.S01E01.eng.forced.srt
			String category = String.valueOf(releaseInfo.getSubtitleCategoryTag(name));
			track = new Track(getCode(releaseInfo.getSubtitleLanguageTag(name)), FORCED.matcher(category).find(), HEARING_IMPAIRED.matcher(category).find());
		}
		if (track.language == null) {
			return new Track(detectLanguage(file), track.forced, track.hearingImpaired);
		}
		return track;
	}

	private static final Pattern NUMBER = compile("^\\d{1,3}(?=[_. -]|$)[_. -]*");
	private static final Pattern FORCED = compile("(?<![\\p{L}\\p{N}])(forced|foreign|forzados?)(?![\\p{L}\\p{N}])", CASE_INSENSITIVE);
	private static final Pattern HEARING_IMPAIRED = compile("(?<![\\p{L}\\p{N}])(sdh|cc|hi|hearing[ ._-]impaired)(?![\\p{L}\\p{N}])", CASE_INSENSITIVE);

	// words that tell nothing about the language
	private static final Set<String> OTHER_WORDS = Set.of("european", "parisian", "iberian", "commentary", "comments", "full", "complete", "default", "original", "regular", "normal", "signs", "songs", "signs & songs", "signs and songs", "lyrics", "text", "track", "sub", "subs", "subtitle", "subtitles", "srt");

	/**
	 * @return null if there is anything else in the name, e.g. a title
	 */
	static Track parse(String name) {
		String s = NUMBER.matcher(Normalizer.normalize(name, Normalizer.Form.NFC)).replaceFirst("");
		if (s.equalsIgnoreCase("hi")) {
			return new Track("hin", false, false);
		}

		boolean forced = FORCED.matcher(s).find(), hearingImpaired = HEARING_IMPAIRED.matcher(s).find();
		s = HEARING_IMPAIRED.matcher(FORCED.matcher(s).replaceAll("")).replaceAll("").replaceAll("[(\\[]\\s*[)\\]]", "");

		String language = null;
		for (String part : s.split("[._,\\[\\]]+")) {
			// e.g. English 2
			part = part.replaceAll("^[\\s-]+|[\\s-]*\\d{0,2}[\\s-]*$", "").toLowerCase();
			if (part.isEmpty() || OTHER_WORDS.contains(part)) {
				continue;
			}
			String code = findCode(part);
			if (code == null) {
				return null;
			}
			// the first one, e.g. Brazilian.por
			if (language == null) {
				language = code;
			}
		}
		return new Track(language, forced, hearingImpaired);
	}

	private static String findCode(String name) {
		String code = getNames().get(simplify(name));
		if (code == null) {
			// e.g. English (US)
			code = getNames().get(simplify(name.replaceFirst("\\s*\\(.*\\)$", "")));
		}
		return code;
	}

	private static String simplify(String name) {
		return Normalizer.normalize(name, Normalizer.Form.NFD).replaceAll("\\p{M}+", "").toLowerCase();
	}

	private static Map<String, String> names;

	/**
	 * Codes by the names of all languages, in English and in the language itself, and by their codes
	 */
	private static synchronized Map<String, String> getNames() {
		if (names == null) {
			Map<String, String> map = new HashMap<String, String>();
			Map.of("latin american", "mx", "latin america", "mx", "latinoamericano", "mx", "latino", "mx", "castellano", "es", "castilian", "es").forEach((name, code) -> map.put(name, getCode(Language.getLanguage(code))));
			Map.of("portuguese (brazil)", "pb", "portuguese (brazilian)", "pb", "canadian", "qc", "french (canada)", "qc", "french (canadian)", "qc", "simplified", "zh", "traditional", "tw", "chinese simplified", "zh", "chinese traditional", "tw", "chinese (hong kong)", "hk").forEach((name, code) -> map.put(name, getCode(Language.getLanguage(code))));

			for (Language language : Language.availableLanguages()) {
				Stream.concat(language.getNames().stream(), Stream.of(language.getLocale().getDisplayLanguage(language.getLocale()), language.getRegionalTag())).filter(Objects::nonNull).forEach(name -> map.putIfAbsent(simplify(name), getCode(language)));
			}
			releaseInfo.getDefaultLanguageMap().forEach((name, locale) -> map.putIfAbsent(simplify(name), getCode(locale)));
			names = map;
		}
		return names;
	}

	private static String getCode(Locale locale) {
		if (locale == null) {
			return null;
		}
		Language language = Language.getLanguage(locale);
		return language == null ? locale.getLanguage() : getCode(language);
	}

	private static String getCode(Language language) {
		return language.getRegionalTag() != null ? language.getRegionalTag() : language.getISO3B();
	}

	// by path, length and date of the file
	private static final Cache<List<Object>, Optional<String>> detectedLanguages = Caffeine.newBuilder().expireAfterAccess(20, TimeUnit.MINUTES).build();

	private static String detectLanguage(File file) {
		return detectedLanguages.get(List.of(file, file.length(), file.lastModified()), k -> {
			try {
				return Optional.ofNullable(detectSubtitleLanguage(file)).map(SubtitleFolders::getCode);
			} catch (Exception e) {
				debug.fine(format("Failed to detect subtitle language: %s", e)); // e.g. pictures
				return Optional.empty();
			}
		}).orElse(null);
	}

	private SubtitleFolders() {
		throw new UnsupportedOperationException();
	}

}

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
import java.util.ArrayList;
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
		Content content = getContent(folder);

		// Subs/Firefly.S01E01/2_English.srt
		File parent = subtitle.getParentFile();
		if (!isSubtitleFolder(parent)) {
			return content.videos.get(parent.getName().toLowerCase());
		}

		// Subs/Firefly.S01E01.eng.srt
		String name = getBaseName(subtitle).toLowerCase();
		for (int i = name.length(); i > 0; i--) {
			if (i == name.length() || !Character.isLetterOrDigit(name.charAt(i))) {
				File video = content.videos.get(name.substring(0, i));
				if (video != null) {
					return video;
				}
			}
		}

		// Subs/2_English.srt
		return content.videoCount == 1 && isTrack(subtitle) ? content.videos.values().iterator().next() : null;
	}

	/**
	 * What matters in a folder
	 *
	 * @param videos
	 *            by name, in lower case
	 * @param folders
	 *            Subs folders, and the folders in a Subs folder
	 */
	private record Content(Map<String, File> videos, int videoCount, List<File> subtitles, List<File> folders) {
	}

	// a few folders are looked up many times for each subtitle, which takes minutes on a network drive if they are read every time
	private static final Cache<List<Object>, Content> contents = Caffeine.newBuilder().expireAfterWrite(20, TimeUnit.SECONDS).maximumSize(1000).build();

	private static Content getContent(File folder) {
		long lastModified = folder.lastModified();

		if (isRecent(lastModified)) {
			return readContent(folder);
		}
		return contents.get(List.of(folder, lastModified), k -> readContent(folder));
	}

	/**
	 * A folder that has just changed may change again without another time
	 */
	private static boolean isRecent(long lastModified) {
		return Math.abs(System.currentTimeMillis() - lastModified) < 2000;
	}

	private static Content readContent(File folder) {
		Map<String, File> videos = new LinkedHashMap<String, File>();
		List<File> subtitles = new ArrayList<File>(), folders = new ArrayList<File>();
		int videoCount = 0;

		// the name first, because each question about a file takes a while on a network drive
		boolean tracks = isSubtitleFolder(folder);
		for (File f : getChildren(folder, null, HUMAN_NAME_ORDER)) {
			if (SUBTITLE_FILES.accept(f)) {
				subtitles.add(f);
			} else if (VIDEO_FILES.accept(f)) {
				if (f.isFile() && !f.isHidden() && !getClutterFileFilter().accept(f)) {
					videos.putIfAbsent(getBaseName(f).toLowerCase(), f);
					videoCount++;
				}
			} else if ((tracks || isSubtitleFolder(f)) && f.isDirectory()) {
				folders.add(f);
			}
		}
		return new Content(videos, videoCount, subtitles, folders);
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
		File folder = SUBTITLE_FILES.accept(subtitle) ? getVideoFolder(subtitle) : null;
		if (folder == null || parse(getBaseName(subtitle)) == null) {
			return false;
		}

		// Subs/01.ass is the subtitle of an episode if there are several
		return !EPISODE_NUMBER.matcher(getBaseName(subtitle)).matches() || !isSubtitleFolder(subtitle.getParentFile()) || getContent(folder).videoCount < 2;
	}

	private static final Pattern EPISODE_NUMBER = compile("\\d{1,3}");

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
		return getFolders(video).stream().flatMap(f -> getContent(f).subtitles.stream()).filter(f -> video.equals(getVideo(f))).collect(toList());
	}

	/**
	 * The subtitle folders next to the video, and the folders in there that have the name of the video
	 */
	private static List<File> getFolders(File video) {
		String name = getBaseName(video);
		return getContent(video.getParentFile()).folders.stream().flatMap(folder -> {
			return Stream.concat(Stream.of(folder), getContent(folder).folders.stream().filter(f -> f.getName().equalsIgnoreCase(name)));
		}).collect(toList());
	}

	/**
	 * What is added to the name of the video, e.g. .eng, .eng.2, .eng.forced or .eng.SDH. It is different for each subtitle of a video, whether the others are renamed as well or not.
	 */
	public static String getTags(File subtitle, File video) {
		// as long as nothing changes in these folders
		List<Object> key = new ArrayList<Object>(List.of(video, video.getParentFile().lastModified(), String.valueOf(System.getProperty(SubtitleNaming.SDH_TAG))));
		getFolders(video).forEach(f -> key.add(f.lastModified()));

		Map<File, String> tags = key.stream().anyMatch(it -> it instanceof Long && isRecent((Long) it)) ? findTags(video) : videoTags.get(key, k -> findTags(video));
		return tags.getOrDefault(subtitle, getTag(subtitle));
	}

	private static final Cache<List<Object>, Map<File, String>> videoTags = Caffeine.newBuilder().expireAfterWrite(20, TimeUnit.SECONDS).maximumSize(1000).build();

	private static Map<File, String> findTags(File video) {
		// the subtitles that are next to the video, by what their name has as well, e.g. .eng.2
		Map<String, File> names = new HashMap<String, File>();
		String videoName = getBaseName(video).toLowerCase();
		for (File f : getContent(video.getParentFile()).subtitles) {
			String name = getBaseName(f).toLowerCase();
			if (name.startsWith(videoName) && (name.length() == videoName.length() || !Character.isLetterOrDigit(name.charAt(videoName.length())))) {
				names.putIfAbsent(getKey(f, name.substring(videoName.length())), f);
				names.putIfAbsent(getKey(f, getTag(f)), f);
			}
		}

		// the subtitles in the subtitle folders that would have the same name
		Map<String, List<File>> tracks = new LinkedHashMap<String, List<File>>();
		for (File f : getSubtitles(video)) {
			tracks.computeIfAbsent(getKey(f, getTag(f)), k -> new ArrayList<File>(1)).add(f);
		}

		Map<File, String> tags = new HashMap<File, String>();
		tracks.forEach((key, files) -> {
			// the first one is the one that is shown: not a much shorter one, which is likely to be a forced subtitle that does not say so
			if (files.size() > 1) {
				Map<File, Long> length = files.stream().collect(toMap(f -> f, SubtitleFolders::getLength));
				long longest = max(length.values());
				files.sort(comparing(f -> length.get(f) * 4 < longest));
			}

			for (File file : files) {
				String tag = getTag(file), name = tag;
				for (int i = 2; names.containsKey(getKey(file, name)); i++) {
					// it has been copied to the video before
					File other = names.get(getKey(file, name));
					if (!tags.containsKey(other) && equalsFileContent(other, file)) {
						break;
					}
					name = tag + '.' + i;
				}
				names.putIfAbsent(getKey(file, name), file);
				tags.put(file, name);
			}
		});
		return tags;
	}

	private static String getKey(File file, String tag) {
		return tag.toLowerCase() + '/' + String.valueOf(getExtension(file.getName())).toLowerCase();
	}

	private static String getBaseName(File file) {
		// does not have to ask the file system whether it is a folder
		return getNameWithoutExtension(file.getName());
	}

	// an .idx file is small, and the subtitles are in the .sub file with the same name
	private static long getLength(File file) {
		return "idx".equalsIgnoreCase(getExtension(file.getName())) ? new File(file.getParentFile(), getBaseName(file) + ".sub").length() : file.length();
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
		String name = getBaseName(file);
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

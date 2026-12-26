package dev.davamu.filebotpro.format;

import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.MediaTypes.*;
import static dev.davamu.filebotpro.util.FileUtilities.*;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Function;

import dev.davamu.filebotpro.Language;
import dev.davamu.filebotpro.media.SubtitleFolders;
import dev.davamu.filebotpro.web.Episode;
import dev.davamu.filebotpro.web.Movie;

/**
 * New names of subtitles: formats that do not tell the language, e.g. {n} ({y}), would give all subtitles of a video the same name
 */
public final class SubtitleNames {

	@FunctionalInterface
	public interface NameFormat {
		String format(File file) throws Exception;
	}

	private static boolean isSubtitle(File file, Object match) {
		return file != null && SUBTITLE_FILES.accept(file) && (match instanceof Movie || match instanceof Episode);
	}

	/**
	 * Add the language to the new name of a subtitle if the format does not tell it, and if that is what tells it from the others
	 *
	 * @param name
	 *            new name of the subtitle
	 * @param context
	 *            all files that are renamed, with their matches
	 * @param folder
	 *            output folder, or null if files stay in their folder unless the format has an absolute path
	 * @param format
	 *            new name of another file with the same match
	 */
	public static String addTags(File subtitle, Object match, String name, Map<File, ?> context, File folder, NameFormat format) throws Exception {
		if (!isSubtitle(subtitle, match)) {
			return name;
		}

		// Subs/2_English.srt goes next to the video, where the name of its language would be lost
		File video = SubtitleFolders.getVideo(subtitle);
		if (video != null) {
			return isNameOf(video, name, format) || isNameOfAnotherLanguage(subtitle, match, name, context, folder, format) ? insertTags(subtitle, name, SubtitleFolders.getTags(subtitle, video)) : name;
		}

		// Avatar.eng.srt and Avatar.spa.srt, but a file that has the name already keeps it
		if (getTarget(subtitle, name, folder).equals(new File(subtitle.getParentFile(), getNameWithoutExtension(subtitle.getName())))) {
			return name;
		}
		if (getSubtitlesWithSameName(subtitle, match, name, context, folder, format).isEmpty()) {
			return name;
		}

		MediaBindingBean bindings = new MediaBindingBean(match, subtitle, context);
		if (isNameOf(bindings.getInferredMediaFile(), name, format) || isNameOfAnotherLanguage(subtitle, match, name, context, folder, format)) {
			String tags = bindings.getSubtitleTags();
			return tags == null ? name : insertTags(subtitle, name, tags);
		}
		return name;
	}

	private static String insertTags(File subtitle, String name, String tags) {
		// some formats have the extension
		String extension = '.' + getExtension(subtitle.getName());
		return name.toLowerCase().endsWith(extension.toLowerCase()) ? name.substring(0, name.length() - extension.length()) + tags + name.substring(name.length() - extension.length()) : name + tags;
	}

	/**
	 * A format that gives the subtitle the same name as the video does not say anything about the subtitle
	 */
	private static boolean isNameOf(File video, String name, NameFormat format) {
		try {
			return VIDEO_FILES.accept(video) && name.equals(format.format(video));
		} catch (Exception e) {
			debug.fine(e::toString); // e.g. a video that cannot be read
			return false;
		}
	}

	private static boolean isNameOfAnotherLanguage(File subtitle, Object match, String name, Map<File, ?> context, File folder, NameFormat format) throws Exception {
		String language = getLanguage(subtitle, match, context);
		for (File it : getSubtitlesWithSameName(subtitle, match, name, context, folder, format)) {
			if (!Objects.equals(language, getLanguage(it, match, context))) {
				return true;
			}
		}
		return false;
	}

	private static String getLanguage(File subtitle, Object match, Map<File, ?> context) {
		try {
			Language language = new MediaBindingBean(match, subtitle, context).getLanguageTag();
			return language == null ? null : language.getCode();
		} catch (Exception e) {
			debug.fine(e::toString);
			return null;
		}
	}

	/**
	 * Other subtitles of the video that would replace this one. The ones of a Subs folder have a name of their own, unless this one is in there as well.
	 */
	private static List<File> getSubtitlesWithSameName(File subtitle, Object match, String name, Map<File, ?> context, File folder, NameFormat format) throws Exception {
		File target = getTarget(subtitle, name, folder);
		boolean track = SubtitleFolders.getVideo(subtitle) != null;

		List<File> files = new ArrayList<File>();
		for (Entry<File, ?> it : MatchContext.getFiles(context, match)) {
			File other = it.getKey();
			if (isSubtitle(other, match) && !other.equals(subtitle) && getExtension(other.getName()).equalsIgnoreCase(getExtension(subtitle.getName())) && (track || SubtitleFolders.getVideo(other) == null)) {
				if (CASE_INSENSITIVE_PATH_ORDER.compare(target, getTarget(other, format.format(other), folder)) == 0) {
					files.add(other);
				}
			}
		}
		return files;
	}

	/**
	 * Where a file goes: a subtitle in a Subs folder goes next to its video
	 */
	private static File getTarget(File subtitle, String name, File folder) {
		File target = new File(name);
		if (target.isAbsolute()) {
			return target;
		}
		File video = SubtitleFolders.getVideo(subtitle);
		return folder != null ? new File(folder, name) : resolve(video != null ? video : subtitle, target);
	}

	/**
	 * Formats that only tell the language, e.g. {n}.{lang.ISO2}, give two English subtitles of a video the same name: the second one gets a number, so that it does not replace the first
	 * one
	 *
	 * @param destinations
	 *            new path of each file
	 * @param matches
	 *            match of each file
	 */
	public static void setNumbers(Map<File, File> destinations, Function<File, Object> matches) {
		Map<File, File> names = new TreeMap<File, File>(CASE_INSENSITIVE_PATH_ORDER);
		List<File> subtitles = new ArrayList<File>();

		// files that have their name already keep it
		destinations.forEach((file, destination) -> {
			if (isSubtitle(file, matches.apply(file)) && !resolve(file, destination).equals(file)) {
				subtitles.add(file);
			} else {
				names.putIfAbsent(resolve(file, destination), file);
			}
		});

		for (File file : subtitles) {
			File destination = destinations.get(file), unique = destination;

			// a format that gives several episodes the same name is another problem
			File other = names.get(resolve(file, destination));
			if (other != null && isSubtitle(other, matches.apply(other)) && matches.apply(file).equals(matches.apply(other))) {
				for (int i = 2; names.containsKey(resolve(file, unique)); i++) {
					unique = new File(destination.getParentFile(), getName(destination) + '.' + i + '.' + getExtension(destination));
				}
				destinations.put(file, unique);
			}
			names.putIfAbsent(resolve(file, unique), file);
		}
	}

	private SubtitleNames() {
		throw new UnsupportedOperationException();
	}

}

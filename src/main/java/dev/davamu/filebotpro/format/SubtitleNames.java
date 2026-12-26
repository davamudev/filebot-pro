package dev.davamu.filebotpro.format;

import static dev.davamu.filebotpro.MediaTypes.*;
import static dev.davamu.filebotpro.util.FileUtilities.*;

import java.io.File;
import java.util.Map;
import java.util.Map.Entry;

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

	/**
	 * Add the language to the new name of a subtitle if that is what tells it from the others
	 *
	 * @param name
	 *            new name of the subtitle
	 * @param context
	 *            all files that are renamed, with their matches
	 * @param format
	 *            new name of another file with the same match
	 */
	public static String addTags(File subtitle, Object match, String name, Map<File, ?> context, NameFormat format) throws Exception {
		if (subtitle == null || !SUBTITLE_FILES.accept(subtitle) || !(match instanceof Movie || match instanceof Episode)) {
			return name;
		}

		// Subs/2_English.srt goes next to the video, where the name of its language would be lost
		File video = SubtitleFolders.getVideo(subtitle);
		if (video != null) {
			return name.equals(format.format(video)) ? name + SubtitleFolders.getTags(subtitle, video) : name;
		}

		// Avatar.eng.srt and Avatar.spa.srt
		for (Entry<File, ?> it : context.entrySet()) {
			File other = it.getKey();
			if (match.equals(it.getValue()) && SUBTITLE_FILES.accept(other) && !other.equals(subtitle) && getExtension(other).equalsIgnoreCase(getExtension(subtitle)) && name.equals(format.format(other))) {
				String tags = new MediaBindingBean(match, subtitle, context).getSubtitleTags();
				return tags == null ? name : name + tags;
			}
		}
		return name;
	}

	private SubtitleNames() {
		throw new UnsupportedOperationException();
	}

}

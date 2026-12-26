package dev.davamu.filebotpro.subtitle;

import static java.util.Arrays.*;
import static java.util.stream.Collectors.*;
import static dev.davamu.filebotpro.util.FileUtilities.*;

import java.io.File;
import java.util.List;

import dev.davamu.filebotpro.web.SubtitleDescriptor;

public enum SubtitleNaming {

	ORIGINAL {

		@Override
		public String format(File video, SubtitleDescriptor subtitle, String ext) {
			// the name comes from the subtitle provider: never let it point outside the folder of the video
			return validateFileName(String.format("%s.%s", subtitle.getName(), ext));
		}

		@Override
		public String toString() {
			return "Keep Original";
		}
	},

	MATCH_VIDEO {

		@Override
		public String format(File video, SubtitleDescriptor subtitle, String ext) {
			return validateFileName(SubtitleUtilities.formatSubtitle(getName(video), null, ext));
		}

		@Override
		public String toString() {
			return "Match Video";
		}
	},

	MATCH_VIDEO_ADD_LANGUAGE_TAG {

		@Override
		public String format(File video, SubtitleDescriptor subtitle, String ext) {
			return validateFileName(SubtitleUtilities.formatSubtitle(getName(video), subtitle.getLanguageName(), getTag(subtitle), ext));
		}

		@Override
		public String toString() {
			return "Match Video and Language";
		}
	};

	/** start option: false for subtitles for the hearing impaired without .SDH in their name */
	public static final String SDH_TAG = "dev.davamu.filebotpro.subtitle.sdhTag";

	public abstract String format(File video, SubtitleDescriptor subtitle, String ext);

	/**
	 * @return what media servers read in the name of the file, e.g. Movie.eng.forced.srt, or null if there is nothing special about the subtitle
	 */
	public static String getTag(SubtitleDescriptor subtitle) {
		if (subtitle.isForced()) {
			return "forced";
		}
		return subtitle.isHearingImpaired() && !"false".equals(System.getProperty(SDH_TAG)) ? "SDH" : null;
	}

	public static List<String> names() {
		return stream(values()).map(Enum::name).collect(toList());
	}

	public static SubtitleNaming forName(String name) {
		for (SubtitleNaming naming : values()) {
			if (naming.name().equalsIgnoreCase(name)) {
				return naming;
			}
		}

		throw new IllegalArgumentException(String.format("%s not in %s", name, names()));
	}

}

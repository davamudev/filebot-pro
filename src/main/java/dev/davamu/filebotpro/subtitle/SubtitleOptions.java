package dev.davamu.filebotpro.subtitle;

import static dev.davamu.filebotpro.Logging.*;

import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import dev.davamu.filebotpro.web.SubtitleDescriptor;

/**
 * Which subtitles are downloaded if nobody picks them by hand
 *
 * @param forced
 *            subtitles that only translate the parts in a foreign language: none, as well as the full ones, or instead of the full ones
 * @param hearingImpaired
 *            subtitles that also describe the sounds: none, like any other, or only these
 */
public record SubtitleOptions(Choice forced, Choice hearingImpaired) {

	public enum Choice {
		exclude, include, only
	}

	/** start options */
	public static final String FORCED = "dev.davamu.filebotpro.subtitle.forced";
	public static final String HEARING_IMPAIRED = "dev.davamu.filebotpro.subtitle.sdh";

	/**
	 * The options of the user
	 */
	public static SubtitleOptions getDefault() {
		return new SubtitleOptions(getProperty(FORCED, Choice.exclude), getProperty(HEARING_IMPAIRED, Choice.include));
	}

	private static Choice getProperty(String key, Choice defaultValue) {
		try {
			return getChoice(System.getProperty(key), defaultValue);
		} catch (IllegalArgumentException e) {
			debug.warning(format("Illegal value: %s: %s", key, e.getMessage()));
			return defaultValue;
		}
	}

	/**
	 * @param defines
	 *            the options of this run, e.g. --def forcedSubtitles=include
	 */
	public static SubtitleOptions of(Map<String, String> defines) {
		SubtitleOptions options = getDefault();
		return new SubtitleOptions(getChoice(defines.get("forcedSubtitles"), options.forced), getChoice(defines.get("hearingImpairedSubtitles"), options.hearingImpaired));
	}

	private static Choice getChoice(String value, Choice defaultValue) {
		if (value == null || value.isBlank()) {
			return defaultValue;
		}
		for (Choice choice : Choice.values()) {
			if (choice.name().equalsIgnoreCase(value.trim())) {
				return choice;
			}
		}
		throw new IllegalArgumentException(String.format("%s not in %s", value, List.of(Choice.values())));
	}

	/**
	 * @return the subtitles to get for each video: false for a full one, and true for a forced one
	 */
	public List<Boolean> getKinds(SubtitleNaming naming) {
		switch (forced) {
		case only:
			return List.of(true);
		case include:
			// not if both would have the same name
			return naming == SubtitleNaming.MATCH_VIDEO_ADD_LANGUAGE_TAG ? List.of(false, true) : List.of(false);
		default:
			return List.of(false);
		}
	}

	public Predicate<SubtitleDescriptor> getFilter(boolean forced) {
		return s -> s.isForced() == forced && (forced || hearingImpaired == Choice.include || s.isHearingImpaired() == (hearingImpaired == Choice.only));
	}

	/**
	 * @param tag
	 *            tag in the name of a subtitle that is there already, e.g. forced, or null
	 * @return true if there is no need for another subtitle
	 */
	public boolean isSatisfiedBy(String tag, boolean forced) {
		List<String> tags = tag == null ? List.of() : List.of(tag.toLowerCase().split("[._-]"));
		if (forced != (tags.contains("forced") || tags.contains("foreign"))) {
			return false;
		}
		// names may not say that a subtitle is for the hearing impaired
		return forced || hearingImpaired != Choice.only || "false".equals(System.getProperty(SubtitleNaming.SDH_TAG)) || tags.stream().anyMatch(List.of("sdh", "hi", "cc")::contains);
	}

}

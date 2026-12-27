package dev.davamu.filebotpro.media;

import static dev.davamu.filebotpro.Execute.*;
import static dev.davamu.filebotpro.Logging.*;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import dev.davamu.filebotpro.Language;
import dev.davamu.filebotpro.mediainfo.MediaInfo;
import dev.davamu.filebotpro.mediainfo.MediaInfo.StreamKind;

/**
 * Set which audio and subtitle track of a Matroska file plays by default, by language, and mark forced subtitles (--apply tracks). Only the track flags in the
 * header are changed with mkvpropedit (MKVToolNix): nothing is remuxed, and a file that already has the right flags is not touched.
 *
 * <pre>
 * --apply tracks --def audioLanguage=spa,eng subtitleLanguage=spa
 * </pre>
 */
public final class MatroskaTracks {

	public static final String AUDIO_LANGUAGE = "audioLanguage";
	public static final String SUBTITLE_LANGUAGE = "subtitleLanguage";
	public static final List<String> LANGUAGES = List.of(AUDIO_LANGUAGE, SUBTITLE_LANGUAGE);

	// no default subtitle track (forced subtitles are left alone)
	public static final String NONE = "none";

	// subtitle tracks that only translate the parts in a foreign language say so in their name
	static final Pattern FORCED = Pattern.compile("\\bforced\\b|\\bforzad[oa]s?\\b|\\bforc[ée]s?\\b|\\bzwangs", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

	/**
	 * Audio or subtitle track as the file has it
	 */
	public static class Track {

		public final char type; // a for audio, s for subtitles
		public final int number; // 1 for the first track of its type
		public final String language;
		public final String title;
		public final boolean isDefault;
		public final boolean isForced;

		public Track(char type, int number, String language, String title, boolean isDefault, boolean isForced) {
			this.type = type;
			this.number = number;
			this.language = language;
			this.title = title == null ? "" : title;
			this.isDefault = isDefault;
			this.isForced = isForced;
		}

		public boolean isLanguage(String code) {
			Language a = Language.findLanguage(language);
			Language b = Language.findLanguage(code);
			return a != null && b != null && a.getCode().equals(b.getCode());
		}

		/**
		 * Selector of mkvpropedit, e.g. track:a2 for the second audio track
		 */
		public String selector() {
			return "track:" + type + number;
		}
	}

	public static List<Track> read(File file) throws Exception {
		Map<StreamKind, List<Map<String, String>>> media = MediaInfo.snapshot(file);

		List<Track> tracks = new ArrayList<Track>();
		addTracks(tracks, 'a', media.get(StreamKind.Audio));
		addTracks(tracks, 's', media.get(StreamKind.Text));
		return tracks;
	}

	private static void addTracks(List<Track> tracks, char type, List<Map<String, String>> streams) {
		if (streams != null) {
			for (int i = 0; i < streams.size(); i++) {
				Map<String, String> stream = streams.get(i);
				tracks.add(new Track(type, i + 1, stream.get("Language"), stream.get("Title"), "Yes".equalsIgnoreCase(stream.get("Default")), "Yes".equalsIgnoreCase(stream.get("Forced"))));
			}
		}
	}

	/**
	 * @param audio
	 *            languages of the audio track to play by default, the preferred one first (empty to leave the audio tracks as they are)
	 * @param subtitles
	 *            languages of the subtitle track to show by default, "none" to show none, or empty to leave the subtitle tracks as they are
	 * @return options for mkvpropedit, or an empty list if the file already has the right flags
	 */
	public static List<String> plan(List<Track> tracks, List<String> audio, List<String> subtitles) {
		List<String> options = new ArrayList<String>();

		// audio: the first track in the preferred language plays by default
		Track defaultAudio = find(tracks, 'a', audio, false);
		for (Track track : tracks) {
			if (track.type == 'a' && defaultAudio != null) {
				set(options, track, track == defaultAudio, null);
			}
		}

		// subtitles: forced tracks are marked as such, and never become the default full subtitles
		boolean none = subtitles.stream().anyMatch(NONE::equalsIgnoreCase);
		Track defaultSubtitle = none ? null : find(tracks, 's', subtitles, true);

		for (Track track : tracks) {
			if (track.type != 's') {
				continue;
			}

			boolean forced = track.isForced || FORCED.matcher(track.title).find();
			Boolean isDefault = forced ? null : defaultSubtitle != null ? Boolean.valueOf(track == defaultSubtitle) : none ? Boolean.FALSE : null;
			set(options, track, isDefault, forced && !track.isForced ? Boolean.TRUE : null);
		}

		return options;
	}

	private static Track find(List<Track> tracks, char type, List<String> languages, boolean skipForced) {
		for (String language : languages) {
			for (Track track : tracks) {
				if (track.type == type && track.isLanguage(language) && !(skipForced && (track.isForced || FORCED.matcher(track.title).find()))) {
					return track;
				}
			}
		}
		return null;
	}

	/**
	 * Add the options for one track, but only for the flags that change
	 */
	private static void set(List<String> options, Track track, Boolean isDefault, Boolean isForced) {
		List<String> flags = new ArrayList<String>();
		if (isDefault != null && isDefault != track.isDefault) {
			flags.add("flag-default=" + (isDefault ? 1 : 0));
		}
		if (isForced != null && isForced != track.isForced) {
			flags.add("flag-forced=" + (isForced ? 1 : 0));
		}

		if (flags.size() > 0) {
			options.add("--edit");
			options.add(track.selector());
			for (String flag : flags) {
				options.add("--set");
				options.add(flag);
			}
		}
	}

	/**
	 * @return true if the flags of the file have been changed
	 */
	public static boolean apply(File file, List<String> audio, List<String> subtitles) throws Exception {
		List<String> options = plan(read(file), audio, subtitles);
		if (options.isEmpty()) {
			return false;
		}

		List<String> command = new ArrayList<String>();
		command.add(EmbeddedTags.getMkvPropEdit());
		command.add(EmbeddedTags.argument(file));
		command.addAll(options);

		log.fine(String.format("[tracks] %s %s", file.getName(), String.join(" ", options)));
		execute(command, null);
		return true;
	}

	private MatroskaTracks() {
		throw new UnsupportedOperationException();
	}

}

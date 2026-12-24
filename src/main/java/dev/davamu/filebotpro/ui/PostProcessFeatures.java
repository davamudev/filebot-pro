package dev.davamu.filebotpro.ui;

import java.nio.file.FileSystems;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import com.sun.jna.Platform;

import dev.davamu.filebotpro.cli.PostProcess;
import dev.davamu.filebotpro.cli.PostProcess.Feature;

/**
 * Post-processing features that can be picked in the user interface (Attributes tool and Rename Options)
 */
public final class PostProcessFeatures {

	private PostProcessFeatures() {
	}

	/**
	 * @return features that work on this platform and need no further options
	 */
	public static List<Feature> getFeatures() {
		List<Feature> features = new ArrayList<Feature>();
		for (Feature feature : Feature.values()) {
			// extras and prune need the source files
			if (feature == Feature.extras || feature == Feature.prune) {
				continue;
			}
			// media servers, notification services and track languages are set up with --def on the command line
			if (feature.isRemote() || feature == Feature.tracks) {
				continue;
			}
			// Finder tags only exist on macOS
			if (feature == Feature.finder && !Platform.isMac()) {
				continue;
			}
			// POSIX permissions do not exist on Windows
			if (feature == Feature.chmod && !FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
				continue;
			}
			features.add(feature);
		}
		return features;
	}

	/**
	 * @param value
	 *            stored selection, e.g. "artwork nfo" (features that are not available here are ignored)
	 */
	public static Set<Feature> parse(String value) {
		Set<Feature> selection = EnumSet.noneOf(Feature.class);
		if (value != null) {
			List<String> names = List.of(value.trim().split("\\s+"));
			getFeatures().stream().filter(f -> names.contains(f.name())).forEach(selection::add);
		}
		return selection;
	}

	public static String format(Collection<Feature> selection) {
		return String.join(" ", selection.stream().map(Feature::name).toList());
	}

	public static String getFeatureLabel(Feature feature) {
		switch (feature) {
		case artwork:
			return "Artwork";
		case cover:
			return "Cover";
		case thumbnail:
			return "Thumbnail";
		case nfo:
			return "NFO";
		case url:
			return "URL";
		case metadata:
			return "Tags";
		case subtitles:
			return "Subtitles";
		case trakt:
			return "Trakt";
		case srt:
			return "SRT";
		case finder:
			return "Finder Tags";
		case touch:
			return "Touch";
		case chmod:
			return "Chmod";
		default:
			return "Date";
		}
	}

	public static String getFeatureDescription(Feature feature) {
		switch (feature) {
		case artwork:
			return "Download posters, backdrops and episode thumbnails";
		case cover:
			return "Write cover.jpg for each folder, reusing local posters before downloading one";
		case thumbnail:
			return "Make the thumbnails that Synology and QNAP NAS show for videos";
		case nfo:
			return "Write .nfo files for Kodi, Plex, Emby and Jellyfin";
		case url:
			return "Write a .url shortcut to the movie or series page";
		case metadata:
			return "Write title, series, season, episode and date into mkv (mkvpropedit) and mp4 (AtomicParsley) files, and attach the cover";
		case trakt:
			return "Add the movies and episodes to your collection at Trakt (sign in under Preferences first)";
		case subtitles:
			return "Save the text subtitles inside mkv files as files next to the video (mkvextract)";
		case srt:
			return "Convert subtitle files to SubRip (.srt) with UTF-8 encoding";
		case finder:
			return "Add Finder tags for the media type, video format and HDR";
		case touch:
			return "Set the last modified date to now";
		case chmod:
			return "Set file permissions to " + PostProcess.Options.DEFAULT_PERMISSIONS;
		default:
			return "Set the last modified date to the release or air date";
		}
	}

}

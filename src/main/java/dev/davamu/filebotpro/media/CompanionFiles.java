package dev.davamu.filebotpro.media;

import static java.util.Collections.*;
import static dev.davamu.filebotpro.MediaTypes.*;
import static dev.davamu.filebotpro.media.MediaDetection.*;
import static dev.davamu.filebotpro.util.FileUtilities.*;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import dev.davamu.filebotpro.similarity.Match;
import dev.davamu.filebotpro.web.AudioTrack;
import dev.davamu.filebotpro.web.Episode;

/**
 * Companion files are files that belong to a media file and should be renamed along with it (e.g. 01 - Song.lrc next to 01 - Song.mp3)
 */
public final class CompanionFiles {

	/**
	 * Find the media file that each file is named after, in the same folder or in one of the folders above. If there are several then it is the one with the longest name,
	 * e.g. Avatar.Extended.en.srt belongs to Avatar.Extended.mkv and not to Avatar.mkv.
	 *
	 * @return the media file of each file that has one
	 */
	public static Map<File, File> mapToMediaFiles(Collection<File> files, Collection<File> mediaFiles) {
		Map<File, List<File>> mediaFilesByFolder = new HashMap<File, List<File>>();
		for (File mediaFile : mediaFiles) {
			mediaFilesByFolder.computeIfAbsent(mediaFile.getParentFile(), k -> new ArrayList<File>()).add(mediaFile);
		}

		Map<File, File> mapping = new LinkedHashMap<File, File>();
		for (File file : files) {
			File match = null;
			for (File folder : listPath(file)) {
				for (File mediaFile : mediaFilesByFolder.getOrDefault(folder, emptyList())) {
					if (isDerived(file, mediaFile)) {
						// the closest one if there are several with the same name
						int d = match == null ? 1 : getName(mediaFile).length() - getName(match).length();
						if (d > 0 || (d == 0 && !folder.equals(match.getParentFile()))) {
							match = mediaFile;
						}
					}
				}
			}
			if (match == null) {
				// e.g. Subs/2_English.srt
				File video = SubtitleFolders.getVideo(file);
				if (video != null && mediaFilesByFolder.getOrDefault(video.getParentFile(), emptyList()).contains(video)) {
					match = video;
				}
			}
			if (match != null) {
				mapping.put(file, match);
			}
		}
		return mapping;
	}

	/**
	 * @return the media file that the file is named after, or null
	 */
	public static File getMediaFile(File file, Collection<File> mediaFiles) {
		return mapToMediaFiles(singleton(file), mediaFiles).get(file);
	}

	/**
	 * @return matches for files that are named after a matched episode (e.g. artwork), with the same episode
	 */
	public static List<Match<File, ?>> matchEpisodeCompanionFiles(Collection<File> files, List<Match<File, ?>> matches) {
		Map<File, Episode> episodes = new LinkedHashMap<File, Episode>();
		for (Match<File, ?> match : matches) {
			if (match.getCandidate() instanceof Episode) {
				episodes.putIfAbsent(match.getValue(), (Episode) match.getCandidate());
			}
		}

		List<Match<File, ?>> companionMatches = new ArrayList<Match<File, ?>>();
		mapToMediaFiles(files, episodes.keySet()).forEach((file, mediaFile) -> companionMatches.add(new Match<File, Episode>(file, episodes.get(mediaFile).clone())));
		return companionMatches;
	}

	/**
	 * @return matches for files in the same folder that are named after a matched music file (e.g. lyrics, artwork or cue sheets), with
	 *         the same track as their music file
	 */
	public static List<Match<File, ?>> matchMusicCompanionFiles(Collection<File> files, List<Match<File, ?>> matches) {
		List<Match<File, ?>> companionMatches = new ArrayList<Match<File, ?>>();

		for (File file : files) {
			if (AUDIO_FILES.accept(file) || VIDEO_FILES.accept(file) || file.isDirectory() || getClutterFileFilter().accept(file)) {
				continue;
			}

			for (Match<File, ?> match : matches) {
				File music = match.getValue();
				if (match.getCandidate() instanceof AudioTrack && Objects.equals(file.getParentFile(), music.getParentFile()) && isDerived(file, music)) {
					companionMatches.add(new Match<File, AudioTrack>(file, ((AudioTrack) match.getCandidate()).clone()));
					break;
				}
			}
		}

		return companionMatches;
	}

	private CompanionFiles() {
		throw new UnsupportedOperationException();
	}

}

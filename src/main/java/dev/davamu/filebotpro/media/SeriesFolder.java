package dev.davamu.filebotpro.media;

import static dev.davamu.filebotpro.MediaTypes.*;
import static dev.davamu.filebotpro.media.MediaDetection.*;
import static dev.davamu.filebotpro.media.XattrMetaInfo.*;

import java.io.File;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dev.davamu.filebotpro.similarity.NameSimilarityMetric;
import dev.davamu.filebotpro.similarity.SimilarityMetric;
import dev.davamu.filebotpro.web.Episode;
import dev.davamu.filebotpro.web.SeriesInfo;

/**
 * The folder of a series is where its poster and its tvshow.nfo go: the folder above the season folders, or the folder of the episodes if there are no season folders.
 *
 * A tvshow.nfo in the wrong place does harm (in the root of a library, media servers take the whole library for one series), so in doubt it is the folder of the episode.
 */
public final class SeriesFolder {

	private static final int UNICODE = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS;

	private static final String SEASON = "(?:season|temporada|staffel|saison|stagione|seizoen|sezon|sezona|säsong|sæson|sesong|kausi|évad|сезон)";
	private static final String PART = "(?:" + SEASON + "|series|parte|part|cour|book|libro|buch|volume|volumen|vol)";

	private static final Pattern SEASON_FOLDER = Pattern.compile(String.join("|", //
			PART + "[\\s._-]*(?:\\d{1,4}|one|two|three|four|five|six|seven|eight|nine|ten)\\b.*", // Season 01, Season 1 - Pilot, Parte 1, Season One
			"\\d{1,2}[\\s.]*(?:ª|º|a|o|er|e|st|nd|rd|th|ère|re|ème|eme|ter|te)?[\\s.]*" + SEASON + "\\b.*", // 1ª temporada, 2nd Season, 1. Staffel
			"(?:\\p{L}+\\s+){1,2}" + SEASON, // Primera temporada, The Final Season
			"s\\d{1,4}(?:[\\s._-].*)?", // S01, S01.1080p.WEB-DL
			"\\d{1,2}|(?:19|20)\\d{2}", // 01, 2003
			"第\\s*[\\d一二三四五六七八九十]+\\s*[季期部].*|(?:シーズン|시즌)\\s*\\d+.*", //
			"specials?|especiales|especiais|spéciaux|speciali|extras?|bonus|ovas?|onas?|featurettes|behind the scenes|deleted scenes|interviews|scenes|shorts|trailers" //
	), UNICODE);

	// Season 01, S01, Temporada 1
	private static final Pattern SEASON_NUMBER = Pattern.compile("(?:" + SEASON + "|s)[\\s._-]*(\\d{1,4})|(\\d{1,2})[\\s.]*(?:ª|º|a|o|er|e|st|nd|rd|th|ère|re|ème|eme|ter|te)?[\\s.]*" + SEASON + "|(\\d{1,2})", UNICODE);
	private static final Pattern SPECIALS = Pattern.compile("specials?|especiales|especiais|spéciaux|speciali", UNICODE);

	// (2019), [tvdbid-123], {tmdb-123}
	private static final Pattern TAG = Pattern.compile("[\\s._-]*[(\\[{][^)\\]}]*[)\\]}]");

	// enough to see that a folder holds several series
	private static final int MAX_FILES = 200;
	private static final int MAX_FOLDERS = 50;

	/**
	 * @return folder or null if the series has no folder of its own (e.g. episodes of several series in a download folder)
	 */
	public static File find(Episode episode, File file) throws Exception {
		File folder = file.getAbsoluteFile().getParentFile();
		File parent = folder.getParentFile();
		if (parent == null) {
			return null;
		}

		// the folder with the name of the series, although the name may look like a season (24) or like a library folder (Kids)
		boolean above = isNamedAfter(episode, parent);
		if (isNamedAfter(episode, folder) && !(above && isNumber(getName(folder)))) {
			return folder;
		}
		if (above) {
			return parent;
		}
		if (getSimilarity(episode, getName(parent) + " " + getName(folder)) == 1) {
			return folder; // Star Trek/Voyager, Dragon Ball/Z
		}

		// the folders may have other names than the series in the database, e.g. a translation
		File candidate = isSeasonFolder(folder) || !isStructureRoot(parent) && (isAlmostNamedAfter(episode, parent, folder) || isSplitIntoFolders(episode, parent, folder)) ? parent : folder;
		return isStructureRoot(candidate) || hasOtherSeries(episode, candidate, 2, new int[] { MAX_FILES }) ? null : candidate;
	}

	/**
	 * @return the folder in the given path with the name of the series, which does not have to exist, or null
	 */
	static File findNamed(Episode episode, File file) {
		File folder = file.getAbsoluteFile().getParentFile();
		for (int i = 0; i < 3 && folder != null && folder.getParentFile() != null; i++, folder = folder.getParentFile()) {
			// a series such as 24 has a folder for season 24 as well
			if (isNamedAfter(episode, folder) && !(isNumber(getName(folder)) && isNamedAfter(episode, folder.getParentFile()))) {
				return folder;
			}
		}
		return null;
	}

	static boolean isSimilar(Episode episode, File folder) {
		return getSimilarity(episode, getName(folder)) > 0.5;
	}

	/**
	 * @return number of the season that the folder is for, 0 for specials, or null if it is not a season folder
	 */
	static Integer getSeason(File folder) {
		String name = getName(folder);
		if (SPECIALS.matcher(name).matches()) {
			return 0;
		}
		Matcher season = SEASON_NUMBER.matcher(name);
		return season.matches() ? Integer.valueOf(season.group(1) != null ? season.group(1) : season.group(2) != null ? season.group(2) : season.group(3)) : null;
	}

	/**
	 * Folders like Season 01, and like Firefly/Firefly S01
	 */
	private static boolean isSeasonFolder(File folder) {
		String name = getName(folder);
		String parent = getName(folder.getParentFile());
		if (!parent.isEmpty() && name.regionMatches(true, 0, parent, 0, parent.length()) && SEASON_FOLDER.matcher(name.substring(parent.length()).replaceFirst("^[\\s._-]+", "")).matches()) {
			return true;
		}
		return SEASON_FOLDER.matcher(name).matches();
	}

	private static boolean isNamedAfter(Episode episode, File folder) {
		String name = getName(folder);
		if (name.isEmpty()) {
			return false;
		}
		// also 86 for 86 EIGHTY-SIX
		return getSimilarity(episode, name) == 1 || isNumber(name) && episode.getSeriesNames().stream().anyMatch(series -> series.matches(name + "\\b.*"));
	}

	/**
	 * The folder above is called more or less like the series, and not like the franchise that it belongs to (e.g. Star Trek/Voyager)
	 */
	private static boolean isAlmostNamedAfter(Episode episode, File parent, File folder) {
		float similarity = getSimilarity(episode, getName(parent));
		return similarity > 0.5 && similarity > getSimilarity(episode, getName(folder)) && similarity > getSimilarity(episode, getName(parent) + " " + getName(folder));
	}

	/**
	 * The folders next to this one hold the same series and no other one, so they are its seasons, whatever they are called
	 */
	private static boolean isSplitIntoFolders(Episode episode, File parent, File folder) {
		File[] folders = parent.listFiles(f -> f.isDirectory() && !f.equals(folder));
		if (folders == null || episode.getSeriesNames().stream().anyMatch(name -> getName(folder).toLowerCase().startsWith(name.toLowerCase()))) {
			return false;
		}

		boolean found = false;
		for (int i = 0; i < Math.min(folders.length, MAX_FOLDERS); i++) {
			File[] videos = folders[i].listFiles(f -> VIDEO_FILES.accept(f));
			for (int k = 0; videos != null && k < videos.length; k++) {
				Object match = xattr.getMetaInfo(videos[k]);
				if (match != null) {
					if (!(match instanceof Episode) || !isSameSeries(episode, (Episode) match)) {
						return false;
					}
					found = true;
					break;
				}
			}
		}
		return found;
	}

	private static boolean hasOtherSeries(Episode episode, File folder, int depth, int[] limit) {
		File[] files = folder.listFiles();
		if (files == null) {
			return false;
		}
		for (File f : files) {
			if (VIDEO_FILES.accept(f)) {
				if (limit[0]-- <= 0) {
					return false;
				}
				Object match = xattr.getMetaInfo(f);
				if (match instanceof Episode && !isSameSeries(episode, (Episode) match)) {
					return true;
				}
			}
		}
		for (File f : files) {
			if (depth > 0 && f.isDirectory() && hasOtherSeries(episode, f, depth - 1, limit)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * The name depends on the language and the database that the files were matched with
	 */
	private static boolean isSameSeries(Episode a, Episode b) {
		SeriesInfo x = a.getSeriesInfo(), y = b.getSeriesInfo();
		if (x != null && y != null && x.getId() != null && x.getId().equals(y.getId()) && x.getDatabase() != null && x.getDatabase().equals(y.getDatabase())) {
			return true;
		}
		return a.getSeriesNames().stream().anyMatch(b.getSeriesNames()::contains);
	}

	private static String getName(File folder) {
		String name = TAG.matcher(folder.getName()).replaceAll("").trim();
		return name.isEmpty() ? folder.getName().trim() : name;
	}

	private static boolean isNumber(String name) {
		return !name.isEmpty() && name.chars().allMatch(Character::isDigit);
	}

	private static float getSimilarity(Episode episode, String name) {
		SimilarityMetric metric = new NameSimilarityMetric();
		return (float) episode.getSeriesNames().stream().mapToDouble(series -> metric.getSimilarity(series, name)).max().orElse(0);
	}

	private SeriesFolder() {
		throw new UnsupportedOperationException();
	}

}

package dev.davamu.filebotpro.media;

import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.MediaTypes.*;
import static dev.davamu.filebotpro.media.XattrMetaInfo.*;
import static dev.davamu.filebotpro.util.FileUtilities.*;

import java.io.File;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

import dev.davamu.filebotpro.web.Episode;
import dev.davamu.filebotpro.web.SeriesInfo;

/**
 * New episodes go into the folder that their series already has, also if the format gives it another name, e.g. Firefly/Season 1 and not Firefly (2002)/Season 01. The series would be in
 * two folders otherwise. The folder has to tell that it is the same series, because there may be another one with the same name.
 */
public final class ExistingFolders {

	/** start option: the folders are only used in the window if it is not set, because there the new names are seen before anything is renamed */
	public static final String PROPERTY = "dev.davamu.filebotpro.seriesFolder";

	/** --def seriesFolder */
	public static final String DEFINE = "seriesFolder";
	public static final String EXISTING = "existing", FORMAT = "format";

	public static boolean isEnabled(boolean window) {
		String value = System.getProperty(PROPERTY, "");
		return value.equalsIgnoreCase(EXISTING) || window && !value.equalsIgnoreCase(FORMAT);
	}

	// the files of a batch belong to the same few series, but the folder may be a new one the next time
	private static final long TIME_TO_LIVE = 10_000;

	private record Folder(File file, long time) {
	}

	private static final Map<List<Object>, Folder> cache = new ConcurrentHashMap<List<Object>, Folder>();

	// enough to find a file that has been renamed before
	private static final int MAX_FILES = 20;

	/**
	 * @param source
	 *            file that is going to be renamed
	 * @param destination
	 *            its new path, which may start at the folder of the file
	 * @param sources
	 *            all of the files that are going to be renamed: a series that is being moved to another folder does not keep the old one
	 * @return the path in the folder that the series already has, or else the given path
	 */
	public static File find(Object match, File source, File destination, Collection<File> sources) {
		if (!(match instanceof Episode) || isInvalidFilePath(destination)) {
			return destination;
		}

		Episode episode = (Episode) match;
		File path = resolve(source, destination);
		File folder = SeriesFolder.findNamed(episode, path);
		if (folder == null) {
			return destination;
		}

		File target = folder;
		if (!folder.exists()) {
			target = getFolder(episode, folder);
			if (target == null || isMoved(target, sources)) {
				return destination;
			}
		}

		// Season 1 is the folder of Season 01
		Path tail = folder.toPath().relativize(path.toPath());
		File parent = target;
		if (tail.getNameCount() > 1) {
			parent = new File(target, tail.getName(0).toString());
			if (!parent.exists()) {
				File season = getSeasonFolder(parent);
				if (season != null && !isMoved(season, sources)) {
					parent = season;
				}
			}
			tail = tail.subpath(1, tail.getNameCount());
		}

		File result = new File(parent, tail.toString());
		if (result.equals(path)) {
			return destination;
		}
		if (destination.isAbsolute() || source.getParentFile() == null || !result.toPath().startsWith(source.getParentFile().toPath())) {
			return result;
		}
		return source.getParentFile().toPath().relativize(result.toPath()).toFile();
	}

	private static boolean isMoved(File folder, Collection<File> sources) {
		String path = folder.getPath() + File.separator;
		return sources.stream().anyMatch(f -> f.getPath().regionMatches(true, 0, path, 0, path.length()));
	}

	private static File getFolder(Episode episode, File folder) {
		SeriesInfo series = episode.getSeriesInfo();
		if (series == null || series.getId() == null || series.getDatabase() == null) {
			return null;
		}

		List<Object> key = List.of(folder.getParentFile(), series.getDatabase(), series.getId());
		Folder cached = cache.get(key);
		if (cached == null || System.currentTimeMillis() - cached.time > TIME_TO_LIVE) {
			List<File> folders = getChildren(folder.getParentFile(), f -> f.isDirectory() && SeriesFolder.isSimilar(episode, f)).stream().filter(f -> isSameSeries(series, f)).toList();

			// it is in two folders already
			cached = new Folder(folders.size() == 1 ? folders.get(0) : null, System.currentTimeMillis());
			cache.put(key, cached);
		}
		return cached.file;
	}

	private static File getSeasonFolder(File folder) {
		Integer season = SeriesFolder.getSeason(folder);
		if (season == null) {
			return null;
		}
		List<File> folders = getChildren(folder.getParentFile(), f -> f.isDirectory() && season.equals(SeriesFolder.getSeason(f)));
		return folders.size() == 1 ? folders.get(0) : null;
	}

	/**
	 * @return false if it is another series, and also if nothing tells which one it is
	 */
	private static boolean isSameSeries(SeriesInfo series, File folder) {
		try {
			// Firefly {tmdb-1437}, or the id in tvshow.nfo
			List<Integer> ids = getIds(series.getDatabase(), folder.getName());
			File nfo = new File(folder, "tvshow.nfo");
			if (ids.isEmpty() && nfo.isFile() && nfo.length() < ONE_MEGABYTE) {
				ids = getIds(series.getDatabase(), readTextFile(nfo));
			}
			if (ids.size() > 0) {
				return ids.contains(series.getId());
			}

			// a file that has been renamed before
			SeriesInfo other = findSeries(folder, 2);
			if (other == null) {
				return false;
			}
			if (series.getDatabase().equals(other.getDatabase())) {
				return series.getId().equals(other.getId());
			}
			return series.getName() != null && series.getName().equalsIgnoreCase(other.getName()) && getYear(series) != null && getYear(series).equals(getYear(other));
		} catch (Exception e) {
			debug.warning(cause("Failed to read folder", e));
			return false;
		}
	}

	private static Integer getYear(SeriesInfo series) {
		return series.getStartDate() == null ? null : series.getStartDate().getYear();
	}

	private static List<Integer> getIds(String database, String text) {
		switch (database) {
		case "TheTVDB":
			return MediaDetection.grepTheTvdbId(text);
		case "TheMovieDB::TV":
			return MediaDetection.grepTmdbId(text);
		default:
			return List.of();
		}
	}

	private static SeriesInfo findSeries(File folder, int depth) {
		List<File> children = getChildren(folder);
		SeriesInfo series = children.stream().filter(f -> VIDEO_FILES.accept(f) && f.isFile()).limit(MAX_FILES).map(xattr::getMetaInfo).filter(Episode.class::isInstance).map(it -> ((Episode) it).getSeriesInfo()).filter(Objects::nonNull).findFirst().orElse(null);
		for (File child : children) {
			if (series == null && depth > 0 && child.isDirectory()) {
				series = findSeries(child, depth - 1);
			}
		}
		return series;
	}

	private ExistingFolders() {
		throw new UnsupportedOperationException();
	}

}

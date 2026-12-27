package dev.davamu.filebotpro.media;

import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.MediaTypes.*;
import static dev.davamu.filebotpro.media.XattrMetaInfo.*;
import static dev.davamu.filebotpro.util.FileUtilities.*;

import java.io.File;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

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

	private record Cached(Object value, long time) {
	}

	private static final Map<List<Object>, Cached> cache = new ConcurrentHashMap<List<Object>, Cached>();

	private static Object getCached(List<Object> key, Supplier<Object> supplier) {
		Cached cached = cache.get(key);
		if (cached == null || System.currentTimeMillis() - cached.time > TIME_TO_LIVE) {
			cached = new Cached(supplier.get(), System.currentTimeMillis());
			cache.put(key, cached);
		}
		return cached.value;
	}

	// enough to find a file that has been renamed before
	private static final int MAX_FILES = 20;

	/**
	 * @param source
	 *            file that is going to be renamed
	 * @param destination
	 *            its new path, which may start at the folder of the file
	 * @param sources
	 *            all of the files that are going to be renamed: a series that gets new names itself does not keep its folder
	 * @return the path in the folder that the series already has, or else the given path
	 */
	public static File find(Object match, File source, File destination, Collection<File> sources) {
		if (!(match instanceof Episode)) {
			return destination;
		}

		// characters that are not allowed are replaced before the file is renamed, e.g. in Who Are You?
		Episode episode = (Episode) match;
		File path = resolve(source, destination);
		File valid = isInvalidFilePath(path) ? validateFilePath(path) : path;
		File folder = SeriesFolder.findNamed(episode, valid);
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
		File parent = target;
		int count = folder.toPath().relativize(valid.toPath()).getNameCount();
		if (count > 1) {
			parent = new File(target, listPathTail(valid, count, false).get(0).getName());
			if (!parent.exists()) {
				File season = getSeasonFolder(parent);
				if (season != null && !isMoved(season, sources)) {
					parent = season;
				}
			}
			count--;
		}

		File result = parent;
		for (File it : listPathTail(valid, count, false)) {
			result = new File(result, it.getName());
		}
		if (result.equals(valid)) {
			return destination;
		}

		// the name of the file as it is, so that the user can still choose what to replace in it
		result = parent;
		for (File it : listPathTail(path, count, false)) {
			result = new File(result, it.getName());
		}

		String base = source.getParentFile() == null ? null : source.getParentFile().getPath() + File.separator;
		return destination.isAbsolute() || base == null || !result.getPath().startsWith(base) ? result : new File(result.getPath().substring(base.length()));
	}

	/**
	 * @return true if most of the videos in the folder get new names, so that the few others are left behind and not the other way around
	 */
	private static boolean isMoved(File folder, Collection<File> sources) {
		return (Boolean) getCached(List.of("moved", folder, sources.size()), () -> {
			Set<File> videos = new HashSet<File>(listFiles(folder, VIDEO_FILES));
			return sources.stream().filter(videos::contains).count() * 2 > videos.size();
		});
	}

	private static File getFolder(Episode episode, File folder) {
		SeriesInfo series = episode.getSeriesInfo();
		if (series == null || series.getId() == null || series.getDatabase() == null) {
			return null;
		}

		return (File) getCached(List.of(folder.getParentFile(), series.getDatabase(), series.getId()), () -> {
			List<File> folders = getChildren(folder.getParentFile(), f -> f.isDirectory() && SeriesFolder.isSimilar(episode, f)).stream().filter(f -> isSameSeries(series, f)).toList();

			// it is in two folders already
			return folders.size() == 1 ? folders.get(0) : null;
		});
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

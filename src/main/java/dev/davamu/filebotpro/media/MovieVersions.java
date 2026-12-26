package dev.davamu.filebotpro.media;

import static java.util.Collections.*;
import static java.util.Comparator.*;
import static java.util.regex.Pattern.*;
import static java.util.stream.Collectors.*;
import static dev.davamu.filebotpro.MediaTypes.*;
import static dev.davamu.filebotpro.media.MediaDetection.*;
import static dev.davamu.filebotpro.util.FileUtilities.*;

import java.io.File;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import dev.davamu.filebotpro.web.Movie;
import dev.davamu.filebotpro.web.MoviePart;

/**
 * Several files of the same movie: its editions (e.g. Extended), and the parts of a movie that has been split (e.g. CD1 and CD2)
 */
public final class MovieVersions {

	// DVD5 and DVD9 are types of discs, and PT.5.1 is Portuguese audio
	private static final Pattern PART = compile("(?<![\\p{L}\\p{N}])(?:(?:cd|dis[ck]|part)[ ._-]?(\\d{1,2})|pt[ ._-]?(\\d)(?![.][01](?!\\d))|dvd[ ._-]?([1-4]))(?![\\p{L}\\p{N}])", CASE_INSENSITIVE);

	// Avatar (2009) {edition-Extended} (Plex, Kodi) or [edition=Extended] (Kodi)
	private static final Pattern EDITION = compile("[\\[{]edition[-=]([^\\]}]+)[\\]}]", CASE_INSENSITIVE);

	// the version that needs no name
	private static final Pattern THEATRICAL = compile("(?<![\\p{L}\\p{N}])Theatrical(?![\\p{L}\\p{N}])", CASE_INSENSITIVE);

	private static final Pattern RESOLUTION = compile("(?<![\\p{L}\\p{N}])(?:((?:4320|2160|1440|1080|720|576|480)p)|4K|UHD)(?![\\p{L}\\p{N}])", CASE_INSENSITIVE);

	// Avatar (2009) - Extended 2160p or Avatar (2009) [tmdbid-19995] - Extended, as the versions of a movie are called in Jellyfin and Emby
	private static final Pattern LABEL = compile("(.+[(](\\d{4})[)](?:\\s*[\\[{][^\\[\\]{}]+[\\]}])*) - (.+?)(?:\\s+(?:CD\\d+|\\[CD\\d+\\]))?", CASE_INSENSITIVE);

	private static final Pattern NOT_A_WORD = compile("[^\\p{L}\\p{N}]+");

	/**
	 * @return e.g. Extended for Avatar.2009.EXTENDED.1080p.mkv, by the name of the file or else of its folder, or null if they do not say that it is a certain edition of the movie
	 */
	public static String getEdition(Movie movie, File file) {
		String edition = getEdition(movie, file.isDirectory() ? file.getName() : getName(file), true);
		if (edition == null && file.getParentFile() != null) {
			// not e.g. Marvel 2009 IMAX Collection
			String folder = file.getParentFile().getName();
			edition = getEdition(movie, folder, false);

			// not e.g. a folder with both the theatrical and the extended version
			if (edition != null && (THEATRICAL.matcher(folder).find() || getChildren(file.getParentFile(), VIDEO_FILES).stream().anyMatch(f -> !f.equals(file) && getEdition(movie, getName(f), true) != null))) {
				edition = null;
			}
		}
		return edition == null || edition.isEmpty() ? null : edition;
	}

	/**
	 * What the name of a version has besides the name of the movie
	 *
	 * @param name
	 *            e.g. Avatar (2009)
	 * @param edition
	 *            e.g. Criterion, or null
	 * @param resolution
	 *            e.g. 2160p, or null
	 */
	public record Label(String name, String edition, String resolution) {
	}

	/**
	 * @return null if the file does not have the name of a version, e.g. Avatar (2009) - Bluray-1080p
	 */
	public static Label getLabel(Movie movie, File file) {
		Matcher m = LABEL.matcher(file.isDirectory() ? file.getName() : getName(file));
		if (!m.matches() || Integer.parseInt(m.group(2)) != movie.getYear()) {
			return null;
		}

		String edition = m.group(3), resolution = null;
		Matcher r = RESOLUTION.matcher(edition);
		if (r.find() && r.end() == edition.length() && (r.start() == 0 || edition.charAt(r.start() - 1) == ' ')) {
			resolution = r.group();
			edition = edition.substring(0, r.start()).trim();
		}
		if (edition.isEmpty()) {
			return new Label(m.group(1), null, resolution);
		}

		// any other name, but not the theatrical version, a part of the movie, or where the file is from
		String name = edition;
		if (releaseInfo.getEditions(normalize(name)).isEmpty()) {
			if (Stream.of(THEATRICAL, PART, releaseInfo.getVideoSourcePattern(), releaseInfo.getVideoFormatPattern(true)).anyMatch(p -> p.matcher(name).find())) {
				return null;
			}
		}
		return new Label(m.group(1), edition, resolution);
	}

	/**
	 * @return the edition, or else any other name that tells the file apart from other versions of the movie, e.g. Criterion for Avatar (2009) - Criterion.mkv
	 */
	public static String getVersionName(Movie movie, File file) {
		String edition = getEdition(movie, file);
		if (edition == null) {
			Label label = getLabel(movie, file);
			return label == null ? null : label.edition;
		}
		return edition;
	}

	/**
	 * @return true if there is another video that has the name of the movie or of one of its versions in the same folder
	 */
	public static boolean hasOtherVersion(File file, Label label) {
		return file.getParentFile() != null && getChildren(file.getParentFile(), VIDEO_FILES).stream().filter(f -> !f.equals(file)).map(f -> getName(f)).anyMatch(name -> name.equalsIgnoreCase(label.name) || name.regionMatches(true, 0, label.name + " - ", 0, label.name.length() + 3));
	}

	/**
	 * @return true if the name has a tag of Plex or Kodi, e.g. {edition-Extended}
	 */
	public static boolean hasEditionTag(File file) {
		return EDITION.matcher(file.getName()).find();
	}

	/**
	 * @param year
	 *            true to look at what follows the year if the title of the movie is not in the name
	 * @return null if the name does not say which edition it is, or an empty text if it says that it is the theatrical one
	 */
	private static String getEdition(Movie movie, String name, boolean year) {
		// as it is, so that nothing changes when the file is renamed again
		Matcher m = EDITION.matcher(name);
		if (m.find()) {
			return m.group(1).trim();
		}

		String details = getDetails(movie, normalize(name), year);
		if (details == null) {
			return null;
		}

		String editions = releaseInfo.getEditions(details).stream().map(MovieVersions::normalizeEdition).distinct().collect(joining(" "));
		return editions.length() > 0 ? editions : THEATRICAL.matcher(details).find() ? "" : null;
	}

	/**
	 * @return e.g. Director's Cut for DIRECTORS.CUT
	 */
	private static String normalizeEdition(String edition) {
		return NOT_A_WORD.splitAsStream(edition).map(String::toLowerCase).map(w -> {
			switch (w) {
			case "imax":
				return "IMAX";
			case "directors":
				return "Director's";
			case "collectors":
				return "Collector's";
			case "del":
			case "do":
			case "sin":
			case "non":
				return w;
			default:
				return w.substring(0, 1).toUpperCase() + w.substring(1);
			}
		}).collect(joining(" ")).replace("R Rated", "R-Rated");
	}

	/**
	 * @return e.g. 2 for Avatar.2009.CD2.avi, or null if the name of the file does not say that it is a part of the movie
	 */
	public static Integer getPartNumber(Movie movie, File file) {
		String name = normalize(file.isDirectory() ? file.getName() : getName(file));
		String details = getDetails(movie, name, true);

		Integer part = null;
		Matcher m = PART.matcher(details != null ? details : name);
		while (m.find()) {
			part = Stream.of(m.group(1), m.group(2), m.group(3)).filter(s -> s != null).map(Integer::valueOf).findFirst().get();
		}
		return part;
	}

	private static String normalize(String name) {
		return Normalizer.normalize(name, Normalizer.Form.NFC).replaceAll("['’‘`´]", "");
	}

	/**
	 * What a name says besides the title, because Uncut Gems is not an uncut version, and Harry Potter and the Deathly Hallows: Part 1 is a movie of its own
	 *
	 * @return null if neither the title nor the year of the movie can be found in the name
	 */
	private static String getDetails(Movie movie, String name, boolean year) {
		for (String title : getTitles(movie)) {
			Matcher m = compile("(?<![\\p{L}\\p{N}])" + NOT_A_WORD.splitAsStream(title).filter(w -> w.length() > 0).map(Pattern::quote).collect(joining(NOT_A_WORD.pattern())) + "(?![\\p{L}\\p{N}])", CASE_INSENSITIVE | UNICODE_CASE).matcher(name);
			if (m.find()) {
				return name.substring(0, m.start()) + " " + name.substring(m.end());
			}
		}

		// the database has another title, so only what follows the year is not part of it
		if (year && movie.getYear() > 0) {
			Matcher m = compile(String.format("(?<!\\d)(%d|%d|%d)(?!\\d)", movie.getYear() - 1, movie.getYear(), movie.getYear() + 1)).matcher(name);
			int end = m.results().mapToInt(r -> r.end()).max().orElse(-1);
			if (end > 0) {
				return name.substring(end);
			}
		}
		return null;
	}

	/**
	 * All titles, the longest one first, and then without their subtitle (e.g. Dune for Dune: Part One)
	 */
	private static List<String> getTitles(Movie movie) {
		List<String> names = movie.getEffectiveNamesWithoutYear().stream().filter(s -> s != null).map(MovieVersions::normalize).collect(toList());
		return Stream.concat(names.stream(), names.stream().filter(s -> s.contains(": ")).map(s -> s.substring(0, s.indexOf(": ")))).filter(s -> s.codePoints().anyMatch(Character::isLetterOrDigit)).sorted(comparingInt(String::length).reversed()).distinct().collect(toList());
	}

	/**
	 * @return e.g. 2160p, if the name of the file or of its folder says so
	 */
	public static String getResolution(File file) {
		return Stream.of(file, file.getParentFile()).filter(f -> f != null).map(File::getName).map(RESOLUTION::matcher).filter(Matcher::find).map(m -> m.group(1) != null ? m.group(1).toLowerCase() : "2160p").findFirst().orElse(null);
	}

	/**
	 * @return the files of the movie in groups: each version of the movie has its own, and all files of a group are parts of the movie if there is more than one
	 */
	public static List<List<File>> groupMovieFiles(Movie movie, Collection<File> files) {
		List<List<File>> groups = new ArrayList<List<File>>();
		for (List<File> filesByExtension : mapByExtension(files).values()) {
			for (List<File> filesByEdition : groupBy(filesByExtension, f -> getVersionName(movie, f))) {
				// files that are numbered are parts, even if their resolution differs
				for (List<File> group : isNumbered(movie, filesByEdition) ? singletonList(filesByEdition) : groupBy(filesByEdition, MovieVersions::getResolution)) {
					if (isNumbered(movie, group)) {
						groups.add(group.stream().sorted(comparing(f -> getPartNumber(movie, f))).collect(toList()));
					} else {
						groups.addAll(groupByMediaCharacteristics(group));
					}
				}
			}
		}
		return groups;
	}

	private static Collection<List<File>> groupBy(List<File> files, Function<File, String> key) {
		return files.size() < 2 ? singletonList(files) : files.stream().collect(groupingBy(f -> String.valueOf(key.apply(f)).toLowerCase(), LinkedHashMap::new, toList())).values();
	}

	/**
	 * @return the movie, or the part of the movie, that each file of a group is
	 */
	public static List<Movie> getMovieParts(Movie movie, List<File> group) {
		if (group.size() == 1) {
			return singletonList(movie);
		}

		List<Integer> numbers = isNumbered(movie, group) ? group.stream().map(f -> getPartNumber(movie, f)).collect(toList()) : IntStream.rangeClosed(1, group.size()).boxed().collect(toList());
		return numbers.stream().map(n -> new MoviePart(movie, n, Math.max(max(numbers), group.size()))).collect(toList());
	}

	private static boolean isNumbered(Movie movie, List<File> group) {
		HashSet<Integer> numbers = new HashSet<Integer>();
		return group.stream().map(f -> getPartNumber(movie, f)).allMatch(n -> n != null && numbers.add(n));
	}

	private MovieVersions() {
		throw new UnsupportedOperationException();
	}

}

package dev.davamu.filebotpro.media;

import static java.util.Collections.*;
import static java.util.Comparator.*;
import static java.util.regex.Pattern.*;
import static java.util.stream.Collectors.*;
import static dev.davamu.filebotpro.media.MediaDetection.*;
import static dev.davamu.filebotpro.util.FileUtilities.*;

import java.io.File;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import dev.davamu.filebotpro.web.Movie;
import dev.davamu.filebotpro.web.MoviePart;

/**
 * Several files of the same movie: the parts of a movie that has been split (e.g. CD1 and CD2)
 */
public final class MovieVersions {

	// DVD5 and DVD9 are types of discs, and PT.5.1 is Portuguese audio
	private static final Pattern PART = compile("(?<![\\p{L}\\p{N}])(?:(?:cd|dis[ck]|part)[ ._-]?(\\d{1,2})|pt[ ._-]?(\\d)(?![.][01](?!\\d))|dvd[ ._-]?([1-4]))(?![\\p{L}\\p{N}])", CASE_INSENSITIVE);

	private static final Pattern NOT_A_WORD = compile("[^\\p{L}\\p{N}]+");

	/**
	 * @return e.g. 2 for Avatar.2009.CD2.avi, or null if the name of the file does not say that it is a part of the movie
	 */
	public static Integer getPartNumber(Movie movie, File file) {
		String name = getFileName(file);
		String details = getDetails(movie, name);

		Integer part = null;
		Matcher m = PART.matcher(details != null ? details : name);
		while (m.find()) {
			part = Stream.of(m.group(1), m.group(2), m.group(3)).filter(s -> s != null).map(Integer::valueOf).findFirst().get();
		}
		return part;
	}

	private static String getFileName(File file) {
		return Normalizer.normalize(file.isDirectory() ? file.getName() : getName(file), Normalizer.Form.NFC).replaceAll("['’‘`´]", "");
	}

	/**
	 * What a name says besides the title, because Harry Potter and the Deathly Hallows: Part 1 is a movie of its own
	 *
	 * @return null if neither the title nor the year of the movie can be found in the name
	 */
	private static String getDetails(Movie movie, String name) {
		for (String title : getTitles(movie)) {
			Matcher m = compile("(?<![\\p{L}\\p{N}])" + NOT_A_WORD.splitAsStream(title).filter(w -> w.length() > 0).map(Pattern::quote).collect(joining(NOT_A_WORD.pattern())) + "(?![\\p{L}\\p{N}])", CASE_INSENSITIVE | UNICODE_CASE).matcher(name);
			if (m.find()) {
				return name.substring(0, m.start()) + " " + name.substring(m.end());
			}
		}

		// the database has another title, so only what follows the year is not part of it
		if (movie.getYear() > 0) {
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
		List<String> names = movie.getEffectiveNamesWithoutYear().stream().filter(s -> s != null).map(s -> Normalizer.normalize(s, Normalizer.Form.NFC).replaceAll("['’‘`´]", "")).collect(toList());
		return Stream.concat(names.stream(), names.stream().filter(s -> s.contains(": ")).map(s -> s.substring(0, s.indexOf(": ")))).filter(s -> s.codePoints().anyMatch(Character::isLetterOrDigit)).sorted(comparingInt(String::length).reversed()).distinct().collect(toList());
	}

	/**
	 * @return the files of the movie in groups, and all files of a group are parts of the movie if there is more than one
	 */
	public static List<List<File>> groupMovieFiles(Movie movie, Collection<File> files) {
		List<List<File>> groups = new ArrayList<List<File>>();
		mapByExtension(files).values().forEach(group -> {
			// files that are numbered are parts, even if their resolution differs
			if (group.size() > 1 && isNumbered(movie, group)) {
				groups.add(group.stream().sorted(comparing(f -> getPartNumber(movie, f))).collect(toList()));
			} else {
				groups.addAll(groupByMediaCharacteristics(group));
			}
		});
		return groups;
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

package dev.davamu.filebotpro.media;

import static dev.davamu.filebotpro.media.MediaDetection.*;
import static dev.davamu.filebotpro.media.XattrMetaInfo.*;
import static dev.davamu.filebotpro.similarity.Normalization.*;
import static dev.davamu.filebotpro.util.FileUtilities.*;
import static java.util.Collections.*;
import static java.util.stream.Collectors.*;

import java.io.File;
import java.time.Year;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import com.ibm.icu.text.Transliterator;

import dev.davamu.filebotpro.Settings;
import dev.davamu.filebotpro.similarity.NameSimilarityMetric;
import dev.davamu.filebotpro.web.Movie;
import dev.davamu.filebotpro.web.MoviePart;

/**
 * Tells a movie that fits its file from one that should be checked: the title, also the original and the translated ones, and the year are compared with the name of the
 * file and of its folders.
 */
public final class MovieNameCheck {

	private static final Set<String> ARTICLES = Set.of("the", "a", "an", "el", "la", "los", "las", "lo", "le", "les", "l", "il", "un", "una", "die", "der", "das", "and", "y");

	private static final Map<String, String> NUMBERS = Map.ofEntries(Map.entry("one", "1"), Map.entry("two", "2"), Map.entry("three", "3"), Map.entry("four", "4"), Map.entry("five", "5"), Map.entry("six", "6"), //
			Map.entry("seven", "7"), Map.entry("eight", "8"), Map.entry("nine", "9"), Map.entry("ten", "10"), Map.entry("eleven", "11"), Map.entry("twelve", "12"), Map.entry("thirteen", "13"), //
			Map.entry("ii", "2"), Map.entry("iii", "3"), Map.entry("iv", "4"), Map.entry("v", "5"), Map.entry("vi", "6"), Map.entry("vii", "7"), Map.entry("viii", "8"), Map.entry("ix", "9"), Map.entry("x", "10"), Map.entry("xi", "11"), Map.entry("xii", "12"), Map.entry("xiii", "13"));

	// words of a name that does not say which movie it is, e.g. title_t01 or CD1
	private static final Set<String> GENERIC = Set.of("movie", "film", "video", "title", "vts", "disc", "disk", "dvd", "cd", "part", "pt", "sample", "feature", "main", "pelicula", "peli", "sub", "subs", "subtitle", "subtitles", "forced", "sdh", "mkv");
	private static final Pattern GENERIC_NUMBER = Pattern.compile("\\d{1,2}|0\\d+|(?:t|title|cd|dvd|disc|disk|part|pt)\\d+");
	private static final Set<String> DISC_FOLDERS = Set.of("BDMV", "STREAM", "PLAYLIST", "VIDEO_TS");
	private static final Set<String> SUBTITLE_FOLDERS = Set.of("SUB", "SUBS", "SUBTITLE", "SUBTITLES");

	private static final Set<String> PART = Set.of("part", "pt", "chapter", "vol", "volume", "parte");
	private static final Pattern YEAR = Pattern.compile("(?:19|20)\\d{2}");
	private static final Pattern SUBTITLE = Pattern.compile(":\\s|\\s[-\u2013\u2014]\\s");
	private static final Pattern GROUP = Pattern.compile("^(?:\\s*\\[[^\\]]*\\])+(?=.*\\p{Alnum})");

	private static final Transliterator TRANSLITERATOR = Transliterator.getInstance("Any-Latin;Latin-ASCII;[:Diacritic:]remove");

	/**
	 * @return true if neither the name of the file nor its folders fit the movie, and nothing better than a name tells that it is the right one
	 */
	public static boolean isDoubtful(Movie movie, File file) throws Exception {
		Set<String> titles = new LinkedHashSet<String>(movie.getEffectiveNamesWithoutYear());
		if (!isDoubtful(movie, titles, file)) {
			return false;
		}

		// movies that were not found by name: by the titles of the disc, by an earlier rename or by the id in an NFO file
		if (DiscTitles.getTitle(file) != null || file.exists() && movie.equals(xattr.getMetaInfo(file))) {
			return false;
		}
		for (File nfo : getInfoFiles(file)) {
			String text = readTextFile(nfo);
			if (isMovieInfo(text) && hasId(movie, text)) {
				return false;
			}
		}

		// the file may have the title in another language
		if (Settings.useLocalIndex()) {
			for (Movie it : releaseInfo.getMovieList()) {
				if (movie.getTmdbId() > 0 && movie.getTmdbId() == it.getTmdbId() || movie.getImdbId() > 0 && movie.getImdbId() == it.getImdbId()) {
					titles.addAll(it.getEffectiveNamesWithoutYear());
				}
			}
		}
		return isDoubtful(movie, titles, file);
	}

	static boolean isDoubtful(Movie movie, Collection<String> titles, File file) throws Exception {
		if (hasId(movie, file.getPath())) {
			return false;
		}

		String name = getName(file);
		Evidence evidence = compare(movie, titles, name);
		if (evidence.fits()) {
			return false;
		}

		File folder = file.getParentFile();

		// e.g. Subs/2_English.srt
		boolean generic = !evidence.contradicts() && (isGeneric(name) || folder != null && SUBTITLE_FOLDERS.contains(folder.getName().toUpperCase(Locale.ROOT)));
		boolean named = !generic;

		for (int i = 0; i < 2 && folder != null && !isStructureRoot(folder); folder = folder.getParentFile()) {
			if (DISC_FOLDERS.contains(folder.getName().toUpperCase(Locale.ROOT))) {
				continue;
			}

			// the folder of a saga has a title as well, so the title alone is only enough if the file has no name of its own
			Evidence e = compare(movie, titles, folder.getName());
			if (e.fits() && !evidence.contradicts() && (e.year || generic)) {
				return false;
			}
			named |= !isGeneric(folder.getName()) || e.contradicts();
			i++;
		}

		// nothing to compare with, e.g. Movies/01.mkv
		return named;
	}

	private static boolean hasId(Movie movie, String text) {
		return movie.getImdbId() > 0 && grepImdbId(text).contains(movie.getImdbId()) || movie.getTmdbId() > 0 && grepTmdbId(text).contains(movie.getTmdbId());
	}

	private record Evidence(boolean title, boolean sequel, boolean year, boolean otherYear) {

		boolean fits() {
			return title && !otherYear;
		}

		boolean contradicts() {
			return sequel || otherYear;
		}
	}

	private static Evidence compare(Movie movie, Collection<String> titles, String name) {
		Evidence evidence = compareName(movie, titles, name);
		if (!evidence.fits()) {
			// [Group] Up.mkv, but not [REC].mkv
			String rest = GROUP.matcher(name).replaceFirst("");
			if (!rest.equals(name)) {
				Evidence e = compareName(movie, titles, rest);
				if (e.fits()) {
					return e;
				}
			}
		}
		return evidence;
	}

	private static Evidence compareName(Movie movie, Collection<String> titles, String name) {
		// articles make no difference, unless they are all there is (e.g. Una)
		boolean articles = titles.stream().map(MovieNameCheck::split).anyMatch(title -> title.size() > 0 && ARTICLES.containsAll(title));
		List<String> words = articles ? split(name) : words(name);

		boolean title = false, sequel = false;
		Set<Integer> titleWords = new LinkedHashSet<Integer>();

		for (String text : titles.stream().flatMap(MovieNameCheck::spellings).collect(toCollection(LinkedHashSet::new))) {
			for (int start = 0; start < words.size() && text.length() > 0; start++) {
				StringBuilder span = new StringBuilder();
				int end = start;
				while (end < words.size() && span.length() < text.length()) {
					span.append(words.get(end++));
				}
				if (!text.contentEquals(span)) {
					continue;
				}

				// It, Up and 2012 are found in many names, so they only count at the beginning
				if ((text.length() <= 3 || isYear(text)) && !words.subList(0, start).stream().allMatch(w -> w.matches("\\d{1,3}"))) {
					continue;
				}

				if (isOtherSequel(movie, words, end)) {
					sequel = true;
				} else {
					title = true;
					for (int i = start; i < end; i++) {
						titleWords.add(i);
					}
				}
			}
		}

		boolean year = false, otherYear = false;
		if (movie.getYear() > 0) {
			for (int i = 0; i < words.size(); i++) {
				if (isYear(words.get(i)) && !titleWords.contains(i)) {
					// movies are released in the next year in some countries
					if (Math.abs(Integer.parseInt(words.get(i)) - movie.getYear()) <= 1) {
						year = true;
					} else {
						otherYear = true;
					}
				}
			}
		}

		// the year is right, so the title may be a part of the whole one or have a typo
		if (!title && !sequel && year) {
			title = isAlmostTitle(titles, words, movie.getYear());
		}
		return new Evidence(title, sequel, year, otherYear && !year);
	}

	/**
	 * The title is followed by a number, e.g. Toy Story 3 if the movie is Toy Story
	 */
	private static boolean isOtherSequel(Movie movie, List<String> words, int index) {
		boolean part = index < words.size() && PART.contains(words.get(index));
		if (part) {
			index++;
		}
		if (index >= words.size() || !words.get(index).matches("[2-9]|1\\d|20")) {
			return false;
		}

		int number = Integer.parseInt(words.get(index));
		if (part && movie instanceof MoviePart && ((MoviePart) movie).getPartIndex() == number) {
			return false;
		}

		// 5.1 are audio channels, 10.bit and x.264 the video and V.O. the original version
		String next = index + 1 < words.size() ? words.get(index + 1) : "";
		return !next.matches("[01a-z]|bits?|26[45]");
	}

	private static boolean isAlmostTitle(Collection<String> titles, List<String> words, int year) {
		// the title is what comes before the year
		int end = 1;
		while (end < words.size() && !(isYear(words.get(end)) && Math.abs(Integer.parseInt(words.get(end)) - year) <= 1)) {
			end++;
		}
		String name = String.join(" ", words.subList(0, Math.min(end, words.size())));
		if (name.length() < 4) {
			return false;
		}

		NameSimilarityMetric metric = new NameSimilarityMetric();
		for (String title : titles) {
			String text = String.join(" ", words(title));
			String[] parts = SUBTITLE.split(title);

			// Dr. Strangelove for Dr. Strangelove or: How I Learned to Stop Worrying and Love the Bomb
			if (name.equals(String.join(" ", words(parts[0])))) {
				return true;
			}

			// the sequel is often released in the next year, e.g. Mockingjay - Part 1 and Part 2
			if (!numbers(name).equals(numbers(text))) {
				continue;
			}
			if ((text + " ").startsWith(name + " ") || metric.getSimilarity(name, text) >= 0.8f) {
				return true;
			}

			// The Two Towers for The Lord of the Rings: The Two Towers
			for (String part : parts) {
				String subtitle = String.join(" ", words(part));
				if (subtitle.length() >= 4 && (" " + name).endsWith(" " + subtitle)) {
					return true;
				}
			}
		}
		return false;
	}

	private static List<String> numbers(String text) {
		return Stream.of(text.split(" ")).filter(w -> w.matches("[1-9]|1\\d|20")).collect(toList());
	}

	/**
	 * The name does not say which movie it is, e.g. title_t01.mkv or CD1.avi
	 */
	private static boolean isGeneric(String name) throws Exception {
		// not stripReleaseInfo(), which also removes words that are titles (Big, Work)
		for (Pattern tag : new Pattern[] { releaseInfo.getVideoSourcePattern(), releaseInfo.getVideoFormatPattern(true), releaseInfo.getResolutionPattern() }) {
			name = tag.matcher(name).replaceAll(" ");
		}
		return words(name).stream().allMatch(w -> GENERIC.contains(w) || GENERIC_NUMBER.matcher(w).matches());
	}

	private static boolean isYear(String word) {
		return YEAR.matcher(word).matches() && Integer.parseInt(word) <= Year.now().getValue() + 2;
	}

	/**
	 * A title without spaces, since WALL-E is Walle and Spider-Man is Spiderman, also with the words that are left out otherwise (X-Men is XMen and not 10men) and with
	 * umlauts as they are written in German file names
	 */
	private static Stream<String> spellings(String title) {
		String german = title.replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("Ä", "Ae").replace("Ö", "Oe").replace("Ü", "Ue");
		return Stream.of(String.join("", words(title)), normalize(title).replace(" ", ""), String.join("", words(german))).filter(s -> !s.isEmpty());
	}

	/**
	 * Words of a name without articles
	 */
	private static List<String> words(String text) {
		List<String> words = split(text);
		List<String> names = new ArrayList<String>(words);
		names.removeAll(ARTICLES);
		return names.isEmpty() ? words : names;
	}

	private static List<String> split(String text) {
		String name = normalize(text);
		if (name.isEmpty()) {
			return emptyList();
		}
		List<String> words = new ArrayList<String>();
		for (String word : name.split(" ")) {
			words.add(NUMBERS.getOrDefault(word, word));
		}
		return words;
	}

	private static String normalize(String text) {
		return normalizePunctuation(TRANSLITERATOR.transform(text)).toLowerCase(Locale.ROOT).trim();
	}

	private MovieNameCheck() {
		throw new UnsupportedOperationException();
	}

}

package dev.davamu.filebotpro;

import static java.nio.charset.StandardCharsets.*;
import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.media.MediaDetection.*;
import static dev.davamu.filebotpro.similarity.Normalization.*;
import static dev.davamu.filebotpro.util.FileUtilities.*;

import java.io.File;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.AccessDeniedException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import dev.davamu.filebotpro.web.SearchResult;

/**
 * The movies and series that the user has picked for a name and wants to have picked again: one line for each of them in a file in the user folder, so that
 * they are neither lost with the cache nor when they get old
 */
public class RememberedChoices {

	public static final String FILE_NAME = "choices.tsv";

	private static final String HEADER = "# Remembered choices, separated by tabs: database, name, year, id, title, date. Delete a line to forget it.";

	/** year of the choices of earlier versions, which did not tell the years apart */
	private static final String ANY_YEAR = "*";

	/**
	 * What the files of a movie or a series are called
	 *
	 * @param name
	 *            in lower case and without punctuation
	 * @param year
	 *            year in the name of the files or of their folder, or an empty text
	 */
	public record Key(String name, String year) {

		private static final Pattern TRAILING_YEAR = Pattern.compile("(?<=\\S)\\s+((?:19|20)\\d{2})$");

		// names of files that could be any movie, e.g. title_t00.mkv or B1_t00.mkv by MakeMKV, VTS_01_1.vob or 00800.m2ts
		private static final Pattern GENERIC_NAME = Pattern.compile("(?:(?:the |a |main |full )*(?:movie|film|video|title|feature|pel[ií]cula|disc|disk|dvd|cd|part|track|untitled|new)[ _-]?t?\\d*|vts(?:[ _-]\\d+)*|[a-z]\\d{1,2}(?:[ _-]t\\d+)?|\\d{1,2}|0\\d{4})", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

		private static Key of(String name, String year) {
			name = normalizePunctuation(name).toLowerCase(Locale.ROOT);
			return name.isEmpty() ? null : new Key(name, year);
		}

		/**
		 * @param query
		 *            name of the series that has been found in the names of the files
		 * @return null if the files belong to series of different years, e.g. Doctor Who (1963) and Doctor Who (2005)
		 */
		public static Key series(String query, Collection<File> files) {
			Key key = of(query, "");
			if (key == null) {
				return null;
			}

			Matcher trailingYear = TRAILING_YEAR.matcher(key.name);
			if (trailingYear.find()) {
				return new Key(key.name.substring(0, trailingYear.start()), trailingYear.group(1));
			}

			// the year right after the name, but not the date of a daily show
			String name = Stream.of(key.name.split(" ")).map(Pattern::quote).collect(Collectors.joining("[\\W_]+"));
			Pattern pattern = Pattern.compile("(?<![\\p{L}\\p{N}])" + name + "[\\W_]+((?:19|20)\\d{2})(?![\\p{L}\\p{N}])(?![\\W_]\\d{1,2}[\\W_]\\d{1,2})", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS);

			// e.g. Doctor Who (2005)/Season 1/01.mkv
			Set<String> years = new TreeSet<String>();
			for (File file : files) {
				File f = file;
				for (int i = 0; i < 3 && f != null; i++, f = f.getParentFile()) {
					Matcher year = pattern.matcher(APOSTROPHE.matcher(f.getName()).replaceAll(""));
					if (year.find()) {
						years.add(year.group(1));
						break;
					}
				}
			}
			return years.size() > 1 ? null : new Key(key.name, years.isEmpty() ? "" : years.iterator().next());
		}

		/**
		 * @return null if neither the file nor its folder have a name that says anything
		 */
		public static Key movie(File file) throws Exception {
			String name = stripReleaseInfo(getName(file));
			File folder = guessMovieFolder(file);

			// e.g. Dune (2021)/movie.mkv (nothing is left of some of these names without the release info)
			boolean generic = GENERIC_NAME.matcher(name).matches() || GENERIC_NAME.matcher(getName(file)).matches();
			if (generic && folder == null && !parseMovieYear(file.getName()).isEmpty()) {
				generic = false; // e.g. F1.2025.mkv
			}
			if (generic && folder == null) {
				return null;
			}
			if (folder != null && generic) {
				name = stripReleaseInfo(folder.getName());
			}
			// e.g. 1917.mkv and 2012.mkv in the same folder are not the same movie
			if (name.length() < 2) {
				name = checkMovieStripReleaseInfo(file, false);
			}
			if (folder != null && name.length() < 2) {
				name = stripReleaseInfo(folder.getName());
			}

			List<Integer> years = parseMovieYear(file.getName());
			if (years.isEmpty() && folder != null) {
				years = parseMovieYear(folder.getName());
			}
			if (years.isEmpty()) {
				return of(name, "");
			}

			for (int i = years.size() - 1; i >= 0; i--) {
				String year = String.valueOf(years.get(i));
				int end = name.lastIndexOf(year);
				if (end > 0) {
					String rest = name.substring(end + year.length()).trim();
					return of(name.substring(0, end) + (isPartOfName(rest, year, file) ? " " + rest : ""), year);
				}
			}
			return of(name, String.valueOf(years.get(years.size() - 1)));
		}

		/**
		 * What follows the year is part of the name (e.g. National Theatre Live 2019 Fleabag), or the name of the release group at the end if there is something else in between (e.g. Dune
		 * 2021 1080p-GRP)
		 */
		private static boolean isPartOfName(String rest, String year, File file) {
			return !rest.isEmpty() && Pattern.compile(year + "[\\W_]+" + Pattern.quote(rest.split("\\s+")[0]), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(file.getName()).find();
		}
	}

	/**
	 * @param database
	 *            identifier of the database, e.g. TheTVDB
	 * @param title
	 *            name of the movie or series, for the user
	 */
	public record Choice(String database, String name, String year, int id, String title, String date) {

		/**
		 * @return the movie or series of this choice, or null if it is not among the given ones
		 */
		public <T extends SearchResult> T select(Collection<T> options) {
			return options.stream().filter(it -> it.getId() == id).findFirst().orElse(null);
		}

		public boolean isAnyYear() {
			return ANY_YEAR.equals(year);
		}

		private String toLine() {
			return Stream.of(database, name, year, id, title, date).map(it -> String.valueOf(it).replaceAll("\\s+", " ")).collect(Collectors.joining("\t"));
		}

		/**
		 * @return null if this line is not a choice, e.g. a comment
		 */
		private static Choice parse(String line) {
			String[] fields = line.split("\t", -1);
			if (line.startsWith("#") || fields.length < 4 || !fields[3].trim().matches("\\d{1,9}")) {
				return null;
			}
			// the title and the date only matter to the user
			return new Choice(fields[0].trim(), fields[1].trim(), fields[2].trim(), Integer.parseInt(fields[3].trim()), fields.length > 4 ? fields[4] : "", fields.length > 5 ? fields[5] : "");
		}
	}

	private static RememberedChoices instance;

	public static synchronized RememberedChoices getInstance() {
		if (instance == null) {
			instance = new RememberedChoices(ApplicationFolder.AppData.resolve(FILE_NAME));
			instance.importCache(ApplicationFolder.Cache.get());
		}
		return instance;
	}

	private final Path file;

	public RememberedChoices(File file) {
		this.file = file.toPath();
	}

	public synchronized List<Choice> list() {
		try {
			return read().stream().map(Choice::parse).filter(it -> it != null).collect(Collectors.toList());
		} catch (IOException e) {
			debug.log(Level.WARNING, "Failed to read the remembered choices: " + file, e);
			return List.of();
		}
	}

	/**
	 * @return what the user has picked for this name and year, or null
	 */
	public Choice get(String database, Key key) {
		return key == null ? null : get(database, key.name, key.year);
	}

	/**
	 * @return what the user has picked for this name in an earlier version, or null
	 */
	public Choice getForAnyYear(String database, Key key) {
		return key == null ? null : get(database, key.name, ANY_YEAR);
	}

	private Choice get(String database, String name, String year) {
		return list().stream().filter(it -> it.database.equals(database) && it.name.equals(name) && it.year.equals(year)).findFirst().orElse(null);
	}

	/**
	 * Pick this movie or series for all files with this name from now on
	 */
	public void put(String database, Key key, SearchResult value) {
		if (key != null && value != null && value.getId() > 0) {
			Choice choice = new Choice(database, key.name, key.year, value.getId(), value.toString(), LocalDate.now().toString());
			update(it -> it.database.equals(database) && it.name.equals(key.name) && (it.year.equals(key.year) || it.isAnyYear()), List.of(choice));
		}
	}

	public void remove(Collection<Choice> choices) {
		update(choices::contains, List.of());
	}

	private synchronized void update(Predicate<Choice> obsolete, List<Choice> additions) {
		// other processes write this file as well, and it is replaced as a whole
		try (FileChannel lock = FileChannel.open(file.resolveSibling("choices.lock"), StandardOpenOption.WRITE, StandardOpenOption.CREATE)) {
			lock.lock();

			// what cannot be read as a choice stays as it is
			List<String> lines = read();
			lines.removeIf(line -> {
				Choice choice = Choice.parse(line);
				return choice != null && obsolete.test(choice);
			});
			if (lines.isEmpty()) {
				lines.add(HEADER);
			}
			additions.forEach(it -> lines.add(it.toLine()));

			Path temp = file.resolveSibling(FILE_NAME + ".tmp");
			Files.write(temp, lines, UTF_8);
			replace(temp);
		} catch (IOException e) {
			log.log(Level.WARNING, e, cause("Failed to save the remembered choices", e));
		}
	}

	private void replace(Path temp) throws IOException {
		for (int attempts = 20;; attempts--) {
			try {
				Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
				return;
			} catch (AtomicMoveNotSupportedException e) {
				Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
				return;
			} catch (AccessDeniedException e) {
				// Windows does not replace a file that another process is reading at this moment
				if (attempts <= 0) {
					throw e;
				}
				try {
					Thread.sleep(50);
				} catch (InterruptedException interrupted) {
					Thread.currentThread().interrupt();
					throw e;
				}
			}
		}
	}

	private List<String> read() throws IOException {
		if (!Files.isRegularFile(file)) {
			return new ArrayList<String>();
		}

		List<String> lines = new ArrayList<String>(Files.readAllLines(file, UTF_8));
		if (lines.size() > 0 && lines.get(0).startsWith("\uFEFF")) {
			lines.set(0, lines.get(0).substring(1)); // written by some editors
		}
		return lines;
	}

	/**
	 * Earlier versions kept the choices in the cache, and only those of series
	 */
	synchronized void importCache(File cache) {
		// once only, because choices that have been removed since are still in the cache
		File[] folders = Files.exists(file) ? null : cache.listFiles(File::isDirectory);
		if (folders == null) {
			return;
		}

		Map<String, String> databases = Map.of("thetvdb", "TheTVDB", "anidb", "AniDB", "themoviedb", "TheMovieDB::TV", "tvmaze", "TVmaze", "anilist", "AniList", "kitsu", "Kitsu");
		List<Choice> choices = new ArrayList<Choice>();

		databases.forEach((name, database) -> {
			List<Cache.Entry> entries = new ArrayList<Cache.Entry>();
			for (File folder : folders) {
				entries.addAll(new DiskCache(folder.toPath().resolve("series_selection_" + name + "_" + CacheType.Persistent.ordinal()), CacheType.Persistent.getTimeToLive()).entries());
			}

			// the latest choice for each name
			entries.sort((a, b) -> Long.compare(b.getLatestOfCreationAndUpdateTime(), a.getLatestOfCreationAndUpdateTime()));
			for (Cache.Entry entry : entries) {
				Key key = entry.getKey() instanceof String ? Key.series((String) entry.getKey(), List.of()) : null;
				if (key == null || !(entry.getObjectValue() instanceof SearchResult)) {
					continue;
				}

				String year = key.year.isEmpty() ? ANY_YEAR : key.year;
				if (choices.stream().noneMatch(it -> it.database.equals(database) && it.name.equals(key.name) && it.year.equals(year))) {
					SearchResult value = (SearchResult) entry.getObjectValue();
					String date = LocalDate.ofInstant(Instant.ofEpochMilli(entry.getLatestOfCreationAndUpdateTime()), ZoneId.systemDefault()).toString();
					choices.add(new Choice(database, key.name, year, value.getId(), value.toString(), date));
				}
			}
		});

		if (choices.size() > 0) {
			debug.fine("Import remembered choices: " + choices);
			update(it -> false, choices);
		}
	}

}

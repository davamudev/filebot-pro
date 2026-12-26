package dev.davamu.filebotpro.format;

import static java.util.Arrays.*;
import static java.util.Collections.*;
import static java.util.Comparator.*;
import static java.util.stream.Collectors.*;

import java.io.File;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.stream.Stream;

import dev.davamu.filebotpro.web.Episode;
import dev.davamu.filebotpro.web.Movie;

/**
 * The files that are renamed together, with their matches. Many formats need the other files of the same movie or episode, so these are found without going through all files again for
 * each file.
 */
public class MatchContext extends AbstractMap<File, Object> {

	private final Map<File, Object> matches;

	private Map<Object, List<Item>> index;

	private record Item(int position, Entry<File, Object> entry) {
	}

	// files that do not keep the name of the movie, because another version gets it
	private final Set<File> otherVersions;

	public MatchContext(Map<File, Object> matches) {
		this(matches, emptySet());
	}

	public MatchContext(Map<File, Object> matches, Set<File> otherVersions) {
		this.matches = unmodifiableMap(new LinkedHashMap<File, Object>(matches));
		this.otherVersions = otherVersions;
	}

	public static boolean isOtherVersion(Map<File, ?> context, File file) {
		return context instanceof MatchContext && ((MatchContext) context).otherVersions.contains(file);
	}

	@Override
	public Set<Entry<File, Object>> entrySet() {
		return matches.entrySet();
	}

	@Override
	public Object get(Object file) {
		return matches.get(file);
	}

	@Override
	public boolean containsKey(Object file) {
		return matches.containsKey(file);
	}

	private synchronized Map<Object, List<Item>> getIndex() {
		if (index == null) {
			index = new HashMap<Object, List<Item>>();
			int position = 0;
			for (Entry<File, Object> it : matches.entrySet()) {
				Item item = new Item(position++, it);
				getKeys(it.getValue()).forEach(key -> index.computeIfAbsent(key, k -> new ArrayList<Item>(2)).add(item));
			}
		}
		return index;
	}

	/**
	 * Movies and episodes that are equal have at least one of these in common
	 */
	private static Stream<Object> getKeys(Object match) {
		if (match instanceof Movie) {
			Movie m = (Movie) match;
			return Stream.of(m.getTmdbId() > 0 ? asList("tmdb", m.getTmdbId()) : null, m.getImdbId() > 0 ? asList("imdb", m.getImdbId()) : null, asList(m.getName(), m.getYear())).filter(Objects::nonNull).map(Object.class::cast);
		}
		if (match instanceof Episode) {
			Episode e = (Episode) match;
			return Stream.of(e.getId(), asList(e.getSeriesName(), e.getSeason(), e.getEpisode(), e.getAbsolute(), e.getSpecial(), e.getTitle())).filter(Objects::nonNull).map(Object.class::cast);
		}
		return Stream.empty();
	}

	/**
	 * @return all files with a match that is equal, in the same order
	 */
	public static List<Entry<File, ?>> getFiles(Map<File, ?> context, Object match) {
		if (context == null) {
			return emptyList();
		}
		if (context instanceof Live) {
			context = ((Live) context).current.get();
		}
		if (context instanceof MatchContext && (match instanceof Movie || match instanceof Episode)) {
			Map<Object, List<Item>> index = ((MatchContext) context).getIndex();
			return getKeys(match).map(index::get).filter(Objects::nonNull).flatMap(List::stream).distinct().filter(it -> match.equals(it.entry.getValue())).sorted(comparingInt(Item::position)).map(Item::entry).collect(toList());
		}

		List<Entry<File, ?>> files = new ArrayList<Entry<File, ?>>();
		for (Entry<File, ?> it : context.entrySet()) {
			if (match.equals(it.getValue())) {
				files.add(it);
			}
		}
		return files;
	}

	// new names by format and file
	private final Map<List<Object>, String> names = new ConcurrentHashMap<List<Object>, String>();

	/**
	 * New name of a file, which is only formatted once, because the names of all subtitles of a video are compared with each other
	 *
	 * @param format
	 *            what makes the name
	 */
	public static String getName(Map<File, ?> context, File file, Object format, SubtitleNames.NameFormat formatter) throws Exception {
		if (context instanceof Live) {
			context = ((Live) context).current.get();
		}
		if (!(context instanceof MatchContext)) {
			return formatter.format(file);
		}

		Map<List<Object>, String> names = ((MatchContext) context).names;
		List<Object> key = asList(format, file);
		String name = names.get(key);
		if (name == null) {
			name = formatter.format(file);
			names.put(key, name);
		}
		return name;
	}

	/**
	 * Files and matches that change, e.g. in the window
	 */
	public static Map<File, Object> of(Supplier<MatchContext> current) {
		return new Live(current);
	}

	private static class Live extends AbstractMap<File, Object> {

		private final Supplier<MatchContext> current;

		private Live(Supplier<MatchContext> current) {
			this.current = current;
		}

		@Override
		public Set<Entry<File, Object>> entrySet() {
			return current.get().entrySet();
		}

		@Override
		public Object get(Object file) {
			return current.get().get(file);
		}

		@Override
		public boolean containsKey(Object file) {
			return current.get().containsKey(file);
		}
	}

}

package dev.davamu.filebotpro.ui.rename;

import static java.util.Collections.*;
import static java.util.stream.Collectors.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.davamu.filebotpro.media.AutoDetection;
import dev.davamu.filebotpro.similarity.Match;
import dev.davamu.filebotpro.web.Episode;
import dev.davamu.filebotpro.web.EpisodeListProvider;
import dev.davamu.filebotpro.web.Movie;
import dev.davamu.filebotpro.web.MovieIdentificationService;
import dev.davamu.filebotpro.web.SearchResult;
import dev.davamu.filebotpro.web.SortOrder;

/**
 * Subtitles in Subs folders get the match of their video in the window, with databases that only know one movie and one series
 */
public class SubtitleFolderMatchTest {

	@TempDir
	Path folder;

	private List<File> files(String... names) throws Exception {
		List<File> files = new ArrayList<File>();
		for (String name : names) {
			Files.createDirectories(folder.resolve(name).getParent());
			files.add(Files.writeString(folder.resolve(name), name).toFile());
		}
		return files;
	}

	private Map<String, String> match(AutoCompleteMatcher matcher, List<File> files, boolean strict) throws Exception {
		Map<String, String> matches = new TreeMap<String, String>();
		for (Match<File, ?> it : matcher.match(files, strict, SortOrder.Airdate, Locale.ENGLISH, true, null)) {
			matches.put(folder.relativize(it.getValue().toPath()).toString().replace('\\', '/'), it.getCandidate().toString());
		}
		return matches;
	}

	private static <T> T database(Class<T> type, Object search, Object result) {
		return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, (proxy, method, args) -> {
			switch (method.getName()) {
			case "searchMovie":
			case "search":
				return search;
			case "getMovieDescriptor":
			case "getEpisodeList":
				return result;
			case "hashCode":
				return 1;
			default:
				return method.getReturnType() == String.class ? "Test" : null;
			}
		}));
	}

	@Test
	public void movie() throws Exception {
		Movie alien = new Movie("Alien", new String[0], 1979, 78748, 348, Locale.ENGLISH);
		MovieMatcher matcher = new MovieMatcher(database(MovieIdentificationService.class, singletonList(alien), alien));

		List<File> files = files("Alien.1979.1080p.mkv", "Subs/2_English.srt", "Subs/3_English.srt", "Subs/Forced.srt");
		for (boolean strict : new boolean[] { true, false }) {
			assertEquals(Map.of("Alien.1979.1080p.mkv", "Alien (1979)", "Subs/2_English.srt", "Alien (1979)", "Subs/3_English.srt", "Alien (1979)", "Subs/Forced.srt", "Alien (1979)"), match(matcher, files, strict));
		}

		// without the video nobody knows what they belong to
		assertEquals(Map.of(), match(matcher, files.subList(1, 4), true));
	}

	@Test
	public void episodes() throws Exception {
		List<Episode> episodes = new ArrayList<Episode>();
		for (int i = 1; i <= 14; i++) {
			episodes.add(new Episode("Firefly", 1, i, "Title " + i));
		}
		EpisodeListMatcher matcher = new EpisodeListMatcher(database(EpisodeListProvider.class, singletonList(new SearchResult(1, "Firefly")), episodes), false);

		List<File> files = files("Firefly.S01E02.mkv", "Firefly.S01E03.mkv", "Subs/Firefly.S01E02/3_English.srt", "Subs/Firefly.S01E03/7_English.srt", "Subs/4_English.srt");
		for (boolean strict : new boolean[] { true, false }) {
			assertEquals(Map.of("Firefly.S01E02.mkv", "Firefly - 1x02 - Title 2", "Firefly.S01E03.mkv", "Firefly - 1x03 - Title 3", "Subs/Firefly.S01E02/3_English.srt", "Firefly - 1x02 - Title 2", "Subs/Firefly.S01E03/7_English.srt", "Firefly - 1x03 - Title 3"), match(matcher, files, strict));
		}
	}

	@Test
	public void autodetection() throws Exception {
		List<File> files = files("Firefly.S01E02.mkv", "Subs/Firefly.S01E02/3_English.srt", "Subs/Firefly.S01E09/3_English.srt");
		List<Set<File>> groups = new ArrayList<Set<File>>(new AutoDetection(files, false, Locale.ENGLISH).group().values());
		assertEquals(List.of(files.stream().limit(2).collect(toSet())), groups);
	}

}

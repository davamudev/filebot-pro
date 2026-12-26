package dev.davamu.filebotpro.media;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.davamu.filebotpro.mediainfo.CachedMediaInfo;
import dev.davamu.filebotpro.mediainfo.MediaInfo.StreamKind;

/**
 * The ids of a movie in the tags of an mkv file
 */
public class MovieIdTagsTest {

	@TempDir
	Path folder;

	/**
	 * @return IMDb and TheMovieDB ids
	 */
	private String getIds(String name, Map<String, String> tags) throws Exception {
		File file = Files.writeString(folder.resolve(name), "video").toFile();

		// as if the file had been read before
		Map<StreamKind, List<Map<String, String>>> mediaInfo = new EnumMap<StreamKind, List<Map<String, String>>>(StreamKind.class);
		mediaInfo.put(StreamKind.General, new ArrayList<Map<String, String>>(List.of(new LinkedHashMap<String, String>(tags))));
		CachedMediaInfo.getCache().put(CachedMediaInfo.getCacheKey(file), mediaInfo);

		List<Integer> imdbIds = new ArrayList<Integer>(), tmdbIds = new ArrayList<Integer>();
		MediaDetection.getMovieIds(file, imdbIds, tmdbIds);
		return imdbIds + " " + tmdbIds;
	}

	@Test
	public void movies() throws Exception {
		assertEquals("[78748] [348]", getIds("a.mkv", Map.of("IMDB", "tt0078748", "TMDB", "movie/348")));
		assertEquals("[78748] []", getIds("b.mkv", Map.of("IMDB", "tt0078748")));
		assertEquals("[] []", getIds("c.mkv", Map.of()));

		// the id of a series, and a number that does not say what it is
		assertEquals("[] []", getIds("d.mkv", Map.of("TMDB", "tv/1396")));
		assertEquals("[] []", getIds("e.mkv", Map.of("TMDB", "1396")));

		// other files are not opened
		assertEquals("[] []", getIds("f.mp4", Map.of("TMDB", "movie/348")));
	}

	@Test
	public void turnedOff() throws Exception {
		System.setProperty("useMovieIdTags", "false");
		try {
			assertEquals("[] []", getIds("g.mkv", Map.of("TMDB", "movie/348")));
		} finally {
			System.clearProperty("useMovieIdTags");
		}
	}

}

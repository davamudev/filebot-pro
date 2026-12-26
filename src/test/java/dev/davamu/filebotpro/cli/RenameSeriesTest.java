package dev.davamu.filebotpro.cli;

import static java.util.stream.Collectors.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import dev.davamu.filebotpro.StandardRenameAction;
import dev.davamu.filebotpro.WebServices;
import dev.davamu.filebotpro.format.ExpressionFileFormat;
import dev.davamu.filebotpro.web.Episode;
import dev.davamu.filebotpro.web.EpisodeCache;
import dev.davamu.filebotpro.web.SeriesInfo;
import dev.davamu.filebotpro.web.SortOrder;

/**
 * Renames the files of a series on disk, without looking up anything online
 */
public class RenameSeriesTest {

	@TempDir
	Path folder;

	private List<String> rename(boolean strict, String format, String... names) throws Exception {
		SeriesInfo series = new SeriesInfo(WebServices.TVmaze, SortOrder.Airdate, Locale.ENGLISH, 180, SeriesInfo.TYPE_SERIES);
		series.setName("Firefly");
		List<Episode> episodes = new ArrayList<Episode>();
		for (int i = 1; i <= 14; i++) {
			episodes.add(new Episode("Firefly", 1, i, "Title " + i, i, null, null, 1000 + i, series));
		}
		EpisodeCache.put(WebServices.TVmaze, series, episodes);

		List<File> files = new ArrayList<File>();
		for (String name : names) {
			Files.createDirectories(folder.resolve(name).getParent());
			files.add(Files.writeString(folder.resolve(name), name).toFile());
		}

		new CmdlineOperations().renameSeries(files, StandardRenameAction.MOVE, ConflictAction.OVERRIDE, null, format == null ? null : new ExpressionFileFormat(format), WebServices.TVmaze, "id:180", SortOrder.Airdate, null, null, Locale.ENGLISH, strict, null);

		try (Stream<Path> tree = Files.walk(folder)) {
			// the new name, and what is in the file
			List<String> result = new ArrayList<String>();
			for (Path file : tree.filter(Files::isRegularFile).sorted().collect(toList())) {
				result.add(folder.relativize(file).toString().replace('\\', '/') + " = " + Files.readString(file));
			}
			return result;
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = { true, false })
	public void trackNumbersAreNotEpisodes(boolean strict) throws Exception {
		assertEquals(List.of( //
				"Firefly.S01E02.eng.2.srt = Subs/Firefly.S01E02.1080p/3_English.srt", //
				"Firefly.S01E02.eng.srt = Subs/Firefly.S01E02.1080p/2_English.srt", //
				"Firefly.S01E02.mkv = Firefly.S01E02.1080p.mkv", //
				"Firefly.S01E03.eng.srt = Subs/Firefly.S01E03.1080p/2_English.srt", //
				"Firefly.S01E03.mkv = Firefly.S01E03.1080p.mkv", //
				"Firefly.S01E03.spa.srt = Subs/Firefly.S01E03.1080p/4_Spanish.srt" //
		), rename(strict, "{n}.{s00e00}{subt}", "Firefly.S01E02.1080p.mkv", "Firefly.S01E03.1080p.mkv", "Subs/Firefly.S01E02.1080p/2_English.srt", "Subs/Firefly.S01E02.1080p/3_English.srt", "Subs/Firefly.S01E03.1080p/2_English.srt", "Subs/Firefly.S01E03.1080p/4_Spanish.srt"));
	}

	@Test
	public void subtitlesOfAnUnknownVideoStay() throws Exception {
		assertEquals(List.of( //
				"Firefly - 1x02 - Title 2.mkv = Firefly.S01E02.mkv", //
				"Firefly - 1x03 - Title 3.mkv = Firefly.S01E03.mkv", //
				"Subs/2_English.srt = Subs/2_English.srt", //
				"Subs/Firefly.S01E07/2_English.srt = Subs/Firefly.S01E07/2_English.srt" //
		), rename(false, null, "Firefly.S01E02.mkv", "Firefly.S01E03.mkv", "Subs/2_English.srt", "Subs/Firefly.S01E07/2_English.srt"));
	}

	@Test
	public void namesAreOnlyTheSameInTheSameFolder() throws Exception {
		// two copies of an episode that have their name already
		String[] files = { "A/Firefly - 1x01 - Title 1.eng.srt", "A/Firefly - 1x01 - Title 1.mkv", "B/Firefly - 1x01 - Title 1.eng.srt", "B/Firefly - 1x01 - Title 1.mkv" };
		assertEquals(Stream.of(files).map(it -> it + " = " + it).collect(toList()), rename(true, "{n} - {sxe} - {t}{subt}", files));
		assertEquals(Stream.of(files).map(it -> it.replace(".eng", "") + " = " + it).sorted().collect(toList()), rename(true, null, files).stream().sorted().collect(toList()));
	}

	@Test
	public void subtitlesByEpisodeNumber() throws Exception {
		assertEquals(List.of("Firefly - 1x01 - Title 1.mkv = Firefly - 01.mkv", "Firefly - 1x02 - Title 2.mkv = Firefly - 02.mkv", "Subs/Firefly - 1x01 - Title 1.ass = Subs/01.ass", "Subs/Firefly - 1x02 - Title 2.ass = Subs/02.ass"), rename(false, null, "Firefly - 01.mkv", "Firefly - 02.mkv", "Subs/01.ass", "Subs/02.ass"));
	}

	@Test
	public void subtitlesWithTheirOwnEpisodeNumber() throws Exception {
		assertEquals(List.of( //
				"Firefly - 1x02 - Title 2.eng.srt = Subs/Firefly.S01E02.eng.srt", //
				"Firefly - 1x02 - Title 2.mkv = Firefly.S01E02.mkv", //
				"Subs/Firefly - 1x05 - Title 5.srt = Subs/Firefly.S01E05.eng.srt" //
		), rename(true, null, "Firefly.S01E02.mkv", "Subs/Firefly.S01E02.eng.srt", "Subs/Firefly.S01E05.eng.srt"));
	}

}

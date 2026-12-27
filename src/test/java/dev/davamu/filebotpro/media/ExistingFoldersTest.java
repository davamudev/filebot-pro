package dev.davamu.filebotpro.media;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import dev.davamu.filebotpro.cli.ArgumentBean;
import dev.davamu.filebotpro.cli.ArgumentProcessor;
import dev.davamu.filebotpro.cli.CmdlineOperations;
import dev.davamu.filebotpro.web.Episode;
import dev.davamu.filebotpro.web.SeriesInfo;
import dev.davamu.filebotpro.web.SimpleDate;

/**
 * New episodes go into the folder that their series already has, if it is the same series for sure
 */
public class ExistingFoldersTest {

	@TempDir
	Path folder;

	private static Episode episode(String database, int id, String series, int year, int season) {
		SeriesInfo info = new SeriesInfo();
		info.setDatabase(database);
		info.setId(id);
		info.setName(series);
		info.setStartDate(new SimpleDate(year, 1, 1));
		return new Episode(series, season, 1, "Pilot", null, null, null, null, info);
	}

	private static final Episode FIREFLY = episode("TheMovieDB::TV", 1437, "Firefly", 2002, 1);

	private File file(String path) throws Exception {
		Path file = folder.resolve(path);
		Files.createDirectories(file.getParent());
		return Files.writeString(file, path).toFile();
	}

	private void episode(String path, Episode episode) throws Exception {
		XattrMetaInfo.xattr.setMetaInfo(file(path), episode, "original.mkv");
	}

	private String find(Episode episode, String destination, File... sources) throws Exception {
		File source = sources.length > 0 ? sources[0] : file("in/new.mkv");
		File result = ExistingFolders.find(episode, source, folder.resolve(destination).toFile(), sources.length > 0 ? List.of(sources) : List.of(source));
		return folder.relativize(result.toPath()).toString().replace('\\', '/');
	}

	@Test
	public void episodesGoToTheOthers() throws Exception {
		episode("TV/Firefly/Season 1/Firefly - 1x02.mkv", FIREFLY);
		file("TV/Fire/other.mkv");
		assertEquals("TV/Firefly/Season 1/Firefly (2002) - S01E01.mkv", find(FIREFLY, "TV/Firefly (2002)/Season 01/Firefly (2002) - S01E01.mkv"));
		assertEquals("TV/Firefly/Season 02/Firefly (2002) - S02E01.mkv", find(FIREFLY, "TV/Firefly (2002)/Season 02/Firefly (2002) - S02E01.mkv"));
		assertEquals("TV/Firefly/Firefly.mkv", find(FIREFLY, "TV/Firefly (2002)/Firefly.mkv"));
	}

	@Test
	public void idsInTheNameOrInTheNfoFile() throws Exception {
		file("A/Firefly [tmdbid-1437]/Season 01/a.mkv");
		assertEquals("A/Firefly [tmdbid-1437]/Season 01/b.mkv", find(FIREFLY, "A/Firefly (2002)/Season 01/b.mkv"));

		Files.writeString(file("B/Firefly/tvshow.nfo").toPath(), "<tvshow><uniqueid type=\"tmdb\" default=\"true\">1437</uniqueid></tvshow>");
		assertEquals("B/Firefly/Season 01/b.mkv", find(FIREFLY, "B/Firefly (2002)/Season 01/b.mkv"));
	}

	@Test
	public void anotherSeriesWithTheSameName() throws Exception {
		episode("TV/Battlestar Galactica/Season 1/a.mkv", episode("TheMovieDB::TV", 501, "Battlestar Galactica", 1978, 1));
		Episode remake = episode("TheMovieDB::TV", 1972, "Battlestar Galactica", 2004, 1);
		assertEquals("TV/Battlestar Galactica (2004)/Season 01/b.mkv", find(remake, "TV/Battlestar Galactica (2004)/Season 01/b.mkv"));

		// the ids of two databases have nothing to do with each other, so the year decides
		assertEquals("TV/Battlestar Galactica/Season 1/b.mkv", find(episode("TheTVDB", 71173, "Battlestar Galactica", 1978, 1), "TV/Battlestar Galactica (1978)/Season 01/b.mkv"));
		assertEquals("TV/Battlestar Galactica (2003)/Season 01/b.mkv", find(episode("TheTVDB", 73545, "Battlestar Galactica", 2003, 1), "TV/Battlestar Galactica (2003)/Season 01/b.mkv"));
	}

	@Test
	public void nothingTellsWhichSeriesItIs() throws Exception {
		file("TV/Firefly/Season 1/a.mkv");
		assertEquals("TV/Firefly (2002)/Season 01/b.mkv", find(FIREFLY, "TV/Firefly (2002)/Season 01/b.mkv"));
	}

	@Test
	public void twoFoldersAlready() throws Exception {
		episode("TV/Firefly/a.mkv", FIREFLY);
		episode("TV/Firefly US/b.mkv", FIREFLY);
		assertEquals("TV/Firefly (2002)/c.mkv", find(FIREFLY, "TV/Firefly (2002)/c.mkv"));

		// the one of the format is one of them
		episode("TV/Firefly (2002)/d.mkv", FIREFLY);
		assertEquals("TV/Firefly (2002)/c.mkv", find(FIREFLY, "TV/Firefly (2002)/c.mkv"));
	}

	@Test
	public void seriesThatAreRenamedThemselves() throws Exception {
		episode("TV/Firefly/Season 1/a.mkv", FIREFLY);
		File old = folder.resolve("TV/Firefly/Season 1/a.mkv").toFile(), added = file("in/b.mkv");
		assertEquals("TV/Firefly (2002)/Season 01/a.mkv", find(FIREFLY, "TV/Firefly (2002)/Season 01/a.mkv", old));

		// also for a new episode in the same batch
		assertEquals("TV/Firefly (2002)/Season 01/b.mkv", find(FIREFLY, "TV/Firefly (2002)/Season 01/b.mkv", added, old));

		// Season 1 is renamed to Season 01
		assertEquals("TV/Firefly/Season 01/a.mkv", find(FIREFLY, "TV/Firefly/Season 01/a.mkv", old));
	}

	@Test
	public void newEpisodesThatAreInTheFolderAlready() throws Exception {
		for (int i = 1; i <= 3; i++) {
			episode("TV/Firefly/Season 1/" + i + ".mkv", FIREFLY);
		}
		assertEquals("TV/Firefly/Season 1/new.mkv", find(FIREFLY, "TV/Firefly (2002)/Season 01/new.mkv", file("TV/Firefly/new.mkv")));
	}

	/**
	 * All of the episodes go to the same folder, whatever their titles are
	 */
	@Test
	public void charactersThatAreNotAllowed() throws Exception {
		episode("TV/Firefly/Season 1/a.mkv", FIREFLY);
		File source = file("in/new.mkv"), folder = this.folder.resolve("TV").toFile();
		for (String title : List.of("The Train Job", "Who Are You?", "Part 1: Shindig")) {
			File result = ExistingFolders.find(FIREFLY, source, new File(folder, "Firefly (2002)/Season 01/" + title + ".mkv"), List.of(source));
			assertEquals(new File(folder, "Firefly/Season 1/" + title + ".mkv"), result);
			assertEquals(new File("Firefly/Season 1/" + title), ExistingFolders.find(FIREFLY, new File(folder, "b.mkv"), new File("Firefly (2002)/Season 01/" + title), List.of()));
		}

		// the name of the series as well
		Episode csi = episode("TheTVDB", 72546, "CSI: Miami", 2002, 1);
		episode("TV/CSI Miami/Season 1/a.mkv", csi);
		assertEquals(new File(folder, "CSI Miami/Season 1/What?.mkv"), ExistingFolders.find(csi, source, new File(folder, "CSI: Miami (2002)/Season 01/What?.mkv"), List.of(source)));
	}

	@Test
	public void pathsThatStartAtTheFolderOfTheFile() throws Exception {
		episode("TV/Firefly/a.mkv", FIREFLY);
		File source = file("TV/new.mkv");
		assertEquals(new File("Firefly/b.mkv"), ExistingFolders.find(FIREFLY, source, new File("Firefly (2002)/b.mkv"), List.of(source)));
		assertEquals(new File("b.mkv"), ExistingFolders.find(FIREFLY, source, new File("b.mkv"), List.of(source)));
	}

	@ParameterizedTest
	@CsvSource({ "Season 01,1", "Season 1,1", "S03,3", "Temporada 2,2", "2ª temporada,2", "Staffel 10,10", "04,4", "Specials,0", "Season 00,0", "Season 2019,2019", "Firefly,", "Season 1 - Extras,", "Extras,", "1080p," })
	public void seasonFolders(String name, Integer season) {
		assertEquals(season, SeriesFolder.getSeason(new File(name)));
	}

	@Test
	public void commandLine() throws Exception {
		episode("TV/Firefly/Season 1/a.mkv", FIREFLY);
		for (String[] it : new String[][] { { "format", "TV/Firefly (2002)/Season 01/b1.mkv" }, { "existing", "TV/Firefly/Season 1/b2.mkv" } }) {
			String name = it[1].substring(it[1].lastIndexOf('/') + 1);
			episode("in/" + name, FIREFLY);
			run("-rename", folder.resolve("in").toString(), "--db", "xattr", "--format", "TV/{n} (2002)/Season {s.pad(2)}/{fn}", "--output", folder.toString(), "--action", "copy", "--def", "seriesFolder=" + it[0]);
			assertTrue(Files.exists(folder.resolve(it[1])), it[1]);
			Files.delete(folder.resolve("in/" + name));
			if (it[0].equals("format")) {
				Files.delete(folder.resolve(it[1]));
				Files.delete(folder.resolve("TV/Firefly (2002)/Season 01"));
				Files.delete(folder.resolve("TV/Firefly (2002)"));
			}
		}
	}

	private static void run(String... arguments) throws Exception {
		new ArgumentProcessor().runCommand(new CmdlineOperations(), new ArgumentBean(arguments));
	}

}

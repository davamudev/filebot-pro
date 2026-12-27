package dev.davamu.filebotpro.cli;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.davamu.filebotpro.StandardRenameAction;

/**
 * --apply extras takes the extras of a movie along, and no other folder that happens to have such a name
 */
public class ExtrasTest {

	@TempDir
	Path folder;

	private File file(String path) throws Exception {
		Path file = folder.resolve(path);
		Files.createDirectories(file.getParent());
		return Files.writeString(file, path).toFile();
	}

	private void rename(StandardRenameAction action, String... paths) throws Exception {
		Map<File, File> renameLog = new LinkedHashMap<File, File>();
		for (int i = 0; i < paths.length; i += 2) {
			File from = file(paths[i]);
			renameLog.put(from, action.rename(from, folder.resolve(paths[i + 1]).toFile()));
		}
		PostProcess.importExtras(renameLog, action);
	}

	private List<String> files(String path) throws Exception {
		try (var files = Files.walk(folder.resolve(path))) {
			return files.filter(Files::isRegularFile).map(f -> folder.relativize(f).toString().replace('\\', '/')).sorted().toList();
		}
	}

	@Test
	public void extrasOfTheMovie() throws Exception {
		file("Avatar.2009.1080p/movie-trailer.mkv");
		file("Avatar.2009.1080p/Featurettes/Making of.mkv");
		rename(StandardRenameAction.MOVE, "Avatar.2009.1080p/movie.mkv", "out/Avatar (2009)/Avatar (2009).mkv");
		assertEquals(List.of("out/Avatar (2009)/Avatar (2009)-trailer.mkv", "out/Avatar (2009)/Avatar (2009).mkv", "out/Avatar (2009)/Featurettes/Making of.mkv"), files("."));
	}

	@Test
	public void copiesAreStillThere() throws Exception {
		file("Alien.1979/a-trailer.mkv");
		file("Alien.1979/Extras/Making of.mkv");
		rename(StandardRenameAction.COPY, "Alien.1979/a.mkv", "out/Alien (1979)/Alien (1979).mkv");
		assertEquals(3, files("out").size());
	}

	@Test
	public void twoMoviesInTheSameFolder() throws Exception {
		// they are not there anymore when the extras are looked for
		file("Avatar and Dune/Other/holiday.mp4");
		rename(StandardRenameAction.MOVE, "Avatar and Dune/a.mkv", "out/Avatar (2009)/Avatar (2009).mkv", "Avatar and Dune/b.mkv", "out/Dune (2021)/Dune (2021).mkv");
		assertEquals(List.of("Avatar and Dune/Other/holiday.mp4"), files("Avatar and Dune"));
	}

	@Test
	public void foldersOfAnything() throws Exception {
		file("Downloads/Other/tax-return.pdf");
		file("Downloads/Trailers/another movie.mkv");
		rename(StandardRenameAction.MOVE, "Downloads/a.mkv", "out/Up (2009)/Up (2009).mkv");
		assertEquals(List.of("Downloads/Other/tax-return.pdf", "Downloads/Trailers/another movie.mkv"), files("Downloads"));

		// documents are no extras
		file("Heat (1995)/Other/tax-return.pdf");
		rename(StandardRenameAction.MOVE, "Heat (1995)/a.mkv", "out/Heat (1995)/Heat (1995).mkv");
		assertEquals(List.of("Heat (1995)/Other/tax-return.pdf"), files("Heat (1995)"));
	}

	@Test
	public void episodesInTheFolderOfTheirSeries() throws Exception {
		file("Firefly/Trailers/trailer.mkv");
		rename(StandardRenameAction.MOVE, "Firefly/ep.mkv", "Firefly/Season 01/Firefly - S01E01.mkv");
		assertEquals(List.of("Firefly/Season 01/Firefly - S01E01.mkv", "Firefly/Trailers/trailer.mkv"), files("Firefly"));
	}

}

package dev.davamu.filebotpro.ui.rename;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.davamu.filebotpro.ui.rename.ConflictDialog.Conflict;

/**
 * Files that cannot get their new name, and which of them Override may delete
 */
public class ConflictDialogTest {

	@TempDir
	Path folder;

	private File file(String name) throws Exception {
		return Files.writeString(folder.resolve(name), name).toFile();
	}

	@Test
	public void noConflict() throws Exception {
		File movie = file("movie.mkv");
		assertEquals(List.of(), ConflictDialog.getConflicts(Map.of(movie, new File("Movie (2010).mkv"))));

		// only the case changes
		assertEquals(List.of(), ConflictDialog.getConflicts(Map.of(movie, new File("Movie.mkv"))));
	}

	@Test
	public void anotherFileCanBeReplaced() throws Exception {
		File other = file("Movie (2010).mkv");
		List<Conflict> conflicts = ConflictDialog.getConflicts(Map.of(file("movie.mkv"), other));
		assertEquals(1, conflicts.size());
		assertTrue(conflicts.get(0).override);
	}

	@Test
	public void theSameFileCannotBeReplacedByItself() throws Exception {
		File movie = file("movie.mkv");
		File link = Files.createLink(folder.resolve("link.mkv"), movie.toPath()).toFile();
		List<Conflict> conflicts = ConflictDialog.getConflicts(Map.of(movie, link));
		assertEquals(1, conflicts.size());
		assertFalse(conflicts.get(0).override);
	}

}

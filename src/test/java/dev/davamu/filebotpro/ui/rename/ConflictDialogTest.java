package dev.davamu.filebotpro.ui.rename;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
	public void qualityIsCompared() throws Exception {
		File small = file("a.mkv"), large = file("a much longer name.mkv"), repack = file("a much longer REPACK.mkv"), smallRepack = file("b.REPACK.mkv");
		assertTrue(ConflictDialog.Comparison.of(large, small).result() > 0);
		assertTrue(ConflictDialog.Comparison.of(small, large).result() < 0);
		assertTrue(ConflictDialog.Comparison.of(repack, large).result() > 0);
		assertTrue(ConflictDialog.Comparison.of(smallRepack, large).result() < 0);
		assertEquals("Both are the same", new ConflictDialog.Comparison("", "", 0).toString());
		assertEquals("The new file is better: 2160p HEVC HDR10 ➔ 1080p AVC", new ConflictDialog.Comparison("2160p HEVC HDR10", "1080p AVC", 1).toString());

		// nothing is known yet, or it cannot be replaced
		Conflict conflict = ConflictDialog.getConflicts(Map.of(large, small)).get(0);
		assertFalse(conflict.isBetter());
		conflict.comparison = ConflictDialog.Comparison.of(large, small);
		assertTrue(conflict.isBetter());
		assertFalse(conflict.replace);
	}

	@Test
	public void onlyTickedFilesAreReplaced() throws Exception {
		File a = file("a.mkv"), b = file("b.mkv"), c = file("c.mkv"), existing = file("A new.mkv"), other = file("B new.mkv");
		Map<File, File> renameMap = new LinkedHashMap<File, File>();
		renameMap.put(a, existing);
		renameMap.put(b, other);
		renameMap.put(c, new File("C new.mkv"));

		List<Conflict> conflicts = ConflictDialog.getConflicts(renameMap);
		conflicts.stream().filter(it -> it.source.equals(b)).forEach(it -> it.replace = true);
		assertEquals(Set.of(other), ConflictDialog.getReplacedFiles(conflicts, renameMap));
		assertEquals(List.of(b, c), List.copyOf(renameMap.keySet()));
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

package dev.davamu.filebotpro.ui.rename;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.davamu.filebotpro.CopyPlan;
import dev.davamu.filebotpro.StandardRenameAction;

/**
 * Undo of a rename: the file goes back to where it was, and nothing else is touched
 */
public class RenameActionTest {

	@Test
	public void rememberedAction() {
		assertEquals(StandardRenameAction.HARDLINK, RenameAction.getRememberedAction("HARDLINK"));

		// nothing is stored yet, or something that is no action to start with
		assertEquals(StandardRenameAction.MOVE, RenameAction.getRememberedAction(null));
		assertEquals(StandardRenameAction.MOVE, RenameAction.getRememberedAction("TEST"));
		assertEquals(StandardRenameAction.MOVE, RenameAction.getRememberedAction("unknown"));
	}

	@Test
	public void revertMove(@TempDir Path folder) throws Exception {
		File original = folder.resolve("downloads/Movie.2010.mkv").toFile();
		File renamed = write(folder.resolve("Movies/Movie (2010)/Movie (2010).mkv"), "movie");

		// the folder of the original file is gone as well (empty folders are deleted after a rename)
		File reverted = RenameAction.revert(StandardRenameAction.MOVE, renamed, original);

		assertEquals(original, reverted);
		assertEquals("movie", Files.readString(original.toPath()));
		assertFalse(renamed.exists());
	}

	@Test
	public void revertMoveKeepsOtherFile(@TempDir Path folder) throws Exception {
		File original = write(folder.resolve("Movie.2010.mkv"), "another file");
		File renamed = write(folder.resolve("Movie (2010).mkv"), "movie");

		// another file has taken the original path since
		assertThrows(IOException.class, () -> RenameAction.revert(StandardRenameAction.MOVE, renamed, original));

		assertEquals("another file", Files.readString(original.toPath()));
		assertEquals("movie", Files.readString(renamed.toPath()));
	}

	@Test
	public void revertMissingFile(@TempDir Path folder) throws Exception {
		File original = folder.resolve("Movie.2010.mkv").toFile();
		File renamed = folder.resolve("Movie (2010).mkv").toFile();

		assertThrows(IOException.class, () -> RenameAction.revert(StandardRenameAction.MOVE, renamed, original));
		assertFalse(original.exists());
	}

	@Test
	public void revertCaseChange(@TempDir Path folder) throws Exception {
		File original = folder.resolve("movie.mkv").toFile();
		File renamed = write(folder.resolve("Movie.mkv"), "movie");

		File reverted = RenameAction.revert(StandardRenameAction.MOVE, renamed, original);

		// on a file system that ignores case both paths are the same file, which must be renamed and never removed
		assertEquals("movie.mkv", reverted.getName());
		assertArrayEquals(new String[] { "movie.mkv" }, folder.toFile().list());
		assertEquals("movie", Files.readString(original.toPath()));
	}

	@Test
	public void revertNeverDeletesTheOnlyFile(@TempDir Path folder) throws Exception {
		// only upper and lower case change, in the name of the file or of its folder
		for (String[] names : new String[][] { { "a/ep.mkv", "a/Ep.mkv" }, { "the office/ep.mkv", "The Office/ep.mkv" } }) {
			for (StandardRenameAction action : List.of(StandardRenameAction.MOVE, StandardRenameAction.COPY, StandardRenameAction.DUPLICATE, StandardRenameAction.CLONE)) {
				File original = write(folder.resolve(names[0]), "movie"), renamed = folder.resolve(names[1]).toFile();
				if (!renamed.exists()) {
					continue; // two files on this file system
				}
				Map<File, File> renameMap = Map.of(original, renamed), renameLog = new LinkedHashMap<File, File>();
				new RenameAction.StandardRenameWorker(renameMap, renameLog, Set.of(), action, new CopyPlan(action, renameMap)).call(message -> {
				}, (done, total) -> {
				}, () -> false);
				RenameAction.revert(action, renamed, original);
				assertEquals("movie", Files.readString(original.toPath()), action + " " + names[1]);
			}
		}
	}

	@Test
	public void progressCountsBytesThatAreCopied(@TempDir Path folder) throws Exception {
		File large = Files.write(folder.resolve("a.mkv"), new byte[6_000_000]).toFile(), small = write(folder.resolve("b.srt"), "subtitles");
		Map<File, File> renameMap = new LinkedHashMap<File, File>(), renameLog = new LinkedHashMap<File, File>();
		renameMap.put(large, new File("copies/A.mkv"));
		renameMap.put(small, new File("copies/A.srt"));

		for (StandardRenameAction action : List.of(StandardRenameAction.COPY, StandardRenameAction.MOVE)) {
			List<Long> progress = new CopyOnWriteArrayList<Long>();
			Set<Long> totals = ConcurrentHashMap.newKeySet();
			CopyPlan plan = new CopyPlan(action, renameMap);
			new RenameAction.StandardRenameWorker(renameMap, renameLog, Set.of(), action, plan).call(message -> {
			}, (done, total) -> {
				progress.add(done);
				totals.add(total);
			}, () -> false);

			long total = Math.max(1, plan.getSize(large)) + Math.max(1, plan.getSize(small));
			assertEquals(Set.of(total), totals);
			assertEquals(total, progress.get(progress.size() - 1));
			assertEquals(progress.stream().sorted().toList(), progress);
			assertEquals(renameMap, renameLog);
			assertEquals(6_000_000, folder.resolve("copies/A.mkv").toFile().length());
			for (String name : List.of("A.mkv", "A.srt")) {
				Files.delete(folder.resolve("copies").resolve(name));
			}
		}
		assertFalse(large.exists());
	}

	@Test
	public void longPathsKeepTheFileName() {
		String path = String.join(File.separator, "C:", "Media", "TV Shows", "Firefly", "Firefly - S01E01.mkv");

		assertEquals(path, RenameAction.PathRenderer.shorten(path, 200, String::length));
		assertEquals("…" + File.separator + "Firefly" + File.separator + "Firefly - S01E01.mkv", RenameAction.PathRenderer.shorten(path, 35, String::length));
		assertEquals("…" + File.separator + "Firefly - S01E01.mkv", RenameAction.PathRenderer.shorten(path, 5, String::length));
	}

	private static File write(Path path, String content) throws IOException {
		Files.createDirectories(path.getParent());
		return Files.writeString(path, content).toFile();
	}

}

package dev.davamu.filebotpro.cli;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.davamu.filebotpro.History;
import dev.davamu.filebotpro.HistorySpooler;
import dev.davamu.filebotpro.StandardRenameAction;
import dev.davamu.filebotpro.util.FileUtilities;

/**
 * -revert after another file has got the same new name, e.g. a better version of a movie
 */
public class RevertTest {

	@TempDir
	Path folder;

	@BeforeEach
	public void replaceMovie() throws Exception {
		for (String name : List.of("a", "b")) {
			HistorySpooler.getInstance().startSession();
			File file = file("in/" + name + ".mkv", name);
			new ArgumentProcessor().runCommand(new CmdlineOperations(), new ArgumentBean(new String[] { "-rename", file.getPath(), "--db", "file", "--format", "Movie", "--output", folder.resolve("lib").toString(), "--conflict", "override" }));
		}
		assertEquals("b", Files.readString(folder.resolve("lib/Movie.mkv")));
	}

	private File file(String path, String content) throws Exception {
		Path file = folder.resolve(path);
		Files.createDirectories(file.getParent());
		return Files.writeString(file, content).toFile();
	}

	private List<File> revert(String... paths) throws Exception {
		return new CmdlineOperations().revert(List.of(paths).stream().map(it -> folder.resolve(it).toFile()).toList(), FileUtilities.FILES, StandardRenameAction.MOVE);
	}

	@Test
	public void onlyTheFirstOne() throws Exception {
		assertEquals(List.of(), revert("in/a.mkv"));
		assertEquals("b", Files.readString(folder.resolve("lib/Movie.mkv")));
		assertFalse(Files.exists(folder.resolve("in/a.mkv")));

		File movie = folder.resolve("lib/Movie.mkv").toFile();
		History history = HistorySpooler.getInstance().getCompleteHistory();
		assertEquals(Set.of(movie), history.getReplacedPaths(Map.of(folder.resolve("in/a.mkv").toFile(), movie).entrySet()));
		assertEquals(Set.of(), history.getReplacedPaths(Map.of(folder.resolve("in/b.mkv").toFile(), movie).entrySet()));
	}

	@Test
	public void theLastOne() throws Exception {
		assertEquals(1, revert().size());
		assertEquals("b", Files.readString(folder.resolve("in/b.mkv")));
	}

	@Test
	public void theLastOneCannotBePutBack() throws Exception {
		file("in/b.mkv", "something else");
		assertEquals(List.of(), revert("lib"));
		assertEquals("b", Files.readString(folder.resolve("lib/Movie.mkv")));
		assertFalse(Files.exists(folder.resolve("in/a.mkv")));
	}

}

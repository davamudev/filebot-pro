package dev.davamu.filebotpro;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.davamu.filebotpro.util.FileUtilities;

/**
 * Undo renames: no file is ever deleted if it is the only one
 */
public class StandardRenameActionTest {

	@TempDir
	Path folder;

	private File file(String path, String text) throws Exception {
		Path file = folder.resolve(path);
		Files.createDirectories(file.getParent());
		return Files.writeString(file, text).toFile();
	}

	private List<String> files() throws Exception {
		try (Stream<Path> tree = Files.walk(folder)) {
			return tree.filter(Files::isRegularFile).map(f -> {
				try {
					return folder.relativize(f).toString().replace('\\', '/') + " = " + Files.readString(f);
				} catch (IOException e) {
					throw new RuntimeException(e);
				}
			}).sorted().toList();
		}
	}

	@Test
	public void move() throws Exception {
		File original = file("a.mkv", "a"), current = new File(folder.toFile(), "b.mkv");
		StandardRenameAction.MOVE.rename(original, current);
		assertEquals(original, StandardRenameAction.revert(current, original));
		assertEquals(List.of("a.mkv = a"), files());
	}

	@Test
	public void anotherFileHasTakenTheOriginalPath() throws Exception {
		File original = file("a.mkv", "a"), current = new File(folder.toFile(), "b.mkv");
		StandardRenameAction.MOVE.rename(original, current);
		file("a.mkv", "another video");
		assertThrows(IOException.class, () -> StandardRenameAction.revert(current, original));
		assertEquals(List.of("a.mkv = another video", "b.mkv = a"), files());

		// also if it is as long, and only its date tells
		file("a.mkv", "x");
		assertTrue(original.setLastModified(current.lastModified() - 60000));
		assertThrows(IOException.class, () -> StandardRenameAction.revert(current, original));
		assertEquals(List.of("a.mkv = x", "b.mkv = a"), files());
	}

	@Test
	public void filesStayIfThereCannotBeALink() throws Exception {
		File original = file("a.mkv", "a"), current = new File(folder.toFile(), "out/b.mkv");
		try {
			StandardRenameAction.KEEPLINK.rename(original, current);
			assertTrue(Files.isSymbolicLink(original.toPath()));
			assertEquals(List.of("a.mkv = a", "out/b.mkv = a"), files());
			assertEquals(original, StandardRenameAction.revert(current, original));
		} catch (IOException e) {
			// Windows only lets administrators and developers create links
		}
		assertFalse(Files.isSymbolicLink(original.toPath()));
		assertEquals(List.of("a.mkv = a"), files());
	}

	@Test
	public void copies() throws Exception {
		File original = file("a.mkv", "a"), current = new File(folder.toFile(), "b.mkv");
		for (StandardRenameAction action : List.of(StandardRenameAction.COPY, StandardRenameAction.HARDLINK)) {
			action.rename(original, current);
			assertEquals(2, files().size());
			assertEquals(original, StandardRenameAction.revert(current, original));
			assertEquals(List.of("a.mkv = a"), files());
		}
	}

	@Test
	public void folders() throws Exception {
		file("disc/BDMV/index.bdmv", "index");
		file("disc/BDMV/STREAM/00000.m2ts", "video");
		File original = folder.resolve("disc").toFile(), current = folder.resolve("Avatar").toFile();

		StandardRenameAction.COPY.rename(original, current);
		assertEquals(original, StandardRenameAction.revert(current, original));
		assertEquals(List.of("disc/BDMV/STREAM/00000.m2ts = video", "disc/BDMV/index.bdmv = index"), files());

		// another disc is there by now
		StandardRenameAction.MOVE.rename(original, current);
		file("disc/BDMV/index.bdmv", "another index");
		assertThrows(IOException.class, () -> StandardRenameAction.revert(current, original));
		assertEquals(List.of("Avatar/BDMV/STREAM/00000.m2ts = video", "Avatar/BDMV/index.bdmv = index", "disc/BDMV/index.bdmv = another index"), files());
	}

	@Test
	public void sameFileByAnotherPath() throws Exception {
		// only the case of the folder has changed, or the folder is reached through a link
		File file = file("The Office/ep.mkv", "a");
		File other = new File(folder.toFile(), "the office/ep.mkv");
		if (other.exists()) {
			for (StandardRenameAction action : List.of(StandardRenameAction.MOVE, StandardRenameAction.COPY)) {
				action.rename(file, other);
				StandardRenameAction.revert(other, file);
				StandardRenameAction.revert(file, other);
				assertEquals("a", Files.readString(file.toPath()), action.toString());
			}
		}

		// two hard links are two files for the user
		File link = new File(folder.toFile(), "The Office/link.mkv");
		StandardRenameAction.HARDLINK.rename(file, link);
		assertFalse(FileUtilities.isSameEntry(file, link));
		StandardRenameAction.revert(link, file);
		assertEquals(List.of("The Office/ep.mkv = a"), files());
	}

	@Test
	public void upperAndLowerCase() throws Exception {
		File original = file("avatar.mkv", "a"), current = new File(folder.toFile(), "Avatar.mkv");
		StandardRenameAction.MOVE.rename(original, current);
		assertEquals(List.of("Avatar.mkv = a"), files());

		// both names lead to the same file on many file systems
		StandardRenameAction.revert(new File(folder.toFile(), "Avatar.mkv"), original);
		assertEquals(List.of("avatar.mkv = a"), files());
	}

}

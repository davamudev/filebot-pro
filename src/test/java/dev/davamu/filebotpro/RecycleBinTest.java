package dev.davamu.filebotpro;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.davamu.filebotpro.util.FileUtilities;

/**
 * Where files go that are replaced
 */
public class RecycleBinTest {

	@TempDir
	Path folder;

	private final String today = LocalDate.now().toString();

	private File file(String path, String text) throws Exception {
		Path file = folder.resolve(path);
		Files.createDirectories(file.getParent());
		return Files.writeString(file, text).toFile();
	}

	private List<String> files() throws Exception {
		try (Stream<Path> tree = Files.walk(folder)) {
			return tree.filter(Files::isRegularFile).map(f -> {
				try {
					return folder.relativize(f).toString().replace('\\', '/').replace(today, "today") + " = " + Files.readString(f);
				} catch (IOException e) {
					throw new RuntimeException(e);
				}
			}).sorted().toList();
		}
	}

	@Test
	public void folderOfTheUser() throws Exception {
		RecycleBin bin = RecycleBin.of(Map.of("trash", folder.resolve("bin").toString()));
		for (String text : List.of("a", "b")) {
			RecycleBin.Aside aside = bin.putAside(file("Avatar (2009)/Avatar (2009).mkv", text));
			assertEquals(1, files().stream().filter(it -> it.contains(".filebot-old")).count());
			assertNotNull(aside.discard(true));
		}
		bin.discard(file("other/season", "c"), false);
		assertEquals(List.of("bin/today/Avatar (2009)/Avatar (2009).1.mkv = b", "bin/today/Avatar (2009)/Avatar (2009).mkv = a", "bin/today/other/season = c"), files());

		// they are not new files
		assertTrue(RecycleBin.isRecycled(folder.resolve("bin/" + today + "/other/season").toFile()));
		assertFalse(RecycleBin.isRecycled(folder.resolve("bin 2/season").toFile()));
		file("movie.mkv", "d");
		assertEquals(List.of("movie.mkv"), FileUtilities.listFiles(folder.toFile(), FileUtilities.FILES).stream().map(File::getName).toList());
		assertEquals(3, FileUtilities.listFiles(folder.resolve("bin").toFile(), FileUtilities.FILES).size());
	}

	@Test
	public void newFileHasNotArrived() throws Exception {
		RecycleBin bin = RecycleBin.of(Map.of("trash", folder.resolve("bin").toString()));
		bin.putAside(file("a.mkv", "a")).restore();
		assertEquals(List.of("a.mkv = a"), files());
	}

	@Test
	public void folderThatCannotBeUsed() throws Exception {
		RecycleBin bin = RecycleBin.of(Map.of("trash", file("not a folder", "x").getPath()));
		File file = file("a.mkv", "a");
		assertThrows(IOException.class, () -> bin.putAside(file));
		assertEquals(List.of("a.mkv = a", "not a folder = x"), files());

		assertThrows(IllegalArgumentException.class, () -> RecycleBin.of(Map.of("trash", "bin")));
	}

	@Test
	public void deleted() throws Exception {
		RecycleBin bin = RecycleBin.of(Map.of("trash", "Delete"));
		assertTrue(bin.isDelete());
		assertNull(bin.putAside(file("a.mkv", "a")).discard(true));
		assertEquals(List.of(), files());
	}

	@Test
	public void setting() throws Exception {
		System.setProperty(RecycleBin.PROPERTY, folder.resolve("bin").toString());
		try {
			assertEquals(folder.resolve("bin").toFile(), RecycleBin.getDefault().getFolder());
			assertEquals(folder.resolve("bin").toFile(), RecycleBin.of(Map.of("trash", " ")).getFolder());
			assertNull(RecycleBin.of(Map.of("trash", "system")).getFolder());

			// a mistake in the settings never deletes anything
			System.setProperty(RecycleBin.PROPERTY, "bin");
			assertNull(RecycleBin.getDefault().getFolder());
			assertFalse(RecycleBin.getDefault().isDelete());
		} finally {
			System.clearProperty(RecycleBin.PROPERTY);
		}
	}

}

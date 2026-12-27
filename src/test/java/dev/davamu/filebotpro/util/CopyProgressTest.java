package dev.davamu.filebotpro.util;

import static org.junit.jupiter.api.Assertions.*;

import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class CopyProgressTest {

	private static final int SIZE = 8_000_000;

	@Test
	public void bytesOfAllFiles(@TempDir Path folder) throws Exception {
		List<Long> progress = new CopyOnWriteArrayList<Long>();
		String result = CopyProgress.track(progress::add, () -> {
			for (int i = 0; i < 2; i++) {
				Path file = folder.resolve("file " + i);
				CopyProgress.copy(file, SIZE, () -> {
					try (OutputStream out = Files.newOutputStream(file)) {
						out.write(new byte[SIZE / 2]);
						Thread.sleep(700);
						out.write(new byte[SIZE / 2]);
					} catch (InterruptedException e) {
						throw new AssertionError(e);
					}
				});
			}
			return "done";
		});

		assertEquals("done", result);
		assertEquals(2L * SIZE, progress.get(progress.size() - 1));
		assertTrue(progress.stream().anyMatch(it -> it >= SIZE / 2 && it < SIZE), progress.toString());
		assertTrue(progress.stream().anyMatch(it -> it >= SIZE * 3L / 2 && it < SIZE * 2L), progress.toString());

		// nobody listens
		CopyProgress.copy(folder.resolve("file 3"), SIZE, () -> Files.write(folder.resolve("file 3"), new byte[10]));
		assertEquals(2L * SIZE, progress.get(progress.size() - 1));
	}

	@Test
	public void realCopies(@TempDir Path folder) throws Exception {
		Path file = Files.write(folder.resolve("a.mkv"), new byte[SIZE]);
		List<Long> progress = new CopyOnWriteArrayList<Long>();
		CopyProgress.track(progress::add, () -> FileUtilities.copyAs(file.toFile(), folder.resolve("b.mkv").toFile()));
		assertEquals((long) SIZE, progress.get(progress.size() - 1));
		assertEquals(SIZE, Files.size(folder.resolve("b.mkv")));
	}

}

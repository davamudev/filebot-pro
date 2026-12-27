package dev.davamu.filebotpro.cli;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.davamu.filebotpro.HistorySpooler;

/**
 * fn:watcher on a small folder, without looking up anything online
 */
public class WatcherTest {

	@TempDir
	Path library;

	private void file(String path) throws Exception {
		Path file = library.resolve(path);
		Files.createDirectories(file.getParent());
		Files.writeString(file, path);

		// complete, because nobody has written to it for a while
		Files.setLastModifiedTime(file, FileTime.fromMillis(System.currentTimeMillis() - 60_000));
	}

	private static void await(Path file) throws Exception {
		for (long end = System.currentTimeMillis() + 60_000; !Files.exists(file);) {
			assertTrue(System.currentTimeMillis() < end, "timeout: " + file);
			Thread.sleep(50);
		}
	}

	@Test
	public void eachBatchIsAnOperationOfItsOwn() throws Exception {
		file("in/a.mkv");
		Path out = Files.createDirectories(library.resolve("out"));
		ArgumentBean args = new ArgumentBean(new String[] { library.resolve("in").toString(), "-script", "fn:watcher", "--output", out.toString(), "--db", "file", "--format", "done-{fn}", "-rename", "--def", "poll=1" });

		Thread thread = new Thread(() -> {
			try {
				new ArgumentProcessor().runScript(new CmdlineOperations(), args);
			} catch (Throwable e) {
				e.printStackTrace();
			}
		});
		thread.setDaemon(true);
		thread.start();

		await(out.resolve("done-a.mkv"));
		file("in/b.mkv");
		await(out.resolve("done-b.mkv"));

		// the history is written right after the file has been renamed
		List<String> operations = List.of();
		for (int i = 0; i < 100 && operations.size() < 2; i++) {
			Thread.sleep(50);
			operations = HistorySpooler.getInstance().getSessionHistory().sequences().stream().filter(s -> s.elements().get(0).dir().toPath().startsWith(library)).map(s -> s.session()).toList();
		}

		// or else -revert would bring back everything that the watcher has done since it was started
		assertEquals(2, operations.size());
		assertNotEquals(operations.get(0), operations.get(1));
	}

}

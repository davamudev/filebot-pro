package dev.davamu.filebotpro.cli;

import static java.nio.charset.StandardCharsets.*;
import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import dev.davamu.filebotpro.HistorySpooler;
import dev.davamu.filebotpro.StandardRenameAction;
import dev.davamu.filebotpro.WebServices;
import dev.davamu.filebotpro.web.Episode;
import dev.davamu.filebotpro.web.EpisodeCache;
import dev.davamu.filebotpro.web.SeriesInfo;
import dev.davamu.filebotpro.web.SortOrder;

/**
 * fn:watcher on small folders, without looking up anything online. The tests mostly wait, so they run at the same time.
 */
public class WatcherTest {

	@TempDir
	Path library;

	/**
	 * The watcher in the background, with the plain file names as matches
	 */
	private AutoCloseable watch(List<Path> folders, Path output, String action, String... defines) throws Exception {
		List<String> arguments = new ArrayList<String>();
		folders.forEach(folder -> arguments.add(folder.toString()));
		arguments.addAll(List.of("-script", "fn:watcher", "--output", output.toString(), "--db", "file", "--format", "done-{fn}", "--action", action, "-rename", "--def", "settle=1"));
		arguments.addAll(List.of(defines));
		ArgumentBean args = new ArgumentBean(arguments.toArray(new String[0]));

		Thread thread = new Thread(() -> {
			try {
				new ArgumentProcessor().runScript(new CmdlineOperations(), args);
			} catch (Throwable e) {
				if (!(e instanceof InterruptedException)) {
					e.printStackTrace();
				}
			}
		});
		thread.start();

		return () -> {
			thread.interrupt();
			thread.join(20_000);
			assertFalse(thread.isAlive());
		};
	}

	private Path file(String path) throws Exception {
		Path file = library.resolve(path);
		Files.createDirectories(file.getParent());
		return Files.writeString(file, "video");
	}

	private static void await(Path file) throws Exception {
		for (long end = System.currentTimeMillis() + 60_000; !Files.exists(file);) {
			assertTrue(System.currentTimeMillis() < end, "timeout: " + file);
			Thread.sleep(50);
		}
	}

	private List<String> files() throws Exception {
		try (var files = Files.walk(library)) {
			return files.filter(Files::isRegularFile).map(f -> library.relativize(f).toString().replace('\\', '/')).sorted().toList();
		}
	}

	@Test
	@Execution(ExecutionMode.CONCURRENT)
	public void takesWhatIsThereInEveryFolder() throws Throwable {
		file("in1/old.mkv");
		file("in1/sub/deep.mkv");
		file("in1/half.mkv.part");
		file("in1/full.mkv");
		file("in1/full.mkv.aria2");
		file("in2/second.mkv");
		Path out = Files.createDirectories(library.resolve("out"));

		try (AutoCloseable watcher = watch(List.of(library.resolve("in1"), library.resolve("in2")), out, "move")) {
			await(out.resolve("done-old.mkv"));
			await(out.resolve("done-deep.mkv"));
			await(out.resolve("done-second.mkv"));

			file("in2/new.mkv");
			await(out.resolve("done-new.mkv"));
			Files.move(library.resolve("in1/half.mkv.part"), library.resolve("in1/half.mkv"));
			await(out.resolve("done-half.mkv"));
		}
		assertEquals(List.of("in1/full.mkv", "in1/full.mkv.aria2", "out/done-deep.mkv", "out/done-half.mkv", "out/done-new.mkv", "out/done-old.mkv", "out/done-second.mkv"), files());
	}

	@Test
	@Execution(ExecutionMode.CONCURRENT)
	public void eachBatchIsAnOperationOfItsOwn() throws Throwable {
		file("in/a.mkv");
		Path out = Files.createDirectories(library.resolve("out"));

		try (AutoCloseable watcher = watch(List.of(library.resolve("in")), out, "move", "poll=1")) {
			await(out.resolve("done-a.mkv"));
			file("in/b.mkv");
			await(out.resolve("done-b.mkv"));
		}

		// or else -revert would bring back everything that the watcher has done since it was started
		List<String> operations = HistorySpooler.getInstance().getSessionHistory().sequences().stream().filter(s -> s.elements().get(0).dir().toPath().startsWith(library)).map(s -> s.session()).toList();
		assertEquals(2, operations.size());
		assertNotEquals(operations.get(0), operations.get(1));
	}

	@Test
	@Execution(ExecutionMode.CONCURRENT)
	public void scansFoldersThatAreNotThereYet() throws Throwable {
		file("in/a.mkv");
		file("later/b.mkv");
		Path out = Files.createDirectories(library.resolve("out"));

		try (AutoCloseable watcher = watch(List.of(library.resolve("in"), library.resolve("late")), out, "move", "poll=1")) {
			await(out.resolve("done-a.mkv"));
			Files.move(library.resolve("later"), library.resolve("late"));
			await(out.resolve("done-b.mkv"));
		}
	}

	@Test
	@Execution(ExecutionMode.CONCURRENT)
	public void doesNotRenameAnythingTwice() throws Throwable {
		// the copies are in the folder that is watched, and the originals stay there
		file("in/a.mkv");
		Path in = library.resolve("in"), out = Files.createDirectories(in.resolve("library"));

		for (String poll : List.of("poll=1", "poll=n")) {
			String next = poll.equals("poll=1") ? "b" : "c";
			try (AutoCloseable watcher = watch(List.of(in), out, "copy", poll)) {
				await(out.resolve("done-a.mkv"));
				file("in/" + next + ".mkv");
				await(out.resolve("done-" + next + ".mkv"));
				Thread.sleep(2500);
			}
		}
		assertEquals(List.of("in/a.mkv", "in/b.mkv", "in/c.mkv", "in/library/done-a.mkv", "in/library/done-b.mkv", "in/library/done-c.mkv"), files());

		// also if the copy has been deleted since
		Files.delete(out.resolve("done-a.mkv"));
		try (AutoCloseable watcher = watch(List.of(in), out, "copy")) {
			file("in/d.mkv");
			await(out.resolve("done-d.mkv"));
		}
		assertFalse(Files.exists(out.resolve("done-a.mkv")));
	}

	@Test
	@Execution(ExecutionMode.CONCURRENT)
	public void takesFilesThatComeBack() throws Throwable {
		Path file = file("in/a.mkv"), out = Files.createDirectories(library.resolve("out"));
		try (AutoCloseable watcher = watch(List.of(file.getParent()), out, "move")) {
			await(out.resolve("done-a.mkv"));

			// with the time it had before
			Files.move(out.resolve("done-a.mkv"), file);
			await(out.resolve("done-a.mkv"));
		}

		// a name that was given by hand in the same folder is not the one in the library
		new CmdlineOperations().rename(Map.of(file("in/b.mkv").toFile(), library.resolve("in/by hand.mkv").toFile()), StandardRenameAction.MOVE, ConflictAction.FAIL);
		try (AutoCloseable watcher = watch(List.of(file.getParent()), out, "move", "poll=1")) {
			await(out.resolve("done-by hand.mkv"));
		}
	}

	@Test
	@Execution(ExecutionMode.CONCURRENT)
	public void takesFilesThatArriveWithTheirFolder() throws Throwable {
		Path in = Files.createDirectories(library.resolve("in")), out = Files.createDirectories(library.resolve("out")), downloads = Files.createDirectories(library.resolve("downloads"));
		try (AutoCloseable watcher = watch(List.of(in), out, "move")) {
			file("in/first.mkv");
			await(out.resolve("done-first.mkv"));

			// e.g. a download client that moves the files one by one
			for (int i = 0; i < 40; i++) {
				Path a = Files.writeString(downloads.resolve("a" + i + ".mkv"), "video"), b = Files.writeString(downloads.resolve("b" + i + ".mkv"), "video");
				Path folder = Files.createDirectories(in.resolve("download " + i + "/Season 1"));
				Files.move(a, folder.resolveSibling(a.getFileName()));
				Files.move(b, folder.resolve(b.getFileName()));
			}
			for (int i = 0; i < 40; i++) {
				await(out.resolve("done-a" + i + ".mkv"));
				await(out.resolve("done-b" + i + ".mkv"));
			}
		}
	}

	@Test
	@Execution(ExecutionMode.CONCURRENT)
	public void triesAgainWhenTheFolderComesBack() throws Throwable {
		Path file = file("in/download/a.mkv"), in = file.getParent().getParent(), out = Files.createDirectories(library.resolve("out"));
		for (String poll : List.of("poll=n", "poll=1")) {
			Files.createDirectories(file.getParent());
			Files.writeString(file, "video");
			file("out/done-a.mkv");
			try (AutoCloseable watcher = watch(List.of(in), out, "move", poll)) {
				file("in/b.mkv");
				await(out.resolve("done-b.mkv"));
				Thread.sleep(2500);
				assertTrue(Files.exists(file));

				Files.delete(out.resolve("done-a.mkv"));
				Files.delete(out.resolve("done-b.mkv"));
				Files.move(file.getParent(), library.resolve("somewhere else"));
				Thread.sleep(2500);
				Files.move(library.resolve("somewhere else"), file.getParent());
				await(out.resolve("done-a.mkv"));
			}
		}
	}

	@Test
	@Execution(ExecutionMode.CONCURRENT)
	public void leavesALibraryAloneThatWasNotConnected() throws Throwable {
		Path lib = file("lib/Movies/keep.mkv").getParent().getParent(), out = Files.createDirectories(library.resolve("out")), other = Files.createDirectories(library.resolve("other"));
		try (AutoCloseable watcher = watch(List.of(lib, other), out, "move", "poll=1", "existing=n")) {
			for (int i = 0; files().stream().noneMatch(f -> f.startsWith("out/done-new")); i++) {
				assertTrue(i < 30, "timeout");
				file("other/new" + i + ".mkv");
				Thread.sleep(2000);
			}

			// the folder of a network share is there but empty if it is not connected
			Files.move(lib.resolve("Movies"), library.resolve("somewhere else"));
			Thread.sleep(2500);
			Files.move(library.resolve("somewhere else"), lib.resolve("Movies"));
			file("other/last.mkv");
			await(out.resolve("done-last.mkv"));
			Thread.sleep(2500);
		}
		assertTrue(files().contains("lib/Movies/keep.mkv"), files().toString());
	}

	@Test
	@Execution(ExecutionMode.CONCURRENT)
	public void takesDownloadsThatAreInTheOutputFolder() throws Throwable {
		Path in = Files.createDirectories(library.resolve("media/downloads")), out = in.getParent();
		try (AutoCloseable watcher = watch(List.of(in), out, "move")) {
			for (int i = 0; files().stream().noneMatch(f -> f.startsWith("media/done-new")); i++) {
				assertTrue(i < 30, "timeout");
				file("media/downloads/new" + i + ".mkv");
				Thread.sleep(2000);
			}
			for (int i = 0; i < 5; i++) {
				file("media/downloads/more" + i + ".mkv");
				await(out.resolve("done-more" + i + ".mkv"));
			}
			Thread.sleep(500);
		}

		// files that were there before the watcher started
		for (String name : files()) {
			if (name.startsWith("media/downloads/new")) {
				Files.delete(library.resolve(name));
			}
		}

		// it is known by now that this folder is not the library
		file("media/downloads/arrived while stopped.mkv");
		try (AutoCloseable watcher = watch(List.of(in), out, "move")) {
			await(out.resolve("done-arrived while stopped.mkv"));
		}
	}

	@Test
	@Execution(ExecutionMode.CONCURRENT)
	public void takesAnotherFileWithTheSameNameAndAnOlderDate() throws Throwable {
		Path file = file("in/IMG_0001.mkv"), out = Files.createDirectories(library.resolve("out"));
		try (AutoCloseable watcher = watch(List.of(file.getParent()), out, "copy")) {
			await(out.resolve("done-IMG_0001.mkv"));
		}
		Files.delete(file);

		try (AutoCloseable watcher = watch(List.of(file.getParent()), out, "copy", "poll=n", "--conflict", "index")) {
			file("in/start.mkv");
			await(out.resolve("done-start.mkv"));

			// another recording, which was copied from the camera with its date
			Path other = Files.writeString(library.resolve("IMG_0001.mkv"), "another video");
			Files.setLastModifiedTime(other, FileTime.fromMillis(1_000_000_000_000L));
			Files.move(other, file);
			await(out.resolve("done-IMG_0001.1.mkv"));
		}
	}

	@Test
	@Execution(ExecutionMode.CONCURRENT)
	public void subtitlesOfASubsFolderWaitForTheirVideo() throws Throwable {
		firefly();
		for (String action : List.of("move", "copy")) {
			Path in = Files.createDirectories(library.resolve(action + "/in")), out = Files.createDirectories(library.resolve(action + "/out"));
			try (AutoCloseable watcher = watch(List.of(in), out, action, FIREFLY)) {
				file(action + "/in/Firefly.S01E05.mkv");
				await(out.resolve("Firefly.S01E05.mkv"));

				file(action + "/in/Subs/2_German.srt");
				file(action + "/in/Subs/Firefly.S01E02/3_English.srt");
				file(action + "/in/Firefly.S01E02.mkv.part");
				Thread.sleep(2500);
				assertEquals(1, files().stream().filter(f -> f.startsWith(action + "/out/")).count(), files().toString());
				Files.move(in.resolve("Firefly.S01E02.mkv.part"), in.resolve("Firefly.S01E02.mkv"));
				await(out.resolve("Firefly.S01E02.mkv"));
				await(out.resolve("Firefly.S01E02.eng.srt"));

				// a subtitle that arrives after its video has been copied
				if (action.equals("copy")) {
					file(action + "/in/Subs/Firefly.S01E02/4_Spanish.srt");
					await(out.resolve("Firefly.S01E02.spa.srt"));
				}
			}
			// it could belong to any video that comes along
			assertTrue(files().contains(action + "/in/Subs/2_German.srt"), files().toString());
			assertEquals(action.equals("move") ? 3 : 4, files().stream().filter(f -> f.startsWith(action + "/out/")).count(), files().toString());
		}
	}

	@Test
	@Execution(ExecutionMode.CONCURRENT)
	public void extractsArchivesOnce() throws Throwable {
		Path in = Files.createDirectories(library.resolve("in")), out = Files.createDirectories(library.resolve("out"));
		try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(in.resolve("release.zip")))) {
			zip.putNextEntry(new ZipEntry("inside.mkv"));
			zip.write("video".getBytes(UTF_8));
		}

		// a test run does not count
		try (AutoCloseable watcher = watch(List.of(in), out, "test", "-extract")) {
			await(out.resolve("Archive/release/inside.mkv"));
			Thread.sleep(500);
		}
		// what it has extracted is renamed by the next one, also if another archive is damaged
		Files.writeString(in.resolve("damaged.zip"), "not an archive");
		try (AutoCloseable watcher = watch(List.of(in), out, "copy", "-extract")) {
			await(out.resolve("done-inside.mkv"));
			await(out.resolve("done-release.zip"));
			Thread.sleep(500);
		}

		Files.delete(out.resolve("done-inside.mkv"));
		Files.delete(out.resolve("Archive/release/inside.mkv"));
		try (AutoCloseable watcher = watch(List.of(in), out, "copy", "-extract")) {
			file("in/last.mkv");
			await(out.resolve("done-last.mkv"));
		}
		assertFalse(Files.exists(out.resolve("Archive/release/inside.mkv")));
	}

	private void zip(Path file, String name, String text) throws Exception {
		try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file))) {
			zip.putNextEntry(new ZipEntry(name));
			zip.write(text.getBytes(UTF_8));
		}
	}

	@Test
	@Execution(ExecutionMode.CONCURRENT)
	public void archivesWithTheSameFileNames() throws Throwable {
		for (String action : List.of("hardlink", "move")) {
			Path in = Files.createDirectories(library.resolve(action + "/in")), out = Files.createDirectories(library.resolve(action + "/out"));
			try (AutoCloseable watcher = watch(List.of(in), out, action, "-extract", "--format", "{fn} {bytes}")) {
				zip(in.resolve("first.zip"), "video.mkv", "first");
				await(out.resolve("video 5.mkv"));
				zip(in.resolve("second.zip"), "video.mkv", "another video");
				await(out.resolve("video 13.mkv"));
				Thread.sleep(1000);
			}
			assertEquals("first", Files.readString(out.resolve("video 5.mkv")));
			assertEquals("another video", Files.readString(out.resolve("video 13.mkv")));
			assertEquals(action.equals("hardlink"), Files.exists(out.resolve("Archive")), files().toString());
		}
	}

	@Test
	@Execution(ExecutionMode.CONCURRENT)
	public void aLibraryIsNotTheFolderOfTheDownloads() throws Throwable {
		for (int i = 1; i <= 5; i++) {
			file("lib/Movies/keep" + i + ".mkv");
		}
		Path lib = library.resolve("lib"), movies = lib.resolve("Movies"), other = Files.createDirectories(library.resolve("other"));

		// one of them has been copied to another drive, and one has been moved there
		new CmdlineOperations().rename(Map.of(movies.resolve("keep1.mkv").toFile(), library.resolve("usb/keep1.mkv").toFile()), StandardRenameAction.COPY, ConflictAction.FAIL);
		new CmdlineOperations().rename(Map.of(movies.resolve("keep5.mkv").toFile(), library.resolve("usb/keep5.mkv").toFile()), StandardRenameAction.MOVE, ConflictAction.FAIL);

		for (Path folder : List.of(lib, movies)) {
			try (AutoCloseable watcher = watch(List.of(folder, other), lib, "move")) {
				file("other/" + folder.getFileName() + ".mkv");
				await(lib.resolve("done-" + folder.getFileName() + ".mkv"));
				Thread.sleep(2500);
			}
		}
		assertEquals(4, files().stream().filter(f -> f.startsWith("lib/Movies/keep")).count(), files().toString());
	}

	@Test
	@Execution(ExecutionMode.CONCURRENT)
	public void lateSubtitlesDoNotRenameTheirVideo() throws Throwable {
		firefly();

		// a library that is left alone
		Path lib = library.resolve("lib"), other = Files.createDirectories(library.resolve("other"));
		file("lib/Firefly/Firefly 1x02 My own name.mkv");
		try (AutoCloseable watcher = watch(List.of(lib, other), lib, "move", FIREFLY)) {
			file("other/Firefly.S01E05.mkv");
			await(lib.resolve("Firefly.S01E05.mkv"));
			file("lib/Firefly/Subs/Firefly 1x02 My own name/3_English.srt");
			file("other/Firefly.S01E06.mkv");
			await(lib.resolve("Firefly.S01E06.mkv"));
			Thread.sleep(2500);

			// a video that has been renamed
			file("lib/Subs/Firefly.S01E05/3_English.srt");
			await(lib.resolve("Firefly.S01E05.eng.srt"));
		}
		assertTrue(files().contains("lib/Firefly/Firefly 1x02 My own name.mkv"), files().toString());
		assertTrue(files().contains("lib/Firefly/Subs/Firefly 1x02 My own name/3_English.srt"), files().toString());

		// a video that the user has deleted from the library, and one that is there with the name of another format
		Path in = Files.createDirectories(library.resolve("in")), out = Files.createDirectories(library.resolve("out"));
		file("in/Firefly.S01E02.mkv");
		file("in/Firefly.S01E03.mkv");
		try (AutoCloseable watcher = watch(List.of(in), out, "hardlink", FIREFLY)) {
			await(out.resolve("Firefly.S01E02.mkv"));
			await(out.resolve("Firefly.S01E03.mkv"));
			Thread.sleep(500);
		}
		Files.delete(out.resolve("Firefly.S01E02.mkv"));
		file("in/Subs/Firefly.S01E02/3_English.srt");
		file("in/Subs/Firefly.S01E03/3_English.srt");
		try (AutoCloseable watcher = watch(List.of(in), out, "hardlink", "--db", "TVmaze", "--q", "id:180", "--format", "{n} {sxe}")) {
			await(out.resolve("Firefly.S01E03.eng.srt"));
			file("in/Firefly.S01E07.mkv");
			await(out.resolve("Firefly 1x07.mkv"));
		}
		assertEquals(List.of("out/Firefly 1x07.mkv", "out/Firefly.S01E03.eng.srt", "out/Firefly.S01E03.mkv"), files().stream().filter(f -> f.startsWith("out")).toList());
	}

	private static final String[] FIREFLY = { "--db", "TVmaze", "--q", "id:180", "--format", "{n}.{s00e00}{subt}" };

	private static void firefly() throws Exception {
		SeriesInfo series = new SeriesInfo(WebServices.TVmaze, SortOrder.Airdate, Locale.ENGLISH, 180, SeriesInfo.TYPE_SERIES);
		series.setName("Firefly");
		EpisodeCache.put(WebServices.TVmaze, series, IntStream.rangeClosed(1, 14).mapToObj(i -> new Episode("Firefly", 1, i, "Title " + i, i, null, null, 1000 + i, series)).toList());
	}

	@Test
	@Execution(ExecutionMode.CONCURRENT)
	public void leavesALibraryAlone() throws Throwable {
		Path lib = file("lib/keep.mkv").getParent();
		try (AutoCloseable watcher = watch(List.of(lib), lib, "move", "poll=1")) {
			Thread.sleep(500);
			// the watcher may take a while to start, and a file that is there by then is left alone as well
			for (int i = 0; files().stream().noneMatch(f -> f.startsWith("lib/done-new")); i++) {
				assertTrue(i < 30, "timeout");
				file("lib/new" + i + ".mkv");
				Thread.sleep(2000);
			}
			Thread.sleep(2500);
		}
		assertTrue(files().contains("lib/keep.mkv"));
		assertTrue(files().stream().noneMatch(f -> f.contains("done-done")), files().toString());

		try (AutoCloseable watcher = watch(List.of(lib), lib, "move", "poll=1", "existing=y")) {
			await(lib.resolve("done-keep.mkv"));
		}
	}

}

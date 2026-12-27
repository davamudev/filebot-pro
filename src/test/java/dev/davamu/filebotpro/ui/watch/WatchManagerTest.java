package dev.davamu.filebotpro.ui.watch;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.davamu.filebotpro.StandardRenameAction;
import dev.davamu.filebotpro.StoredServices;
import dev.davamu.filebotpro.cli.ConflictAction;
import dev.davamu.filebotpro.cli.PostProcess.Feature;
import dev.davamu.filebotpro.format.ExpressionFilter;
import dev.davamu.filebotpro.format.ExpressionFormat;
import dev.davamu.filebotpro.media.LocalDatasource;
import dev.davamu.filebotpro.media.XattrMetaInfo;
import dev.davamu.filebotpro.ui.rename.Preset;
import dev.davamu.filebotpro.ui.rename.RenamePanel;
import dev.davamu.filebotpro.ui.watch.WatchJob.Status;
import dev.davamu.filebotpro.web.Movie;
import com.sun.net.httpserver.HttpServer;

/**
 * Files that arrive in the folder of a watched preset are processed with it
 */
public class WatchManagerTest {

	@TempDir
	Path folder;

	private final Map<String, Preset> presets = new LinkedHashMap<String, Preset>();
	private final Map<String, String> watched = new ConcurrentHashMap<String, String>();
	private final Map<String, String> modes = new ConcurrentHashMap<String, String>();
	private final List<List<File>> batches = new CopyOnWriteArrayList<List<File>>();

	// files that were renamed in earlier sessions
	private final Set<File> renamed = new HashSet<File>();

	private WatchManager manager;

	private Preset preset(String name, File input, String includes, String format) throws Exception {
		Preset preset = new Preset(name, input, includes == null ? null : new ExpressionFilter(includes), format == null ? null : new ExpressionFormat(format), LocalDatasource.FILE, null, RenamePanel.MATCH_MODE_STRICT, null, StandardRenameAction.MOVE);
		presets.put(name, preset);
		return preset;
	}

	private WatchManager manager(WatchManager.Processor processor) {
		manager = new WatchManager(() -> presets, watched, modes, processor, action -> renamed::contains, 300);
		return manager;
	}

	@AfterEach
	public void stop() {
		if (manager != null) {
			manager.stop();
		}
	}

	private static void await(WatchJob job) throws Exception {
		for (int i = 0; i < 200 && (job.getStatus() == Status.QUEUED || job.getStatus() == Status.RUNNING); i++) {
			Thread.sleep(50);
		}
	}

	private WatchJob awaitJob(int count) throws Exception {
		for (int i = 0; i < 200 && manager.getJobs().size() < count; i++) {
			Thread.sleep(50);
		}
		assertEquals(count, manager.getJobs().size());
		WatchJob job = manager.getJobs().get(0);
		await(job);
		return job;
	}

	@Test
	public void onlyPresetsWithAnInputFolderCanBeWatched() throws Exception {
		preset("B", folder.toFile(), null, "{fn}");
		preset("a", folder.toFile(), null, "{fn}");
		preset("No Folder", null, null, "{fn}");

		WatchManager m = manager((p, files, strict) -> files);

		List<String> names = new ArrayList<String>();
		m.getPresets().forEach(p -> names.add(p.getName()));
		assertEquals(List.of("a", "B"), names);

		m.setWatched("No Folder", true);
		assertFalse(m.isWatched("No Folder"));
		assertFalse(m.isWatching());
	}

	@Test
	public void newFilesAreProcessedOnceTheyAreComplete() throws Exception {
		preset("Videos", folder.toFile(), "f.name =~ /mkv$/", "{fn}");

		WatchManager m = manager((p, files, strict) -> {
			batches.add(new ArrayList<File>(files));
			return files;
		});

		int[] changes = { 0 };
		m.addListener(() -> changes[0]++);

		m.setWatched("Videos", true);
		assertTrue(m.isWatched("Videos"));
		assertTrue(m.isWatching());
		assertEquals("true", watched.get("Videos"));

		Files.writeString(folder.resolve("b.mkv"), "b");
		Files.writeString(folder.resolve("a.mkv"), "a");
		Files.writeString(folder.resolve("notes.txt"), "not a video");
		Files.createDirectories(folder.resolve("Season 1"));
		Thread.sleep(100);
		Files.writeString(folder.resolve("Season 1/c.mkv"), "c");

		WatchJob job = awaitJob(1);

		assertEquals(Status.DONE, job.getStatus());
		assertEquals("3 files done", job.getResult());
		assertEquals("Videos", job.getPreset());
		assertEquals(1, batches.size());

		List<String> names = new ArrayList<String>();
		batches.get(0).forEach(f -> names.add(f.getName()));
		assertEquals(List.of("a.mkv", "b.mkv", "c.mkv"), names.stream().sorted().toList());
		assertTrue(changes[0] >= 3, "listeners are told about the job");

		// no longer watched: nothing happens
		m.setWatched("Videos", false);
		assertFalse(m.isWatching());
		assertTrue(watched.isEmpty());

		Files.writeString(folder.resolve("d.mkv"), "d");
		Thread.sleep(900);
		assertEquals(1, m.getJobs().size());
	}

	@Test
	public void filesThatAJobHasWrittenAreNotProcessedAgain() throws Exception {
		preset("Videos", folder.toFile(), null, "{fn}");

		// like a preset that moves files into a folder inside the watched folder
		WatchManager m = manager((p, files, strict) -> {
			batches.add(new ArrayList<File>(files));
			List<File> results = new ArrayList<File>();
			for (File f : files) {
				File target = new File(new File(f.getParentFile(), "Sorted"), f.getName());
				target.getParentFile().mkdirs();
				Files.move(f.toPath(), target.toPath());
				results.add(target);
			}
			return results;
		});

		m.setWatched("Videos", true);
		Files.writeString(folder.resolve("a.mkv"), "a");

		assertEquals(Status.DONE, awaitJob(1).getStatus());
		Thread.sleep(1200);

		assertEquals(1, m.getJobs().size());
		assertEquals(1, batches.size());
		assertTrue(Files.exists(folder.resolve("Sorted/a.mkv")));
	}

	@Test
	public void runNowLeavesRenamedFilesAlone() throws Exception {
		preset("Videos", folder.toFile(), null, "{fn}");

		// a format like {n}/{n}, relative to the folder of the file
		WatchManager m = manager((p, files, strict) -> {
			List<File> results = new ArrayList<File>();
			for (File f : files) {
				File target = new File(new File(f.getParentFile(), "Series"), f.getName());
				target.getParentFile().mkdirs();
				Files.move(f.toPath(), target.toPath());
				results.add(target);
			}
			return results;
		});

		Files.writeString(folder.resolve("a.mkv"), "a");
		await(m.runNow("Videos"));
		assertTrue(Files.exists(folder.resolve("Series/a.mkv")));
		assertNull(m.runNow("Videos"), "nothing new");

		// only the new file, and not the one that was renamed before the application was started again
		Files.writeString(folder.resolve("b.mkv"), "b");
		Files.writeString(folder.resolve("old.mkv"), "old");
		renamed.add(folder.resolve("old.mkv").toFile());

		WatchJob job = m.runNow("Videos");
		await(job);
		assertEquals("1 file done", job.getResult());
		assertTrue(Files.exists(folder.resolve("Series/a.mkv")));
		assertTrue(Files.exists(folder.resolve("Series/b.mkv")));
		assertTrue(Files.exists(folder.resolve("old.mkv")));
	}

	@Test
	public void runNowLeavesTheOriginalsOfCopiesAlone() throws Exception {
		Path input = Files.createDirectory(folder.resolve("in")), output = Files.createDirectory(folder.resolve("out"));
		Preset preset = new Preset("Copy", input.toFile(), null, new ExpressionFormat("{fn}"), LocalDatasource.FILE, null, RenamePanel.MATCH_MODE_STRICT, null, StandardRenameAction.COPY);
		presets.put("Copy", preset.withOutputFolder(output.toString()));
		manager = new WatchManager(() -> presets, watched, modes, WatchManager::rename, WatchManager::isRenamed, 300);

		File file = Files.writeString(input.resolve("a.mkv"), "x").toFile();
		file.setLastModified(System.currentTimeMillis() - 60_000);
		await(manager.runNow("Copy"));
		Files.delete(output.resolve("a.mkv"));
		assertNull(manager.runNow("Copy"));

		// another file with the same name
		Files.writeString(file.toPath(), "y");
		file.setLastModified(System.currentTimeMillis() + 5_000);
		await(manager.runNow("Copy"));
		assertEquals("y", Files.readString(output.resolve("a.mkv")));
	}

	@Test
	public void failuresAreKeptWithTheJob() throws Exception {
		preset("Videos", folder.toFile(), null, "{fn}");
		Files.writeString(folder.resolve("a.mkv"), "a");

		WatchManager m = manager((p, files, strict) -> {
			throw new IllegalStateException("Failed to match files");
		});

		WatchJob job = m.runNow("Videos");
		await(job);

		assertEquals(Status.FAILED, job.getStatus());
		assertEquals("Failed: Failed to match files", job.getResult());
		assertEquals("Failed to match files", job.getLog());
		assertNull(m.runNow("Unknown"));
	}

	@Test
	public void userIsToldAboutFilesThatAreNotRenamed() throws Exception {
		preset("Videos", folder.toFile(), null, "{fn == 'a' ? 'taken' : 'new'}");
		Files.writeString(folder.resolve("a.mkv"), "a");
		renamed.add(Files.writeString(folder.resolve("taken.mkv"), "taken").toFile());

		List<String> messages = new CopyOnWriteArrayList<String>();
		WatchManager m = manager(WatchManager::rename);
		m.notification = messages::add;

		WatchJob job = m.runNow("Videos");
		await(job);
		awaitMessages(messages, 1);
		assertEquals("1 file not renamed", job.getResult());
		assertEquals(Map.of(folder.resolve("a.mkv").toFile(), "destination already exists"), job.getNotRenamed());
		assertEquals(List.of("Videos: a.mkv has not been renamed (destination already exists)"), messages);

		// once is enough
		Files.writeString(folder.resolve("b.mkv"), "b");
		job = m.runNow("Videos");
		await(job);
		assertEquals("1 file done, 1 not renamed", job.getResult());
		Thread.sleep(300);
		assertEquals(1, messages.size());

		// or about the others as well
		System.setProperty(WatchManager.NOTIFY, "always");
		try {
			Files.delete(folder.resolve("new.mkv"));
			Files.writeString(folder.resolve("c.mkv"), "c");
			Files.writeString(folder.resolve("a.mkv"), "another a");
			await(m.runNow("Videos"));
			awaitMessages(messages, 2);
			assertEquals("Videos: 1 file renamed, a.mkv has not been renamed (destination already exists)", messages.get(1));

			System.setProperty(WatchManager.NOTIFY, "never");
			Files.writeString(folder.resolve("a.mkv"), "one more a");
			await(m.runNow("Videos"));
			Thread.sleep(300);
			assertEquals(2, messages.size());
		} finally {
			System.clearProperty(WatchManager.NOTIFY);
		}
	}

	/**
	 * The service gets the message the next time if it was not there, although the user has seen the notification
	 */
	@Test
	public void servicesThatAreNotThere() throws Exception {
		List<String> requests = new CopyOnWriteArrayList<String>(), messages = new CopyOnWriteArrayList<String>();
		HttpServer service = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		boolean[] down = { true };
		service.createContext("/", exchange -> {
			requests.add(new String(exchange.getRequestBody().readAllBytes(), "UTF-8"));
			exchange.sendResponseHeaders(down[0] ? 503 : 200, -1);
			exchange.close();
		});
		service.start();
		StoredServices.save(Map.of("ntfy", "http://127.0.0.1:" + service.getAddress().getPort() + "/topic", "notifyOn", "failure"));

		try {
			renamed.add(Files.writeString(folder.resolve("taken.mkv"), "taken").toFile());
			Files.writeString(folder.resolve("a.mkv"), "a");
			preset("Videos", folder.toFile(), null, "taken").withAutomation(ConflictAction.SKIP, Set.of(Feature.notify), List.of());
			WatchManager m = manager(WatchManager::rename);
			m.notification = messages::add;

			await(m.runNow("Videos"));
			awaitMessages(messages, 1);
			assertEquals(1, requests.size());

			down[0] = false;
			await(m.runNow("Videos"));
			for (int i = 0; i < 100 && requests.size() < 2; i++) {
				Thread.sleep(50);
			}
			assertEquals(List.of("1 file not renamed\na.mkv: destination already exists", "1 file not renamed\na.mkv: destination already exists"), requests);

			// both know about it now
			await(m.runNow("Videos"));
			Thread.sleep(300);
			assertEquals(2, requests.size());
			assertEquals(1, messages.size());
		} finally {
			StoredServices.save(Map.of());
			service.stop(0);
		}
	}

	@Test
	public void filesOfTheApplicationAreNoDownloads() throws Exception {
		Preset preset = new Preset("Movies", folder.toFile(), null, new ExpressionFormat("{n}/{n}"), LocalDatasource.XATTR, null, null, null, StandardRenameAction.MOVE).withAutomation(ConflictAction.INDEX, Set.of(Feature.url), List.of());
		presets.put("Movies", preset);
		WatchManager m = manager(WatchManager::rename);
		m.setWatched("Movies", true);

		// the match is stored on the files, so that nothing has to be looked up
		for (int i = 1; i <= 2; i++) {
			File file = Files.writeString(folder.resolve("downloads").resolveSibling("movie " + i + ".mkv"), "video " + i).toFile();
			XattrMetaInfo.xattr.setMetaInfo(file, new Movie("Avatar", new String[0], 2009, 499549, 19995, null), file.getName());
			WatchJob job = awaitJob(i);
			assertEquals("1 file done", job.getResult(), job.getLog());

			// the new file, its shortcut and the folder are in the folder that is watched
			Thread.sleep(1200);
			assertEquals(i, m.getJobs().size());
		}
		assertEquals(Set.of("Avatar.mkv", "Avatar.1.mkv", "Avatar.url", "Avatar.1.url"), Set.of(folder.resolve("Avatar").toFile().list()));
	}

	@Test
	public void extrasGoAlongWithTheirMovie() throws Exception {
		Preset preset = new Preset("Movies", folder.toFile(), new ExpressionFilter("!fn.endsWith('-trailer')"), new ExpressionFormat("Library/{n}/{n}"), LocalDatasource.XATTR, null, null, null, StandardRenameAction.MOVE).withAutomation(ConflictAction.SKIP, Set.of(Feature.extras), List.of());
		presets.put("Movies", preset);
		WatchManager m = manager(WatchManager::rename);
		m.setWatched("Movies", true);

		Files.writeString(folder.resolve("movie-trailer.mkv"), "trailer");
		Files.writeString(Files.createDirectories(folder.resolve("Other")).resolve("holiday-trailer.mkv"), "somebody else");
		File file = Files.writeString(folder.resolve("movie.mkv"), "video").toFile();
		XattrMetaInfo.xattr.setMetaInfo(file, new Movie("Avatar", new String[0], 2009, 499549, 19995, null), file.getName());
		WatchJob job = awaitJob(1);
		assertEquals("1 file done", job.getResult(), job.getLog());
		assertEquals(Set.of("Avatar.mkv", "Avatar-trailer.mkv"), Set.of(folder.resolve("Library/Avatar").toFile().list()));

		// the trailer is a new file in a folder that is watched
		Thread.sleep(1200);
		assertEquals(1, m.getJobs().size());
	}

	@Test
	public void filesOfAJobThatIsStillRunningAreNotProcessedAgain() throws Exception {
		preset("Videos", folder.toFile(), null, "{fn}");
		WatchManager m = manager((p, files, strict) -> {
			batches.add(new ArrayList<File>(files));
			File target = folder.resolve("Sorted").resolve(files.get(0).getName()).toFile();
			target.getParentFile().mkdirs();
			Files.move(files.get(0).toPath(), target.toPath());

			// e.g. artwork that takes a while, so that the new file is noticed in the meantime
			Thread.sleep(1500);
			return List.of(target);
		});
		m.setWatched("Videos", true);
		Files.writeString(folder.resolve("a.mkv"), "a");
		assertEquals("1 file done", awaitJob(1).getResult());
		Thread.sleep(1200);
		assertEquals(1, batches.size(), batches.toString());
		assertEquals(1, m.getJobs().size());

		// another file with the name of one that has been written before is a new one
		Files.writeString(folder.resolve("Sorted/a.mkv"), "another a");
		Files.setLastModifiedTime(folder.resolve("Sorted/a.mkv"), java.nio.file.attribute.FileTime.fromMillis(1_700_000_000_000L));
		for (int i = 0; i < 100 && batches.size() < 2; i++) {
			Thread.sleep(50);
		}
		assertEquals(2, batches.size());
	}

	@Test
	public void driveThatIsNotConnected() throws Exception {
		preset("Videos", folder.toFile(), null, "{fn}").withOutputFolder(folder.resolve("missing").toString());
		File file = Files.writeString(folder.resolve("a.mkv"), "a").toFile();
		List<String> messages = new CopyOnWriteArrayList<String>();
		WatchManager m = manager(WatchManager::rename);
		m.notification = messages::add;

		WatchJob job = m.runNow("Videos");
		await(job);
		awaitMessages(messages, 1);
		assertEquals(Status.FAILED, job.getStatus());
		assertEquals(Set.of(file), job.getNotRenamed().keySet());
		assertEquals(List.of("Videos: a.mkv has not been renamed (Folder not found: " + folder.resolve("missing") + ")"), messages);
	}

	private static void awaitMessages(List<String> messages, int count) throws Exception {
		for (int i = 0; i < 100 && messages.size() < count; i++) {
			Thread.sleep(50);
		}
	}

	@Test
	public void watchedPresetsStartWithTheApplication() throws Exception {
		preset("Videos", folder.toFile(), null, "{fn}");
		watched.put("Videos", "true");
		watched.put("Deleted Preset", "true");

		WatchManager m = manager((p, files, strict) -> files);
		m.start();

		assertTrue(m.isWatching());
		assertEquals(List.of("Videos"), new ArrayList<String>(watched.keySet()));

		Files.writeString(folder.resolve("a.mkv"), "a");
		assertEquals("1 file done", awaitJob(1).getResult());
	}

	@Test
	public void watchedFoldersOnlyGuessIfTheyAreToldTo() throws Exception {
		// the preset editor stores Opportunistic unless the user chooses another mode
		presets.put("Videos", new Preset("Videos", folder.toFile(), null, new ExpressionFormat("{fn}"), LocalDatasource.FILE, null, RenamePanel.MATCH_MODE_OPPORTUNISTIC, null, StandardRenameAction.MOVE));

		List<Boolean> modes = new CopyOnWriteArrayList<Boolean>();
		WatchManager m = manager((p, files, strict) -> {
			modes.add(strict);
			return List.of();
		});

		assertTrue(m.isStrict("Videos"));
		Files.writeString(folder.resolve("a.mkv"), "a");
		await(m.runNow("Videos"));

		m.setStrict("Videos", false);
		assertFalse(m.isStrict("Videos"));
		await(m.runNow("Videos"));

		// the choice is kept while the folder is not watched
		m.setWatched("Videos", true);
		m.setWatched("Videos", false);
		assertFalse(m.isStrict("Videos"));

		m.setStrict("Videos", true);
		await(m.runNow("Videos"));
		assertEquals(List.of(true, false, true), modes);
		assertTrue(this.modes.isEmpty());
	}

	@Test
	public void deletedPresetsAreForgotten() throws Exception {
		preset("My Preset", folder.toFile(), null, "{fn}");
		WatchManager m = manager((p, files, strict) -> files);
		m.setWatched("My Preset", true);
		m.setStrict("My Preset", false);

		presets.remove("My Preset");
		m.forget("My Preset");
		assertFalse(m.isWatching());

		// another preset that gets the same name
		preset("My Preset", folder.toFile(), null, "{fn}");
		assertFalse(m.isWatched("My Preset"));
		assertTrue(m.isStrict("My Preset"));

		// a choice for a preset that is not there anymore does not stay for good, but the one for a folder that is not watched does
		modes.put("Gone", RenamePanel.MATCH_MODE_OPPORTUNISTIC);
		modes.put("My Preset", RenamePanel.MATCH_MODE_OPPORTUNISTIC);
		m.start();
		assertEquals(Set.of("My Preset"), modes.keySet());
	}

	@Test
	public void editedPresetsAreStillWatched() throws Exception {
		preset("Old", folder.toFile(), null, "{fn}");
		WatchManager m = manager((p, files, strict) -> {
			batches.add(files);
			return files;
		});
		m.setWatched("Old", true);
		m.setStrict("Old", false);

		// another name and another folder
		Path other = Files.createDirectory(folder.resolve("other"));
		presets.remove("Old");
		preset("New", other.toFile(), null, "{fn}");
		m.update("Old", "New");
		assertFalse(m.isWatched("Old"));
		assertTrue(m.isWatched("New"));
		assertFalse(m.isStrict("New"));

		File file = Files.writeString(other.resolve("movie.mkv"), "x").toFile();
		awaitJob(1);
		await(m.getJobs().get(0));
		assertEquals(List.of(List.of(file)), batches);

		// it takes the files of the list by now
		preset("New", null, null, "{fn}");
		m.update("New", "New");
		assertFalse(m.isWatching());
	}

	@Test
	public void oneFileThatFailsDoesNotStopTheOthers() throws Exception {
		// a file has the name of the folder that one of them needs
		Files.writeString(folder.resolve("taken"), "x");
		Preset preset = preset("Videos", folder.toFile(), "f.video", "{fn == 'b' ? 'taken' : 'Sorted'}/{fn}");
		List<File> files = new ArrayList<File>();
		for (String name : List.of("a.mkv", "b.mkv", "c.mkv", "d.mkv")) {
			files.add(Files.writeString(folder.resolve(name), name).toFile());
		}

		WatchManager m = manager(WatchManager::rename);
		WatchJob job = m.runNow("Videos");
		await(job);
		assertEquals("3 files done, 1 not renamed", job.getResult(), job.getLog());
		assertEquals(Set.of(files.get(1)), job.getNotRenamed().keySet());
		for (String name : List.of("a.mkv", "c.mkv", "d.mkv")) {
			assertTrue(Files.exists(folder.resolve("Sorted").resolve(name)), name);
		}

		// none of them is taken for a new file
		assertEquals(List.of(), m.select(preset, List.of(folder.resolve("Sorted/a.mkv").toFile(), folder.resolve("Sorted/c.mkv").toFile())));

		// nothing at all
		assertThrows(java.io.IOException.class, () -> WatchManager.rename(preset, List.of(files.get(1)), true));
	}

	@Test
	public void downloadsAreCompletedFirst() throws Exception {
		preset("Videos", folder.toFile(), null, "{fn}");
		WatchManager m = manager((p, files, strict) -> {
			batches.add(new ArrayList<File>(files));
			return files;
		});

		Path control = Files.writeString(folder.resolve("Movie.mkv.aria2"), "x");
		Files.writeString(folder.resolve("Other.mkv.part"), "x");
		Files.writeString(folder.resolve("._Movie.mkv"), "x");
		Files.writeString(Files.createDirectory(folder.resolve("Show.crdownload")).resolve("Show.mkv"), "x");
		m.setWatched("Videos", true);
		Files.writeString(folder.resolve("Movie.mkv"), "x");
		assertNull(m.runNow("Videos"));
		Thread.sleep(1500);
		assertEquals(0, m.getJobs().size());

		// nothing happens to the file itself
		Files.delete(control);
		assertEquals(Status.DONE, awaitJob(1).getStatus());
		assertEquals(List.of(List.of(folder.resolve("Movie.mkv").toFile())), batches);
	}

	@Test
	public void filesOfOtherProgramsAreNoArtwork() throws Exception {
		Preset preset = preset("Videos", folder.toFile(), null, "{fn}");
		WatchManager m = manager((p, files, strict) -> files);
		File video = Files.writeString(folder.resolve("Movie.mkv"), "x").toFile(), subtitle = folder.resolve("Movie.eng.srt").toFile(), poster = folder.resolve("poster.jpg").toFile(), other = folder.resolve("Other.eng.srt").toFile();
		assertEquals(List.of(true, true, false), List.of(subtitle, poster, other).stream().map(f -> WatchManager.isCompanionFile(f, List.of(video))).toList());
	}

	@Test
	public void editedPresetsKeepTheFilesThatHaveJustArrived() throws Exception {
		preset("Videos", folder.toFile(), null, "{fn}");
		WatchManager m = manager((p, files, strict) -> {
			batches.add(new ArrayList<File>(files));
			return files;
		});
		m.setWatched("Videos", true);
		Files.writeString(folder.resolve("a.mkv"), "x");
		Thread.sleep(100);
		m.update("Videos", "Videos");
		assertEquals(Status.DONE, awaitJob(1).getStatus());

		// with another name as well
		Files.writeString(folder.resolve("b.mkv"), "x");
		Thread.sleep(100);
		presets.remove("Videos");
		preset("New", folder.toFile(), null, "{fn}");
		m.update("Videos", "New");
		assertEquals("New", awaitJob(2).getPreset());
		assertEquals(List.of(List.of(folder.resolve("a.mkv").toFile()), List.of(folder.resolve("b.mkv").toFile())), batches);
	}

	@Test
	public void presetsRenameLikeTheCommandLine() throws Exception {
		Preset preset = preset("Sorted", folder.toFile(), null, "Sorted/{fn.upper()}");
		File file = Files.writeString(folder.resolve("movie.mkv"), "x").toFile();

		List<File> results = WatchManager.rename(preset, List.of(file), true);

		assertEquals(1, results.size());
		assertEquals("MOVIE.mkv", results.get(0).getName());
		assertTrue(Files.exists(folder.resolve("Sorted/MOVIE.mkv")));
		assertFalse(file.exists());

		// into the output folder, unless the drive is not connected
		Path output = folder.resolve("Library");
		preset.withOutputFolder(output.toString());
		File other = Files.writeString(folder.resolve("other.mkv"), "x").toFile();
		assertThrows(IllegalStateException.class, () -> WatchManager.rename(preset, List.of(other), true));
		assertTrue(other.exists());
		Files.createDirectory(output);
		assertEquals(List.of(output.resolve("Sorted/OTHER.mkv").toFile()), WatchManager.rename(preset, List.of(other), true));

		Preset noFormat = preset("No Format", folder.toFile(), null, null);
		assertThrows(IllegalStateException.class, () -> WatchManager.rename(noFormat, List.of(file), true));
	}

}

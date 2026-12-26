package dev.davamu.filebotpro.util;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.*;

import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.RandomAccessFile;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.function.ThrowingConsumer;
import org.junit.jupiter.api.io.TempDir;

/**
 * Whatever happens to a copy, there is a complete original and no incomplete file
 */
public class FileTransferTest {

	@TempDir
	Path folder;

	private Path source;
	private Path destination;

	@BeforeEach
	public void prepare() throws IOException {
		source = Files.writeString(folder.resolve("source.mkv"), "new");
		destination = folder.resolve("destination.mkv");
	}

	/**
	 * Names of all files in the folder, also the hidden ones
	 */
	private List<String> files() throws IOException {
		try (Stream<Path> files = Files.walk(folder)) {
			return files.filter(Files::isRegularFile).map(f -> folder.relativize(f).toString().replace('\\', '/')).sorted().toList();
		}
	}

	private static <T extends Throwable> void interrupted(Class<T> expected, Executable copy) {
		Thread.currentThread().interrupt();
		try {
			assertThrows(expected, copy);
			assertTrue(Thread.currentThread().isInterrupted());
		} finally {
			Thread.interrupted();
		}
	}

	@Test
	public void copy() throws Exception {
		Files.writeString(destination, "old");
		FileTransfer.copy(source, destination);
		assertEquals("new", Files.readString(destination));
		assertEquals(List.of("destination.mkv", "source.mkv"), files());

		// the same file under two names
		Path link = Files.createLink(folder.resolve("link.mkv"), source);
		FileTransfer.copy(source, link);
		assertTrue(Files.isSameFile(source, link));

		// a name that is as long as names can be
		Path name = folder.resolve("x".repeat(240) + ".mkv");
		FileTransfer.copy(source, name);
		assertEquals("new", Files.readString(name));
	}

	@Test
	public void cancelledCopy() throws Exception {
		interrupted(InterruptedIOException.class, () -> FileTransfer.copy(source, destination));
		assertEquals(List.of("source.mkv"), files());

		// a file that is there already stays there
		Files.writeString(destination, "old");
		interrupted(InterruptedIOException.class, () -> FileTransfer.copy(source, destination));
		assertEquals("old", Files.readString(destination));
		assertEquals(List.of("destination.mkv", "source.mkv"), files());
	}

	@Test
	public void moveToAnotherDrive() throws Exception {
		FileTime time = FileTime.fromMillis(1_000_000_000_000L);
		Files.setLastModifiedTime(source, time);
		Files.writeString(destination, "old");

		FileTransfer.move(source, destination);
		assertEquals("new", Files.readString(destination));
		assertEquals(time, Files.getLastModifiedTime(destination));
		assertEquals(List.of("destination.mkv"), files());
	}

	@Test
	public void moveReadOnlyFile() throws Exception {
		assertTrue(source.toFile().setReadOnly());
		FileTransfer.move(source, destination);
		assertEquals(List.of("destination.mkv"), files());
		assertFalse(destination.toFile().canWrite());
		assertTrue(destination.toFile().setWritable(true));
	}

	@Test
	public void moveThatFailsKeepsTheOriginal() throws Exception {
		interrupted(InterruptedIOException.class, () -> FileTransfer.move(source, destination));
		assertEquals(List.of("source.mkv"), files());

		// a folder with the same name
		Files.writeString(Files.createDirectory(destination).resolve("other.txt"), "other");
		assertThrows(IOException.class, () -> FileTransfer.move(source, destination));
		assertEquals("new", Files.readString(source));
		assertEquals(List.of("destination.mkv/other.txt", "source.mkv"), files());
	}

	/**
	 * Copies a file that is large enough to do something else before the copy is complete
	 *
	 * @return what the copy has failed with, or null
	 */
	private Throwable meanwhile(boolean move, ThrowingConsumer<Thread> action) throws Throwable {
		AtomicReference<Throwable> error = new AtomicReference<Throwable>();

		// try again if the copy was faster
		for (int i = 0; i < 5 && error.get() == null; i++) {
			Files.deleteIfExists(destination);
			try (RandomAccessFile file = new RandomAccessFile(source.toFile(), "rw")) {
				file.setLength(1L << 30);
			}

			Thread thread = new Thread(() -> {
				try {
					if (move) {
						FileTransfer.move(source, destination);
					} else {
						FileTransfer.copy(source, destination);
					}
				} catch (Throwable e) {
					error.set(e);
				}
			});
			thread.start();
			while (thread.isAlive() && files().stream().noneMatch(f -> f.endsWith(".part"))) {
				Thread.sleep(1);
			}
			if (thread.isAlive()) {
				action.accept(thread);
			}
			thread.join();
		}
		return error.get();
	}

	@Test
	public void cancelledInTheMiddle() throws Throwable {
		assertInstanceOf(InterruptedIOException.class, meanwhile(false, Thread::interrupt));
		assertEquals(List.of("source.mkv"), files());

		assertInstanceOf(InterruptedIOException.class, meanwhile(true, Thread::interrupt));
		assertEquals(List.of("source.mkv"), files());
	}

	@Test
	public void filesThatAppearInTheMeantimeAreNotReplaced() throws Throwable {
		assertInstanceOf(FileAlreadyExistsException.class, meanwhile(true, copy -> Files.writeString(destination, "of another program")));
		assertEquals("of another program", Files.readString(destination));
		assertEquals(List.of("destination.mkv", "source.mkv"), files());
	}

	@Test
	public void filesThatChangeInTheMeantimeAreNotDeleted() throws Throwable {
		// Windows does not let anyone write to a file that is being copied
		assumeFalse(File.separatorChar == '\\');
		assertInstanceOf(IOException.class, meanwhile(true, copy -> Files.writeString(source, "more", StandardOpenOption.APPEND)));
		assertEquals(List.of("source.mkv"), files());
	}

	@Test
	public void theSameFileByAnotherName() throws Exception {
		// also what the path of a network drive leads to
		Path link = Files.createLink(folder.resolve("link.mkv"), source);
		FileTransfer.move(source, link);
		assertEquals("new", Files.readString(link));
		assertTrue(Files.isSameFile(source, link));
		assertEquals(List.of("link.mkv", "source.mkv"), files());
	}

	@Test
	public void theSameFileOnANetworkDrive() throws Exception {
		File share = new File("//localhost/" + folder.toAbsolutePath().toString().replace(":", "$"));
		assumeTrue(File.separatorChar == '\\' && share.isDirectory(), "needs the administrative share of Windows");

		FileUtilities.moveRename(source.toFile(), new File(share, "source.mkv"));
		FileUtilities.moveRename(new File(share, "source.mkv"), source.toFile());
		assertEquals("new", Files.readString(source));

		File movie = Files.createDirectory(folder.resolve("movie")).toFile();
		Files.writeString(movie.toPath().resolve("a.mkv"), "a");
		assertThrows(FileAlreadyExistsException.class, () -> FileUtilities.moveRename(movie, new File(share, "movie")));
		assertEquals(List.of("movie/a.mkv", "source.mkv"), files());

		// this is another drive for the system, so a folder that is not there yet is copied and deleted
		FileUtilities.moveRename(movie, new File(share, "moved"));
		assertEquals(List.of("moved/a.mkv", "source.mkv"), files());
	}

	@Test
	public void linksToOtherFoldersAreNotFollowed() throws Exception {
		Files.writeString(Files.createDirectory(folder.resolve("outside")).resolve("keep.mkv"), "keep");
		Path movie = Files.createDirectory(folder.resolve("movie")), link = movie.resolve("link");
		Files.writeString(movie.resolve("a.mkv"), "a");

		if (File.separatorChar == '\\') {
			assertEquals(0, new ProcessBuilder("cmd", "/c", "mklink", "/J", link.toString(), folder.resolve("outside").toString()).redirectErrorStream(true).start().waitFor());
			assertThrows(IOException.class, () -> FileTransfer.moveFolder(movie.toFile(), folder.resolve("moved").toFile()));
			assertTrue(Files.exists(movie.resolve("a.mkv")));
		} else {
			Files.createSymbolicLink(link, folder.resolve("outside"));
			FileTransfer.moveFolder(movie.toFile(), folder.resolve("moved").toFile());
			assertFalse(Files.exists(movie));
		}
		assertEquals("keep", Files.readString(folder.resolve("outside/keep.mkv")));
	}

	@Test
	public void moveFolderToAnotherDrive() throws Exception {
		File movie = Files.createDirectories(folder.resolve("movie/Extras")).getParent().toFile(), moved = folder.resolve("moved").toFile();
		FileTime time = FileTime.fromMillis(1_000_000_000_000L);
		Path a = Files.writeString(movie.toPath().resolve("Extras/a.mkv"), "a"), b = Files.writeString(movie.toPath().resolve("b.mkv"), "b");
		Files.setLastModifiedTime(a, time);
		assertTrue(b.toFile().setReadOnly());

		FileTransfer.moveFolder(movie, moved);
		assertEquals(List.of("moved/Extras/a.mkv", "moved/b.mkv", "source.mkv"), files());
		assertEquals(time, Files.getLastModifiedTime(moved.toPath().resolve("Extras/a.mkv")));
		assertFalse(movie.exists());
		assertTrue(new File(moved, "b.mkv").setWritable(true));
	}

	@Test
	public void filesThatAreAddedInTheMeantimeAreNotDeleted() throws Throwable {
		File movie = Files.createDirectory(folder.resolve("movie")).toFile(), moved = folder.resolve("moved").toFile();
		Files.writeString(movie.toPath().resolve("0.srt"), "old");
		try (RandomAccessFile file = new RandomAccessFile(new File(movie, "1.mkv"), "rw")) {
			file.setLength(1L << 30);
		}

		AtomicReference<Throwable> error = new AtomicReference<Throwable>();
		Thread thread = new Thread(() -> {
			try {
				FileTransfer.moveFolder(movie, moved);
			} catch (Throwable e) {
				error.set(e);
			}
		});
		thread.start();
		while (thread.isAlive() && !files().contains("moved/0.srt")) {
			Thread.sleep(1);
		}
		assumeTrue(thread.isAlive(), "the copy was too fast");
		Files.writeString(movie.toPath().resolve("0.srt"), "changed");
		Files.writeString(movie.toPath().resolve("2.nfo"), "added");
		thread.join();

		assertNull(error.get());
		assertTrue(files().containsAll(List.of("moved/0.srt", "moved/1.mkv", "movie/0.srt")), files().toString());
		assertEquals("changed", Files.readString(movie.toPath().resolve("0.srt")));
		assertTrue(files().stream().anyMatch(f -> f.endsWith("2.nfo")), files().toString());
	}

	@Test
	public void foldersAreNotCopiedIntoThemselves() throws Exception {
		File movie = Files.createDirectory(folder.resolve("movie")).toFile();
		Files.writeString(movie.toPath().resolve("a.mkv"), "a");
		assertThrows(IOException.class, () -> FileTransfer.copyFolder(movie, new File(movie, "copy/movie")));
		assertThrows(IOException.class, () -> FileTransfer.moveFolder(movie, new File(movie, "copy/movie")));
		assertEquals(List.of("movie/a.mkv", "source.mkv"), files());
	}

	@Test
	public void foldersAreCompleteOrNotThere() throws Exception {
		File destination = folder.resolve("copy").toFile();
		assertThrows(IOException.class, () -> FileTransfer.createFolder(destination, () -> {
			Files.writeString(Files.createDirectories(destination.toPath().resolve("Extras")).resolve("a.mkv"), "a");
			throw new IOException("No space left on device");
		}));
		assertFalse(destination.exists());
	}

	@Test
	public void folders() throws Exception {
		Path movie = Files.createDirectories(folder.resolve("movie/Extras"));
		Files.writeString(movie.resolve("a.mkv"), "a");
		File from = folder.resolve("movie").toFile(), to = folder.resolve("copy").toFile();

		interrupted(IOException.class, () -> FileTransfer.copyFolder(from, to));
		assertFalse(to.exists());

		FileTransfer.copyFolder(from, to);
		assertEquals(List.of("copy/Extras/a.mkv", "movie/Extras/a.mkv", "source.mkv"), files());

		// a folder that is there already is not deleted
		Files.writeString(to.toPath().resolve("mine.txt"), "mine");
		interrupted(IOException.class, () -> FileTransfer.copyFolder(from, to));
		assertTrue(files().contains("copy/mine.txt"));
	}

	@Test
	public void moveOnTheSameDriveIsARename() throws Exception {
		Path link = Files.createLink(folder.resolve("link.mkv"), source);
		FileUtilities.moveRename(source.toFile(), destination.toFile());
		assertTrue(Files.isSameFile(link, destination));
		assertFalse(Files.exists(source));
	}

	@Test
	public void moveFolder() throws Exception {
		File movie = Files.createDirectory(folder.resolve("the movie")).toFile();
		Files.writeString(movie.toPath().resolve("a.mkv"), "a");

		// only the case changes, which is the same folder on Windows and macOS
		File renamed = FileUtilities.moveRename(movie, new File(folder.toFile(), "The Movie"));
		assertEquals(List.of("The Movie/a.mkv", "source.mkv"), files());

		File other = Files.createDirectory(folder.resolve("other")).toFile();
		assertThrows(FileAlreadyExistsException.class, () -> FileUtilities.moveRename(renamed, other));
		assertEquals(List.of("The Movie/a.mkv", "source.mkv"), files());
	}

}

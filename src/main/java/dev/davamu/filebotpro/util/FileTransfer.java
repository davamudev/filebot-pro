package dev.davamu.filebotpro.util;

import static dev.davamu.filebotpro.Logging.*;

import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.CopyOption;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.DosFileAttributeView;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.apache.commons.io.FileUtils;

/**
 * Copies that stop when the thread is interrupted, and leave nothing behind if they do. A file is copied under another name first and gets its own name when it is
 * complete, so that a file that is cut short (e.g. by a power failure) never looks like a good one, and an existing file is only replaced by a complete one.
 */
final class FileTransfer {

	// the copy is still done by the system, which keeps what it is good at (e.g. copies within a network share that do not go through this computer)
	private static final CopyOption INTERRUPTIBLE = com.sun.nio.file.ExtendedCopyOption.INTERRUPTIBLE;

	static void copy(Path source, Path destination) throws IOException {
		if (!isSameFile(source, destination)) {
			transfer(source, destination, false, false, true);
		}
	}

	/**
	 * Copy that shares the data with the original, or a normal copy if the file system cannot do that
	 */
	static void clone(Path source, Path destination) throws IOException {
		if (!isSameFile(source, destination)) {
			transfer(source, destination, true, false, true);
		}
	}

	/**
	 * Move a file to another drive
	 */
	static void move(Path source, Path destination) throws IOException {
		if (isSameFile(source, destination)) {
			return;
		}

		Object file = getFileKey(source);
		boolean replaced = transfer(source, destination, canClone(source), true, false);

		// some systems do not know that a file is the same one by another path (e.g. a disk and the pool it belongs to), so it has been replaced by its own copy
		if (!Objects.equals(file, getFileKey(source))) {
			return;
		}

		try {
			delete(source);
		} catch (IOException e) {
			// one file as before, and not two
			if (!replaced) {
				delete(destination);
			}
			throw e;
		}
	}

	private static Object getFileKey(Path file) throws IOException {
		return Files.exists(file, LinkOption.NOFOLLOW_LINKS) ? Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS).fileKey() : file;
	}

	// e.g. Btrfs subvolumes are different drives on the same file system
	private static boolean canClone(Path source) {
		return CopyOnWrite.isSupported() && !Files.isSymbolicLink(source);
	}

	/**
	 * The same file by another path (e.g. of a network drive, or a hard link), which must not be replaced by its own copy
	 */
	private static boolean isSameFile(Path source, Path destination) throws IOException {
		return Files.exists(destination) && !Files.isSymbolicLink(destination) && Files.isSameFile(source, destination);
	}

	/**
	 * @return true if a file has been replaced
	 */
	private static boolean transfer(Path source, Path destination, boolean clone, boolean move, boolean followLinks) throws IOException {
		checkInterrupted(source);

		// hidden, and with an extension that is known for incomplete files
		Path part = destination.resolveSibling(".filebot-" + UUID.randomUUID() + ".part");
		boolean replace = Files.exists(destination, LinkOption.NOFOLLOW_LINKS);

		try {
			BasicFileAttributes before = Files.readAttributes(source, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
			if (!clone || !cloneFile(source, part, move)) {
				Set<CopyOption> options = new HashSet<CopyOption>(Set.of(INTERRUPTIBLE));
				if (move) {
					options.add(StandardCopyOption.COPY_ATTRIBUTES);
				}
				if (!followLinks) {
					options.add(LinkOption.NOFOLLOW_LINKS);
				}
				CopyProgress.copy(part, before.isRegularFile() ? before.size() : 0, () -> Files.copy(source, part, options.toArray(new CopyOption[0])));
			}

			// the original is going to be deleted, so the copy must have all of it
			BasicFileAttributes after = Files.readAttributes(source, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
			if (move && (before.size() != after.size() || !before.lastModifiedTime().equals(after.lastModifiedTime()))) {
				throw new IOException("The file has changed while it was moved: " + source);
			}

			if (!replace) {
				// fails if there is a file by now, e.g. of another program
				rename(part, destination);
				return false;
			}
			try {
				rename(part, destination, StandardCopyOption.ATOMIC_MOVE);
			} catch (AtomicMoveNotSupportedException e) {
				rename(part, destination, StandardCopyOption.REPLACE_EXISTING);
			}
			return true;
		} catch (IOException e) {
			throw Thread.currentThread().isInterrupted() ? (IOException) new InterruptedIOException("Cancelled: " + source).initCause(e) : e;
		} finally {
			try {
				delete(part);
			} catch (IOException e) {
				debug.warning(e::toString);
			}
		}
	}

	/**
	 * Virus scanners and search indexes open a new file for a moment, and Windows does not let it get another name until they are done
	 */
	private static void rename(Path file, Path destination, CopyOption... options) throws IOException {
		for (int delay = 100;; delay *= 2) {
			try {
				Files.move(file, destination, options);
				return;
			} catch (FileAlreadyExistsException | AtomicMoveNotSupportedException e) {
				throw e;
			} catch (FileSystemException e) {
				if (File.separatorChar != '\\' || Files.isDirectory(destination) || delay > 2000) {
					throw e;
				}
				try {
					Thread.sleep(delay);
				} catch (InterruptedException interrupted) {
					Thread.currentThread().interrupt();
					throw e;
				}
			}
		}
	}

	private static boolean cloneFile(Path source, Path destination, boolean keepTime) throws IOException {
		try {
			CopyOnWrite.cloneFile(source, destination);
		} catch (FileSystemException e) {
			debug.fine(e::toString);
			return false;
		}
		if (keepTime) {
			Files.setLastModifiedTime(destination, Files.getLastModifiedTime(source));
		}
		return true;
	}

	/**
	 * Copy a folder with everything in it. If there is a folder with that name already, then the files are added to it.
	 */
	static void copyFolder(File source, File destination) throws IOException {
		transferFolder(source.toPath(), destination.toPath(), false, false);
	}

	static void cloneFolder(File source, File destination) throws IOException {
		transferFolder(source.toPath(), destination.toPath(), true, false);
	}

	/**
	 * Move a folder to another drive
	 */
	static void moveFolder(File source, File destination) throws IOException {
		// also if it is the same folder by another path, e.g. of a network drive
		if (destination.exists()) {
			throw new FileAlreadyExistsException(destination.getPath());
		}

		Map<Path, BasicFileAttributes> copies = transferFolder(source.toPath(), destination.toPath(), canClone(source.toPath()), true);

		// delete what has been copied, but not what has been added or changed since. The files come before the folder they are in.
		boolean complete = true;
		for (Map.Entry<Path, BasicFileAttributes> it : copies.entrySet()) {
			try {
				if (it.getValue().isDirectory() || isUnchanged(it.getValue(), it.getKey())) {
					delete(it.getKey());
				} else {
					complete = false;
				}
			} catch (IOException e) {
				debug.warning(e::toString);
				complete = false;
			}
		}
		if (!complete) {
			log.warning(String.format("[%s] has been copied to [%s], but some files are still in use or have changed since, so they have not been deleted", source, destination));
		}
	}

	private static boolean isUnchanged(BasicFileAttributes before, Path file) throws IOException {
		BasicFileAttributes now = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
		return before.size() == now.size() && before.lastModifiedTime().equals(now.lastModifiedTime());
	}

	/**
	 * @return the files and folders that have been copied
	 */
	private static Map<Path, BasicFileAttributes> transferFolder(Path source, Path destination, boolean clone, boolean move) throws IOException {
		checkInterrupted(source);

		// also by another path, e.g. of a network drive
		for (Path folder = destination.toAbsolutePath().getParent(); folder != null; folder = folder.getParent()) {
			if (Files.exists(folder) && Files.isSameFile(folder, source)) {
				throw new FileSystemException(source.toString(), destination.toString(), "Cannot copy a folder into itself");
			}
		}

		Map<Path, BasicFileAttributes> copies = new LinkedHashMap<Path, BasicFileAttributes>();

		// a link to another folder is moved as a link, and copied with what is in the other folder
		createFolder(destination.toFile(), () -> Files.walkFileTree(source, move ? Set.of() : Set.of(FileVisitOption.FOLLOW_LINKS), Integer.MAX_VALUE, new SimpleFileVisitor<Path>() {

			@Override
			public FileVisitResult preVisitDirectory(Path folder, BasicFileAttributes attributes) throws IOException {
				// Windows has links (junctions) that look like folders, so the files in the other folder would be deleted
				if (move && attributes.isOther() && !folder.toRealPath().equals(folder.getParent().toRealPath().resolve(folder.getFileName()))) {
					throw new FileSystemException(folder.toString(), null, "Cannot move a folder with a link to another folder to a different drive");
				}
				Files.createDirectories(destination.resolve(source.relativize(folder)));
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
				Path copy = destination.resolve(source.relativize(file));
				BasicFileAttributes before = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
				transfer(file, copy, clone && !before.isSymbolicLink(), move, false);
				if (!before.isSymbolicLink()) {
					Files.setLastModifiedTime(copy, before.lastModifiedTime());
				}
				copies.put(file, before);
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult postVisitDirectory(Path folder, IOException error) throws IOException {
				if (error != null) {
					throw error;
				}
				BasicFileAttributes attributes = Files.readAttributes(folder, BasicFileAttributes.class);
				Files.setLastModifiedTime(destination.resolve(source.relativize(folder)), attributes.lastModifiedTime());
				copies.put(folder, attributes);
				return FileVisitResult.CONTINUE;
			}
		}));
		return copies;
	}

	interface FolderOperation {
		void run() throws IOException;
	}

	/**
	 * Create a folder, or nothing at all if that fails
	 */
	static void createFolder(File destination, FolderOperation operation) throws IOException {
		boolean exists = Files.exists(destination.toPath(), LinkOption.NOFOLLOW_LINKS);
		try {
			operation.run();
		} catch (IOException e) {
			if (!exists) {
				FileUtils.deleteQuietly(destination);
			}
			throw e;
		}
	}

	private static void checkInterrupted(Path source) throws IOException {
		// small files may be copied before the system notices
		if (Thread.currentThread().isInterrupted()) {
			throw new InterruptedIOException("Cancelled: " + source);
		}
	}

	private static void delete(Path file) throws IOException {
		try {
			Files.deleteIfExists(file);
		} catch (AccessDeniedException e) {
			// Windows does not delete files that are read only
			DosFileAttributeView attributes = Files.getFileAttributeView(file, DosFileAttributeView.class, LinkOption.NOFOLLOW_LINKS);
			if (attributes == null || !attributes.readAttributes().isReadOnly()) {
				throw e;
			}
			attributes.setReadOnly(false);
			Files.delete(file);
		}
	}

	private FileTransfer() {
		throw new UnsupportedOperationException();
	}

}

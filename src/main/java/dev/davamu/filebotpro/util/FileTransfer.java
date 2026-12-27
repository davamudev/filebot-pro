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
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.DosFileAttributeView;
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
			transfer(source, destination, false, false);
		}
	}

	/**
	 * Copy that shares the data with the original, or a normal copy if the file system cannot do that
	 */
	static void clone(Path source, Path destination) throws IOException {
		if (!isSameFile(source, destination)) {
			transfer(source, destination, true, false);
		}
	}

	/**
	 * Move a file to another drive
	 */
	static void move(Path source, Path destination) throws IOException {
		if (isSameFile(source, destination)) {
			return;
		}

		// e.g. Btrfs subvolumes are different drives on the same file system
		transfer(source, destination, CopyOnWrite.isSupported() && !Files.isSymbolicLink(source), true);

		try {
			delete(source);
		} catch (IOException e) {
			// one file as before, and not two
			delete(destination);
			throw e;
		}
	}

	/**
	 * The same file by another path (e.g. of a network drive, or a hard link), which must not be replaced by its own copy
	 */
	private static boolean isSameFile(Path source, Path destination) throws IOException {
		return Files.exists(destination) && !Files.isSymbolicLink(destination) && Files.isSameFile(source, destination);
	}

	private static void transfer(Path source, Path destination, boolean clone, boolean move) throws IOException {
		checkInterrupted(source);

		// hidden, and with an extension that is known for incomplete files
		Path part = destination.resolveSibling(".filebot-" + UUID.randomUUID() + ".part");
		boolean replace = Files.exists(destination, LinkOption.NOFOLLOW_LINKS);

		try {
			BasicFileAttributes before = Files.readAttributes(source, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
			if (!clone || !cloneFile(source, part, move)) {
				Files.copy(source, part, move ? new CopyOption[] { StandardCopyOption.COPY_ATTRIBUTES, LinkOption.NOFOLLOW_LINKS, INTERRUPTIBLE } : new CopyOption[] { INTERRUPTIBLE });
			}

			// the original is going to be deleted, so the copy must have all of it
			BasicFileAttributes after = Files.readAttributes(source, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
			if (move && (before.size() != after.size() || !before.lastModifiedTime().equals(after.lastModifiedTime()))) {
				throw new IOException("The file has changed while it was moved: " + source);
			}

			if (!replace) {
				// fails if there is a file by now, e.g. of another program
				Files.move(part, destination);
				return;
			}
			try {
				Files.move(part, destination, StandardCopyOption.ATOMIC_MOVE);
			} catch (AtomicMoveNotSupportedException e) {
				Files.move(part, destination, StandardCopyOption.REPLACE_EXISTING);
			}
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
	 * Copy a folder with everything in it. Files that are already in the destination folder stay there.
	 */
	static void copyFolder(File source, File destination) throws IOException {
		checkInterrupted(source.toPath());
		createFolder(destination, () -> FileUtils.copyDirectory(source, destination, null, true, StandardCopyOption.REPLACE_EXISTING, LinkOption.NOFOLLOW_LINKS, INTERRUPTIBLE));
	}

	/**
	 * Move a folder to another drive
	 */
	static void moveFolder(File source, File destination) throws IOException {
		// also if it is the same folder by another path, e.g. of a network drive
		if (destination.exists()) {
			throw new FileAlreadyExistsException(destination.getPath());
		}

		// Windows can have links to other folders (junctions) that look like folders, so the files in there would be deleted as well
		Files.walkFileTree(source.toPath(), new SimpleFileVisitor<Path>() {

			@Override
			public FileVisitResult preVisitDirectory(Path folder, BasicFileAttributes attributes) throws IOException {
				if (attributes.isOther() && !folder.toRealPath().equals(folder.getParent().toRealPath().resolve(folder.getFileName()))) {
					throw new IOException("Cannot move a folder with a link to another folder to a different drive: " + folder);
				}
				return FileVisitResult.CONTINUE;
			}
		});

		copyFolder(source, destination);
		FileUtils.deleteDirectory(source);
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

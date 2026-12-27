package dev.davamu.filebotpro;

import static java.util.Arrays.*;
import static java.util.stream.Collectors.*;
import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.UserFiles.*;
import static dev.davamu.filebotpro.util.FileUtilities.*;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import dev.davamu.filebotpro.util.CopyOnWrite;

public enum StandardRenameAction implements RenameAction {

	MOVE {

		@Override
		public File rename(File from, File to) throws Exception {
			return moveRename(from, to);
		}
	},

	COPY {

		@Override
		public File rename(File from, File to) throws Exception {
			return copyAs(from, to);
		}
	},

	KEEPLINK {

		@Override
		public File rename(File from, File to) throws Exception {
			checkSymlink(from);

			// move file
			File dest = MOVE.rename(from, to);

			// symlink file back into the original location
			try {
				SYMLINK.rename(dest, from);
			} catch (Exception e) {
				// where it was, because there is no history of a rename that has failed
				try {
					moveRename(dest, from);
				} catch (Exception again) {
					e.addSuppressed(again);
				}
				throw e;
			}

			return dest;
		}
	},

	SYMLINK {

		@Override
		public File rename(File from, File to) throws Exception {
			return createRelativeSymlink(resolveDestination(from, to), from, true);
		}
	},

	HARDLINK {

		@Override
		public File rename(File from, File to) throws Exception {
			return createHardLinkStructure(resolveDestination(from, to), from);
		}
	},

	CLONE {

		@Override
		public File rename(File from, File to) throws Exception {
			// clonefile or reflink requires filesystem that supports copy-on-write (e.g. apfs, btrfs, xfs or refs) and copy otherwise
			return CopyOnWrite.cloneOrCopy(from, to);
		}
	},

	DUPLICATE {

		@Override
		public File rename(File from, File to) throws Exception {
			// try to hardlink
			try {
				return HARDLINK.rename(from, to);
			} catch (Exception e) {
				debug.finest(cause(HARDLINK, e));
			}

			// copy if necessary
			return COPY.rename(from, to);
		}
	},

	TEST {

		@Override
		public File rename(File from, File to) throws IOException {
			return resolve(from, to);
		}

		@Override
		public boolean canRevert() {
			return false;
		}
	};

	public String getDisplayName() {
		switch (this) {
		case MOVE:
			return "Rename";
		case COPY:
			return "Copy";
		case KEEPLINK:
			return "Keeplink";
		case SYMLINK:
			return "Symlink";
		case HARDLINK:
			return "Hardlink";
		case CLONE:
			return "Clone";
		case DUPLICATE:
			return "Hardlink or Copy";
		default:
			return "Test";
		}
	}

	public String getDisplayVerb() {
		switch (this) {
		case MOVE:
			return "Moving";
		case COPY:
			return "Copying";
		case KEEPLINK:
			return "Moving and symlinking";
		case SYMLINK:
			return "Symlinking";
		case HARDLINK:
			return "Hardlinking";
		case CLONE:
			return "Cloning";
		case DUPLICATE:
			return "Duplicating";
		default:
			return "Testing";
		}
	}

	public static List<String> names() {
		return stream(values()).map(Enum::name).collect(toList());
	}

	public static StandardRenameAction forName(String name) {
		for (StandardRenameAction action : values()) {
			if (action.name().equalsIgnoreCase(name)) {
				return action;
			}
		}

		throw new IllegalArgumentException(String.format("%s not in %s", name, names()));
	}

	/**
	 * Fails before the file is moved if there cannot be a link in its place, e.g. because Windows only lets administrators and developers create them
	 */
	private static void checkSymlink(File file) throws IOException {
		Path link = file.toPath().toAbsolutePath().resolveSibling(".filebot-" + UUID.randomUUID() + ".link");
		Files.createSymbolicLink(link, Path.of(file.getName()));
		Files.delete(link);
	}

	/**
	 * @return true if the files are the same, or if both folders have the same files
	 */
	private static boolean isCopy(File a, File b) {
		if (a.isDirectory() && b.isDirectory()) {
			String[] x = a.list(), y = b.list();
			return x != null && y != null && Set.of(x).equals(Set.of(y)) && stream(x).allMatch(name -> isCopy(new File(a, name), new File(b, name)));
		}
		// a copy has the date of the original
		return a.isFile() && b.isFile() && a.length() == b.length() && (equalsLastModified(a, b, 2000) || equalsFileContent(a, b));
	}

	public static File revert(File current, File original) throws IOException {
		// do nothing if current and original path is exactly the same
		if (equalsCaseSensitive(current, original)) {
			return original;
		}

		// reverse move
		if (current.exists() && !original.exists()) {
			return moveRename(current, original);
		}

		// both paths lead to the same file, e.g. in upper and lower case: there is nothing that can be deleted
		if (isSameEntry(current, original)) {
			return moveRename(current, original);
		}

		BasicFileAttributes currentAttr = Files.readAttributes(current.toPath(), BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
		BasicFileAttributes originalAttr = Files.readAttributes(original.toPath(), BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);

		// reverse symlink
		if (currentAttr.isSymbolicLink() && !originalAttr.isSymbolicLink()) {
			trash(current);
			return original;
		}

		// reverse keeplink
		if (!currentAttr.isSymbolicLink() && originalAttr.isSymbolicLink()) {
			trash(original);
			return moveRename(current, original);
		}

		// reverse copy / hardlink of a file or a folder: another file may have taken the path since the file has been moved, and then this is the only one
		if ((currentAttr.isRegularFile() && originalAttr.isRegularFile()) || (currentAttr.isDirectory() && originalAttr.isDirectory())) {
			if (!isCopy(current, original)) {
				throw new IOException(String.format("There is another %s at the original path, or one of them has changed since: %s", currentAttr.isDirectory() ? "folder" : "file", original));
			}
			trash(current);
			return original;
		}

		throw new IllegalArgumentException(String.format("Cannot revert file: %s => %s", current, original));
	}

}

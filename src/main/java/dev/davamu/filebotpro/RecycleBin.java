package dev.davamu.filebotpro;

import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.util.FileUtilities.*;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Where files go that are replaced or cleaned up: into a folder of the user's own, to the trash of the system, or nowhere
 */
public final class RecycleBin {

	/** start option, and --def trash for a single run: the path of a folder, system or delete */
	public static final String PROPERTY = "dev.davamu.filebotpro.trash";
	public static final String DEFINE = "trash";

	private static final String SYSTEM = "system";
	private static final String DELETE = "delete";

	// folders that have been used by this process, whose files are not taken for new ones
	private static final Set<Path> folders = ConcurrentHashMap.newKeySet();

	private final String mode;
	private final File folder;

	private RecycleBin(String value) {
		mode = value.equalsIgnoreCase(SYSTEM) ? SYSTEM : value.equalsIgnoreCase(DELETE) ? DELETE : "";
		folder = value.isEmpty() || !mode.isEmpty() ? null : new File(value);
		if (folder != null) {
			if (!folder.isAbsolute()) {
				throw new IllegalArgumentException("The full path of the folder for replaced files is needed (or system or delete): " + value);
			}
			folders.add(folder.toPath().normalize());
		}
	}

	public static RecycleBin getDefault() {
		try {
			return of(Map.of());
		} catch (IllegalArgumentException e) {
			// once is enough, because this is asked for every folder that is listed
			if (folders.add(INVALID)) {
				log.warning(e::getMessage);
			}
			return new RecycleBin("");
		}
	}

	private static final Path INVALID = Path.of("");

	/**
	 * @return true if the setting can be used: the full path of a folder, system, delete or nothing
	 */
	public static boolean isValid(String value) {
		return value.isBlank() || value.trim().equalsIgnoreCase(SYSTEM) || value.trim().equalsIgnoreCase(DELETE) || new File(value.trim()).isAbsolute();
	}

	/**
	 * @throws IllegalArgumentException
	 *             if it is not the full path of a folder
	 */
	public static RecycleBin of(Map<String, String> defines) {
		String value = defines.get(DEFINE);
		return new RecycleBin((value == null || value.isBlank() ? System.getProperty(PROPERTY, "") : value).trim());
	}

	/**
	 * @return the folder of the user's own, or null
	 */
	public File getFolder() {
		return folder;
	}

	/**
	 * @return true if files are deleted for good even if there is a trash
	 */
	public boolean isDelete() {
		return mode.equals(DELETE);
	}

	/**
	 * @return true for the folder where files are kept that have been replaced
	 */
	public static boolean isRecycleFolder(File file) {
		if (folders.isEmpty()) {
			getDefault();
		}
		return !folders.isEmpty() && folders.contains(file.toPath().toAbsolutePath().normalize());
	}

	/**
	 * @return true for a file that has been replaced or cleaned up before
	 */
	public static boolean isRecycled(File file) {
		for (File folder = file.getParentFile(); folder != null; folder = folder.getParentFile()) {
			if (isRecycleFolder(folder)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Move the file to the folder or to the trash, or delete it. It stays where it is if that fails.
	 *
	 * @param trash
	 *            true for the trash of the system, and false to delete the file, if the user has not chosen anything
	 * @return where the file is now, or null if it is in the trash of the system or has been deleted
	 */
	public File discard(File file, boolean trash) throws IOException {
		return discard(file, file.getName(), trash);
	}

	private File discard(File file, String name, boolean trash) throws IOException {
		// a link is not worth keeping
		if (isDelete() || (folder == null && mode.isEmpty() && !trash) || Files.isSymbolicLink(file.toPath())) {
			delete(file);
			return null;
		}

		if (folder == null) {
			UserFiles.trash(file);
			return null;
		}

		// e.g. 2026-12-27/Avatar (2009)/Avatar (2009).mkv
		File day = new File(folder, LocalDate.now().toString()), parent = file.getAbsoluteFile().getParentFile();
		File target = new File(parent.getName().isEmpty() ? day : new File(day, parent.getName()), name);
		return moveRename(file, getUniqueFile(target));
	}

	private static File getUniqueFile(File file) {
		File unique = file;
		for (int i = 1; existsNoFollowLinks(unique); i++) {
			String extension = getExtension(file.getName());
			unique = new File(file.getParentFile(), extension == null ? file.getName() + "." + i : getNameWithoutExtension(file.getName()) + "." + i + "." + extension);
		}
		return unique;
	}

	/**
	 * Make room for a new file. Nothing is lost if the new one does not arrive: see {@link Aside#restore()}
	 */
	public Aside putAside(File file) throws IOException {
		if (folder != null) {
			// before anything is touched, e.g. if the drive is not connected
			createFolders(folder);
			if (!Files.isWritable(folder.toPath())) {
				throw new IOException("Cannot write to the folder for replaced files: " + folder);
			}
		}

		// one that is there already may be the only copy, if an earlier run was killed
		File aside = new File(file.getParentFile(), file.getName() + ".filebot-old");
		for (int i = 1; existsNoFollowLinks(aside); i++) {
			aside = new File(file.getParentFile(), file.getName() + ".filebot-old" + i);
		}
		Files.move(file.toPath(), aside.toPath());
		return new Aside(file, aside);
	}

	/**
	 * A file that is about to be replaced
	 */
	public final class Aside {

		private final File file;
		private final File aside;

		private Aside(File file, File aside) {
			this.file = file;
			this.aside = aside;
		}

		/**
		 * The new file is in its place
		 *
		 * @return where the replaced file is now, or null if it is in the trash of the system or has been deleted
		 */
		public File discard(boolean trash) {
			try {
				File old = aside;
				if (folder == null && !isDelete() && (trash || mode.equals(SYSTEM))) {
					// a name that can be opened when it is taken out of the trash
					String extension = getExtension(file.getName());
					old = getUniqueFile(new File(file.getParentFile(), extension == null ? file.getName() + ".old" : getNameWithoutExtension(file.getName()) + ".old." + extension));
					Files.move(aside.toPath(), old.toPath());
				}
				return RecycleBin.this.discard(old, file.getName(), trash);
			} catch (Exception e) {
				log.warning(format("The replaced file is still there, because it cannot be moved or deleted: %s (%s)", aside.exists() ? aside : file.getParentFile(), e));
				return null;
			}
		}

		/**
		 * The new file has not arrived
		 */
		public void restore() {
			if (existsNoFollowLinks(aside) && !existsNoFollowLinks(file)) {
				try {
					Files.move(aside.toPath(), file.toPath());
				} catch (Exception e) {
					log.warning(format("Failed to restore [%s] from [%s]: %s", file, aside, e));
				}
			}
		}
	}

}

package dev.davamu.filebotpro;

import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.util.FileUtilities.*;

import java.io.File;
import java.io.IOException;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.commons.io.FileUtils;

import com.sun.jna.Platform;

import dev.davamu.filebotpro.util.CopyOnWrite;

/**
 * The files that have to be copied to be renamed, e.g. because they are moved to another drive, and the space that this takes
 */
public class CopyPlan {

	/**
	 * A drive that is too small
	 *
	 * @param folder
	 *            root folder of the drive, or the folder that the files go to if there is none
	 */
	public record Shortage(File folder, long needed, long available) {

		@Override
		public String toString() {
			return String.format("Not enough space on %s: %s are needed and %s are free", folder, formatSize(needed), formatSize(available));
		}
	}

	private final Map<File, Long> sizes = new HashMap<File, Long>();

	private final Map<FileStore, File> folders = new LinkedHashMap<FileStore, File>();
	private final Map<FileStore, Long> needed = new HashMap<FileStore, Long>();

	public CopyPlan(RenameAction action, Map<File, File> renameMap) {
		// most files go to the same few folders
		Map<File, File> existingFolders = new HashMap<File, File>();
		Map<File, FileStore> stores = new HashMap<File, FileStore>();
		Map<List<File>, Boolean> copied = new HashMap<List<File>, Boolean>();

		renameMap.forEach((source, to) -> {
			File destination = resolve(source, to).getAbsoluteFile();
			if (equalsCaseSensitive(source, destination)) {
				return;
			}

			File folder = existingFolders.computeIfAbsent(destination.getParentFile(), CopyPlan::getExistingFolder);
			if (folder == null || !copied.computeIfAbsent(Arrays.asList(source.getParentFile(), folder), it -> isCopied(action, source, folder))) {
				return;
			}

			long size = source.isDirectory() ? FileUtils.sizeOfDirectory(source) : source.length();
			sizes.put(source, size);

			FileStore store = stores.computeIfAbsent(folder, CopyPlan::getStore);
			if (store != null) {
				folders.putIfAbsent(store, folder);
				needed.merge(store, size, Long::sum);
			}
		});
	}

	private static File getExistingFolder(File folder) {
		while (folder != null && !folder.isDirectory()) {
			folder = folder.getParentFile();
		}
		return folder;
	}

	private static FileStore getStore(File folder) {
		try {
			return Files.getFileStore(folder.toPath());
		} catch (IOException e) {
			debug.fine(e::toString);
			return null;
		}
	}

	private static boolean isCopied(RenameAction action, File source, File folder) {
		if (!(action instanceof StandardRenameAction)) {
			return false;
		}
		switch ((StandardRenameAction) action) {
		case COPY:
			// macOS shares the data of copies on the same drive
			return !Platform.isMac() || !CopyOnWrite.isSameDevice(source.toPath(), folder.toPath());
		case MOVE:
		case KEEPLINK:
		case CLONE:
		case DUPLICATE:
			return !CopyOnWrite.isSameDevice(source.toPath(), folder.toPath());
		default:
			return false;
		}
	}

	/**
	 * @return number of bytes that have to be copied for this file, or 0 if it stays on its drive
	 */
	public long getSize(File source) {
		return sizes.getOrDefault(source, 0L);
	}

	/**
	 * Drives that do not have enough space for all of the files
	 */
	public List<Shortage> getShortages() {
		return getShortages(FileStore::getUsableSpace);
	}

	interface Space {
		long get(FileStore store) throws IOException;
	}

	List<Shortage> getShortages(Space space) {
		List<Shortage> shortages = new ArrayList<Shortage>();
		folders.forEach((store, folder) -> {
			try {
				long available = space.get(store);
				if (available >= 0 && needed.get(store) > available) {
					shortages.add(new Shortage(getRoot(folder), needed.get(store), available));
				}
			} catch (IOException e) {
				debug.fine(e::toString);
			}
		});
		return shortages;
	}

	private static File getRoot(File folder) {
		// all drives have the same root elsewhere
		File root = folder.toPath().getRoot() == null ? null : folder.toPath().getRoot().toFile();
		return Platform.isWindows() && root != null ? root : folder;
	}

	/**
	 * @return what keeps the file from being copied if its drive is full, or null
	 */
	static Shortage getShortage(File source, File destination) {
		File folder = getExistingFolder(resolve(source, destination).getAbsoluteFile().getParentFile());
		FileStore store = folder == null || !source.isFile() ? null : getStore(folder);
		try {
			if (store != null && store.getUsableSpace() < source.length()) {
				return new Shortage(getRoot(folder), source.length(), store.getUsableSpace());
			}
		} catch (IOException e) {
			debug.fine(e::toString);
		}
		return null;
	}

	/**
	 * @return true if new files can be added to the folder, or to the first folder above it that exists
	 */
	static boolean isWritable(File folder) {
		folder = getExistingFolder(folder);
		return folder == null || Files.isWritable(folder.toPath());
	}

}

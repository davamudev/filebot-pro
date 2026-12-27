package dev.davamu.filebotpro;

import static java.util.Arrays.*;
import static java.util.Comparator.*;
import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.MediaTypes.*;
import static dev.davamu.filebotpro.util.FileUtilities.*;

import java.io.File;
import java.io.IOException;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import dev.davamu.filebotpro.History.Created;
import dev.davamu.filebotpro.History.Sequence;
import dev.davamu.filebotpro.media.CompanionFiles;
import dev.davamu.filebotpro.util.PlainFileXattrView;

/**
 * What is made for renamed files: their folders, and the artwork, NFO files and subtitles next to them. The history has it together with the files, so that it can be taken away again when
 * they are reverted.
 */
public final class CreatedFiles {

	public interface Writer<T> {

		T write() throws IOException;
	}

	/**
	 * Write a file for renamed files, and remember it unless there has been one before
	 */
	public static <T> T write(File file, Writer<T> writer) throws IOException {
		boolean created = isNew(file);
		T value = writer.write();
		if (created) {
			add(file);
		}
		return value;
	}

	/**
	 * @return true if the file is not there yet, or if it has been made by this process
	 */
	public static boolean isNew(File file) {
		return !existsNoFollowLinks(file) || HistorySpooler.getInstance().isCreated(file.getAbsoluteFile());
	}

	/**
	 * @param file
	 *            file that has been written for renamed files, and that has not been there before
	 */
	public static void add(File file) {
		if (file.isFile()) {
			HistorySpooler.getInstance().appendCreated(file.getAbsoluteFile());
		}
	}

	/**
	 * @return true for the kinds of files that belong to a video, because scripts may write anything, e.g. a report
	 */
	public static boolean isCompanionFile(File file) {
		return IMAGE_FILES.accept(file) || NFO_FILES.accept(file) || SUBTITLE_FILES.accept(file) || hasExtension(file, "url");
	}

	/**
	 * @return folders that have to be made before there can be a file with this path
	 */
	public static List<File> getMissingFolders(File file) {
		List<File> folders = new ArrayList<File>();
		for (File folder = file.getAbsoluteFile().getParentFile(); folder != null && !folder.exists(); folder = folder.getParentFile()) {
			folders.add(folder);
		}
		return folders;
	}

	/**
	 * @param reverted
	 *            new path and original path of the files that are put back, or that have been put back already
	 * @return files that have been made for them, and that no other file needs. A file that has changed since then is left alone, because somebody else has written to it.
	 */
	public static List<File> find(History history, Map<File, File> reverted) {
		Set<File> own = new HashSet<File>(reverted.keySet());
		own.addAll(reverted.values());

		Map<File, Boolean> inUse = new HashMap<File, Boolean>();
		List<File> files = new ArrayList<File>();

		for (Created it : getCreated(history, reverted.keySet())) {
			if (it.isFolder() || !it.isUnchanged()) {
				continue;
			}

			// it is named after one of the files, e.g. Avatar (2009).nfo, or it is for all of the files in the folder and below, e.g. poster.jpg
			File folder = it.path().getParentFile();
			List<File> others = getChildren(folder, f -> isMedia(f) && !own.contains(f));
			List<File> media = new ArrayList<File>(others);
			reverted.keySet().stream().filter(f -> folder.equals(f.getParentFile())).forEach(media::add);

			File owner = CompanionFiles.getMediaFile(it.path(), media);
			if (owner == null ? !inUse.computeIfAbsent(folder, f -> hasMedia(f, own, 6)) : !others.contains(owner)) {
				files.add(it.path());
			}
		}
		return files;
	}

	/**
	 * Take away the files that are of no use without the files that have been reverted, and then the folders that have been made for them if there is nothing left in them
	 *
	 * @return files that have been removed
	 */
	public static List<File> remove(History history, Map<File, File> reverted, RecycleBin recycleBin) {
		List<File> removed = new ArrayList<File>();
		for (File file : find(history, reverted)) {
			try {
				recycleBin.discard(file, true);
				removed.add(file);
			} catch (Exception e) {
				log.warning(format("Failed to remove [%s]: %s", file, e));
			}
		}

		// Movies/Avatar (2009)/Trailers before Movies/Avatar (2009)
		getCreated(history, reverted.keySet()).stream().filter(it -> it.isFolder() && it.isUnchanged()).map(Created::path).sorted(comparing((File f) -> f.getPath().length()).reversed()).forEach(CreatedFiles::deleteEmptyFolder);
		return removed;
	}

	/**
	 * What has been made in the folders of the given files and in the folders above them, also for files that have been renamed at another time
	 */
	private static Collection<Created> getCreated(History history, Collection<File> files) {
		Set<File> folders = new HashSet<File>();
		for (File file : files) {
			for (File folder = file.getParentFile(); folder != null && folders.add(folder); folder = folder.getParentFile()) {
				// and the folders above
			}
		}

		// the last one counts if the same file has been made several times
		Map<File, Created> created = new LinkedHashMap<File, Created>();
		for (Sequence sequence : history.sequences()) {
			for (Created it : sequence.created()) {
				if (folders.contains(it.isFolder() ? it.path() : it.path().getParentFile())) {
					created.put(it.path(), it);
				}
			}
		}
		return created.values();
	}

	private static boolean isMedia(File file) {
		return VIDEO_FILES.accept(file) || AUDIO_FILES.accept(file) || hasExtension(file, "iso", "strm");
	}

	private static boolean hasMedia(File folder, Set<File> own, int depth) {
		List<File> children = getChildren(folder);
		return children.stream().anyMatch(f -> isMedia(f) && f.isFile() && !own.contains(f)) || depth > 0 && children.stream().anyMatch(f -> f.isDirectory() && hasMedia(f, own, depth - 1));
	}

	private static void deleteEmptyFolder(File folder) {
		try {
			// what the system and a NAS keep about files that are gone
			File[] children = folder.listFiles();
			if (children != null && stream(children).allMatch(f -> isThumbnailStore(f) || PlainFileXattrView.isXattrStore(f))) {
				for (File it : children) {
					delete(it);
				}
			}
			Files.delete(folder.toPath());
		} catch (DirectoryNotEmptyException | NoSuchFileException e) {
			debug.finest(e::toString);
		} catch (Exception e) {
			log.warning(format("Failed to delete [%s]: %s", folder, e));
		}
	}

	private CreatedFiles() {
		throw new UnsupportedOperationException();
	}

}

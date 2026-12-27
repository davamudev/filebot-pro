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
		Set<File> originals = new HashSet<File>(reverted.values());
		Map<File, Folder> folders = new HashMap<File, Folder>();
		List<File> files = new ArrayList<File>();

		for (Candidate it : getCandidates(history, reverted)) {
			if (!it.created.isFolder()) {
				File file = it.created.path();
				if (!folders.computeIfAbsent(file.getParentFile(), folder -> new Folder(folder, reverted, originals)).isNeeded(file, it.undone) && it.created.isUnchanged()) {
					files.add(file);
				}
			}
		}
		return files;
	}

	/**
	 * The media files in a folder and below, once the files have been put back
	 */
	private static class Folder {

		private final File folder;
		private final Map<File, File> reverted;
		private final Set<File> originals;

		// names in lower case and without extension: files that stay, files that are not there anymore, and files that are there again
		private final Set<String> others = new HashSet<String>();
		private final Set<String> gone = new HashSet<String>();
		private final Set<String> restored = new HashSet<String>();

		private Boolean hasOthers;
		private Boolean hasRestored;

		Folder(File folder, Map<File, File> reverted, Set<File> originals) {
			this.folder = folder;
			this.reverted = reverted;
			this.originals = originals;

			getChildren(folder, f -> isMedia(f) && isOther(f)).forEach(f -> others.add(getKey(f)));
			reverted.forEach((file, original) -> {
				if (folder.equals(file.getParentFile())) {
					gone.add(getKey(file));
				}
				if (folder.equals(original.getParentFile()) && !reverted.containsKey(original)) {
					restored.add(getKey(original));
				}
			});
		}

		private static String getKey(File file) {
			return getNameWithoutExtension(file.getName()).toLowerCase();
		}

		private boolean isOther(File file) {
			return !reverted.containsKey(file) && !originals.contains(file);
		}

		/**
		 * @param undone
		 *            true if the file has been made by the rename that is undone, so that it has nothing to do with the files that are there again
		 */
		boolean isNeeded(File file, boolean undone) {
			// it is named after one of the files, e.g. Avatar (2009).nfo, and the longest name counts
			String name = getKey(file);
			for (int i = name.length(); i > 0; i--) {
				if (i == name.length() || !Character.isLetterOrDigit(name.charAt(i))) {
					String key = name.substring(0, i);
					if (others.contains(key) || !undone && restored.contains(key)) {
						return true;
					}
					if (gone.contains(key)) {
						return false;
					}
				}
			}

			// or it is for all of the files in the folder and below, e.g. poster.jpg
			if (hasOthers == null) {
				hasOthers = hasMedia(folder, 6);
			}
			if (hasRestored == null) {
				hasRestored = originals.stream().anyMatch(f -> !reverted.containsKey(f) && f.toPath().startsWith(folder.toPath()));
			}
			return hasOthers || !undone && hasRestored;
		}

		private boolean hasMedia(File folder, int depth) {
			List<File> children = getChildren(folder);
			return children.stream().anyMatch(f -> isMedia(f) && f.isFile() && isOther(f)) || depth > 0 && children.stream().anyMatch(f -> f.isDirectory() && hasMedia(f, depth - 1));
		}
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
		getCandidates(history, reverted).stream().map(Candidate::created).filter(it -> it.isFolder() && it.isUnchanged()).map(Created::path).sorted(comparing((File f) -> f.getPath().length()).reversed()).forEach(CreatedFiles::deleteEmptyFolder);
		return removed;
	}

	/**
	 * @param undone
	 *            true if it has been made by a rename that is undone, and not by an earlier one
	 */
	private record Candidate(Created created, boolean undone) {
	}

	/**
	 * What has been made in the folders of the given files and in the folders above them, also by other renames, e.g. the poster of a series
	 */
	private static Collection<Candidate> getCandidates(History history, Map<File, File> reverted) {
		Set<File> folders = new HashSet<File>();
		for (File file : reverted.keySet()) {
			for (File folder = file.getParentFile(); folder != null && folders.add(folder); folder = folder.getParentFile()) {
				// and the folders above
			}
		}

		// the last one counts if the same file has been made several times
		Map<File, Candidate> candidates = new LinkedHashMap<File, Candidate>();
		for (Sequence sequence : history.sequences()) {
			List<Created> created = sequence.created().stream().filter(it -> folders.contains(it.isFolder() ? it.path() : it.path().getParentFile())).toList();
			if (created.size() > 0) {
				boolean undone = sequence.elements().stream().anyMatch(it -> it.original().equals(reverted.get(it.destination())));
				created.forEach(it -> candidates.put(it.path(), new Candidate(it, undone)));
			}
		}
		return candidates.values();
	}

	private static boolean isMedia(File file) {
		return VIDEO_FILES.accept(file) || AUDIO_FILES.accept(file) || hasExtension(file, "iso", "strm");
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

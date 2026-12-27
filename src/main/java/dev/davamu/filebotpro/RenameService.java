package dev.davamu.filebotpro;

import static java.util.Collections.*;
import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.util.FileUtilities.*;

import java.io.File;
import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.List;
import java.util.logging.Level;

import dev.davamu.filebotpro.History.Sequence;

/**
 * Steps shared by the command line and the desktop app when files are renamed, so that both behave the same way
 */
public final class RenameService {

	private RenameService() {
		throw new UnsupportedOperationException();
	}

	/**
	 * @return true if the file does not exist anymore (e.g. it was moved or renamed by another program), broken symlinks still exist
	 */
	public static boolean isMissing(File file) {
		return !Files.exists(file.toPath(), LinkOption.NOFOLLOW_LINKS);
	}

	/**
	 * Rename a single file. A source that has disappeared since it was loaded is skipped with a warning instead of failing the whole batch.
	 *
	 * @return the actual destination, or null if the source no longer exists
	 */
	public static File rename(RenameAction action, File source, File destination) throws Exception {
		if (isMissing(source)) {
			log.log(Level.WARNING, "File no longer exists: " + source);
			return null;
		}
		try {
			return action.rename(source, destination);
		} catch (FileSystemException e) {
			String reason = getReason(action, e, source, destination);
			if (reason != null) {
				throw new RenameFailure(reason, e);
			}
			throw e;
		}
	}

	/**
	 * A file that could not be renamed for a reason that is known for sure, with a message that tells what to do about it
	 */
	public static class RenameFailure extends IOException {

		RenameFailure(String message, IOException cause) {
			super(message, cause);
		}
	}

	private static String getReason(RenameAction action, FileSystemException error, File source, File to) {
		if (error instanceof AccessDeniedException) {
			File destination = resolve(source, to).getAbsoluteFile();
			if (destination.isDirectory() && !isSameEntry(source, destination)) {
				return String.format("There is a folder with this name: %s", destination);
			}
			if (!CopyPlan.isWritable(destination.getParentFile())) {
				return String.format("No permission to write to this folder: %s", destination.getParentFile());
			}
			// Windows does not tell one from the other
			return String.format(source.isDirectory() ? "No permission to rename this folder, or one of its files is in use: %s" : "No permission to rename this file: %s", source);
		}

		// the system says so in its own language, but the free space speaks for itself if the file had to be copied
		if (error.getClass() == FileSystemException.class) {
			return new CopyPlan(action, singletonMap(source, to)).getShortages().stream().findFirst().map(CopyPlan.Shortage::toString).orElse(null);
		}
		return null;
	}

	/**
	 * Add a renamed file to the history right away, so that nothing is lost if the process is killed (e.g. a long running batch)
	 *
	 * @param sequence
	 *            sequence of the current batch, or null to start a new one
	 * @param folders
	 *            folders that have been made for the file, see {@link CreatedFiles#getMissingFolders(File)}
	 * @return the sequence the file has been added to
	 */
	public static Sequence appendHistory(RenameAction action, Sequence sequence, File source, File destination, List<File> folders) {
		if (action.canRevert()) {
			sequence = HistorySpooler.getInstance().append(sequence, singletonMap(source, destination).entrySet());
			HistorySpooler.getInstance().appendFolders(sequence, folders);
			HistorySpooler.getInstance().commitPeriodically();
		}
		return sequence;
	}

}

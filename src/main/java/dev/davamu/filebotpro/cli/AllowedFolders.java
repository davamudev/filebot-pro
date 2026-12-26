package dev.davamu.filebotpro.cli;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;

/**
 * Folders that the jobs of the API may work in. Files are only taken from these folders and only renamed into them, whatever the format says and wherever symbolic links
 * lead to.
 */
public class AllowedFolders {

	private final List<Path> folders;

	/**
	 * @param folders
	 *            anywhere if empty
	 */
	public AllowedFolders(Collection<File> folders) {
		this.folders = folders.stream().map(folder -> folder.toPath().toAbsolutePath().normalize()).toList();
	}

	/**
	 * The text of the path is inside one of the folders, as the folder is written or as the folder it leads to (e.g. /media is a link on a NAS)
	 */
	public boolean contains(File file) {
		Path path = file.toPath().toAbsolutePath().normalize();
		return folders.isEmpty() || folders.stream().anyMatch(folder -> path.startsWith(folder) || path.startsWith(getRealPath(folder)));
	}

	public void checkSource(File file) {
		Path path = file.toPath().toAbsolutePath();
		if (folders.isEmpty() || !Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
			return;
		}

		// what a link leads to can be read and copied, so it must be in the folders as well
		if (!contains(file) || !isRealPathInside(path)) {
			throw new CmdlineException(String.format("Failed to process [%s] because it is not in a folder that this server works in", file));
		}

		// a relative link leads somewhere else as soon as it is in another folder
		try {
			if (Files.isSymbolicLink(path) && !Files.readSymbolicLink(path).isAbsolute()) {
				throw new CmdlineException(String.format("Failed to process [%s] because it is a relative symbolic link", file));
			}
		} catch (IOException e) {
			throw new CmdlineException(String.format("Failed to process [%s]: %s", file, e.getMessage()), e);
		}
	}

	public void checkDestination(File source, File destination) {
		if (folders.isEmpty()) {
			return;
		}

		// the system follows the links in a path before it goes up a folder, so .. may lead elsewhere than the text says
		boolean up = false;
		for (Path name : destination.toPath()) {
			up |= name.toString().equals("..");
		}

		Path folder = destination.toPath().toAbsolutePath().getParent();
		while (folder != null && !Files.exists(folder)) {
			folder = folder.getParent();
		}

		if (up || !contains(destination) || folder == null || !isRealPathInside(folder)) {
			throw new CmdlineException(String.format("Failed to process [%s] because the destination [%s] is not in a folder that this server works in", source, destination));
		}
	}

	private boolean isRealPathInside(Path path) {
		try {
			Path real = path.toRealPath();
			return folders.stream().anyMatch(folder -> real.startsWith(getRealPath(folder)));
		} catch (IOException e) {
			// e.g. a link to a file that does not exist
			return false;
		}
	}

	private static Path getRealPath(Path folder) {
		try {
			return folder.toRealPath();
		} catch (IOException e) {
			return folder;
		}
	}

}

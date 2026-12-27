package dev.davamu.filebotpro.media;

import static java.util.regex.Pattern.*;

import java.io.File;
import java.util.regex.Pattern;

/**
 * Files that download clients and other programs are still working on
 */
public final class Downloads {

	private static final Pattern INCOMPLETE = compile("[.](part|partial|filepart|crdownload|download|aria2|tmp|!qb|!ut|bc!)$", CASE_INSENSITIVE);

	/**
	 * @return true if the file is hidden, or if it or its folder has the name of a download that is not complete
	 */
	public static boolean isTemporary(File file) {
		File folder = file.getParentFile();
		// macOS keeps the attributes of a file in ._name on drives that cannot store them, where Windows shows them
		return file.isHidden() || file.getName().startsWith("._") || INCOMPLETE.matcher(file.getName()).find() || (folder != null && INCOMPLETE.matcher(folder.getName()).find());
	}

	/**
	 * Some programs give a file its name before it is complete, e.g. Firefox and aria2, and have another file next to it until then
	 */
	public static boolean isIncomplete(File file) {
		return new File(file.getPath() + ".part").exists() || new File(file.getPath() + ".aria2").exists();
	}

	private Downloads() {
		throw new UnsupportedOperationException();
	}

}

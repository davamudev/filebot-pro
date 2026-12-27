package dev.davamu.filebotpro;

import static dev.davamu.filebotpro.Logging.*;

import java.io.File;
import java.nio.file.Files;

/**
 * A folder with the name data next to the program holds everything that the application stores, so that it can be taken along, e.g. on a USB drive
 */
public final class Portable {

	private static final String FOLDER = "data";

	private static boolean enabled;
	private static File readOnly;

	/**
	 * This comes before anything is read from the settings
	 */
	public static void configure() {
		File folder = System.getProperty("application.dir") == null ? getFolder(System.getProperty("jpackage.app-path")) : null;
		if (folder == null) {
			return;
		}
		if (!Files.isWritable(folder.toPath())) {
			readOnly = folder;
			return;
		}

		System.setProperty("application.dir", folder.getPath());
		System.setProperty("java.util.prefs.PreferencesFactory", FilePreferences.class.getName());
		enabled = true;
	}

	/**
	 * Tell about a folder that cannot be used, as soon as there is something to tell it with
	 */
	public static void checkAccess() {
		if (readOnly != null) {
			log.warning(String.format("[%s] is read-only: the settings of this computer are used", readOnly));
		}
	}

	/**
	 * @return true if the settings and all other data are in the folder of the program
	 */
	public static boolean isEnabled() {
		return enabled;
	}

	/**
	 * @return true if Scoop has installed the application, which leaves its files in the folder of each program
	 */
	public static boolean isScoop() {
		return isScoop(System.getProperty("jpackage.app-path"));
	}

	static boolean isScoop(String launcher) {
		File program = getProgramFolder(launcher);
		return program != null && (new File(program, "scoop-install.json").isFile() || new File(program, "install.json").isFile());
	}

	/**
	 * @param launcher
	 *            program that has been started, or null if there is none
	 * @return the data folder next to it, or null if there is no such folder
	 */
	static File getFolder(String launcher) {
		File program = getProgramFolder(launcher);
		File folder = program == null ? null : new File(program, FOLDER);
		return folder != null && folder.isDirectory() ? folder : null;
	}

	private static File getProgramFolder(String launcher) {
		if (launcher == null) {
			return null;
		}

		// e.g. FileBot Pro.exe, bin/FileBot Pro or FileBot Pro.app/Contents/MacOS/FileBot Pro
		File folder = new File(launcher).getAbsoluteFile().getParentFile();
		if (folder != null && folder.getName().equals("MacOS")) {
			for (int i = 0; i < 3 && folder != null; i++) {
				folder = folder.getParentFile();
			}
		} else if (folder != null && folder.getName().equals("bin")) {
			folder = folder.getParentFile();
		}
		return folder;
	}

	private Portable() {
		throw new UnsupportedOperationException();
	}

}

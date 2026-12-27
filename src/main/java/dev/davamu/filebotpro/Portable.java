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

	/**
	 * This comes before anything is read from the settings
	 */
	public static void configure() {
		File folder = System.getProperty("application.dir") == null ? getFolder(System.getProperty("jpackage.app-path")) : null;
		if (folder == null) {
			return;
		}
		if (!Files.isWritable(folder.toPath())) {
			log.warning(String.format("[%s] is read-only: the settings of this computer are used", folder));
			return;
		}

		System.setProperty("application.dir", folder.getPath());
		System.setProperty("java.util.prefs.PreferencesFactory", FilePreferences.class.getName());
		enabled = true;
	}

	/**
	 * @return true if the settings and all other data are in the folder of the program
	 */
	public static boolean isEnabled() {
		return enabled;
	}

	/**
	 * @param launcher
	 *            program that has been started, or null if there is none
	 * @return the folder next to it, or null if there is no such folder
	 */
	static File getFolder(String launcher) {
		if (launcher == null) {
			return null;
		}

		// e.g. FileBot Pro.exe, bin/FileBot Pro or FileBot Pro.app/Contents/MacOS/FileBot Pro
		File program = new File(launcher).getAbsoluteFile().getParentFile();
		if (program != null && program.getName().equals("MacOS")) {
			for (int i = 0; i < 3 && program != null; i++) {
				program = program.getParentFile();
			}
		} else if (program != null && program.getName().equals("bin")) {
			program = program.getParentFile();
		}

		File folder = program == null ? null : new File(program, FOLDER);
		return folder != null && folder.isDirectory() ? folder : null;
	}

	private Portable() {
		throw new UnsupportedOperationException();
	}

}

package dev.davamu.filebotpro.ui.prefs;

import static java.nio.charset.StandardCharsets.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.io.FileInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.davamu.filebotpro.Settings;
import dev.davamu.filebotpro.UpdateCheck;
import dev.davamu.filebotpro.RecycleBin;

/**
 * Preferences are saved as the start options that the application reads, and leave everything else in the files alone
 */
public class PreferencesModelTest {

	@TempDir
	Path folder;

	private File system() {
		return folder.resolve("system.properties").toFile();
	}

	private File keys() {
		return folder.resolve("api-keys.properties").toFile();
	}

	private PreferencesModel model() throws Exception {
		return new PreferencesModel(system(), keys());
	}

	private static Properties load(File file) throws Exception {
		Properties p = new Properties();
		try (FileInputStream in = new FileInputStream(file)) {
			p.load(in);
		}
		return p;
	}

	private static void set(PreferencesModel model, String key, String value) {
		model.set(model.getOption(key), value);
	}

	private static String get(PreferencesModel model, String key) {
		return model.get(model.getOption(key));
	}

	@Test
	public void storesTakeCareOfNewVersions() throws Exception {
		assertNotNull(model().getOption("application.update"));
		System.setProperty("application.deployment", "msix");
		try {
			assertNull(model().getOption("application.update"));
			assertFalse(UpdateCheck.isAvailable());
			assertTrue(Settings.isWindowsApp());
		} finally {
			System.clearProperty("application.deployment");
		}
	}

	@Test
	public void nothingIsWrittenWhileEverythingIsDefault() throws Exception {
		PreferencesModel model = model();

		assertEquals(PreferencesModel.ON, get(model, "application.update"));
		assertEquals(PreferencesModel.ON, get(model, "useExtendedFileAttributes"));
		assertEquals("", get(model, "dev.davamu.filebotpro.media.parser"));
		assertEquals("", get(model, "http.proxyHost"));
		assertFalse(model.isChanged());

		model.save();

		assertFalse(system().exists());
		assertFalse(keys().exists());
	}

	@Test
	public void settingsAreStoredAsStartOptions() throws Exception {
		PreferencesModel model = model();

		set(model, "application.update", PreferencesModel.OFF);
		set(model, "application.notify", PreferencesModel.OFF);
		set(model, "dev.davamu.filebotpro.media.parser", "ffprobe");
		set(model, "http.proxyHost", " proxy.example.org ");
		set(model, "http.proxyPort", "8080");
		set(model, "parallelism", "2");
		set(model, "dev.davamu.filebotpro.media.ffprobe", "C:\\Tools\\ffmpeg\\bin\\ffprobe.exe");
		set(model, "dev.davamu.filebotpro.xattr.store", "D:\\Películas\\.xattr");
		set(model, "themoviedb", "abc123");

		assertTrue(model.isChanged());
		assertNull(model.validate());
		model.save();

		// as the application reads the file on startup
		Properties p = load(system());
		assertEquals("skip", p.getProperty("application.update"));
		assertEquals("false", p.getProperty("application.notify"));
		assertEquals("ffprobe", p.getProperty("dev.davamu.filebotpro.media.parser"));
		assertEquals("proxy.example.org", p.getProperty("http.proxyHost"));
		assertEquals("proxy.example.org", p.getProperty("https.proxyHost"));
		assertEquals("8080", p.getProperty("http.proxyPort"));
		assertEquals("8080", p.getProperty("https.proxyPort"));
		assertEquals("2", p.getProperty("parallelism"));
		assertEquals("C:\\Tools\\ffmpeg\\bin\\ffprobe.exe", p.getProperty("dev.davamu.filebotpro.media.ffprobe"));
		assertEquals("D:\\Películas\\.xattr", p.getProperty("dev.davamu.filebotpro.xattr.store"));
		assertEquals(10, p.size());

		assertEquals("abc123", load(keys()).getProperty("themoviedb"));

		// and as the window shows it the next time
		PreferencesModel again = model();
		assertEquals(PreferencesModel.OFF, get(again, "application.update"));
		assertEquals("ffprobe", get(again, "dev.davamu.filebotpro.media.parser"));
		assertEquals("proxy.example.org", get(again, "http.proxyHost"));
		assertEquals("D:\\Películas\\.xattr", get(again, "dev.davamu.filebotpro.xattr.store"));
		assertEquals("abc123", get(again, "themoviedb"));
		assertFalse(again.isChanged());
	}

	@Test
	public void defaultsRemoveTheOptionAgain() throws Exception {
		PreferencesModel model = model();
		set(model, "application.update", PreferencesModel.OFF);
		set(model, "http.proxyHost", "proxy.example.org");
		set(model, "dev.davamu.filebotpro.archive.extractor", "ShellExecutables");
		model.save();

		PreferencesModel again = model();
		set(again, "application.update", PreferencesModel.ON);
		set(again, "http.proxyHost", "");
		set(again, "dev.davamu.filebotpro.archive.extractor", "");
		again.save();

		assertTrue(load(system()).isEmpty());
		assertEquals("", Files.readString(system().toPath()));
	}

	@Test
	public void whatTheUserWroteByHandIsKept() throws Exception {
		String text = "# my settings\n\napikey.omdb=secret\n  flatlaf.animation = false\nuseMediaParser=FALSE\ndev.davamu.filebotpro.theme=dark\nhttp.proxyHost=old.example.org\n";
		Files.writeString(system().toPath(), "\uFEFF" + text, UTF_8);
		Files.writeString(keys().toPath(), "# keys\nthemoviedb =\nomdb = mine\n", UTF_8);

		PreferencesModel model = model();
		assertEquals(PreferencesModel.OFF, get(model, "flatlaf.animation"));
		assertEquals(PreferencesModel.OFF, get(model, "useMediaParser"));
		assertEquals("old.example.org", get(model, "http.proxyHost"));
		assertEquals("", get(model, "themoviedb"));
		assertEquals("mine", get(model, "omdb"));
		assertFalse(model.isChanged());

		// saving without changes leaves the files as they are
		model.save();
		assertEquals(text, Files.readString(system().toPath()).replace("\r\n", "\n"));

		set(model, "flatlaf.animation", PreferencesModel.ON);
		set(model, "http.proxyHost", "new.example.org");
		set(model, "omdb", "");
		set(model, "thetvdb", "tvdb-key");
		model.save();

		assertEquals("# my settings\n\napikey.omdb=secret\nuseMediaParser=FALSE\ndev.davamu.filebotpro.theme=dark\nhttp.proxyHost=new.example.org\nhttps.proxyHost=new.example.org\n", Files.readString(system().toPath()).replace("\r\n", "\n"));
		assertEquals("# keys\nthemoviedb =\nthetvdb=tvdb-key\n", Files.readString(keys().toPath()).replace("\r\n", "\n"));
	}

	@Test
	public void valuesThatCannotWorkAreNotSaved() throws Exception {
		PreferencesModel model = model();

		set(model, "parallelism", "many");
		assertEquals("Threads for formatting new names: many is not a number", model.validate());
		assertThrows(IllegalArgumentException.class, model::save);
		assertFalse(system().exists());

		set(model, "parallelism", "");
		set(model, RecycleBin.PROPERTY, "Replaced files");
		assertEquals("Folder for replaced files: the full path of the folder is needed", model.validate());
		for (String value : new String[] { folder.toString(), "system", "Delete", "" }) {
			set(model, RecycleBin.PROPERTY, value);
			assertNull(model.validate(), value);
		}

		set(model, "http.proxyPort", "8080");
		assertEquals("Proxy port: there is no proxy server", model.validate());

		set(model, "http.proxyHost", "proxy");
		assertNull(model.validate());
	}

	@Test
	public void everySettingHasANameAndItsOwnKey() throws Exception {
		PreferencesModel model = model();
		java.util.Set<String> keys = new java.util.HashSet<String>();

		for (Option option : model.getOptions()) {
			assertFalse(option.label.isBlank());
			for (String key : option.keys) {
				assertTrue(keys.add(option.kind + ":" + key), key);
			}
			if (option.kind == Option.Kind.CHOICE) {
				assertEquals("", option.values.get(0), option.label);
				assertEquals(option.values.size(), option.names.size());
			}
		}
		assertEquals(10, model.getSections().size());
		assertTrue(model.getSections().containsKey(PreferencesModel.AI));
	}

}

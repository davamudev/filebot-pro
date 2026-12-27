package dev.davamu.filebotpro;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.prefs.Preferences;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Settings in the folder next to the program
 */
public class FilePreferencesTest {

	@TempDir
	Path folder;

	private Path file() {
		return folder.resolve(FilePreferences.FILE_NAME);
	}

	@Test
	public void settingsAreKept() throws Exception {
		Preferences root = new FilePreferences.Store(file()).user;
		Preferences presets = root.node("dev/davamu/presets");
		presets.put("Plex · Movies = 1|2", "{\"format\":\"{plex}\\n\"}\nsecond line ñ");
		presets.put("empty", "");
		root.node("dev/davamu").put("theme", "dark");
		root.flush();

		// the next run of the application
		root = new FilePreferences.Store(file()).user;
		presets = root.node("dev/davamu/presets");
		assertEquals(List.of("Plex · Movies = 1|2", "empty"), Stream.of(presets.keys()).sorted().toList());
		assertEquals("{\"format\":\"{plex}\\n\"}\nsecond line ñ", presets.get("Plex · Movies = 1|2", null));
		assertEquals("", presets.get("empty", null));
		assertEquals(List.of("presets"), List.of(root.node("dev/davamu").childrenNames()));
		assertEquals("dark", root.node("dev/davamu").get("theme", null));
		assertTrue(root.nodeExists("dev/davamu/presets"));
		assertFalse(root.nodeExists("dev/other"));

		// one of them, and then all of them
		root.node("dev/davamu").remove("theme");
		presets.removeNode();
		root.flush();
		assertEquals("", Files.readString(file()).trim());
	}

	@Test
	public void othersMayChangeThemAsWell() throws Exception {
		Preferences window = new FilePreferences.Store(file()).user, console = new FilePreferences.Store(file()).user;
		window.put("a", "1");
		console.put("b", "2");
		window.flush();
		console.flush();
		window.put("c", "3");
		window.flush();

		Preferences next = new FilePreferences.Store(file()).user;
		assertEquals(List.of("a", "b", "c"), Stream.of(next.keys()).sorted().toList());
	}

	@Test
	public void changesOfOthersAreSeen() throws Exception {
		Preferences window = new FilePreferences.Store(file()).user, console = new FilePreferences.Store(file()).user;
		window.put("session", "1");
		window.flush();
		console.sync();
		assertEquals("1", console.get("session", null));
		console.put("session", "2 and longer");
		console.put("other", "x");
		console.flush();

		// with a change of its own that is not saved yet
		window.put("mine", "y");
		window.sync();
		assertEquals(List.of("2 and longer", "x", "y"), List.of(window.get("session", null), window.get("other", null), window.get("mine", null)));

		// without asking for it
		console.put("session", "3 and even longer");
		console.flush();
		for (int i = 0; i < 100 && !"3 and even longer".equals(window.get("session", null)); i++) {
			Thread.sleep(50);
		}
		assertEquals("3 and even longer", window.get("session", null));

		// a drive that is gone for a moment does not change anything
		Files.delete(file());
		Thread.sleep(1100);
		assertEquals("x", window.get("other", null));
	}

	@Test
	public void filesThatAreInUse() throws Exception {
		Preferences root = new FilePreferences.Store(file()).user;
		root.put("a", "1");
		root.flush();

		// Windows does not replace a file that is open
		Thread reader = new Thread(() -> {
			try (InputStream in = Files.newInputStream(file())) {
				Thread.sleep(400);
			} catch (Exception e) {
				// nothing is wrong with the settings
			}
		});
		reader.start();
		Thread.sleep(100);
		root.put("a", "2");
		root.flush();
		reader.join();
		assertEquals("2", new FilePreferences.Store(file()).user.get("a", null));
	}

	@Test
	public void filesThatCannotBeRead() throws Exception {
		byte[] damaged = { 'a', '=', (byte) 0xFF, (byte) 0xC0 };
		Files.write(file(), damaged);
		Preferences root = new FilePreferences.Store(file()).user;
		assertEquals(0, root.keys().length);
		assertArrayEquals(damaged, Files.readAllBytes(folder.resolve(FilePreferences.FILE_NAME + ".bak")));

		root.put("a", "1");
		root.flush();
		assertEquals("1", new FilePreferences.Store(file()).user.get("a", null));
	}

	@Test
	public void changesAreSavedAfterAMoment() throws Exception {
		new FilePreferences.Store(file()).user.put("a", "1");
		for (int i = 0; i < 100 && !Files.exists(file()); i++) {
			Thread.sleep(50);
		}
		assertEquals("1", new FilePreferences.Store(file()).user.get("a", null));
	}

	@Test
	public void backups() throws Exception {
		Preferences root = new FilePreferences.Store(file()).user;
		root.node("dev/davamu").put("theme", "dark");
		ByteArrayOutputStream xml = new ByteArrayOutputStream();
		root.node("dev").exportSubtree(xml);
		assertTrue(xml.toString("UTF-8").contains("<entry key=\"theme\" value=\"dark\"/>"));
	}

	@Test
	public void folderNextToTheProgram() throws Exception {
		for (String launcher : List.of("FileBot Pro.exe", "bin/FileBot Pro", "FileBot Pro.app/Contents/MacOS/FileBot Pro")) {
			String program = folder.resolve("app").resolve(launcher).toString();
			assertNull(Portable.getFolder(program), launcher);
			File data = Files.createDirectories(folder.resolve("app/data")).toFile();
			assertEquals(data, Portable.getFolder(program), launcher);
			Files.delete(data.toPath());
		}
		assertNull(Portable.getFolder(null));
	}

	@Test
	public void installedByScoop() throws Exception {
		String program = folder.resolve("FileBot Pro.exe").toString();
		assertFalse(Portable.isScoop(program));
		Files.writeString(folder.resolve("install.json"), "{}");
		assertTrue(Portable.isScoop(program));
		assertFalse(Portable.isScoop(null));
	}

}

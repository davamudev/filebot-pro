package dev.davamu.filebotpro.cli;

import static dev.davamu.filebotpro.ExitCode.*;
import static dev.davamu.filebotpro.Logging.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Options of fn:amc, with files that are not looked up online
 */
public class AutomatedMediaCenterTest {

	@TempDir
	Path folder;

	private Path input, output;

	@BeforeEach
	public void folders() throws Exception {
		input = Files.createDirectories(folder.resolve("in"));
		output = Files.createDirectories(folder.resolve("out"));
	}

	private static List<String> list(Path folder) throws IOException {
		try (Stream<Path> files = Files.walk(folder)) {
			return files.filter(Files::isRegularFile).map(f -> folder.relativize(f).toString().replace('\\', '/')).sorted().toList();
		}
	}

	private String amc(List<String> files, String... defines) throws Throwable {
		List<String> arguments = new ArrayList<String>(files);
		arguments.addAll(List.of("-script", "fn:amc", "--output", output.toString(), "--action", "copy", "--log", "all", "--def", "unsorted=y", "minFileSize=0", "minLengthMS=0"));
		arguments.addAll(List.of(defines));

		StringBuffer messages = new StringBuffer();
		Handler handler = new Handler() {

			@Override
			public void publish(LogRecord record) {
				messages.append(record.getMessage()).append('\n');
			}

			@Override
			public void flush() {
			}

			@Override
			public void close() {
			}
		};

		Level level = log.getLevel();
		log.addHandler(handler);
		log.setLevel(Level.ALL);
		try {
			new ArgumentProcessor().runScript(new CmdlineOperations(), new ArgumentBean(arguments.toArray(new String[0])));
		} finally {
			log.removeHandler(handler);
			log.setLevel(level);
		}
		return messages.toString();
	}

	@Test
	public void filesAreOnlyProcessedOnce() throws Throwable {
		Files.writeString(input.resolve("a.mkv"), "video");
		amc(List.of(input.toString()), "excludeList=amc.txt");
		assertEquals(List.of("Unsorted/a.mkv", "amc.txt"), list(output));
		assertTrue(Files.readString(output.resolve("amc.txt")).contains("a.mkv"));

		// only what is new, also if the first one has been moved out of the library in the meantime
		Files.delete(output.resolve("Unsorted/a.mkv"));
		Files.writeString(input.resolve("b.mkv"), "video");
		amc(List.of(input.toString()), "excludeList=amc.txt");
		assertEquals(List.of("Unsorted/b.mkv", "amc.txt"), list(output));

		ScriptDeath nothing = assertThrows(ScriptDeath.class, () -> amc(List.of(input.toString()), "excludeList=amc.txt"));
		assertEquals(NOOP, nothing.getExitCode());
	}

	@Test
	public void torrentsWithASingleFile() throws Throwable {
		// the folder has all the other downloads in it
		Files.writeString(input.resolve("a.mkv"), "video");
		Files.writeString(input.resolve("other.mkv"), "video");
		amc(List.of(), "ut_dir=" + input, "ut_file=a.mkv", "ut_kind=single");
		assertEquals(List.of("Unsorted/a.mkv"), list(output));

		amc(List.of(), "ut_dir=" + input, "ut_file=" + input.resolve("other.mkv"), "ut_kind=single");
		assertEquals(List.of("Unsorted/a.mkv", "Unsorted/other.mkv"), list(output));
	}

	@Test
	public void archivesAreExtractedToAnotherFolder() throws Throwable {
		try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(input.resolve("a.zip")))) {
			zip.putNextEntry(new ZipEntry("a.mkv"));
			zip.write("video".getBytes());
		}
		Path temp = folder.resolve("temp");
		String messages = amc(List.of(input.toString()), "extractFolder=" + temp);
		assertTrue(messages.lines().anyMatch(line -> line.contains("a.mkv") && line.contains(temp.toString())), messages);
		assertFalse(messages.contains(input.resolve("a").toString() + java.io.File.separator), messages);
		assertEquals(1, list(output).size());
	}

	@Test
	public void reports() throws Throwable {
		Files.writeString(input.resolve("a.mkv"), "video");
		amc(List.of(input.toString()), "storeReport=reports");
		assertEquals(1, list(output.resolve("reports")).size());
	}

}

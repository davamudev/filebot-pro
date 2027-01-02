package dev.davamu.filebotpro;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.logging.Formatter;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.SimpleFormatter;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.davamu.filebotpro.Logging.RotatingFileHandler;

/**
 * Log files start over when they get too large and only a few old files are kept
 */
public class LoggingTest {

	private static final Formatter LINE = new Formatter() {

		@Override
		public String format(LogRecord record) {
			return record.getMessage() + "\n";
		}
	};

	private static void log(RotatingFileHandler handler, String message) {
		handler.publish(new LogRecord(Level.INFO, message));
	}

	@Test
	public void rotate(@TempDir Path folder) throws Exception {
		File file = folder.resolve("log.txt").toFile();

		// each message has 10 bytes, so the file starts over after every third message
		RotatingFileHandler handler = new RotatingFileHandler(file, false, LINE, Level.ALL, 25, 2);
		for (int i = 1; i <= 9; i++) {
			log(handler, "message-" + i);
		}
		log(handler, "message-X");
		handler.close();

		assertEquals("message-X\n", Files.readString(file.toPath()));
		assertEquals("message-7\nmessage-8\nmessage-9\n", Files.readString(folder.resolve("log.txt.1")));
		assertEquals("message-4\nmessage-5\nmessage-6\n", Files.readString(folder.resolve("log.txt.2")));
		assertFalse(Files.exists(folder.resolve("log.txt.3")), "only two old files are kept");
	}

	@Test
	public void rotateOnOpen(@TempDir Path folder) throws Exception {
		File file = Files.writeString(folder.resolve("log.txt"), "a log file that has grown too large in earlier runs\n").toFile();

		RotatingFileHandler handler = new RotatingFileHandler(file, true, LINE, Level.ALL, 25, 2);
		log(handler, "new");
		handler.close();

		assertEquals("new\n", Files.readString(file.toPath()));
		assertTrue(Files.readString(folder.resolve("log.txt.1")).startsWith("a log file"));
	}

	@Test
	public void secrets(@TempDir Path folder) throws Exception {
		File file = folder.resolve("error.log").toFile();

		// in the message and in the exception
		RotatingFileHandler handler = new RotatingFileHandler(file, false, new SimpleFormatter(), Level.ALL, 0, 0);
		LogRecord record = new LogRecord(Level.WARNING, "Not found: https://api.example.org/3/movie/1?api_key=SECRET&language=es");
		record.setThrown(new IOException("Resource is empty: {} => https://api.example.org/lookup?client=SECRET"));
		handler.publish(record);
		handler.close();

		String text = Files.readString(file.toPath());
		assertFalse(text.contains("SECRET"), text);
		assertTrue(text.contains("movie/1?api_key=***&language=es"), text);
		assertTrue(text.contains("lookup?client=***"), text);
	}

	@Test
	public void append(@TempDir Path folder) throws Exception {
		File file = Files.writeString(folder.resolve("log.txt"), "old\n").toFile();

		// no limit: the file keeps growing, as it did before
		RotatingFileHandler handler = new RotatingFileHandler(file, false, LINE, Level.WARNING, 0, 3);
		log(handler, "ignored below the level of the handler");
		handler.publish(new LogRecord(Level.WARNING, "new"));
		handler.close();

		assertEquals("old\nnew\n", Files.readString(file.toPath()));
		assertArrayEquals(new String[] { "log.txt" }, folder.toFile().list());
	}

}

package dev.davamu.filebotpro.media;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class VideoQualityTest {

	@TempDir
	Path folder;

	private File file(String name, int size) throws Exception {
		return Files.write(folder.resolve(name), new byte[size]).toFile();
	}

	@Test
	public void repacksOnlyReplaceTheSameQuality() throws Exception {
		// nothing but the size tells, because these are no real videos, and files in a library have no marks any more
		File library = file("Movie (2010).mkv", 1000);
		assertTrue(VideoQuality.isBetter(file("Movie.2010.1080p.PROPER.mkv", 900), library));
		assertFalse(VideoQuality.isBetter(file("Movie.2010.480p.PROPER.mkv", 100), library));
		assertTrue(VideoQuality.isBetter(file("Movie.2010.2160p.mkv", 2000), library));
		assertFalse(VideoQuality.isBetter(library, library));
	}

}

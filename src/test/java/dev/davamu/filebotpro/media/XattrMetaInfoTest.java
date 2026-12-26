package dev.davamu.filebotpro.media;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.*;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.davamu.filebotpro.web.Movie;

/**
 * The match and the original name that are stored on a file
 */
public class XattrMetaInfoTest {

	@Test
	public void clear(@TempDir Path folder) throws Exception {
		File file = Files.writeString(folder.resolve("Avatar (2009).mkv"), "video").toFile();
		new XattrMetaInfo(true, false).setMetaInfo(file, new Movie("Avatar", 2009, 499549), "Avatar.2009.1080p.mkv");

		// read it from the file
		assumeTrue(new XattrMetaInfo(true, false).getMetaInfo(file) != null, "extended attributes are not supported here");
		assertEquals("Avatar.2009.1080p.mkv", new XattrMetaInfo(true, false).getOriginalName(file));

		new XattrMetaInfo(true, false).clear(file);
		assertNull(new XattrMetaInfo(true, false).getMetaInfo(file));
		assertNull(new XattrMetaInfo(true, false).getOriginalName(file));
		assertEquals("video", Files.readString(file.toPath()));
	}

}

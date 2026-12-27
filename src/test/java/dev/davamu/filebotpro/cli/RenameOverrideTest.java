package dev.davamu.filebotpro.cli;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.davamu.filebotpro.StandardRenameAction;

public class RenameOverrideTest {

	@Test
	public void filesThatAnEarlierRunHasPutAsideStay(@TempDir Path folder) throws Exception {
		File file = Files.writeString(folder.resolve("Avatar.2009.mkv"), "new").toFile();
		Files.writeString(folder.resolve("Avatar (2009).mkv"), "old");
		Files.writeString(folder.resolve("Avatar (2009).mkv.filebot-old"), "from a run that was killed");

		new CmdlineOperations().rename(Map.of(file, new File("Avatar (2009).mkv")), StandardRenameAction.MOVE, ConflictAction.OVERRIDE);
		assertEquals("new", Files.readString(folder.resolve("Avatar (2009).mkv")));
		assertEquals("from a run that was killed", Files.readString(folder.resolve("Avatar (2009).mkv.filebot-old")));
		assertEquals(2, folder.toFile().list().length);
	}

}

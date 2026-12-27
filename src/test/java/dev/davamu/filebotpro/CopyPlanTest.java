package dev.davamu.filebotpro;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.sun.jna.Platform;

/**
 * Whether there is enough space for the files that are copied
 */
public class CopyPlanTest {

	@TempDir
	Path folder;

	private Map<File, File> files() throws Exception {
		Map<File, File> map = new LinkedHashMap<File, File>();
		map.put(Files.writeString(folder.resolve("a.mkv"), "1234567890").toFile(), folder.resolve("Movies/A/A.mkv").toFile());
		map.put(Files.writeString(folder.resolve("b.mkv"), "12345").toFile(), new File("Series/B.mkv"));
		map.put(Files.writeString(folder.resolve("c.mkv"), "it has its name already").toFile(), new File("c.mkv"));
		return map;
	}

	@Test
	public void copiesTakeSpace() throws Exception {
		CopyPlan plan = new CopyPlan(StandardRenameAction.COPY, files());
		if (!Platform.isMac()) {
			assertEquals(10, plan.getSize(folder.resolve("a.mkv").toFile()));
			assertEquals(0, plan.getSize(folder.resolve("c.mkv").toFile()));
			assertEquals(List.of(), plan.getShortages(store -> 15));

			List<CopyPlan.Shortage> shortages = plan.getShortages(store -> 14);
			assertEquals(1, shortages.size());
			assertEquals(15, shortages.get(0).needed());
			assertEquals(14, shortages.get(0).available());
			assertTrue(shortages.get(0).toString().startsWith("Not enough space on "), shortages.toString());
		}
		assertEquals(List.of(), plan.getShortages());
	}

	@Test
	public void otherActionsOnTheSameDriveDoNot() throws Exception {
		for (StandardRenameAction action : List.of(StandardRenameAction.MOVE, StandardRenameAction.HARDLINK, StandardRenameAction.SYMLINK, StandardRenameAction.DUPLICATE, StandardRenameAction.TEST)) {
			CopyPlan plan = new CopyPlan(action, files());
			assertEquals(0, plan.getSize(folder.resolve("a.mkv").toFile()), action.toString());
			assertEquals(List.of(), plan.getShortages(store -> 0), action.toString());
		}
	}

}

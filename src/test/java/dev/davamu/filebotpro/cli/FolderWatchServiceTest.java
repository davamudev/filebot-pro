package dev.davamu.filebotpro.cli;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class FolderWatchServiceTest {

	@Test
	public void filesThatArriveWithTheirFolder(@TempDir Path folder) throws Exception {
		Path in = Files.createDirectory(folder.resolve("in")), downloads = Files.createDirectory(folder.resolve("downloads"));
		Set<String> expected = new TreeSet<String>(), files = ConcurrentHashMap.newKeySet();

		try (FolderWatchService service = new FolderWatchService(true) {

			@Override
			public void processCommitSet(File[] fileset, File dir) {
				for (File file : fileset) {
					files.add(file.getName());
				}
			}
		}) {
			service.setCommitDelay(200);
			service.watchFolder(in.toFile());

			// e.g. a download client that moves the files one by one
			for (int i = 0; i < 40; i++) {
				Path a = Files.writeString(downloads.resolve("a" + i + ".mkv"), "video"), b = Files.writeString(downloads.resolve("b" + i + ".mkv"), "video");
				Path season = Files.createDirectories(in.resolve("download " + i + "/Season 1"));
				Files.move(a, season.resolveSibling(a.getFileName()));
				Files.move(b, season.resolve(b.getFileName()));
				expected.add(a.getFileName().toString());
				expected.add(b.getFileName().toString());
			}
			for (int i = 0; i < 200 && files.size() < expected.size(); i++) {
				Thread.sleep(50);
			}
		}
		assertEquals(expected, new TreeSet<String>(files));
	}

}

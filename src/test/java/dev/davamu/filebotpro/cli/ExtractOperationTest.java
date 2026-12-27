package dev.davamu.filebotpro.cli;

import static java.nio.charset.StandardCharsets.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.davamu.filebotpro.StandardRenameAction;
import dev.davamu.filebotpro.media.LocalDatasource;

/**
 * Files that are there already when an archive is extracted
 */
public class ExtractOperationTest {

	@TempDir
	Path folder;

	private List<String> extract(ConflictAction conflict) throws Exception {
		Path archive = folder.resolve("movie.zip");
		try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(archive))) {
			zip.putNextEntry(new ZipEntry("movie.mkv"));
			zip.write("new video".getBytes(UTF_8));
		}
		new CmdlineOperations().extract(List.of(archive.toFile()), folder.resolve("out").toFile(), conflict, null, true);

		try (Stream<Path> files = Files.list(folder.resolve("out"))) {
			return files.sorted().map(f -> {
				try {
					return f.getFileName() + " = " + Files.readString(f);
				} catch (Exception e) {
					throw new RuntimeException(e);
				}
			}).toList();
		}
	}

	@Test
	public void hardLinksAreNotChanged() throws Exception {
		Files.createDirectories(folder.resolve("out"));
		for (ConflictAction conflict : List.of(ConflictAction.OVERRIDE, ConflictAction.AUTO)) {
			Files.deleteIfExists(folder.resolve("out/movie.mkv"));
			Files.deleteIfExists(folder.resolve("library.mkv"));
			Files.writeString(folder.resolve("out/movie.mkv"), "old");
			Files.createLink(folder.resolve("library.mkv"), folder.resolve("out/movie.mkv"));

			assertEquals(List.of("movie.mkv = new video"), extract(conflict));
			assertEquals("old", Files.readString(folder.resolve("library.mkv")));
		}
	}

	@Test
	public void damagedArchivesAreReported() throws Exception {
		File damaged = Files.writeString(folder.resolve("damaged.zip"), "not an archive").toFile(), archive = folder.resolve("movie.zip").toFile();
		extract(ConflictAction.SKIP);

		CmdlineOperations cli = new CmdlineOperations();
		assertThrows(Exception.class, () -> cli.extract(List.of(archive, damaged), folder.resolve("out").toFile(), ConflictAction.SKIP, null, true));
		assertEquals(Map.of(damaged, "cannot be extracted"), cli.getNotRenamed(List.of(archive, damaged)));

		// it is still damaged when the files next to it are renamed, as in fn:watcher
		File video = Files.writeString(folder.resolve("video.mkv"), "video").toFile();
		assertThrows(CmdlineException.class, () -> cli.rename(List.of(damaged, video), LocalDatasource.XATTR, null, null, null, null, null, true, null, null, StandardRenameAction.MOVE, ConflictAction.SKIP, null));
		assertEquals(Map.of(damaged, "cannot be extracted", video, "Failed to identify or process any files"), cli.getNotRenamed(List.of(damaged, video)));
	}

	@Test
	public void existingFilesStay() throws Exception {
		Files.createDirectories(folder.resolve("out"));
		Files.writeString(folder.resolve("out/movie.mkv"), "old");
		assertEquals(List.of("movie.mkv = old"), extract(ConflictAction.SKIP));
		assertEquals(List.of("movie.1.mkv = new video", "movie.mkv = old"), extract(ConflictAction.INDEX));
	}

}

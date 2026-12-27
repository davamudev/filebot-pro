package dev.davamu.filebotpro.cli;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.*;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.davamu.filebotpro.StandardRenameAction;

/**
 * Jobs of the API stay in the folders of the server, also if there are symbolic links
 */
public class AllowedFoldersTest {

	@TempDir
	Path folder;

	private Path media;
	private Path outside;
	private File movie;
	private AllowedFolders folders;

	@BeforeEach
	public void prepare() throws IOException {
		media = Files.createDirectories(folder.resolve("media"));
		outside = Files.createDirectories(folder.resolve("outside"));
		movie = Files.writeString(media.resolve("Movie.mkv"), "x").toFile();
		folders = new AllowedFolders(List.of(media.toFile()));
	}

	private static Path link(Path link, Path target) {
		try {
			return Files.createSymbolicLink(link, target);
		} catch (IOException | UnsupportedOperationException e) {
			assumeTrue(false, "symbolic links cannot be created here");
			return null;
		}
	}

	private static Path linkFolder(Path link, Path target) throws Exception {
		// Windows only lets administrators create symbolic links, but anyone can create a junction
		if (File.separatorChar == '\\') {
			assertEquals(0, new ProcessBuilder("cmd", "/c", "mklink", "/J", link.toString(), target.toString()).redirectErrorStream(true).start().waitFor());
			return link;
		}
		return link(link, target);
	}

	private void assertDestination(boolean allowed, String path) {
		File destination = new File(path);
		if (allowed) {
			folders.checkDestination(movie, destination);
		} else {
			assertThrows(CmdlineException.class, () -> folders.checkDestination(movie, destination), path);
		}
	}

	@Test
	public void paths() {
		folders.checkSource(movie);
		assertThrows(CmdlineException.class, () -> folders.checkSource(outside.toFile()));

		assertDestination(true, media.resolve("Movies/New/Movie.mkv").toString());
		assertDestination(false, outside.resolve("Movie.mkv").toString());
		assertDestination(false, media + "-2/Movie.mkv");
		assertDestination(false, media + "/../outside/Movie.mkv");
		// inside as a text, but not for the system if Movies is a link
		assertDestination(false, media + "/Movies/../Movie.mkv");
	}

	@Test
	public void anywhereWithoutFolders() {
		folders = new AllowedFolders(List.of());
		folders.checkSource(outside.toFile());
		assertDestination(true, outside.resolve("Movie.mkv").toString());
		assertTrue(folders.contains(outside.toFile()));
	}

	@Test
	public void linkedFoldersThatLeadOutside() throws Exception {
		File secret = Files.writeString(outside.resolve("secret.mkv"), "secret").toFile();
		Path linked = linkFolder(media.resolve("linked"), outside);

		assertDestination(false, linked.resolve("Movie.mkv").toString());
		assertDestination(false, linked.resolve("New/Movie.mkv").toString());
		assertThrows(CmdlineException.class, () -> folders.checkSource(linked.resolve(secret.getName()).toFile()));

		// unless the folder that they lead to is one of the folders
		folders = new AllowedFolders(List.of(media.toFile(), outside.toFile()));
		folders.checkSource(linked.resolve(secret.getName()).toFile());
		assertDestination(true, linked.resolve("New/Movie.mkv").toString());
	}

	@Test
	public void extrasInALinkedFolder() throws Exception {
		File source = Files.writeString(Files.createDirectories(media.resolve("Download/Movie")).resolve("Movie.mkv"), "x").toFile();
		Files.writeString(Files.createDirectories(source.getParentFile().toPath().resolve("Featurettes")).resolve("Making Of.mkv"), "x");
		Files.writeString(outside.resolve("Private.mkv"), "x");
		Files.createDirectories(outside.resolve("Empty"));
		linkFolder(source.getParentFile().toPath().resolve("Trailers"), outside);

		File destination = Files.writeString(Files.createDirectories(media.resolve("Movies/Movie")).resolve("Movie.mkv"), "x").toFile();
		assertTrue(source.delete());
		PostProcess.importExtras(Map.of(source, destination), StandardRenameAction.MOVE, folders);

		assertTrue(Files.exists(media.resolve("Movies/Movie/Featurettes/Making Of.mkv")));
		assertFalse(Files.exists(media.resolve("Movies/Movie/Trailers")));
		assertTrue(Files.exists(outside.resolve("Private.mkv")));
		assertTrue(Files.exists(outside.resolve("Empty")));
	}

	@Test
	public void linkedFilesThatLeadOutside() throws Exception {
		Path file = link(media.resolve("link.mkv"), Files.writeString(outside.resolve("secret.mkv"), "secret"));
		assertThrows(CmdlineException.class, () -> folders.checkSource(file.toFile()));
		Path broken = link(media.resolve("broken.mkv"), outside.resolve("missing.mkv"));
		assertThrows(CmdlineException.class, () -> folders.checkSource(broken.toFile()));

		folders = new AllowedFolders(List.of(media.toFile(), outside.toFile()));
		folders.checkSource(file.toFile());
	}

	@Test
	public void relativeLinksAreNotMoved() throws Exception {
		// it leads to media/Movie.mkv now, but outside of media if it is moved up
		Path deep = Files.createDirectories(media.resolve("a/b"));
		Path relative = link(deep.resolve("link.mkv"), Path.of("../../Movie.mkv"));
		assertThrows(CmdlineException.class, () -> folders.checkSource(relative.toFile()));

		folders.checkSource(link(deep.resolve("absolute.mkv"), movie.toPath()).toFile());
	}

	@Test
	public void folderThatIsALink() throws Exception {
		Path alias = linkFolder(folder.resolve("alias"), media);
		folders = new AllowedFolders(List.of(alias.toFile()));

		// as it is written, and as --output resolves it
		folders.checkSource(alias.resolve("Movie.mkv").toFile());
		folders.checkSource(movie);
		assertDestination(true, alias.resolve("Movies/Movie.mkv").toString());
		assertDestination(true, media.toRealPath().resolve("Movies/Movie.mkv").toString());
		assertDestination(false, outside.resolve("Movie.mkv").toString());
	}

}

package dev.davamu.filebotpro;

import static java.nio.file.StandardOpenOption.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.*;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileStore;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileAttributeView;
import java.nio.file.attribute.FileStoreAttributeView;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.sun.jna.Platform;

import dev.davamu.filebotpro.RenameService.RenameFailure;

/**
 * Whether there is enough space for the files that are copied, and why a file could not be renamed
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

	private RenameFailure rename(IOException error) {
		return assertThrows(RenameFailure.class, () -> RenameService.rename(new RenameAction() {

			@Override
			public File rename(File from, File to) throws Exception {
				throw error;
			}

			@Override
			public boolean canRevert() {
				return true;
			}
		}, folder.resolve("a.mkv").toFile(), new File("Movies/A.mkv")));
	}

	@Test
	public void noPermission() throws Exception {
		File file = Files.writeString(folder.resolve("a.mkv"), "x").toFile();
		assertEquals("No permission to rename this file: " + file, rename(new AccessDeniedException(file.getPath())).getMessage());
	}

	@Test
	public void foldersWithFilesInUse() throws Exception {
		File disc = Files.createDirectory(folder.resolve("a.mkv")).toFile();
		assertEquals("No permission to rename this folder, or one of its files is in use: " + disc, rename(new AccessDeniedException(disc.getPath())).getMessage());

		File taken = Files.createDirectories(folder.resolve("Movies/A.mkv")).toFile();
		assertEquals("There is a folder with this name: " + taken, rename(new AccessDeniedException(taken.getPath())).getMessage());
	}

	@Test
	public void fullDrivesAreNoReasonIfNothingIsCopied() throws Exception {
		// 8 TB on paper
		File file = folder.resolve("a.mkv").toFile();
		try (SeekableByteChannel out = Files.newByteChannel(file.toPath(), CREATE_NEW, WRITE, SPARSE)) {
			out.position((1L << 43) - 1);
			out.write(ByteBuffer.wrap(new byte[1]));
		} catch (IOException e) {
			assumeTrue(false, "no sparse files: " + e);
		}
		assumeFalse(Platform.isMac(), "copies share their data");
		assertEquals(1, new CopyPlan(StandardRenameAction.COPY, Map.of(file, new File("A.mkv"))).getShortages().size());
		for (StandardRenameAction action : List.of(StandardRenameAction.MOVE, StandardRenameAction.SYMLINK, StandardRenameAction.HARDLINK)) {
			assertEquals(List.of(), new CopyPlan(action, Map.of(file, new File("A.mkv"))).getShortages(), action.toString());
		}
	}

	private static FileStore store(String name, String type) {
		return new FileStore() {

			@Override
			public String name() {
				return name;
			}

			@Override
			public String type() {
				return type;
			}

			@Override
			public boolean isReadOnly() {
				return false;
			}

			@Override
			public long getTotalSpace() {
				return 0;
			}

			@Override
			public long getUsableSpace() {
				return 0;
			}

			@Override
			public long getUnallocatedSpace() {
				return 0;
			}

			@Override
			public boolean supportsFileAttributeView(Class<? extends FileAttributeView> type) {
				return false;
			}

			@Override
			public boolean supportsFileAttributeView(String name) {
				return false;
			}

			@Override
			public <V extends FileStoreAttributeView> V getFileStoreAttributeView(Class<V> type) {
				return null;
			}

			@Override
			public Object getAttribute(String attribute) {
				return null;
			}
		};
	}

	@Test
	public void subvolumesOfTheSameDrive() {
		assertTrue(CopyPlan.isShared(store("/dev/vg1/volume_1", "btrfs"), store("/dev/vg1/volume_1", "btrfs")));
		assertFalse(CopyPlan.isShared(store("/dev/vg1/volume_1", "btrfs"), store("/dev/vg2/volume_2", "btrfs")));
		assertFalse(CopyPlan.isShared(store("/dev/sda1", "ext4"), store("/dev/sda1", "ext4")));
		assertFalse(CopyPlan.isShared(null, null));
	}

	@Test
	public void otherErrorsStayAsTheyAre() throws Exception {
		Files.writeString(folder.resolve("a.mkv"), "x");
		FileSystemException error = new FileSystemException("a.mkv", "A.mkv", "The file is in use by another program");
		assertSame(error, assertThrows(IOException.class, () -> RenameService.rename((from, to) -> {
			throw error;
		}, folder.resolve("a.mkv").toFile(), new File("A.mkv"))));
	}

}

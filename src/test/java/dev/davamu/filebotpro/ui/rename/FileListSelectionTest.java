package dev.davamu.filebotpro.ui.rename;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.datatransfer.DataFlavor;
import java.io.File;
import java.util.List;

import org.junit.jupiter.api.Test;

import dev.davamu.filebotpro.ui.transfer.FileListSelection;

/**
 * Files copied in the Rename panel can be pasted as files (file manager) and as paths (text editor)
 */
public class FileListSelectionTest {

	@Test
	public void filesAndText() throws Exception {
		List<File> files = List.of(new File("a.mkv").getAbsoluteFile(), new File("b.mkv").getAbsoluteFile());
		FileListSelection selection = new FileListSelection(files);

		assertEquals(files, selection.getTransferData(DataFlavor.javaFileListFlavor));
		assertEquals(files.get(0).getPath() + System.lineSeparator() + files.get(1).getPath(), selection.getTransferData(DataFlavor.stringFlavor));
		assertTrue(selection.isDataFlavorSupported(DataFlavor.javaFileListFlavor));
		assertTrue(selection.isDataFlavorSupported(DataFlavor.stringFlavor));
	}

}

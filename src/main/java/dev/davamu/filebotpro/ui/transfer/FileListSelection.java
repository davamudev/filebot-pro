package dev.davamu.filebotpro.ui.transfer;

import static java.util.stream.Collectors.*;

import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Files for the clipboard: a file manager pastes the files themselves, and a text editor their paths (one per line)
 */
public class FileListSelection implements Transferable {

	private final List<File> files;
	private final FileTransferable fileList;

	public FileListSelection(Collection<File> files) {
		this.files = new ArrayList<File>(files);
		this.fileList = new FileTransferable(files);
	}

	@Override
	public DataFlavor[] getTransferDataFlavors() {
		return new DataFlavor[] { DataFlavor.javaFileListFlavor, FileTransferable.uriListFlavor, DataFlavor.stringFlavor };
	}

	@Override
	public boolean isDataFlavorSupported(DataFlavor flavor) {
		return DataFlavor.stringFlavor.equals(flavor) || fileList.isDataFlavorSupported(flavor);
	}

	@Override
	public Object getTransferData(DataFlavor flavor) throws UnsupportedFlavorException, IOException {
		if (DataFlavor.stringFlavor.equals(flavor)) {
			return files.stream().map(File::getPath).collect(joining(System.lineSeparator()));
		}
		return fileList.getTransferData(flavor);
	}

}

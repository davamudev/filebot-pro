package dev.davamu.filebotpro.cli;

import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.util.FileUtilities.*;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

import dev.davamu.filebotpro.archive.Archive;
import dev.davamu.filebotpro.archive.FileMapper;
import dev.davamu.filebotpro.vfs.FileInfo;

/**
 * Extracts archive entries while applying the conflict action to each entry on its own, so that existing files are only
 * replaced when the conflict action says so.
 */
public final class ExtractOperation {

	/**
	 * @param entries
	 *            archive entries mapped to their output paths by the given output mapper
	 * @return the files that hold the extracted entries, also if they have been extracted before ({@link ConflictAction#AUTO})
	 */
	public static List<File> extract(Archive archive, FileMapper outputMapper, Collection<FileInfo> entries, ConflictAction conflict) throws Exception {
		Set<FileInfo> extract = new LinkedHashSet<FileInfo>();
		Set<FileInfo> index = new LinkedHashSet<FileInfo>();
		List<File> unchanged = new ArrayList<File>();

		for (FileInfo entry : entries) {
			File target = entry.toFile();

			// entry names come from the archive: never touch files outside of the output folder (e.g. ../file), whatever the extractor
			if (!isInside(outputMapper.getOutputDir(), target)) {
				log.warning(format("Skipped [%s] because it is outside of the output folder", entry.getPath()));
				continue;
			}

			if (!target.exists()) {
				extract.add(entry);
				continue;
			}

			switch (conflict == null ? ConflictAction.SKIP : conflict) {
				case OVERRIDE:
					extract.add(entry);
					break;
				case AUTO:
					// same size means the entry has already been extracted, otherwise replace the (likely incomplete) file
					if (entry.getLength() == target.length()) {
						unchanged.add(target);
					} else {
						extract.add(entry);
					}
					break;
				case INDEX:
					index.add(entry);
					break;
				case FAIL:
					throw new CmdlineException(String.format("Failed to extract [%s] because [%s] already exists", entry.toFile().getName(), target));
				default:
					log.fine(format("Skipped [%s] because it already exists", target));
					break;
			}
		}

		if (extract.isEmpty() && index.isEmpty()) {
			log.finest("Skipped extracting files " + entries);
			return unchanged;
		}

		List<File> extractedFiles = new ArrayList<File>(unchanged);

		if (extract.size() > 0) {
			log.finest("Extracting files " + extract);
			Map<File, File> replaced = moveAside(extract);
			try {
				archive.extract(outputMapper.getOutputDir(), outputMapper.newPathFilter(extract));
			} catch (Throwable e) {
				restore(replaced);
				throw e;
			}
			for (File file : replaced.values()) {
				delete(file);
			}

			for (FileInfo it : extract) {
				extractedFiles.add(it.toFile());
			}
		}

		if (index.size() > 0) {
			extractedFiles.addAll(extractIndexed(archive, outputMapper, index));
		}

		return extractedFiles;
	}

	/**
	 * Files that are replaced are not written to, because they may be hard links to files in the library, and come back if the archive is damaged
	 */
	private static Map<File, File> moveAside(Collection<FileInfo> entries) throws IOException {
		Map<File, File> files = new LinkedHashMap<File, File>();
		for (FileInfo it : entries) {
			File file = it.toFile();
			if (file.isFile()) {
				File aside = new File(file.getParentFile(), file.getName() + ".filebot-old");
				for (int i = 1; aside.exists(); i++) {
					aside = new File(file.getParentFile(), file.getName() + ".filebot-old" + i);
				}
				Files.move(file.toPath(), aside.toPath());
				files.put(file, aside);
			}
		}
		return files;
	}

	private static void restore(Map<File, File> files) {
		files.forEach((file, aside) -> {
			try {
				Files.move(aside.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
			} catch (IOException e) {
				log.warning(format("Failed to restore [%s] from [%s]: %s", file, aside, e));
			}
		});
	}

	private static List<File> extractIndexed(Archive archive, FileMapper outputMapper, Collection<FileInfo> entries) throws Exception {
		// extract into a temporary folder next to the existing files and then move each file to the next available indexed name
		File outputDir = outputMapper.getOutputDir();
		File tempDir = Files.createTempDirectory(outputDir.toPath(), ".extract-").toFile();

		try {
			FileMapper tempMapper = new FileMapper(tempDir);
			Set<String> selection = new LinkedHashSet<String>();
			for (FileInfo it : entries) {
				selection.add(tempMapper.getOutputFile(relativeEntry(outputDir, it.toFile())).getPath());
			}

			log.finest("Extracting files " + entries);
			archive.extract(tempDir, tempMapper.newPathFilter(selection));

			List<File> extractedFiles = new ArrayList<File>();
			for (FileInfo it : entries) {
				File source = tempMapper.getOutputFile(relativeEntry(outputDir, it.toFile()));

				// only move files that the extraction itself created in the temporary folder
				if (!isInside(tempDir, source) || !source.isFile()) {
					log.warning(format("Skipped [%s] because it was not extracted", it.getPath()));
					continue;
				}

				File destination = nextAvailableIndexedName(it.toFile());

				log.fine(format("[INDEX] Extract [%s] to [%s]", it.toFile().getName(), destination));
				extractedFiles.add(moveRename(source, destination));
			}
			return extractedFiles;
		} finally {
			try {
				delete(tempDir);
			} catch (IOException e) {
				debug.warning(cause("Failed to delete temporary folder " + tempDir, e));
			}
		}
	}

	private static boolean isInside(File folder, File file) {
		Path root = folder.toPath().toAbsolutePath().normalize();
		Path path = file.toPath().toAbsolutePath().normalize();
		return path.startsWith(root) && !path.equals(root);
	}

	private static File relativeEntry(File outputDir, File target) {
		return outputDir.toPath().relativize(target.toPath()).toFile();
	}

	private static File nextAvailableIndexedName(File file) {
		File parent = file.getParentFile();
		String name = getName(file);
		String ext = getExtension(file);
		return IntStream.range(1, 1000).mapToObj(i -> new File(parent, ext == null ? name + '.' + i : name + '.' + i + '.' + ext)).filter(f -> !f.exists()).findFirst().orElseThrow(() -> {
			return new CmdlineException(String.format("Failed to extract [%s] because no indexed file name is available", file));
		});
	}

	private ExtractOperation() {
		throw new UnsupportedOperationException();
	}

}

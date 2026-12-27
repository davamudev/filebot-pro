package dev.davamu.filebotpro.ui.rename;

import static java.util.Arrays.*;
import static java.util.Collections.*;
import static java.util.stream.Collectors.*;
import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.MediaTypes.*;
import static dev.davamu.filebotpro.Settings.*;
import static dev.davamu.filebotpro.media.MediaDetection.*;
import static dev.davamu.filebotpro.media.XattrMetaInfo.*;
import static dev.davamu.filebotpro.util.ExceptionUtilities.*;
import static dev.davamu.filebotpro.util.FileUtilities.*;
import static dev.davamu.filebotpro.util.ui.SwingUI.*;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Insets;
import java.awt.SecondaryLoop;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.event.ActionEvent;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.AbstractList;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;
import java.util.function.ToLongFunction;
import java.util.logging.Level;
import java.util.stream.Stream;

import javax.swing.AbstractAction;
import javax.swing.JCheckBox;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;

import com.sun.jna.platform.win32.Ole32;
import com.sun.jna.platform.win32.WinNT.HRESULT;

import com.formdev.flatlaf.util.UIScale;

import dev.davamu.filebotpro.CacheManager;
import dev.davamu.filebotpro.CopyPlan;
import dev.davamu.filebotpro.CreatedFiles;
import dev.davamu.filebotpro.History;
import dev.davamu.filebotpro.HistorySpooler;
import dev.davamu.filebotpro.Language;
import dev.davamu.filebotpro.NativeRenameAction;
import dev.davamu.filebotpro.RecycleBin;
import dev.davamu.filebotpro.RenameService;
import dev.davamu.filebotpro.RenameService.RenameFailure;
import dev.davamu.filebotpro.ResourceManager;
import dev.davamu.filebotpro.StandardRenameAction;
import dev.davamu.filebotpro.UserFiles;
import dev.davamu.filebotpro.cli.CmdlineOperations;
import dev.davamu.filebotpro.cli.PostProcess;
import dev.davamu.filebotpro.cli.PostProcess.Feature;
import dev.davamu.filebotpro.platform.SystemNotification;
import dev.davamu.filebotpro.platform.mac.MacAppUtilities;
import dev.davamu.filebotpro.platform.windows.SessionEndHandler;
import dev.davamu.filebotpro.similarity.Match;
import dev.davamu.filebotpro.subtitle.SubtitleFormat;
import dev.davamu.filebotpro.subtitle.SubtitleNaming;
import dev.davamu.filebotpro.ui.NotificationHandler;
import dev.davamu.filebotpro.ui.WindowFit;
import dev.davamu.filebotpro.ui.i18n.Messages;
import dev.davamu.filebotpro.util.CopyProgress;
import dev.davamu.filebotpro.util.ui.ProgressMonitor;
import dev.davamu.filebotpro.util.ui.ProgressMonitor.ProgressWorker;

class RenameAction extends AbstractAction {

	private static final int COINIT_APARTMENTTHREADED = 0x2;
	private static final int COINIT_DISABLE_OLE1DDE = 0x4;

	public static final String RENAME_ACTION = "RENAME_ACTION";

	private final RenameModel model;

	/**
	 * @param files
	 *            original file and its new path
	 * @param extras
	 *            trailers and other extras that have gone along with them, which have never been in the list
	 */
	private record Batch(StandardRenameAction action, Map<File, File> files, Map<File, File> extras) {
	}

	// batches renamed in this window, most recent first
	private final Deque<Batch> undoStack = new ArrayDeque<Batch>();

	private Set<Feature> postProcessFeatures = EnumSet.noneOf(Feature.class);

	private List<Language> subtitleLanguages = emptyList();

	public RenameAction(RenameModel model) {
		this.model = model;
		resetValues();
	}

	/**
	 * @param features
	 *            post-processing features that are applied to the renamed files
	 */
	public void setPostProcessFeatures(Set<Feature> features) {
		postProcessFeatures = features.isEmpty() ? EnumSet.noneOf(Feature.class) : EnumSet.copyOf(features);
	}

	/**
	 * @param languages
	 *            languages of the subtitles that are downloaded for the renamed videos, or empty for none
	 */
	public void setSubtitleLanguages(List<Language> languages) {
		subtitleLanguages = List.copyOf(languages);
	}

	/**
	 * @param name
	 *            action of an earlier session
	 * @return the action, or Move if there is no such action on this system (e.g. preferences that come from another computer)
	 */
	static StandardRenameAction getRememberedAction(String name) {
		return Stream.of(Preset.getSupportedActions()).filter(action -> action.name().equals(name)).findFirst().orElse(StandardRenameAction.MOVE);
	}

	public void resetValues() {
		putValue(RENAME_ACTION, StandardRenameAction.MOVE);
		putValue(NAME, "Rename");
		putValue(SMALL_ICON, ResourceManager.getIcon("action.rename"));
	}

	@Override
	public void actionPerformed(ActionEvent evt) {
		if (model.names().isEmpty() || model.files().isEmpty()) {
			log.info("Nothing to rename. New Names is empty. Please <Fetch Data> first.");
			return;
		}

		Window window = getWindow(evt.getSource());
		withWaitCursor(window, () -> {
			// flush all memory caches to disk (before starting any long running file system operations that might be cancelled by the user)
			CacheManager.getInstance().flushAll();

			// prepare rename map (abort and notify the user if background computation is still in progress)
			Map<File, File> renameMap = null;
			Set<File> replace = new HashSet<File>();
			try {
				renameMap = removeMissingFiles(model.getRenameMap());
				if (renameMap.isEmpty()) {
					return;
				}
				renameMap = validate(renameMap, replace, window);
			} catch (Exception e) {
				log.log(Level.WARNING, e::getMessage);
			}

			if (renameMap == null || renameMap.isEmpty()) {
				return;
			}

			List<Match<Object, File>> matches = new ArrayList<Match<Object, File>>(model.matches());
			StandardRenameAction action = (StandardRenameAction) getValue(RENAME_ACTION);

			// dry run: show what would happen and leave the files and the lists as they are
			if (action == StandardRenameAction.TEST) {
				showTestResult(window, renameMap);
				return;
			}

			CopyPlan plan = getCopyPlan(action, renameMap);
			if (plan == null || !confirmSpace(window, plan.getShortages())) {
				return;
			}

			// start processing
			Map<File, File> renameLog = new LinkedHashMap<File, File>();
			long startTime = System.currentTimeMillis();

			boolean cancelled = false, failed = false;

			// Windows: ask the user to wait before logging off or shutting down until all files are renamed
			boolean nativeShell = useNativeShell() && NativeRenameAction.isSupported(action);
			Set<File> folders = new LinkedHashSet<File>();
			if (nativeShell) {
				renameMap.forEach((from, to) -> folders.addAll(CreatedFiles.getMissingFolders(resolve(from, to))));
			}
			try (SessionEndHandler.Block shutdownBlock = SessionEndHandler.block("Renaming files")) {
				if (nativeShell) {
					// the Windows shell shows its own progress dialog: run it on a COM thread and keep the EDT repainting until it is done
					NativeRenameWorker worker = new NativeRenameWorker(renameMap, renameLog, replace, NativeRenameAction.valueOf(action.name()));
					callOnComThread(worker);
				} else {
					// call and wait
					StandardRenameWorker worker = new StandardRenameWorker(renameMap, renameLog, replace, action, plan);
					String message = String.format("%s %d %s. This may take a while.", action.getDisplayVerb(), renameMap.size(), renameMap.size() == 1 ? "file" : "files");
					ProgressMonitor.runTask(action.getDisplayName(), message, worker).get();
				}
			} catch (CancellationException e) {
				// the file that is being copied right now is given up, but any other operation is completed
				ProgressMonitor.awaitRunningTasks(60_000);
				cancelled = true;
			} catch (Throwable e) {
				RenameFailure failure = findCause(e, RenameFailure.class);
				log.log(Level.SEVERE, e, failure != null ? failure::getMessage : cause(getRootCause(e)));
				failed = true;
			}

			if (failed && renameLog.size() > 0) {
				log.warning(String.format("%d of %d %s renamed. The others are still in the list.", renameLog.size(), renameMap.size(), renameMap.size() == 1 ? "file" : "files"));
			}
			if (cancelled) {
				log.warning(String.format("Cancelled: %d of %d %s renamed. The others are still in the list.", renameLog.size(), renameMap.size(), renameMap.size() == 1 ? "file" : "files"));
			}

			// abort if nothing happened
			if (renameLog.isEmpty()) {
				return;
			}

			if (!cancelled && !failed) {
				log.info(String.format("%d files renamed.", renameLog.size()));
			}

			// remember the batch for undo
			Batch batch = new Batch(action, new LinkedHashMap<File, File>(), new LinkedHashMap<File, File>());
			renameLog.forEach((from, to) -> {
				File destination = resolve(from, to);
				if (!equalsCaseSensitive(from, destination)) {
					batch.files().put(from, destination);
				}
			});
			if (batch.files().size() > 0 && action.canRevert()) {
				undoStack.push(batch);
			}

			// remove renamed matches
			renameLog.forEach((from, to) -> {
				model.matches().remove(model.files().indexOf(from));
			});

			// history, xattr and folder cleanup may take a while (e.g. many files on a network share)
			Map<File, File> mapping = renameMap;
			ProgressWorker<Void> postProcess = (message, progress, stop) -> {
				message.accept("Saving rename history");
				if (nativeShell) {
					// the Windows shell renames all files in one call, the standard worker has added each file to the history already
					History.Sequence sequence = HistorySpooler.getInstance().append(null, renameLog.entrySet());
					if (sequence != null) {
						HistorySpooler.getInstance().appendFolders(sequence, folders);
					}
				}
				HistorySpooler.getInstance().commit();

				// in-memory xattr metadata of both paths is outdated now
				renameLog.forEach((from, to) -> xattr.invalidate(from, resolve(from, to)));

				// store xattr
				storeMetaInfo(mapping, matches, message, progress, stop);

				// before the folders are deleted that they leave empty
				if (postProcessFeatures.contains(Feature.extras) && !stop.get()) {
					message.accept("Moving extras");
					progress.accept(0L, 0L);
					Map<File, File> videos = new LinkedHashMap<File, File>();
					renameLog.forEach((from, to) -> videos.put(from, resolve(from, to)));
					batch.extras().putAll(NotificationHandler.quiet(() -> PostProcess.importExtras(videos, action)));
					HistorySpooler.getInstance().commit();
				}

				// delete empty folders
				if (action == StandardRenameAction.MOVE && !stop.get()) {
					message.accept("Deleting empty folders");
					progress.accept(0L, 0L);
					deleteEmptyFolders(renameLog);
				}
				return null;
			};

			try {
				ProgressMonitor.runTask(action.getDisplayName(), "Saving history and metadata", postProcess).get();
				if (cancelled) {
					return;
				}

				// artwork, NFO files, ... (need the metadata that has just been stored)
				applyPostProcessFeatures(renameLog);

				// after subtitles inside mkv files have been saved, so that only missing ones are downloaded
				downloadSubtitles(renameLog);

				// what has been added to the files belongs to the rename
				HistorySpooler.getInstance().commit();
			} catch (CancellationException e) {
				debug.finest(e::toString);
			} catch (Throwable e) {
				log.log(Level.WARNING, e, cause(getRootCause(e)));
			}

			// a long batch is done: tell the user if they are working in another application by now
			SystemNotification.taskFinished(window, String.format("%d %s renamed.", renameLog.size(), renameLog.size() == 1 ? "file" : "files"), startTime);
		});
	}

	/**
	 * @return what has to be copied to another drive, or null if the user does not want to wait for it
	 */
	private static CopyPlan getCopyPlan(StandardRenameAction action, Map<File, File> renameMap) {
		try {
			return ProgressMonitor.runTask(action.getDisplayName(), "Checking the free space", (message, progress, cancelled) -> new CopyPlan(action, renameMap)).get();
		} catch (CancellationException e) {
			return null;
		} catch (Exception e) {
			debug.log(Level.WARNING, e, e::toString);
			return new CopyPlan(action, emptyMap());
		}
	}

	private static boolean confirmSpace(Window window, List<CopyPlan.Shortage> shortages) {
		if (shortages.isEmpty()) {
			return true;
		}
		String message = shortages.stream().map(it -> Messages.tr(it.toString())).collect(joining("\n"));
		Object[] options = { Messages.tr("Continue Anyway"), Messages.tr("Cancel") };
		return JOptionPane.showOptionDialog(window, message, "Not Enough Space", JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, options, options[1]) == 0;
	}

	private void applyPostProcessFeatures(Map<File, File> renameLog) throws Exception {
		Set<Feature> features = EnumSet.copyOf(postProcessFeatures);
		features.remove(Feature.extras);
		if (features.isEmpty()) {
			return;
		}

		// artwork and NFO files are made from the match that is stored on each file
		if (!useExtendedFileAttributes() && features.stream().anyMatch(Feature::needsMetadata)) {
			log.warning("Matches are not stored on files (-DuseExtendedFileAttributes=false), so some actions after renaming do nothing.");
		}

		List<File> files = renameLog.entrySet().stream().map(it -> resolve(it.getKey(), it.getValue())).collect(toList());
		ProgressMonitor.runTask("Apply", String.format("Apply %s to %d files", features, files.size()), (message, progress, cancelled) -> {
			PostProcess.apply(files, features, message, progress, cancelled);
			return null;
		}).get();
		log.info(String.format("Applied %s to %d files", features, files.size()));
	}

	private void downloadSubtitles(Map<File, File> renameLog) throws Exception {
		List<Language> languages = subtitleLanguages;
		if (languages.isEmpty()) {
			return;
		}

		// as plain File objects, since FastFile objects remember the state before the rename
		List<File> videos = renameLog.entrySet().stream().map(it -> new File(resolve(it.getKey(), it.getValue()).getPath())).filter(VIDEO_FILES::accept).collect(toList());
		if (videos.isEmpty()) {
			return;
		}

		SubtitleFormat format = postProcessFeatures.contains(Feature.srt) ? SubtitleFormat.SubRip : null;
		int count = ProgressMonitor.runTask("Download", String.format("Download subtitles for %d videos", videos.size()), (message, progress, cancelled) -> {
			CmdlineOperations operations = new CmdlineOperations();
			int downloads = 0;
			for (int i = 0; i < videos.size() && !cancelled.get(); i++) {
				File video = videos.get(i);
				message.accept(String.format("%d of %d · %s", i + 1, videos.size(), video.getName()));
				progress.accept((long) i, (long) videos.size());
				for (Language language : languages) {
					if (cancelled.get()) {
						break;
					}
					try {
						downloads += operations.getMissingSubtitles(List.of(video), null, language, format, null, SubtitleNaming.MATCH_VIDEO_ADD_LANGUAGE_TAG, false).size();
					} catch (Exception e) {
						log.log(Level.WARNING, e, cause(getRootCause(e)));
					}
				}
			}
			return downloads;
		}).get();
		log.info(String.format("Subtitles downloaded: %d", count));
	}

	private void showTestResult(Window window, Map<File, File> renameMap) {
		List<String[]> rows = new ArrayList<String[]>();
		renameMap.forEach((from, to) -> {
			File destination = resolve(from, to);
			if (!equalsCaseSensitive(from, destination)) {
				rows.add(new String[] { from.getPath(), destination.getPath() });
			}
		});

		if (rows.isEmpty()) {
			log.info("Test: all files already have their new name.");
			return;
		}

		JTable table = new JTable(new DefaultTableModel(rows.toArray(new String[0][]), new String[] { "Original File", "New Path" }) {

			@Override
			public boolean isCellEditable(int row, int column) {
				return false;
			}
		});
		table.setFillsViewportHeight(true);
		table.setDefaultRenderer(Object.class, new PathRenderer());

		JScrollPane scrollPane = new JScrollPane(table);
		scrollPane.setPreferredSize(new Dimension(WindowFit.scale(900, 420).width, Math.min(UIScale.scale(420), UIScale.scale(60) + rows.size() * table.getRowHeight())));

		String message = String.format("%d of %d %s would be renamed. Nothing has been changed.", rows.size(), renameMap.size(), renameMap.size() == 1 ? "file" : "files");
		// the table takes the space if the window is made larger
		JPanel content = new JPanel(new BorderLayout(0, UIScale.scale(8)));
		content.add(new JLabel(message), BorderLayout.NORTH);
		content.add(scrollPane, BorderLayout.CENTER);

		JDialog dialog = new JOptionPane(content, JOptionPane.PLAIN_MESSAGE).createDialog(window, "Test");
		dialog.setResizable(true);
		dialog.setVisible(true);
		dialog.dispose();
	}

	/**
	 * Paths that are too long for their column leave out the first folders and not the file name, and the tooltip has the whole path
	 */
	static class PathRenderer extends DefaultTableCellRenderer {

		@Override
		public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
			super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);

			String path = String.valueOf(value);
			Insets insets = getInsets();
			int width = table.getColumnModel().getColumn(column).getWidth() - table.getColumnModel().getColumnMargin() - insets.left - insets.right;

			setText(shorten(path, width, getFontMetrics(getFont())::stringWidth));
			setToolTipText(path);
			return this;
		}

		static String shorten(String path, int width, ToIntFunction<String> measure) {
			String text = path;
			int start = 0;
			while (measure.applyAsInt(text) > width) {
				int next = path.indexOf(File.separatorChar, start + 1);
				if (next < 0) {
					break; // the file name alone does not fit either
				}
				start = next;
				text = "…" + path.substring(start);
			}
			return text;
		}
	}

	/**
	 * Revert the most recent batch that has been renamed with this action (e.g. via Ctrl+Z) and put the files back into the list
	 */
	public void undo(Window window) {
		Batch batch = undoStack.peek();
		if (batch == null) {
			log.info("Nothing to undo.");
			return;
		}

		Map<File, File> renamed = new LinkedHashMap<File, File>(batch.files());
		renamed.putAll(batch.extras());

		int size = renamed.size();
		String message = String.format("Revert the last rename of %d %s?", size, size == 1 ? "file" : "files");
		JCheckBox removeCreated = createRemoveOption(window, renamed.entrySet().stream().collect(toMap(Entry::getValue, Entry::getKey, (a, b) -> a)));
		if (JOptionPane.showConfirmDialog(window, removeCreated == null ? message : new Object[] { message, removeCreated }, "Undo", JOptionPane.OK_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE) != JOptionPane.OK_OPTION) {
			return;
		}
		undoStack.pop();

		List<File> reverted = new ArrayList<File>();
		withWaitCursor(window, () -> {
			Map<File, File> revertMap = new LinkedHashMap<File, File>();
			Set<File> replaced = getReplacedPaths(renamed.entrySet());
			renamed.forEach((original, current) -> {
				try {
					if (replaced.contains(current)) {
						throw new IOException("Another file has been renamed to this path since");
					}
					reverted.add(revert(batch.action(), current, original));
					revertMap.put(current, original);
				} catch (Exception e) {
					log.log(Level.WARNING, String.format("Failed to revert %s: %s", current.getName(), e.getMessage()), e);
				}
			});
			removeCreatedFiles(revertMap, removeCreated == null || removeCreated.isSelected());
		});

		// the original files are back, ready to be matched again
		List<File> files = new ArrayList<File>(reverted);
		files.removeAll(batch.extras().keySet());
		files.removeAll(model.files());
		model.files().addAll(files);

		if (reverted.size() == size) {
			log.info(String.format("%d %s reverted.", size, size == 1 ? "file" : "files"));
		} else {
			log.warning(String.format("%d of %d files reverted.", reverted.size(), size));
		}
	}

	/**
	 * @param revertMap
	 *            new path and original path of the files that are about to be reverted
	 * @return the choice to remove what has been made for them as well, or null if there is nothing
	 */
	static JCheckBox createRemoveOption(Window window, Map<File, File> revertMap) {
		List<File> files = new ArrayList<File>();
		withWaitCursor(window, () -> files.addAll(CreatedFiles.find(HistorySpooler.getInstance().getCompleteHistory(), revertMap)));
		if (files.isEmpty()) {
			return null;
		}

		JCheckBox option = new JCheckBox(String.format("Also remove %d added %s (artwork, NFO, subtitles)", files.size(), files.size() == 1 ? "file" : "files"), true);
		option.setToolTipText(files.stream().limit(20).map(f -> escapeHTML(f.getPath())).collect(joining("<br>", "<html>", files.size() > 20 ? "<br>…</html>" : "</html>")));
		return option;
	}

	/**
	 * @return paths that have another file by now, e.g. because a watched folder has replaced it with a better version
	 */
	static Set<File> getReplacedPaths(Collection<Entry<File, File>> revertList) {
		try {
			return HistorySpooler.getInstance().getCompleteHistory().getReplacedPaths(revertList);
		} catch (IOException e) {
			log.log(Level.WARNING, e, e::getMessage);
			return emptySet();
		}
	}

	/**
	 * @param files
	 *            false to leave the artwork, NFO files and subtitles alone, and also the folders that they are in
	 */
	static void removeCreatedFiles(Map<File, File> revertMap, boolean files) {
		if (!files || revertMap.isEmpty()) {
			return;
		}
		try {
			CreatedFiles.remove(HistorySpooler.getInstance().getCompleteHistory(), revertMap, RecycleBin.getDefault());
		} catch (IOException e) {
			log.log(Level.WARNING, e, e::getMessage);
		}
	}

	static File revert(StandardRenameAction action, File current, File original) throws Exception {
		if (isMissing(current)) {
			throw new IOException("File no longer exists");
		}

		// a moved file leaves its original path free: never touch a file that has taken that path since (other than the file itself, if only the case of the name has changed)
		if ((action == StandardRenameAction.MOVE || action == StandardRenameAction.KEEPLINK) && !isMissing(original)) {
			if (action == StandardRenameAction.KEEPLINK && Files.isSymbolicLink(original.toPath())) {
				// the symlink that was left behind is replaced by the file
			} else if (Files.isSameFile(current.toPath(), original.toPath())) {
				File file = moveRename(current, original);
				xattr.invalidate(current, file);
				xattr.clear(file);
				return file;
			} else {
				throw new IOException("Original path is taken by another file");
			}
		}

		// a copy may have been changed since, e.g. by the tags that are written after renaming
		if ((action == StandardRenameAction.COPY || action == StandardRenameAction.DUPLICATE || action == StandardRenameAction.CLONE) && current.isFile() && original.isFile() && !isSameEntry(current, original)) {
			UserFiles.trash(current);
			xattr.invalidate(current);
			return original;
		}

		File file = StandardRenameAction.revert(current, original);

		// the stored match belongs to the new name
		xattr.invalidate(current, file);
		if (isMissing(current)) {
			xattr.clear(file);
		}
		return file;
	}

	private static void storeMetaInfo(Map<File, File> renameMap, List<Match<Object, File>> matches, Consumer<String> message, BiConsumer<Long, Long> progress, Supplier<Boolean> cancelled) {
		long done = 0;

		// write metadata into xattr if xattr is enabled
		for (Match<Object, File> match : matches) {
			if (cancelled.get()) {
				return;
			}
			progress.accept(done++, (long) matches.size());

			File file = match.getCandidate();
			Object info = match.getValue();
			File destination = renameMap.get(file);
			if (info != null && destination != null) {
				destination = resolve(file, destination);
				if (destination.isFile()) {
					message.accept(String.format("%d of %d · %s", done, matches.size(), destination.getName()));
					String original = file.getName();
					debug.finest(format("Store xattr: [%s, %s] => %s", info, original, destination));
					xattr.setMetaInfo(destination, info, original);
				}
			}
		}
	}

	private void deleteEmptyFolders(Map<File, File> renameMap) {
		// collect empty folders and files in reverse order
		Set<File> deleteFiles = new TreeSet<File>();

		// a preset takes the next files from the same folder, also if all of them have been moved to its output folder
		Set<File> inputFolders = Preset.getStoredPresets().values().stream().filter(Objects::nonNull).map(Preset::getInputFolder).filter(Objects::nonNull).collect(toSet());

		renameMap.forEach((s, d) -> {
			File sourceFolder = s.getParentFile();
			File destinationFolder = resolve(s, d).getParentFile();

			// destination folder is the source, or is inside the source folder
			if (d.getParentFile() == null || destinationFolder.getPath().startsWith(sourceFolder.getPath())) {
				return;
			}

			try {
				// guess affected folder depth
				int tailSize = listStructurePathTail(d.getParentFile()).size();

				for (int i = 0; i < tailSize && !isStructureRoot(sourceFolder) && !inputFolders.contains(sourceFolder); sourceFolder = sourceFolder.getParentFile(), i++) {
					File[] children = sourceFolder.listFiles();
					if (children == null || !stream(children).allMatch(f -> deleteFiles.contains(f) || isThumbnailStore(f))) {
						return;
					}

					stream(children).forEach(deleteFiles::add);
					deleteFiles.add(sourceFolder);
				}
			} catch (Exception e) {
				debug.warning(e::toString);
			}
		});

		// use system trash to delete left-behind empty folders / hidden files
		try {
			for (File file : deleteFiles) {
				if (file.exists()) {
					UserFiles.trash(file);
				}
			}
		} catch (Throwable e) {
			debug.log(Level.WARNING, e, e::getMessage);
		}
	}

	/**
	 * Files that have been moved, renamed or deleted by another program since they were loaded can't be renamed anymore,
	 * so they are removed from the rename map and from the list instead of failing the whole batch.
	 */
	private Map<File, File> removeMissingFiles(Map<File, File> renameMap) {
		List<File> missing = renameMap.keySet().stream().filter(RenameAction::isMissing).collect(toList());
		if (missing.isEmpty()) {
			return renameMap;
		}

		missing.forEach(f -> {
			renameMap.remove(f);
			model.matches().remove(model.files().indexOf(f));
		});

		boolean single = missing.size() == 1;
		String names = missing.stream().limit(5).map(File::getName).collect(joining(", ")) + (missing.size() > 5 ? ", …" : "");
		log.warning(String.format("%d %s no longer %s and %s been removed from the list: %s", missing.size(), single ? "file" : "files", single ? "exists" : "exist", single ? "has" : "have", names));
		return renameMap;
	}

	private static boolean isMissing(File file) {
		// broken symlinks still exist
		return RenameService.isMissing(file);
	}

	private Map<File, File> validate(Map<File, File> renameMap, Set<File> replace, Window parent) {
		// rename map values as modifiable list
		List<File> destinationPathView = new AbstractList<File>() {

			private File[] keyIndex = renameMap.keySet().toArray(new File[0]);

			@Override
			public File get(int i) {
				return renameMap.get(keyIndex[i]);
			}

			@Override
			public File set(int i, File value) {
				return renameMap.put(keyIndex[i], value);
			}

			@Override
			public int size() {
				return keyIndex.length;
			}
		};

		if (ValidateDialog.validate(parent, destinationPathView)) {

			Set<File> replaced = ConflictDialog.check(parent, renameMap);
			if (replaced != null) {
				replace.addAll(replaced);
				return renameMap;
			}
		}

		// return empty list if validation was cancelled
		return emptyMap();
	}

	/**
	 * @param replace
	 *            existing files that the user wants to replace
	 * @return the existing file, which is put aside until the new one is in its place, or null if there is none
	 */
	private static RecycleBin.Aside putAside(File source, File destination, Set<File> replace, RecycleBin recycleBin) throws IOException {
		return replace.contains(destination) && !isMissing(destination) && !isSameFile(source, destination) ? recycleBin.putAside(destination) : null;
	}

	protected static class StandardRenameWorker implements ProgressWorker<Map<File, File>> {

		private Map<File, File> renameMap;
		private Map<File, File> renameLog;
		private Set<File> replace;

		private StandardRenameAction action;
		private CopyPlan plan;

		public StandardRenameWorker(Map<File, File> renameMap, Map<File, File> renameLog, Set<File> replace, StandardRenameAction action, CopyPlan plan) {
			this.plan = plan;
			this.renameMap = renameMap;
			this.renameLog = renameLog;
			this.replace = replace;
			this.action = action;
		}

		@Override
		public Map<File, File> call(Consumer<String> message, BiConsumer<Long, Long> progress, Supplier<Boolean> cancelled) throws Exception {
			// copying takes time proportional to the file size, everything else takes about the same time for each file
			ToLongFunction<File> work = f -> Math.max(plan.getSize(f), 1);

			long total = renameMap.keySet().stream().mapToLong(work).sum();
			long done = 0;
			int count = 0;
			History.Sequence historySequence = null;
			RecycleBin recycleBin = RecycleBin.getDefault();

			for (Entry<File, File> mapping : renameMap.entrySet()) {
				if (cancelled.get()) {
					return renameLog;
				}

				message.accept(String.format("%d of %d · %s", ++count, renameMap.size(), mapping.getKey().getName()));
				progress.accept(done, total);

				// rename file, throw exception on failure
				File source = mapping.getKey();
				File destination = resolve(mapping.getKey(), mapping.getValue());
				long size = work.applyAsLong(source);

				// skip files that have disappeared while renaming the previous ones
				if (isMissing(source)) {
					log.warning(message("File no longer exists", source));
					done += size;
					continue;
				}

				if (!equalsCaseSensitive(source, destination)) {
					RecycleBin.Aside replaced = putAside(source, destination, replace, recycleBin);
					List<File> folders = CreatedFiles.getMissingFolders(destination);
					File renamed = null;
					try {
						long start = done;
						renamed = CopyProgress.track(copied -> progress.accept(start + Math.min(copied, size), total), () -> RenameService.rename(action, source, destination));
					} finally {
						if (replaced != null && renamed == null) {
							replaced.restore();
						}
					}
					if (renamed == null) {
						done += size;
						continue;
					}
					if (replaced != null) {
						replaced.discard(true);
					}

					// add to the history right away, so that nothing is lost if the application is killed during a long batch
					historySequence = RenameService.appendHistory(action, historySequence, source, renamed, folders);
				}

				// remember successfully renamed matches for history entry and possible revert
				renameLog.put(mapping.getKey(), mapping.getValue());

				done += size;
				progress.accept(done, total);
			}

			return renameLog;
		}
	}

	private static void callOnComThread(NativeRenameWorker worker) throws Exception {
		AtomicReference<Exception> error = new AtomicReference<Exception>();

		SecondaryLoop loop = Toolkit.getDefaultToolkit().getSystemEventQueue().createSecondaryLoop();
		Thread thread = new Thread(() -> {
			HRESULT init = Ole32.INSTANCE.CoInitializeEx(null, COINIT_APARTMENTTHREADED | COINIT_DISABLE_OLE1DDE);
			try {
				worker.call(null, null, null);
			} catch (Exception e) {
				error.set(e);
			} finally {
				if (init.intValue() >= 0) {
					Ole32.INSTANCE.CoUninitialize();
				}
				loop.exit();
			}
		}, "NativeRename");
		thread.setDaemon(true);
		thread.start();

		if (!loop.enter()) {
			thread.join();
		}

		if (error.get() != null) {
			throw error.get();
		}
	}

	protected static class NativeRenameWorker implements ProgressWorker<Map<File, File>> {

		private Map<File, File> renameMap;
		private Map<File, File> renameLog;
		private Set<File> replace;

		private NativeRenameAction action;

		public NativeRenameWorker(Map<File, File> renameMap, Map<File, File> renameLog, Set<File> replace, NativeRenameAction action) {
			this.renameMap = renameMap;
			this.renameLog = renameLog;
			this.replace = replace;
			this.action = action;
		}

		@Override
		public Map<File, File> call(Consumer<String> message, BiConsumer<Long, Long> progress, Supplier<Boolean> cancelled) throws Exception {
			// prepare delta, ignore files already named as desired
			Map<File, File> renamePlan = new LinkedHashMap<File, File>();

			renameMap.forEach((from, to) -> {
				// resolve relative paths
				to = resolve(from, to);

				if (!equalsCaseSensitive(from, to)) {
					renamePlan.put(from, to);
				}
			});

			// call native shell move/copy
			RecycleBin recycleBin = RecycleBin.getDefault();
			Map<File, RecycleBin.Aside> replaced = new LinkedHashMap<File, RecycleBin.Aside>();
			try {
				for (Entry<File, File> it : renamePlan.entrySet()) {
					RecycleBin.Aside aside = putAside(it.getKey(), it.getValue(), replace, recycleBin);
					if (aside != null) {
						replaced.put(it.getValue(), aside);
					}
				}
				action.rename(renamePlan);
			} catch (CancellationException e) {
				debug.finest(e::getMessage);
			} finally {
				replaced.forEach((destination, aside) -> {
					if (isMissing(destination)) {
						aside.restore();
					} else {
						aside.discard(true);
					}
				});
			}

			// confirm results
			renameMap.forEach((from, to) -> {
				// resolve relative paths
				if (resolve(from, to).exists()) {
					renameLog.put(from, to);
				}
			});

			return renameLog;
		}

	}

}

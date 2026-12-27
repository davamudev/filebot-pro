package dev.davamu.filebotpro.ui.rename;

import static java.util.Collections.*;
import static java.util.stream.Collectors.*;
import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.MediaTypes.*;
import static dev.davamu.filebotpro.ui.ThemeSupport.*;
import static dev.davamu.filebotpro.util.FileUtilities.*;
import static dev.davamu.filebotpro.util.ui.SwingUI.*;

import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Insets;
import java.awt.Window;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.stream.Stream;

import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JScrollPane;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.border.CompoundBorder;

import ca.odell.glazedlists.BasicEventList;
import ca.odell.glazedlists.EventList;
import ca.odell.glazedlists.swing.DefaultEventListModel;
import com.formdev.flatlaf.util.UIScale;
import dev.davamu.filebotpro.RecycleBin;
import dev.davamu.filebotpro.ResourceManager;
import dev.davamu.filebotpro.UserFiles;
import dev.davamu.filebotpro.format.MediaBindingBean;
import dev.davamu.filebotpro.media.VideoQuality;
import dev.davamu.filebotpro.ui.WindowFit;
import dev.davamu.filebotpro.ui.i18n.Messages;
import dev.davamu.filebotpro.util.ui.DashedSeparator;
import dev.davamu.filebotpro.util.ui.DefaultFancyListCellRenderer;
import net.miginfocom.swing.MigLayout;

class ConflictDialog extends JDialog {

	// a click there ticks the row
	private static final int BOX_WIDTH = 32;

	private EventList<Conflict> model = new BasicEventList<Conflict>();
	private boolean cancel = true;

	// existing files that the user wants to replace
	private final Set<File> replaced = new LinkedHashSet<File>();

	private final int fileCount;
	private final JLabel replaceLabel = new JLabel();
	private final JLabel summaryLabel = new JLabel();
	private final JButton continueButton;
	private final JButton overrideButton;
	private final JButton betterButton;

	private final JList<Conflict> list;

	// the quality of the files takes a while to read, e.g. on a network drive
	private final ExecutorService comparison = Executors.newSingleThreadExecutor(r -> {
		Thread thread = new Thread(r, "ConflictDialog-comparison");
		thread.setDaemon(true);
		return thread;
	});
	private int remaining = 0;

	public ConflictDialog(Window owner, List<Conflict> conflicts, int fileCount) {
		super(owner, "Conflicts", ModalityType.DOCUMENT_MODAL);
		this.fileCount = fileCount;
		model.addAll(conflicts);

		list = new JList<Conflict>(new DefaultEventListModel<Conflict>(model)) {

			@Override
			public boolean getScrollableTracksViewportWidth() {
				// wrap the conflict details to the window width instead of scrolling horizontally
				return true;
			}
		};
		list.setCellRenderer(new ConflictCellRenderer());
		list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
		list.setVisibleRowCount(Math.min(conflicts.size(), 4));

		// cell heights depend on the list width, so recompute them whenever the width changes
		list.addComponentListener(new ComponentAdapter() {

			private int width = -1;

			@Override
			public void componentResized(ComponentEvent evt) {
				if (list.getWidth() != width) {
					width = list.getWidth();
					list.setFixedCellHeight(0);
					list.setFixedCellHeight(-1);
				}
			}
		});

		// force white background (e.g. GTK LaF default table background is gray)
		setBackground(getPanelBackground());

		JComponent c = (JComponent) getContentPane();
		c.setLayout(new MigLayout("insets dialog, nogrid, fill", "", "[fill][pref!][pref!]"));

		c.add(new JScrollPane(list, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER), "grow, wrap");
		replaceLabel.setVisible(false);
		summaryLabel.setForeground(getSecondaryForeground());
		c.add(replaceLabel, "hidemode 3");
		c.add(summaryLabel, "growx, wrap");
		c.add(newButton("Cancel", ResourceManager.getIcon("dialog.cancel"), this::cancel), "tag left");
		continueButton = accent(newButton("Continue", ResourceManager.getIcon("dialog.continue"), this::ok));
		continueButton.setToolTipText("Keep the current names of the conflicting files and rename all other files");
		c.add(continueButton, "tag ok");

		betterButton = newButton("Replace If Better", ResourceManager.getIcon("action.better"), evt -> replaceIfBetter());
		betterButton.setToolTipText("Tick the files that are better than the existing ones: more pixels and bits, a repack of about the same quality, or else a larger file");
		betterButton.setVisible(conflicts.stream().anyMatch(it -> it.override));
		betterButton.setEnabled(false);
		c.add(betterButton, "tag back, hidemode 3");

		overrideButton = newButton("Override", ResourceManager.getIcon("dialog.continue.invalid"), this::override);
		overrideButton.setToolTipText(getOverrideDescription());
		overrideButton.setEnabled(conflicts.stream().anyMatch(it -> it.override));
		overrideButton.addActionListener(evt -> overrideButton.setEnabled(false));
		c.add(overrideButton, "tag next");
		updateSummary();

		installAction(c, KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), newAction("Cancel", this::cancel));

		installAction(list, KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0), newAction("Replace", evt -> toggle(list.getSelectedValue())));
		list.addMouseListener(mouseClicked(evt -> {
			int row = list.locationToIndex(evt.getPoint());
			if (row >= 0 && list.getCellBounds(row, row).contains(evt.getPoint()) && evt.getX() < UIScale.scale(BOX_WIDTH)) {
				toggle(model.get(row));
				return;
			}
			if (evt.getClickCount() == 2) {
				Conflict selection = list.getSelectedValue();
				if (selection != null) {
					List<File> files = Stream.of(selection.source, selection.destination).filter(File::exists).distinct().collect(toList());
					UserFiles.revealFiles(files);
				}
			}
		}));

		// give default focus to "Continue" button
		SwingUtilities.invokeLater(continueButton::requestFocusInWindow);

		setDefaultCloseOperation(DISPOSE_ON_CLOSE);
		setMinimumSize(WindowFit.scale(340, 280));
		pack();

		conflicts.stream().filter(it -> it.override).forEach(this::compare);
	}

	@Override
	public void dispose() {
		comparison.shutdownNow();
		super.dispose();
	}

	private void compare(Conflict conflict) {
		remaining++;
		comparison.submit(() -> {
			Comparison result = null;
			try {
				result = Comparison.of(conflict.source, conflict.destination);
			} catch (Throwable e) {
				debug.log(Level.WARNING, e, e::toString);
			}
			Comparison comparison = result;
			SwingUtilities.invokeLater(() -> {
				conflict.comparison = comparison;
				remaining--;
				betterButton.setEnabled(remaining == 0 && model.stream().anyMatch(Conflict::isBetter));
				list.repaint();
			});
		});
	}

	private void toggle(Conflict conflict) {
		if (conflict != null && conflict.override) {
			conflict.replace = !conflict.replace;
			list.repaint();
			updateSummary();
		}
	}

	private void replaceIfBetter() {
		model.forEach(it -> it.replace = it.isBetter());
		list.repaint();
		updateSummary();
		continueButton.requestFocusInWindow();
	}

	public boolean cancel() {
		return cancel;
	}

	public List<Conflict> getConflicts() {
		return model;
	}

	private static String getOverrideDescription() {
		RecycleBin recycleBin = RecycleBin.getDefault();
		if (recycleBin.getFolder() != null) {
			return "Replace the existing destination files. They are moved to your folder for replaced files";
		}
		if (recycleBin.isDelete()) {
			return "Replace the existing destination files. They are deleted permanently";
		}
		return "Move the existing destination files to the trash and rename. If there is no trash, they are deleted permanently";
	}

	private void override(ActionEvent evt) {
		// nothing is touched before the new files arrive
		List<Conflict> data = model.stream().filter(c -> !c.override || isSameFile(c.source, c.destination)).collect(toList());
		model.stream().filter(c -> !data.contains(c)).forEach(c -> replaced.add(c.destination));

		// insert new conflict data
		model.clear();
		model.addAll(data);
		updateSummary();

		// continue if there are no more conflicts
		if (data.isEmpty()) {
			ok(evt);
		}
	}

	private void updateSummary() {
		// Continue skips every file that is still listed as a conflict and is not ticked, all other files are renamed
		int skipped = (int) model.stream().filter(it -> !it.replace).count();
		int renamed = Math.max(0, fileCount - skipped);
		// Override has taken its files off the list
		int existing = replaced.size() + model.size() - skipped;
		replaceLabel.setText(existing == 1 ? "1 existing file will be replaced." : existing + " existing files will be replaced.");
		replaceLabel.setVisible(existing > 0);
		summaryLabel.setText(String.format("%s will be skipped, %s will be renamed", pluralize(skipped), pluralize(renamed)));
		continueButton.setText(skipped > 0 && existing == 0 ? "Skip " + pluralize(skipped) : "Continue");
	}

	private static String pluralize(int count) {
		return count == 1 ? "1 file" : count + " files";
	}

	public void ok(ActionEvent evt) {
		cancel = false;
		setVisible(false);
	}

	public void cancel(ActionEvent evt) {
		cancel = true;
		setVisible(false);
	}

	private static class ConflictCellRenderer extends DefaultFancyListCellRenderer {

		private static final int DEFAULT_WIDTH = 640;

		private final JCheckBox box = new JCheckBox();

		public ConflictCellRenderer() {
			setHighlightingEnabled(false);
			setBorder(new CompoundBorder(new DashedSeparator(2, 4, getColor(0xEEEEEE), getPanelBackground()), getBorder()));
		}

		@Override
		protected void configureListCellRendererComponent(JList list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
			Conflict conflict = (Conflict) value;
			Icon icon = conflict.override ? getBoxIcon(conflict.replace) : ResourceManager.getIcon("status.warning");
			Color labelColor = isSelected ? list.getSelectionForeground() : getSecondaryForeground();

			super.configureListCellRendererComponent(list, formatDetails(conflict, getTextWidth(list, icon), labelColor), index, isSelected, cellHasFocus);
			setIcon(icon);
			setVerticalTextPosition(SwingConstants.TOP);
			setToolTipText(formatToolTip(conflict));

			// what the row is about and whether it is ticked, instead of all of its details
			getAccessibleContext().setAccessibleName(conflict.source.getName() + ": " + conflict.issues.keySet().stream().map(kind -> Messages.tr(kind.toString())).collect(joining(", ")) + (conflict.replace ? ". " + Messages.tr("Replace") : ""));

			// don't paint border on last element
			setBorderPainted(index < list.getModel().getSize() - 1);

			// the label never invalidates its parent, but the cell height depends on the text
			invalidate();
		}

		private Icon getBoxIcon(boolean selected) {
			Icon icon = UIManager.getIcon("CheckBox.icon");
			return new Icon() {

				@Override
				public void paintIcon(Component c, Graphics g, int x, int y) {
					box.setSelected(selected);
					icon.paintIcon(box, g, x, y);
				}

				@Override
				public int getIconWidth() {
					return icon.getIconWidth();
				}

				@Override
				public int getIconHeight() {
					return icon.getIconHeight();
				}
			};
		}

		private int getTextWidth(JList list, Icon icon) {
			// initial layout (the list has no size yet)
			if (list.getWidth() <= 0) {
				return UIScale.scale(DEFAULT_WIDTH);
			}

			JLabel label = (JLabel) getComponent(0);
			Insets insets = getInsets();
			Insets labelInsets = label.getInsets();
			int overhead = insets.left + insets.right + labelInsets.left + labelInsets.right + icon.getIconWidth() + label.getIconTextGap();
			return Math.max(UIScale.scale(200), list.getWidth() - overhead);
		}

		private String formatDetails(Conflict conflict, int width, Color labelColor) {
			// Swing HTML maps CSS px to 1.3 screen pixels and pt to 1 screen pixel
			StringBuilder html = new StringBuilder(512).append("<html><body style='width:").append(width).append("pt'>");
			// the list shows its cells as data, so the texts of the interface are looked up here
			conflict.issues.forEach((kind, issue) -> {
				html.append("<p style='margin-bottom:4px'><b>").append(escapeHTML(Messages.tr(kind.toString()))).append("</b><br>").append(escapeHTML(Messages.tr(issue.message()))).append("</p>");
				html.append("<table width='100%' cellpadding='0' cellspacing='0' style='margin-bottom:4px'>");
				for (Detail detail : issue.details()) {
					html.append("<tr><td valign='top' style='padding:1px 12px 1px 0; color:").append(toHex(labelColor)).append("'><nobr>").append(escapeHTML(Messages.tr("Conflict", detail.label()))).append("</nobr></td>");
					html.append("<td valign='top' width='100%' style='padding:1px 0'>").append(escapeHTML(detail.value())).append("</td></tr>");
				}
				if (kind == Conflict.Kind.FILE_EXISTS && conflict.override) {
					// the row is there from the start, so that the list does not jump when the quality is known
					html.append("<tr><td valign='top' style='padding:1px 12px 1px 0; color:").append(toHex(labelColor)).append("'><nobr>").append(escapeHTML(Messages.tr("Quality"))).append("</nobr></td>");
					html.append("<td valign='top' width='100%' style='padding:1px 0'>").append(conflict.comparison == null ? "…" : escapeHTML(conflict.comparison.toString())).append("</td></tr>");
				}
				html.append("</table>");
			});
			return html.append("</body></html>").toString();
		}

		private String formatToolTip(Conflict conflict) {
			StringBuilder html = new StringBuilder(64).append("<html>");
			appendTooltipParagraph(html, Messages.tr("Conflicts"), conflict.issues.keySet().stream().map(kind -> Messages.tr(kind.toString())).collect(joining(" | ")));
			appendTooltipParagraph(html, Messages.tr("Conflict", "Source"), conflict.source.getPath());
			appendTooltipParagraph(html, Messages.tr("Destination"), conflict.destination.getPath());
			return html.append("</html>").toString();
		}

		private StringBuilder appendTooltipParagraph(StringBuilder html, String label, Object value) {
			return html.append("<p style='width:" + UIScale.scale(350) + "px; margin:3px'><b>").append(label).append(":</b><br>").append(escapeHTML(value.toString())).append("</p>");
		}
	}

	record Detail(String label, String value) {
	}

	/**
	 * @param source
	 *            quality of the new file, e.g. 2160p HEVC HDR10, or an empty text if it is not a video
	 * @param result
	 *            greater than 0 if the new file is better, and less than 0 if the existing one is
	 */
	record Comparison(String source, String destination, int result) {

		static Comparison of(File source, File destination) {
			return new Comparison(describe(source), describe(destination), VideoQuality.DESCENDING_ORDER.compare(destination, source));
		}

		private static String describe(File file) {
			if (!VIDEO_FILES.accept(file) || !file.isFile()) {
				return "";
			}
			MediaBindingBean media = new MediaBindingBean(file, file);
			return Stream.<Callable<String>> of(media::getVideoFormat, media::getVideoCompressionFormat, media::getHighDynamicRange).map(it -> {
				try {
					return it.call();
				} catch (Exception e) {
					return null; // e.g. most videos have no HDR
				}
			}).filter(Objects::nonNull).filter(it -> !it.isBlank()).collect(joining(" "));
		}

		@Override
		public String toString() {
			String message = Messages.tr(result > 0 ? "The new file is better" : result < 0 ? "The existing file is better" : "Both are the same");
			return source.isEmpty() || destination.isEmpty() ? message : message + ": " + source + " ➔ " + destination;
		}
	}

	record Issue(String message, List<Detail> details) {

		Issue(String message, Detail... details) {
			this(message, Stream.of(details).filter(Objects::nonNull).collect(toList()));
		}
	}

	public static class Conflict {

		public static final Comparator<Conflict> SEVERITY_ORDER = Comparator.comparingInt(Conflict::getSeverity).thenComparing(c -> c.source.getPath());

		public final File source;
		public final File destination;

		public final Map<Kind, Issue> issues;
		public final boolean override;

		// the user wants to replace the existing file
		boolean replace = false;

		// null until both files have been read
		Comparison comparison;

		boolean isBetter() {
			return override && comparison != null && comparison.result > 0;
		}

		public Conflict(File source, File destination, Map<Kind, Issue> issues, boolean override) {
			this.source = source;
			this.destination = destination;
			this.issues = issues;
			this.override = override;
		}

		public int getSeverity() {
			return -issues.keySet().iterator().next().ordinal();
		}

		@Override
		public String toString() {
			return issues.toString();
		}

		public enum Kind {

			MISSING_EXTENSION, OVERLAP, DUPLICATE, FILE_EXISTS;

			@Override
			public String toString() {
				switch (this) {
				case OVERLAP:
					return "New name is used by another file";
				case DUPLICATE:
					return "Duplicate destination path";
				case FILE_EXISTS:
					return "Destination file already exists";
				case MISSING_EXTENSION:
					return "Missing file extension";
				}
				return null;
			}
		}
	}

	private static Map<File, List<File>> getSourceFilesForDestination(Map<File, File> renameMap, Comparator<File> order) {
		Map<File, List<File>> duplicates = renameMap.entrySet().stream().collect(groupingBy(e -> {
			return resolve(e.getKey(), e.getValue());
		}, mapping(e -> e.getKey(), toCollection(ArrayList::new))));

		// sort duplicates by video quality
		duplicates.forEach((k, v) -> v.sort(order));

		return duplicates;
	}

	private static String nameAndSize(File file) {
		return file.isFile() ? file.getName() + "  (" + formatSize(file.length()) + ")" : file.getName();
	}

	private static Detail folder(File file) {
		File parent = file.getAbsoluteFile().getParentFile();
		return parent == null ? null : new Detail("Folder", parent.getPath());
	}

	/**
	 * @return the existing files that are to be replaced, or null if the user has cancelled
	 */
	public static Set<File> check(Component parent, Map<File, File> renameMap) {
		List<Conflict> conflicts = getConflicts(renameMap);
		if (conflicts.isEmpty()) {
			return emptySet();
		}

		conflicts.sort(Conflict.SEVERITY_ORDER);

		ConflictDialog dialog = new ConflictDialog(getWindow(parent), conflicts, renameMap.size());
		setOffsetLocation(dialog);
		dialog.setVisible(true);

		// the quality of the files does not matter any more
		dialog.dispose();
		if (dialog.cancel()) {
			return null;
		}
		try {
			// Windows cannot rename a file that is still being read
			dialog.comparison.awaitTermination(3, TimeUnit.SECONDS);
		} catch (InterruptedException e) {
			debug.finest(e::toString);
		}

		dialog.replaced.addAll(getReplacedFiles(dialog.getConflicts(), renameMap));
		return dialog.replaced;
	}

	/**
	 * @param renameMap
	 *            files that keep their name are removed
	 * @return the existing files that the user has ticked
	 */
	static Set<File> getReplacedFiles(List<Conflict> conflicts, Map<File, File> renameMap) {
		Set<File> replaced = new LinkedHashSet<File>();
		for (Conflict it : conflicts) {
			if (it.replace) {
				replaced.add(it.destination);
			} else {
				renameMap.remove(it.source);
			}
		}
		return replaced;
	}

	private static String getFileExistsMessage() {
		RecycleBin recycleBin = RecycleBin.getDefault();
		if (recycleBin.getFolder() != null) {
			return "A file with the new name already exists. Tick this row to replace it: it is moved to your folder for replaced files.";
		}
		if (recycleBin.isDelete()) {
			return "A file with the new name already exists. Tick this row to replace it: it is deleted permanently.";
		}
		return "A file with the new name already exists. Tick this row to replace it: it is moved to the trash, or deleted if there is no trash.";
	}

	static List<Conflict> getConflicts(Map<File, File> renameMap) {
		List<Conflict> conflicts = new ArrayList<Conflict>();

		Map<File, List<File>> sourceFilesForDestination = getSourceFilesForDestination(renameMap, VideoQuality.DESCENDING_ORDER);

		// sanity checks
		renameMap.forEach((from, v) -> {
			// resolve relative paths
			File to = resolve(from, v);

			Map<Conflict.Kind, Issue> issues = new EnumMap<Conflict.Kind, Issue>(Conflict.Kind.class);

			// output files must have a valid file extension
			if (getExtension(to) == null && from.isFile()) {
				Issue issue = new Issue("The new file name has no file extension. Fix it via Edit Format.", new Detail("Source", from.getName()), new Detail("New name", to.getName()), folder(to));
				issues.put(Conflict.Kind.MISSING_EXTENSION, issue);
			}

			// one file per unique output path
			File[] duplicates = sourceFilesForDestination.get(to).toArray(new File[0]);
			File chosen = duplicates[0];
			if (duplicates.length > 1 && !from.equals(chosen)) {
				String message = String.format("%d files would get the same new name. Only the highest-quality file is renamed, this one is skipped.", duplicates.length);
				Issue issue = new Issue(message, new Detail("New name", to.getName()), folder(to), new Detail("Renamed", nameAndSize(chosen)), new Detail("Skipped", nameAndSize(from)));
				issues.put(Conflict.Kind.DUPLICATE, issue);
			}

			// check if input and output overlap
			if (renameMap.containsKey(to) && !to.equals(from)) {
				String message = "Another file in this batch currently has this name and is renamed too, so the order matters. Continue skips this file and keeps its current name. To rename it, change the format via Edit Format.";
				Issue issue = new Issue(message, new Detail("Source", from.getName()), new Detail("New name", to.getName()), new Detail("Other rename", to.getName() + " ➔ " + resolve(to, renameMap.get(to)).getName()), folder(to));
				issues.put(Conflict.Kind.OVERLAP, issue);
			}

			// the same file by another path (e.g. of a network drive) or a link to it: replacing it would delete the only copy
			boolean sameFile = !to.equals(from) && isSameFile(from, to);

			// check if destination path already exists, unless only lower/upper-case changes
			if (to.exists() && !to.equals(from) && !(sameFile && to.getPath().equalsIgnoreCase(from.getPath()))) {
				String message = sameFile ? "The new name leads to the same file, so there is nothing to rename. Continue skips this file." : getFileExistsMessage();
				Issue issue = new Issue(message, new Detail("Source", nameAndSize(from)), new Detail("Overwrites", nameAndSize(to)), folder(to));
				issues.put(Conflict.Kind.FILE_EXISTS, issue);
			}

			if (issues.size() > 0) {
				// allow override if this is the only issue
				boolean override = issues.containsKey(Conflict.Kind.FILE_EXISTS) && issues.size() == 1 && !sameFile;
				conflicts.add(new Conflict(from, to, issues, override));
			}
		});

		return conflicts;
	}

}

package dev.davamu.filebotpro.ui.watch;

import java.awt.Dimension;
import java.awt.Window;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import javax.swing.DefaultCellEditor;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;

import com.formdev.flatlaf.FlatClientProperties;
import com.formdev.flatlaf.util.UIScale;

import dev.davamu.filebotpro.ui.Accessibility;
import dev.davamu.filebotpro.ui.i18n.Messages;
import dev.davamu.filebotpro.ui.rename.Preset;
import dev.davamu.filebotpro.ui.rename.RenamePanel;
import dev.davamu.filebotpro.util.ui.SwingEventBus;
import net.miginfocom.swing.MigLayout;

/**
 * Choose the presets whose input folder is watched, and see what has been done with the files that arrived
 */
public class WatchFoldersDialog extends JDialog {

	private static final int MATCH_MODE = 6;

	private final WatchManager manager;

	private final PresetTableModel presetModel = new PresetTableModel();
	private final JobTableModel jobModel = new JobTableModel();

	private final JTable presetTable = new JTable(presetModel);
	private final JTable jobTable = new JTable(jobModel);
	private final JTextArea logArea = new JTextArea(6, 40);
	private final JLabel status = new JLabel();
	private final JButton runButton = new JButton("Run Now");
	private final JButton reviewButton = new JButton("Review…");

	// the status says that there are no presets
	private boolean noPresets = false;

	private final Runnable listener = () -> SwingUtilities.invokeLater(this::refresh);

	public WatchFoldersDialog(Window owner, WatchManager manager) {
		super(owner, "Watch Folders", ModalityType.MODELESS);
		this.manager = manager;

		JLabel intro = new JLabel("<html>Files that arrive in the input folder of a watched preset are matched and renamed with it,<br>while the application is open.</html>");
		intro.putClientProperty(FlatClientProperties.STYLE_CLASS, "secondaryText");
		status.putClientProperty(FlatClientProperties.STYLE_CLASS, "secondaryText");

		// a few rows of each table, the rest scrolls
		presetTable.setPreferredScrollableViewportSize(new Dimension(UIScale.scale(840), 6 * presetTable.getRowHeight()));
		jobTable.setPreferredScrollableViewportSize(new Dimension(UIScale.scale(840), 6 * jobTable.getRowHeight()));

		presetTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
		presetTable.setFillsViewportHeight(true);
		presetTable.getColumnModel().getColumn(0).setMaxWidth(UIScale.scale(60));
		presetTable.getColumnModel().getColumn(1).setPreferredWidth(UIScale.scale(120));
		presetTable.getColumnModel().getColumn(2).setPreferredWidth(UIScale.scale(180));
		presetTable.getColumnModel().getColumn(3).setPreferredWidth(UIScale.scale(150));
		presetTable.getColumnModel().getColumn(4).setPreferredWidth(UIScale.scale(90));
		presetTable.getColumnModel().getColumn(5).setPreferredWidth(UIScale.scale(90));
		presetTable.getColumnModel().getColumn(MATCH_MODE).setPreferredWidth(UIScale.scale(140));
		presetTable.getColumnModel().getColumn(MATCH_MODE).setCellEditor(new DefaultCellEditor(new JComboBox<String>(new String[] { RenamePanel.MATCH_MODE_STRICT, RenamePanel.MATCH_MODE_OPPORTUNISTIC })));
		for (int column : new int[] { 4, 5, MATCH_MODE }) {
			presetTable.getColumnModel().getColumn(column).setCellRenderer(new TextRenderer());
		}
		presetTable.getSelectionModel().addListSelectionListener(evt -> runButton.setEnabled(presetTable.getSelectedRow() >= 0));

		jobTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
		jobTable.setFillsViewportHeight(true);
		jobTable.getColumnModel().getColumn(3).setPreferredWidth(UIScale.scale(280));
		jobTable.getColumnModel().getColumn(3).setCellRenderer(new TextRenderer());
		jobTable.getSelectionModel().addListSelectionListener(evt -> showLog());

		logArea.setEditable(false);
		logArea.setLineWrap(true);
		logArea.setWrapStyleWord(true);

		runButton.setToolTipText("Process the files that are in the folder of the selected preset now");
		runButton.setEnabled(false);
		runButton.addActionListener(evt -> {
			int row = presetTable.getSelectedRow();
			if (row >= 0 && manager.runNow(presetModel.presets.get(row).getName()) == null) {
				status.setText("No files to process in " + presetModel.presets.get(row).getInputFolder());
			}
		});

		reviewButton.setToolTipText("Match the files that have not been renamed in the Rename panel, with the same preset");
		reviewButton.setEnabled(false);
		reviewButton.addActionListener(evt -> {
			WatchJob job = getSelectedJob();
			Preset preset = job == null ? null : manager.getPresets().stream().filter(p -> p.getName().equals(job.getPreset())).findFirst().orElse(null);
			if (preset != null) {
				SwingEventBus.getInstance().post(new RenamePanel.Review(preset, getFilesToReview(job)));
			}
		});

		JButton close = new JButton("Close");
		close.putClientProperty(FlatClientProperties.STYLE_CLASS, "accent");
		close.addActionListener(evt -> dispose());

		Accessibility.name(presetTable, "Presets");
		Accessibility.name(jobTable, "Jobs");
		Accessibility.name(logArea, "Log of the selected job");

		JPanel content = new JPanel(new MigLayout("insets dialog, fill, wrap 1", "[grow, fill, 840lp]", "[][][grow 40, fill][][][grow 40, fill][grow 20, fill][]"));
		content.add(intro);
		content.add(header("Presets"), "gaptop 8");
		content.add(new JScrollPane(presetTable));
		content.add(runButton, "growx 0, alignx left, split 2");
		content.add(status, "gapleft 8");
		content.add(header("Jobs"), "gaptop 8");
		content.add(new JScrollPane(jobTable));
		content.add(new JScrollPane(logArea));
		content.add(reviewButton, "growx 0, gaptop 4, split 2");
		content.add(close, "growx 0, gapbefore push, gaptop 4");

		content.registerKeyboardAction(evt -> dispose(), KeyStroke.getKeyStroke("ESCAPE"), JComponent.WHEN_IN_FOCUSED_WINDOW);

		setContentPane(content);
		getRootPane().setDefaultButton(close);
		pack();
		setLocationRelativeTo(owner);

		manager.addListener(listener);
		refresh();
	}

	@Override
	public void dispose() {
		manager.removeListener(listener);
		super.dispose();
	}

	private static JLabel header(String text) {
		JLabel label = new JLabel(text);
		label.putClientProperty(FlatClientProperties.STYLE_CLASS, "h4");
		return label;
	}

	private void refresh() {
		int preset = presetTable.getSelectedRow();
		WatchJob job = getSelectedJob();

		presetModel.presets = manager.getPresets();
		presetModel.fireTableDataChanged();
		jobModel.jobs = new ArrayList<WatchJob>(manager.getJobs());
		jobModel.fireTableDataChanged();

		if (preset >= 0 && preset < presetModel.presets.size()) {
			presetTable.setRowSelectionInterval(preset, preset);
		}

		// keep the selected job, or show the newest one
		int row = job == null ? (jobModel.jobs.isEmpty() ? -1 : 0) : jobModel.jobs.indexOf(job);
		if (row >= 0) {
			jobTable.setRowSelectionInterval(row, row);
		}
		showLog();

		if (presetModel.presets.isEmpty()) {
			status.setText("No preset has an input folder yet: set one in the Rename panel under Presets › Edit Presets.");
			noPresets = true;
		} else if (noPresets) {
			status.setText("");
			noPresets = false;
		}
	}

	private WatchJob getSelectedJob() {
		int row = jobTable.getSelectedRow();
		return row >= 0 && row < jobModel.jobs.size() ? jobModel.jobs.get(row) : null;
	}

	/**
	 * The files that have not been renamed and are still there
	 */
	private static List<File> getFilesToReview(WatchJob job) {
		return job.getFiles().stream().filter(f -> job.getNotRenamed().containsKey(f) && f.isFile()).toList();
	}

	private void showLog() {
		WatchJob job = getSelectedJob();
		reviewButton.setEnabled(job != null && !getFilesToReview(job).isEmpty());

		String text = job == null ? "" : job.getLog();
		if (!text.equals(logArea.getText())) {
			logArea.setText(text);
			logArea.setCaretPosition(0);
		}
	}

	/**
	 * Cells with a text of the interface (e.g. the name of an action) and not with data
	 */
	private static class TextRenderer extends DefaultTableCellRenderer {

		@Override
		protected void setValue(Object value) {
			super.setValue(value instanceof String ? Messages.tr((String) value) : value);
		}
	}

	private class PresetTableModel extends AbstractTableModel {

		List<Preset> presets = new ArrayList<Preset>();

		private final String[] columns = { "Watch", "Preset", "Folder", "Output Folder", "Source", "Action", "Match Mode" };

		@Override
		public int getRowCount() {
			return presets.size();
		}

		@Override
		public int getColumnCount() {
			return columns.length;
		}

		@Override
		public String getColumnName(int column) {
			return columns[column];
		}

		@Override
		public Class<?> getColumnClass(int column) {
			return column == 0 ? Boolean.class : String.class;
		}

		@Override
		public boolean isCellEditable(int row, int column) {
			return column == 0 || column == MATCH_MODE;
		}

		@Override
		public Object getValueAt(int row, int column) {
			Preset preset = presets.get(row);
			switch (column) {
			case 0:
				return manager.isWatched(preset.getName());
			case 1:
				return preset.getName();
			case 2:
				return String.valueOf(preset.getInputFolder());
			case 3:
				return preset.getOutputFolder() == null ? "" : preset.getOutputFolder().getPath();
			case 4:
				return preset.getDatasource() == null ? "Autodetect" : preset.getDatasource().getName();
			case 5:
				return preset.getRenameAction() == null ? "" : preset.getRenameAction().getDisplayName();
			default:
				return manager.isStrict(preset.getName()) ? RenamePanel.MATCH_MODE_STRICT : RenamePanel.MATCH_MODE_OPPORTUNISTIC;
			}
		}

		@Override
		public void setValueAt(Object value, int row, int column) {
			Preset preset = presets.get(row);
			if (column == MATCH_MODE) {
				manager.setStrict(preset.getName(), !RenamePanel.MATCH_MODE_OPPORTUNISTIC.equals(value));
				return;
			}
			manager.setWatched(preset.getName(), Boolean.TRUE.equals(value));

			if (Boolean.TRUE.equals(value) && !manager.isWatched(preset.getName())) {
				status.setText("The preset has no input folder");
			} else if (Boolean.TRUE.equals(value) && !preset.getInputFolder().isDirectory()) {
				status.setText("Folder not found: " + preset.getInputFolder());
			} else {
				status.setText("");
			}
		}
	}

	private static class JobTableModel extends AbstractTableModel {

		List<WatchJob> jobs = new ArrayList<WatchJob>();

		private final String[] columns = { "Time", "Preset", "Files", "Result" };
		private final SimpleDateFormat time = new SimpleDateFormat("yyyy-MM-dd HH:mm");

		@Override
		public int getRowCount() {
			return jobs.size();
		}

		@Override
		public int getColumnCount() {
			return columns.length;
		}

		@Override
		public String getColumnName(int column) {
			return columns[column];
		}

		@Override
		public Object getValueAt(int row, int column) {
			WatchJob job = jobs.get(row);
			switch (column) {
			case 0:
				return time.format(new Date(job.getTime()));
			case 1:
				return job.getPreset();
			case 2:
				return job.getFiles().size();
			default:
				return job.getResult();
			}
		}
	}

	private static WatchFoldersDialog dialog;

	/**
	 * Open the dialog, or bring it to the front if it is open
	 */
	public static void showDialog(Window owner) {
		if (dialog == null || !dialog.isDisplayable()) {
			dialog = new WatchFoldersDialog(owner, WatchManager.getInstance());
		}
		dialog.setVisible(true);
		dialog.toFront();
	}

}

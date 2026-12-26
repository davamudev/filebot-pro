package dev.davamu.filebotpro.ui.subtitle;

import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.util.ui.SwingUI.*;

import java.awt.Component;
import java.awt.Font;
import java.awt.Window;
import java.awt.event.KeyEvent;
import java.io.File;
import java.text.ParseException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Map.Entry;
import java.util.logging.Level;

import javax.swing.Action;
import javax.swing.DefaultCellEditor;
import javax.swing.DefaultComboBoxModel;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFormattedTextField;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingConstants;
import javax.swing.UIManager;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.text.DefaultFormatterFactory;

import com.formdev.flatlaf.util.UIScale;

import dev.davamu.filebotpro.ResourceManager;
import dev.davamu.filebotpro.Settings;
import dev.davamu.filebotpro.subtitle.SubtitleElement;
import dev.davamu.filebotpro.subtitle.SubtitleTiming;
import dev.davamu.filebotpro.subtitle.SubtitleTiming.Change;
import dev.davamu.filebotpro.ui.Accessibility;
import dev.davamu.filebotpro.ui.WindowFit;
import dev.davamu.filebotpro.ui.i18n.Messages;
import dev.davamu.filebotpro.ui.i18n.Translator;
import dev.davamu.filebotpro.util.PreferencesMap.PreferencesEntry;
import net.miginfocom.swing.MigLayout;

/**
 * Show the lines of subtitle files earlier or later, by a delay, by the frame rate, or by telling when one or two of the lines have to be shown
 */
public class SubtitleTimingDialog extends JDialog {

	private static final PreferencesEntry<String> persistentBackup = Settings.forPackage(SubtitleTimingDialog.class).entry("subtitle.timing.backup").defaultValue("true");

	private List<File> files;

	private final JComboBox<File> fileList = new JComboBox<File>();
	private final JSpinner delay = new JSpinner(new SpinnerNumberModel(0d, -36000d, 36000d, 0.1d));
	private final JComboBox<Speed> speed = new JComboBox<Speed>();
	private final JCheckBox backup = new JCheckBox("Keep a copy of the original", Boolean.parseBoolean(persistentBackup.getValue()));
	private final JLabel status = new JLabel(" ");

	private final PreviewModel preview = new PreviewModel();
	private final JTable table = new JTable(preview);

	private Change change = new Change(0, 1);

	// lines that have been told when they have to be shown, and the time
	private final Map<Integer, Long> anchors = new LinkedHashMap<Integer, Long>();

	// true while the controls follow the anchors
	private boolean updating = false;

	public static void showDialog(Component parent, List<File> files) {
		SubtitleTimingDialog dialog = new SubtitleTimingDialog(getWindow(parent), files);
		dialog.setLocationRelativeTo(getWindow(parent));
		dialog.setVisible(true);
	}

	public SubtitleTimingDialog(Window owner, List<File> files) {
		super(owner, "Adjust Timing", ModalityType.DOCUMENT_MODAL);
		this.files = files;

		fileList.setModel(new DefaultComboBoxModel<File>(files.toArray(new File[0])));
		fileList.setRenderer(new DefaultListCellRenderer() {

			@Override
			public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
				return super.getListCellRendererComponent(list, value instanceof File ? ((File) value).getName() : value, index, isSelected, cellHasFocus);
			}
		});
		fileList.putClientProperty(Translator.KEEP, Translator.ALL);
		fileList.addActionListener(evt -> load());

		delay.setEditor(new SecondsEditor(delay));
		delay.setToolTipText("Negative values show the lines earlier");
		delay.addChangeListener(evt -> update());

		speed.setModel(new DefaultComboBoxModel<Speed>(Speed.values()));
		speed.putClientProperty(Translator.KEEP, Translator.ALL);
		speed.addActionListener(evt -> update());

		table.setAutoCreateRowSorter(false);
		table.getTableHeader().setReorderingAllowed(false);
		table.setFillsViewportHeight(true);
		table.setDefaultRenderer(Object.class, new TimeRenderer());
		table.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
		table.setDefaultEditor(Object.class, new TimeEditor());
		int[] widths = { 50, 90, 90, 90, 90, 420 };
		for (int i = 0; i < widths.length; i++) {
			table.getColumnModel().getColumn(i).setPreferredWidth(UIScale.scale(widths[i]));
			if (i < 5) {
				table.getColumnModel().getColumn(i).setMaxWidth(UIScale.scale(widths[i] + 40));
			}
		}
		Accessibility.name(table, "Lines");

		status.putClientProperty("FlatLaf.styleClass", "small");

		JComponent c = (JComponent) getContentPane();
		c.setLayout(new MigLayout("insets dialog, fill, wrap 5", "[][][]unrel[][grow, fill]", "[pref!][pref!][pref!][fill, grow][pref!][pref!]"));

		c.add(new JLabel("File:"));
		c.add(fileList, "span 4, growx, wmin 0");

		c.add(new JLabel("Delay:"));
		c.add(delay, "w 110!");
		c.add(new JLabel("seconds"));
		c.add(new JLabel("Frame rate:"));
		c.add(speed, "wmin 0");

		JLabel help = new JLabel(files.size() > 1 ? "The change applies to all files." : "Or type the new start of a line that you know to move all of them, and of a second line to correct the speed as well.");
		help.putClientProperty("FlatLaf.styleClass", "secondaryText");
		c.add(help, "span 5, wmin 0");

		c.add(new JScrollPane(table), "span 5, grow, hmin 160, wmin 0");
		c.add(status, "span 5, growx, wmin 0");

		c.add(backup, "span 5, split 4");
		c.add(new JButton(restoreAction), "gap unrel, gapafter push");
		c.add(new JButton(cancelAction), "tag cancel");
		c.add(accent(new JButton(applyAction)), "tag ok");

		backup.setToolTipText("Next to the file, with ~ in front of its name");
		installAction(c, KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), cancelAction);

		load();

		setDefaultCloseOperation(DISPOSE_ON_CLOSE);
		setMinimumSize(WindowFit.scale(680, 440));
		pack();
		setSize(WindowFit.scale(820, 520));
	}

	/**
	 * Seconds with a decimal point or a decimal comma, whatever the language of the system is
	 */
	static class SecondsEditor extends JSpinner.DefaultEditor {

		SecondsEditor(JSpinner spinner) {
			super(spinner);
			JFormattedTextField field = getTextField();
			field.setFormatterFactory(new DefaultFormatterFactory(new JFormattedTextField.AbstractFormatter() {

				@Override
				public Object stringToValue(String text) throws ParseException {
					return parseSeconds(text);
				}

				@Override
				public String valueToString(Object value) {
					return value == null ? "" : String.format("%.3f", ((Number) value).doubleValue());
				}
			}));
			field.setHorizontalAlignment(SwingConstants.TRAILING);
			field.setEditable(true);
		}
	}

	static double parseSeconds(String text) throws ParseException {
		String number = text.trim().replace(',', '.');
		if (!number.matches("[+-]?(\\d{1,5}([.]\\d{0,3})?|[.]\\d{1,3})")) {
			throw new ParseException("Not a number of seconds: " + text, 0);
		}
		return Double.parseDouble(number);
	}

	/**
	 * Enter confirms the time of a line even if it stays the same, e.g. because the first line is right and only the last ones are not
	 */
	private static class TimeEditor extends DefaultCellEditor {

		private boolean confirmed = false;

		TimeEditor() {
			super(new JTextField());
			((JTextField) getComponent()).addActionListener(evt -> confirmed = true);
		}

		@Override
		public Component getTableCellEditorComponent(JTable table, Object value, boolean isSelected, int row, int column) {
			confirmed = false;
			return super.getTableCellEditorComponent(table, value, isSelected, row, column);
		}

		boolean isConfirmed() {
			return confirmed;
		}
	}

	/**
	 * What the subtitles were made for, and what the video has
	 */
	private record Speed(String from, String to, double factor) {

		static Speed[] values() {
			List<Speed> values = new ArrayList<Speed>();
			values.add(new Speed(null, null, 1));
			for (String[] rates : new String[][] { { "25", "23.976" }, { "23.976", "25" }, { "25", "24" }, { "24", "25" }, { "24", "23.976" }, { "23.976", "24" }, { "30", "29.97" }, { "29.97", "30" } }) {
				values.add(new Speed(rates[0], rates[1], SubtitleTiming.parseSpeed(rates[0] + "/" + rates[1])));
			}
			return values.toArray(new Speed[0]);
		}

		@Override
		public String toString() {
			if (from != null) {
				return String.format(Messages.tr("Subtitles for %s fps, video with %s fps"), from, to);
			}
			return factor == 1 ? Messages.tr("Unchanged") : String.format("%.3f %%", factor * 100);
		}
	}

	private void load() {
		anchors.clear();
		File file = (File) fileList.getSelectedItem();
		try {
			preview.setLines(SubtitleTiming.getLines(file));
			setStatus(null, false);
		} catch (Exception e) {
			debug.log(Level.WARNING, e, e::toString);
			preview.setLines(List.of());
			setStatus(Messages.tr(e.getMessage()), true);
		}
		updateActions();
		update();
	}

	private void updateActions() {
		try {
			restoreAction.setEnabled(preview.lines.size() > 0 && SubtitleTiming.getOriginal((File) fileList.getSelectedItem()) != null);
		} catch (Exception e) {
			restoreAction.setEnabled(false);
		}
	}

	private void setStatus(String text, boolean warning) {
		status.setText(text == null ? " " : text);
		status.setForeground(UIManager.getColor(warning ? "App.warning" : "Label.foreground"));
	}

	/**
	 * The user has changed the delay or the frame rate
	 */
	private void update() {
		if (updating) {
			return;
		}
		anchors.clear();
		change(new Change(Math.round(((Number) delay.getValue()).doubleValue() * 1000), ((Speed) speed.getSelectedItem()).factor()));
	}

	private void change(Change change) {
		this.change = change;
		applyAction.setEnabled(!change.isNone() && (preview.lines.size() > 0 || files.size() > 1));
		preview.fireTableRowsUpdated(0, Math.max(0, preview.lines.size() - 1));

		if (preview.lines.size() > 0) {
			long lost = preview.lines.stream().filter(it -> Math.round(it.getStart() * change.speed()) + change.offset() < 0).count();
			setStatus(lost == 0 ? null : String.format(Messages.tr("Lines that would start before the video, and start at 0:00:00 now: %d"), lost), true);
		}
	}

	/**
	 * The user has told when a line has to be shown
	 */
	private void setStart(int row, String text) {
		long time;
		try {
			time = SubtitleTiming.parseTime(text);
		} catch (IllegalArgumentException e) {
			setStatus(String.format(Messages.tr("Not a time: %s"), text), true);
			return;
		}

		Map<Integer, Long> previous = new LinkedHashMap<Integer, Long>(anchors);
		anchors.remove(row);
		anchors.put(row, time);
		if (anchors.size() > 2) {
			// the oldest one
			Iterator<Integer> it = anchors.keySet().iterator();
			it.next();
			it.remove();
		}

		try {
			List<Entry<Integer, Long>> points = new ArrayList<Entry<Integer, Long>>(anchors.entrySet());
			long from = preview.lines.get(points.get(0).getKey()).getStart(), to = points.get(0).getValue();
			Change change = points.size() == 1 ? new Change(to - Math.round(from * this.change.speed()), this.change.speed()) : Change.between(from, to, preview.lines.get(points.get(1).getKey()).getStart(), points.get(1).getValue());

			updating = true;
			delay.setValue(change.offset() / 1000d);
			setSpeed(change.speed());
			updating = false;
			change(change);
		} catch (IllegalArgumentException e) {
			anchors.clear();
			anchors.putAll(previous);
			preview.fireTableDataChanged();
			setStatus(Messages.tr(e.getMessage()), true);
		} finally {
			updating = false;
		}
	}

	private void setSpeed(double factor) {
		DefaultComboBoxModel<Speed> model = new DefaultComboBoxModel<Speed>(Speed.values());
		Speed selection = null;
		for (int i = 0; i < model.getSize(); i++) {
			if (Math.abs(model.getElementAt(i).factor() - factor) < 1e-9) {
				selection = model.getElementAt(i);
			}
		}
		if (selection == null) {
			selection = new Speed(null, null, factor);
			model.addElement(selection);
		}
		model.setSelectedItem(selection);
		speed.setModel(model);
	}

	private final Action applyAction = newAction("Apply", ResourceManager.getIcon("dialog.continue"), evt -> {
		if (table.isEditing()) {
			table.getCellEditor().stopCellEditing();
		}
		persistentBackup.setValue(String.valueOf(backup.isSelected()));

		int count = 0;
		for (File file : files) {
			try {
				if (SubtitleTiming.adjust(file, change, backup.isSelected())) {
					count++;
				}
			} catch (Exception e) {
				log.log(Level.WARNING, e, () -> String.format("%s: %s", file.getName(), Messages.tr(e.getMessage())));
			}
		}
		if (count > 0) {
			log.info(files.size() == 1 ? String.format("Adjusted the timing of %s", files.get(0).getName()) : String.format("Adjusted the timing of %d files", count));
		}
		close();
	});

	private final Action restoreAction = newAction("Restore Original", ResourceManager.getIcon("action.revert"), evt -> {
		File file = (File) fileList.getSelectedItem();
		try {
			if (SubtitleTiming.restore(file)) {
				log.info(String.format("Restored the original of %s", file.getName()));
			}
		} catch (Exception e) {
			log.log(Level.WARNING, e, () -> String.format("%s: %s", file.getName(), e.getMessage()));
		}
		load();
	});

	private final Action cancelAction = newAction("Cancel", ResourceManager.getIcon("dialog.cancel"), evt -> close());

	private void close() {
		setVisible(false);
		dispose();
	}

	static String formatTime(long time) {
		return String.format(Locale.ROOT, "%d:%02d:%02d.%03d", time / 3600000, time / 60000 % 60, time / 1000 % 60, time % 1000);
	}

	private class PreviewModel extends AbstractTableModel {

		private List<SubtitleElement> lines = List.of();

		public void setLines(List<SubtitleElement> lines) {
			this.lines = lines;
			fireTableDataChanged();
		}

		@Override
		public int getRowCount() {
			return lines.size();
		}

		@Override
		public int getColumnCount() {
			return 6;
		}

		@Override
		public String getColumnName(int column) {
			return Messages.tr(new String[] { "#", "Start", "End", "New Start", "New End", "Text" }[column]);
		}

		@Override
		public boolean isCellEditable(int row, int column) {
			// the lines of other files have other times
			return column == 3 && files.size() == 1;
		}

		@Override
		public Object getValueAt(int row, int column) {
			SubtitleElement line = lines.get(row);
			switch (column) {
			case 0:
				return row + 1;
			case 1:
				return formatTime(line.getStart());
			case 2:
				return formatTime(line.getEnd());
			case 3:
				return formatTime(change.apply(line.getStart()));
			case 4:
				return formatTime(change.apply(line.getEnd()));
			default:
				return line.getText();
			}
		}

		@Override
		public void setValueAt(Object value, int row, int column) {
			boolean confirmed = table.getCellEditor() instanceof TimeEditor && ((TimeEditor) table.getCellEditor()).isConfirmed();
			if (confirmed || !value.equals(getValueAt(row, column))) {
				setStart(row, value.toString());
			}
		}
	}

	private class TimeRenderer extends DefaultTableCellRenderer {

		@Override
		public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
			super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);

			// the text of a subtitle is never HTML
			putClientProperty("html.disable", Boolean.TRUE);
			setText(String.valueOf(value));

			// lines that the user has set
			setFont(getFont().deriveFont(column == 3 && anchors.containsKey(row) ? Font.BOLD : Font.PLAIN));
			setEnabled(true);
			if (!isSelected) {
				setForeground(column == 1 || column == 2 || column == 0 ? UIManager.getColor("Label.disabledForeground") : table.getForeground());
			}
			return this;
		}
	}

}

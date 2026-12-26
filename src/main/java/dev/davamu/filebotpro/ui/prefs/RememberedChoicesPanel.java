package dev.davamu.filebotpro.ui.prefs;

import java.awt.Dimension;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.KeyStroke;
import javax.swing.table.AbstractTableModel;

import com.formdev.flatlaf.util.UIScale;

import dev.davamu.filebotpro.RememberedChoices;
import dev.davamu.filebotpro.RememberedChoices.Choice;
import dev.davamu.filebotpro.ui.Accessibility;
import net.miginfocom.swing.MigLayout;

/**
 * The movies and series that the user has picked for a name, to see them and to forget them
 */
class RememberedChoicesPanel extends JPanel {

	private final RememberedChoices choices;

	private final ChoiceTableModel model = new ChoiceTableModel();
	private final JTable table = new JTable(model);
	private final JButton removeAll = new JButton("Remove All");

	RememberedChoicesPanel(RememberedChoices choices) {
		super(new MigLayout("insets 0, fillx", "[grow, fill]"));
		this.choices = choices;

		table.setAutoCreateRowSorter(true);
		table.setFillsViewportHeight(true);
		table.setPreferredScrollableViewportSize(new Dimension(UIScale.scale(460), 10 * table.getRowHeight()));
		int[] widths = { 130, 45, 150, 80, 80 };
		for (int i = 0; i < widths.length; i++) {
			table.getColumnModel().getColumn(i).setPreferredWidth(UIScale.scale(widths[i]));
		}
		Accessibility.name(table, "Remembered choices");

		JButton remove = new JButton("Remove");
		remove.setEnabled(false);
		remove.addActionListener(evt -> remove(getSelection()));
		removeAll.addActionListener(evt -> {
			if (JOptionPane.showConfirmDialog(this, "Forget all remembered choices?", "Remove All", JOptionPane.OK_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE) == JOptionPane.OK_OPTION) {
				remove(model.choices);
			}
		});

		table.getSelectionModel().addListSelectionListener(evt -> remove.setEnabled(table.getSelectedRowCount() > 0));
		table.registerKeyboardAction(evt -> remove(getSelection()), KeyStroke.getKeyStroke("DELETE"), JComponent.WHEN_FOCUSED);

		add(new JScrollPane(table), "wrap");
		add(remove, "split 2, growx 0, alignx left");
		add(removeAll, "growx 0");

		refresh();
	}

	private List<Choice> getSelection() {
		return IntStream.of(table.getSelectedRows()).map(table::convertRowIndexToModel).mapToObj(model.choices::get).collect(Collectors.toList());
	}

	private void remove(List<Choice> selection) {
		if (selection.size() > 0) {
			choices.remove(selection);
			refresh();
		}
	}

	private void refresh() {
		model.choices = choices.list();
		model.fireTableDataChanged();
		removeAll.setEnabled(model.choices.size() > 0);
	}

	private static class ChoiceTableModel extends AbstractTableModel {

		List<Choice> choices = new ArrayList<Choice>();

		private final String[] columns = { "Name in the file", "Year", "Movie or Series", "Source", "Since" };

		@Override
		public int getRowCount() {
			return choices.size();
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
			Choice choice = choices.get(row);
			switch (column) {
			case 0:
				return choice.name();
			case 1:
				return choice.isAnyYear() ? "" : choice.year();
			case 2:
				return choice.title().isEmpty() ? String.valueOf(choice.id()) : choice.title();
			case 3:
				return choice.database().replaceFirst("::.*", ""); // e.g. TheMovieDB::TV
			default:
				return choice.date();
			}
		}
	}

}

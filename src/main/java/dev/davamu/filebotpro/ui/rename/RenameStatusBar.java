package dev.davamu.filebotpro.ui.rename;

import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.util.ui.SwingUI.*;
import static java.awt.event.KeyEvent.*;
import static javax.swing.KeyStroke.*;

import java.awt.BorderLayout;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.ToDoubleFunction;
import java.util.logging.Level;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

import com.formdev.flatlaf.FlatClientProperties;

import dev.davamu.filebotpro.similarity.Match;
import dev.davamu.filebotpro.ui.Accessibility;
import dev.davamu.filebotpro.ui.rename.RenameModel.FormattedFuture;
import net.miginfocom.swing.MigLayout;

/**
 * Line below the lists of the Rename panel: how many files and new names there are, which rows have no match or a match that should be checked (click to select
 * them), and a field that selects the rows whose original or new name contains the text.
 */
class RenameStatusBar extends JPanel {

	private final RenameModel model;
	private final ListSelectionModel selection;
	private final JList<?> list;
	private final ToDoubleFunction<Match<Object, File>> probability;

	private final JLabel summary = new JLabel();
	private final JLabel selected = new JLabel();
	private final JButton unmatchedButton = createLinkButton();
	private final JButton reviewButton = createLinkButton();
	private final JTextField find = new JTextField();

	private List<Integer> unmatched = new ArrayList<Integer>();
	private List<Integer> review = new ArrayList<Integer>();

	private SwingWorker<List<Integer>, Void> reviewWorker;
	private boolean selectedByFind = false;

	// many rows change at once (e.g. while new names are formatted), so update a moment later and only once
	private final Timer updateTimer = new Timer(250, evt -> update());
	private final Timer findTimer = new Timer(150, evt -> find());

	/**
	 * @param probability
	 *            how well a file fits its match: 1 for a good match, less for a match that should be checked
	 */
	public RenameStatusBar(RenameModel model, ListSelectionModel selection, JList<?> list, ToDoubleFunction<Match<Object, File>> probability) {
		this.model = model;
		this.selection = selection;
		this.list = list;
		this.probability = probability;

		updateTimer.setRepeats(false);
		findTimer.setRepeats(false);

		summary.putClientProperty(FlatClientProperties.STYLE_CLASS, "secondaryText");
		selected.putClientProperty(FlatClientProperties.STYLE_CLASS, "secondaryText");

		unmatchedButton.setToolTipText("Select the rows without a match");
		unmatchedButton.addActionListener(evt -> select(unmatched));
		reviewButton.setToolTipText("Select the rows whose match does not fit the file name well");
		reviewButton.addActionListener(evt -> select(review));

		Accessibility.name(find, "Find");
		reviewButton.setText(count(0, "match", "matches") + " to check");
		find.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "Find");
		find.putClientProperty(FlatClientProperties.TEXT_FIELD_SHOW_CLEAR_BUTTON, true);
		find.setToolTipText("Select the rows whose original or new name contains the text");
		find.getDocument().addDocumentListener(new DocumentListener() {

			@Override
			public void insertUpdate(DocumentEvent e) {
				findTimer.restart();
			}

			@Override
			public void removeUpdate(DocumentEvent e) {
				findTimer.restart();
			}

			@Override
			public void changedUpdate(DocumentEvent e) {
				findTimer.restart();
			}
		});

		// Enter goes back to the list with the rows that were found, Esc clears the field
		installAction(find, JComponent.WHEN_FOCUSED, getKeyStroke(VK_ENTER, 0), newAction("Find", evt -> list.requestFocusInWindow()));
		installAction(find, JComponent.WHEN_FOCUSED, getKeyStroke(VK_ESCAPE, 0), newAction("Clear", evt -> {
			find.setText("");
			list.requestFocusInWindow();
		}));

		setOpaque(false);
		// counts on the left, and the search field at the right edge whether the buttons are visible or not
		JPanel counts = new JPanel(new MigLayout("insets 0, novisualpadding", "", "[center]"));
		counts.setOpaque(false);
		counts.add(summary);
		counts.add(unmatchedButton, "hidemode 3");
		counts.add(reviewButton, "hidemode 3");

		JPanel search = new JPanel(new MigLayout("insets 0, novisualpadding", "", "[center]"));
		search.setOpaque(false);
		search.add(selected, "gapright 8px");
		search.add(find, "w 200!");

		setLayout(new BorderLayout());
		add(counts, BorderLayout.WEST);
		add(search, BorderLayout.EAST);

		model.files().addListEventListener(evt -> updateTimer.restart());
		model.names().addListEventListener(evt -> updateTimer.restart());
		selection.addListSelectionListener(evt -> {
			if (!evt.getValueIsAdjusting()) {
				updateSelection();
			}
		});

		update();
	}

	private static JButton createLinkButton() {
		JButton button = new JButton();
		button.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_BORDERLESS);
		button.putClientProperty(FlatClientProperties.STYLE, "margin: 1,6,1,6");
		button.setFocusable(false);
		button.setVisible(false);
		return button;
	}

	public void focusFind() {
		find.requestFocusInWindow();
		find.selectAll();
	}

	private static String count(int n, String singular, String plural) {
		return String.format("%d %s", n, n == 1 ? singular : plural);
	}

	private void update() {
		int files = model.files().size();
		int names = model.names().size();

		summary.setText(files == 0 && names == 0 ? "" : count(files, "file", "files") + "  ·  " + count(names, "new name", "new names"));

		// rows that have a file but no new name, or a new name but no file
		List<Integer> rows = new ArrayList<Integer>();
		List<Match<Object, File>> matches = new ArrayList<Match<Object, File>>();
		List<Integer> matchRows = new ArrayList<Integer>();

		for (int i = 0; i < model.size(); i++) {
			if (!model.hasComplement(i)) {
				rows.add(i);
			} else {
				matches.add(model.getMatch(i));
				matchRows.add(i);
			}
		}

		unmatched = rows;
		unmatchedButton.setText(count(rows.size(), "row", "rows") + " without match");
		unmatchedButton.setVisible(names > 0 && rows.size() > 0);

		// checking how well each match fits its file takes a while for long lists
		if (reviewWorker != null) {
			reviewWorker.cancel(true);
		}
		reviewWorker = new SwingWorker<List<Integer>, Void>() {

			@Override
			protected List<Integer> doInBackground() throws Exception {
				List<Integer> result = new ArrayList<Integer>();
				for (int i = 0; i < matches.size() && !isCancelled(); i++) {
					if (probability.applyAsDouble(matches.get(i)) < 1) {
						result.add(matchRows.get(i));
					}
				}
				return result;
			}

			@Override
			protected void done() {
				if (isCancelled() || reviewWorker != this) {
					return;
				}

				try {
					review = get();
				} catch (Exception e) {
					debug.log(Level.WARNING, e, e::toString);
					review = new ArrayList<Integer>();
				}

				reviewButton.setText(count(review.size(), "match", "matches") + " to check");
				reviewButton.setVisible(review.size() > 0);
			}
		};
		reviewWorker.execute();

		// the rows have changed, so look for the text again
		if (!find.getText().isBlank()) {
			findTimer.restart();
		}
	}

	private void updateSelection() {
		int count = 0;
		if (!selection.isSelectionEmpty()) {
			for (int i = selection.getMinSelectionIndex(); i <= selection.getMaxSelectionIndex(); i++) {
				if (selection.isSelectedIndex(i)) {
					count++;
				}
			}
		}
		selected.setText(count > 1 ? count + " selected" : "");
	}

	private void find() {
		String text = find.getText().trim().toLowerCase(Locale.ROOT);

		if (text.isEmpty()) {
			// drop the selection that was made by the last search
			if (selectedByFind) {
				selection.clearSelection();
				selectedByFind = false;
			}
			return;
		}

		List<Integer> rows = new ArrayList<Integer>();
		for (int i = 0; i < model.size(); i++) {
			if (getRowText(i).toLowerCase(Locale.ROOT).contains(text)) {
				rows.add(i);
			}
		}

		select(rows);
		selectedByFind = true;
	}

	/**
	 * Original file name and new name of a row
	 */
	private String getRowText(int index) {
		StringBuilder text = new StringBuilder();
		if (index < model.files().size()) {
			text.append(model.files().get(index).getName());
		}
		if (index < model.names().size()) {
			FormattedFuture name = model.names().get(index);
			text.append('\n').append(name);
		}
		return text.toString();
	}

	private void select(List<Integer> rows) {
		selection.setValueIsAdjusting(true);
		try {
			selection.clearSelection();
			for (int row : rows) {
				if (row < model.size()) {
					selection.addSelectionInterval(row, row);
				}
			}
		} finally {
			selection.setValueIsAdjusting(false);
		}

		if (rows.size() > 0 && rows.get(0) < list.getModel().getSize()) {
			list.ensureIndexIsVisible(rows.get(0));
		}
	}

}

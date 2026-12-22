package dev.davamu.filebotpro.ui;

import static org.junit.jupiter.api.Assertions.*;

import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.border.TitledBorder;

import org.junit.jupiter.api.Test;

/**
 * Controls of a dialog get a name for screen readers from what is already on screen
 */
public class AccessibilityTest {

	@Test
	public void fieldIsNamedAfterTheLabelInFrontOfIt() {
		JPanel panel = new JPanel();
		JLabel label = new JLabel("<html><b>Input Folder</b>:</html>");
		JTextField field = new JTextField();
		JComboBox<String> combo = new JComboBox<String>();

		panel.add(label);
		panel.add(field);
		panel.add(new JLabel("Language:"));
		panel.add(combo);

		Accessibility.nameControls(panel, "Dialog");

		assertEquals("Input Folder", field.getAccessibleContext().getAccessibleName());
		assertSame(field, label.getLabelFor());
		assertEquals("Language", combo.getAccessibleContext().getAccessibleName());
		assertTrue(Accessibility.getUnnamedControls(panel).isEmpty());
	}

	@Test
	public void theFieldOfASpinnerHasItsName() {
		JPanel panel = new JPanel();
		JSpinner spinner = new JSpinner();
		panel.add(new JLabel("From:"));
		panel.add(spinner);

		Accessibility.nameControls(panel, "Dialog");

		assertEquals("From", spinner.getAccessibleContext().getAccessibleName());
		assertEquals("From", ((JSpinner.DefaultEditor) spinner.getEditor()).getTextField().getAccessibleContext().getAccessibleName());
	}

	@Test
	public void namesThatAreSetAreKept() {
		JPanel panel = new JPanel();
		JTextField field = Accessibility.name(new JTextField(), "Pattern");

		panel.add(new JLabel("Other:"));
		panel.add(field);

		Accessibility.nameControls(panel, "Dialog");

		assertEquals("Pattern", field.getAccessibleContext().getAccessibleName());
	}

	@Test
	public void hintTooltipAndFrameTitleAreUsed() {
		JPanel panel = new JPanel();

		JTextField filter = new JTextField();
		filter.putClientProperty("JTextField.placeholderText", "Filter");

		JButton button = new JButton();
		button.setToolTipText("<html>Open <b>folder</b></html>");

		JTable table = new JTable();
		JScrollPane scrollPane = new JScrollPane(table);
		scrollPane.setBorder(new TitledBorder("Sequences"));

		panel.add(filter);
		panel.add(button);
		panel.add(scrollPane);

		Accessibility.nameControls(panel, "Dialog");

		assertEquals("Filter", filter.getAccessibleContext().getAccessibleName());
		assertEquals("Open folder", button.getAccessibleContext().getAccessibleName());
		assertEquals("Sequences", table.getAccessibleContext().getAccessibleName());
	}

	@Test
	public void theOnlyListOfADialogIsNamedAfterItsTitle() {
		JPanel panel = new JPanel();
		JList<String> list = new JList<String>();
		panel.add(new JScrollPane(list));
		panel.add(new JButton("OK"));

		Accessibility.nameControls(panel, "Select Movie");

		assertEquals("Select Movie", list.getAccessibleContext().getAccessibleName());
	}

	@Test
	public void severalUnnamedControlsAreReported() {
		JPanel panel = new JPanel();
		panel.add(new JScrollPane(new JList<String>()));
		panel.add(new JScrollPane(new JTextArea()));

		Accessibility.nameControls(panel, "Dialog");

		assertEquals(2, Accessibility.getUnnamedControls(panel).size());
	}

}

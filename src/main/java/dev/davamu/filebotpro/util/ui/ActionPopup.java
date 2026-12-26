package dev.davamu.filebotpro.util.ui;

import static javax.swing.SwingUtilities.*;
import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.ui.ThemeSupport.*;

import java.awt.Component;
import java.awt.event.ActionListener;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.List;
import java.util.logging.Level;

import javax.swing.Action;
import javax.swing.Icon;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JSeparator;
import javax.swing.KeyStroke;

import net.miginfocom.swing.MigLayout;

import com.formdev.flatlaf.util.UIScale;

public class ActionPopup extends JPopupMenu {

	protected final JLabel headerLabel = new JLabel();
	protected final JLabel descriptionLabel = new JLabel();
	protected final JLabel statusLabel = new JLabel();

	protected final JPanel actionPanel = new JPanel(new MigLayout("nogrid, insets 0, fill"));

	public ActionPopup(String label, Icon icon) {
		// fix text color (especially on Linux with dark GTK theme)
		setForeground(new JMenuItem().getForeground());

		headerLabel.setText(label);
		headerLabel.setForeground(getForeground());
		headerLabel.setIcon(icon);
		headerLabel.setIconTextGap(5);

		actionPanel.setOpaque(false);

		statusLabel.setFont(statusLabel.getFont().deriveFont(UIScale.scale(10f)));
		statusLabel.setForeground(getPassiveColor());

		setLayout(new MigLayout("nogrid, fill, insets 0"));

		add(headerLabel, "gapx 5 5, gapy 3 1, wrap 3");
		add(new JSeparator(), "growx, wrap 1");
		add(actionPanel, "growx, wrap 0");
		add(new JSeparator(), "growx, wrap 0");
		add(statusLabel, "growx, h 11!, gapx 3, wrap 1");

		// make it look better (e.g. window shadows) by forcing heavy-weight windows
		setLightWeightPopupEnabled(false);
	}

	@Override
	public void show(Component invoker, int x, int y) {
		super.show(invoker, x, y);

		// make sure that the popup window displays above the task bar
		try {
			getWindowAncestor(this).setAlwaysOnTop(true);
		} catch (Exception e) {
			debug.log(Level.WARNING, e, e::getMessage);
		}
	}

	protected JLabel createLabel(String text) {
		JLabel label = new JLabel(text);
		label.setForeground(getForeground());
		return label;
	}

	public void addDescription(String text) {
		actionPanel.add(createLabel(text), "gapx 4 4, growx, wrap 3");
	}

	@Override
	public void addSeparator() {
		actionPanel.add(new JSeparator(), "growx, wrap 1");
	}

	@Override
	public JMenuItem add(Action a) {
		LinkButton link = new LinkButton(a);

		// underline text
		link.setText(String.format("<html><nobr><u>%s</u></nobr></html>", link.getText()));

		// use rollover color
		link.setRolloverEnabled(false);
		link.setColor(link.getRolloverColor());

		// close popup when action is triggered
		link.addActionListener(closeListener);

		// keyboard shortcut hint (e.g. number keys for presets, Ctrl+C)
		KeyStroke key = (KeyStroke) a.getValue(Action.ACCELERATOR_KEY);
		if (key != null) {
			String modifiers = InputEvent.getModifiersExText(key.getModifiers());
			String keyText = KeyEvent.getKeyText(key.getKeyCode());
			JLabel hint = createLabel(modifiers.isEmpty() ? keyText : modifiers + "+" + keyText);
			hint.setForeground(getPassiveColor());
			actionPanel.add(link, "gapx 12 6, growx");
			actionPanel.add(hint, "gapx 6 12, wrap");
		} else {
			actionPanel.add(link, "gapx 12 12, growx, wrap");
		}
		return null;
	}

	/**
	 * Add options that can be ticked without closing the popup, in two columns
	 */
	public void addOptions(List<? extends JCheckBox> options) {
		JPanel panel = new JPanel(new MigLayout("insets 0, wrap 2, gapx 12, gapy 2"));
		panel.setOpaque(false);
		for (JCheckBox option : options) {
			option.setOpaque(false);
			option.setForeground(getForeground());
			panel.add(option);
		}
		actionPanel.add(panel, "gapx 12 12, growx, wrap 3");
	}

	@Override
	public String getLabel() {
		return headerLabel.getText();
	}

	public void setStatus(String string) {
		statusLabel.setText(string);
	}

	private final ActionListener closeListener = evt -> setVisible(false);

}

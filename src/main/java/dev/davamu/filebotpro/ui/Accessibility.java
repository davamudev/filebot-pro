package dev.davamu.filebotpro.ui;

import java.awt.AWTEvent;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dialog;
import java.awt.Frame;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.event.WindowEvent;
import java.util.ArrayList;
import java.util.List;

import javax.accessibility.AccessibleContext;
import javax.swing.AbstractButton;
import javax.swing.CellRendererPane;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JProgressBar;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.JSlider;
import javax.swing.JSpinner;
import javax.swing.JTable;
import javax.swing.JTree;
import javax.swing.border.Border;
import javax.swing.border.CompoundBorder;
import javax.swing.border.TitledBorder;
import javax.swing.table.JTableHeader;
import javax.swing.text.JTextComponent;

import dev.davamu.filebotpro.ui.i18n.Messages;

/**
 * Names for screen readers. A control with a visible text or a label gets its name from it; lists, tables, trees and controls that only show an icon need one of
 * their own.
 */
public final class Accessibility {

	/**
	 * @param name
	 *            what the control is for, which is said in the language of the interface
	 * @return the component, so that it can be named where it is created
	 */
	public static <T extends Component> T name(T component, String name) {
		name = Messages.tr(name);

		AccessibleContext context = component.getAccessibleContext();
		if (context != null) {
			context.setAccessibleName(name);
		}

		// the focus goes to the text field inside of a spinner, so that is what a screen reader reads
		if (component instanceof JSpinner && ((JSpinner) component).getEditor() instanceof JSpinner.DefaultEditor) {
			((JSpinner.DefaultEditor) ((JSpinner) component).getEditor()).getTextField().getAccessibleContext().setAccessibleName(name);
		}
		return component;
	}

	/**
	 * Buttons that only show an icon say what they do in their tooltip: use it as their name
	 */
	public static void nameButtons(Component root) {
		if (root instanceof AbstractButton) {
			AccessibleContext context = root.getAccessibleContext();
			String tooltip = ((JComponent) root).getToolTipText();

			if (context != null && tooltip != null && !tooltip.isBlank() && (context.getAccessibleName() == null || context.getAccessibleName().isBlank())) {
				// tooltips may be HTML
				context.setAccessibleName(Messages.tr(tooltip.replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim()));
			} else if (context != null && root.getParent() instanceof JTextComponent && (context.getAccessibleName() == null || context.getAccessibleName().isBlank())) {
				// the button that a text field shows to empty it
				context.setAccessibleName(Messages.tr("Clear"));
			} else if (context != null && context.getAccessibleName() != null && (((AbstractButton) root).getText() == null || ((AbstractButton) root).getText().isEmpty())) {
				// names that the look and feel sets itself (e.g. the buttons of the title bar)
				String name = Messages.tr(context.getAccessibleName());
				if (!name.equals(context.getAccessibleName())) {
					context.setAccessibleName(name);
				}
			}
		}

		if (root instanceof Container) {
			for (Component child : ((Container) root).getComponents()) {
				nameButtons(child);
			}
		}
	}

	/**
	 * Name the controls of every window and dialog when it opens
	 */
	public static void install() {
		Toolkit.getDefaultToolkit().addAWTEventListener(evt -> {
			if (evt.getID() == WindowEvent.WINDOW_OPENED && evt.getSource() instanceof Window) {
				Window window = (Window) evt.getSource();
				nameControls(window, window instanceof Dialog ? ((Dialog) window).getTitle() : window instanceof Frame ? ((Frame) window).getTitle() : null);
			}
		}, AWTEvent.WINDOW_EVENT_MASK);
	}

	/**
	 * Name what has no name yet: buttons after their tooltip, fields after the label in front of them or the hint they show, and the one list, table, tree or text
	 * of a dialog after its title
	 */
	public static void nameControls(Component root, String title) {
		nameButtons(root);
		labelControls(root);

		List<Component> unnamed = getUnnamedControls(root);
		unnamed.removeIf(it -> it instanceof AbstractButton);

		if (unnamed.size() == 1 && title != null && !title.isBlank()) {
			name(unnamed.get(0), title);
		}
	}

	private static void labelControls(Component root) {
		if (!(root instanceof Container) || isComposite(root)) {
			return;
		}

		Component[] children = ((Container) root).getComponents();

		for (int i = 0; i < children.length; i++) {
			Component control = getControl(children[i]);

			if (control != null && isUnnamed(control)) {
				// a field says what it is for in the label in front of it
				if (i > 0 && children[i - 1] instanceof JLabel) {
					JLabel label = (JLabel) children[i - 1];
					String text = getPlainText(label.getText());

					if (!text.isEmpty() && label.getLabelFor() == null) {
						label.setLabelFor(control);
						name(control, text.replaceAll("\\s*:$", ""));
					}
				}

				// or in the title of the frame around it
				if (isUnnamed(control) && children[i] instanceof JComponent) {
					String title = getTitle(((JComponent) children[i]).getBorder());
					if (title != null && !title.isBlank()) {
						name(control, title);
					}
				}

				// or in the hint that it shows while empty
				if (isUnnamed(control) && control instanceof JComponent) {
					String hint = getPlainText(String.valueOf(((JComponent) control).getClientProperty("JTextField.placeholderText")));
					if (!hint.isEmpty() && !hint.equals("null")) {
						name(control, hint);
					}
				}
			}

			labelControls(children[i]);
		}
	}

	/**
	 * Controls that a screen reader would announce without saying what they are
	 */
	public static List<Component> getUnnamedControls(Component root) {
		List<Component> controls = new ArrayList<Component>();
		collectUnnamedControls(root, controls);
		return controls;
	}

	private static void collectUnnamedControls(Component root, List<Component> controls) {
		if (!root.isVisible() && !(root instanceof Window)) {
			return;
		}

		if ((isControl(root) || root instanceof AbstractButton) && isUnnamed(root)) {
			controls.add(root);
		}

		if (root instanceof Container && !isComposite(root)) {
			for (Component child : ((Container) root).getComponents()) {
				collectUnnamedControls(child, controls);
			}
		}
	}

	private static Component getControl(Component component) {
		if (component instanceof JScrollPane) {
			component = ((JScrollPane) component).getViewport().getView();
		}
		return component != null && isControl(component) ? component : null;
	}

	private static boolean isControl(Component component) {
		return component instanceof JTextComponent || component instanceof JComboBox || component instanceof JSpinner || component instanceof JList || component instanceof JTable || component instanceof JTree || component instanceof JSlider || component instanceof JProgressBar;
	}

	/**
	 * Controls made of other controls that have no name of their own (e.g. the buttons of a spinner)
	 */
	private static boolean isComposite(Component component) {
		return component instanceof JComboBox || component instanceof JSpinner || component instanceof JScrollBar || component instanceof JTableHeader || component instanceof CellRendererPane || component instanceof JTextComponent;
	}

	private static boolean isUnnamed(Component component) {
		AccessibleContext context = component.getAccessibleContext();
		return context != null && (context.getAccessibleName() == null || context.getAccessibleName().isBlank());
	}

	private static String getTitle(Border border) {
		if (border instanceof TitledBorder) {
			return ((TitledBorder) border).getTitle();
		}
		if (border instanceof CompoundBorder) {
			String title = getTitle(((CompoundBorder) border).getOutsideBorder());
			return title != null ? title : getTitle(((CompoundBorder) border).getInsideBorder());
		}
		return null;
	}

	private static String getPlainText(String text) {
		return text == null ? "" : text.replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim();
	}

	private Accessibility() {
		throw new UnsupportedOperationException();
	}

}

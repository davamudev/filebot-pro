package dev.davamu.filebotpro.ui;

import java.awt.Component;
import java.awt.Container;

import javax.accessibility.AccessibleContext;
import javax.swing.AbstractButton;
import javax.swing.JComponent;
import javax.swing.text.JTextComponent;

/**
 * Names for screen readers. A control with a visible text or a label gets its name from it; lists, tables, trees and controls that only show an icon need one of
 * their own.
 */
public final class Accessibility {

	/**
	 * @return the component, so that it can be named where it is created
	 */
	public static <T extends Component> T name(T component, String name) {
		AccessibleContext context = component.getAccessibleContext();
		if (context != null) {
			context.setAccessibleName(name);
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
				context.setAccessibleName(tooltip.replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim());
			} else if (context != null && root.getParent() instanceof JTextComponent && (context.getAccessibleName() == null || context.getAccessibleName().isBlank())) {
				// the button that a text field shows to empty it
				context.setAccessibleName("Clear");
			}
		}

		if (root instanceof Container) {
			for (Component child : ((Container) root).getComponents()) {
				nameButtons(child);
			}
		}
	}

	private Accessibility() {
		throw new UnsupportedOperationException();
	}

}

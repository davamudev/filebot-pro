package dev.davamu.filebotpro.ui;

import java.awt.AWTEvent;
import java.awt.Component;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.Toolkit;
import java.awt.event.ContainerEvent;
import java.beans.PropertyChangeListener;

import javax.swing.AbstractButton;
import javax.swing.CellRendererPane;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JMenuItem;

/**
 * Everything that can be clicked shows the hand cursor while the mouse is over it, and the normal cursor while it is disabled: buttons, check boxes, radio
 * buttons and drop-down lists. Components that set a cursor of their own keep it.
 */
public final class HandCursor {

	private static final String MANAGED = HandCursor.class.getName();

	private static final Cursor HAND = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR);

	private static final PropertyChangeListener ENABLED = evt -> update((Component) evt.getSource());

	private static boolean installed = false;

	public static synchronized void install() {
		if (installed) {
			return;
		}
		installed = true;

		Toolkit.getDefaultToolkit().addAWTEventListener(evt -> {
			if (evt.getID() == ContainerEvent.COMPONENT_ADDED) {
				apply(((ContainerEvent) evt).getChild());
			}
		}, AWTEvent.CONTAINER_EVENT_MASK);
	}

	/**
	 * The component and everything inside it
	 */
	public static void apply(Component c) {
		if (c == null || c instanceof CellRendererPane) {
			return;
		}

		if (isClickable(c) && c instanceof JComponent) {
			JComponent component = (JComponent) c;
			// a cursor that the component sets itself stays
			if (component.getClientProperty(MANAGED) == null && !component.isCursorSet()) {
				component.putClientProperty(MANAGED, Boolean.TRUE);
				component.addPropertyChangeListener("enabled", ENABLED);
				update(component);
			}
		}

		if (c instanceof Container && !(c instanceof JComboBox)) {
			for (Component child : ((Container) c).getComponents()) {
				apply(child);
			}
		}
	}

	private static boolean isClickable(Component c) {
		// not containers such as tabs: their content would show the hand as well
		return (c instanceof AbstractButton && !(c instanceof JMenuItem)) || c instanceof JComboBox;
	}

	private static void update(Component c) {
		// an editable drop-down list is a text field with a button
		boolean editable = c instanceof JComboBox && ((JComboBox<?>) c).isEditable();
		c.setCursor(c.isEnabled() && !editable ? HAND : null);
	}

	private HandCursor() {
		throw new UnsupportedOperationException();
	}

}

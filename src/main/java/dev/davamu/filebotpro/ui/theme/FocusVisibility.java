package dev.davamu.filebotpro.ui.theme;

import java.awt.AWTEvent;
import java.awt.Component;
import java.awt.KeyboardFocusManager;
import java.awt.Toolkit;
import java.awt.event.AWTEventListener;
import java.awt.event.FocusEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.util.function.Predicate;

import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTree;
import javax.swing.SwingUtilities;
import javax.swing.text.JTextComponent;

import com.formdev.flatlaf.FlatClientProperties;

/**
 * Shows which control has the keyboard focus only while the user moves with the keyboard, like web browsers do. After a click the focus border looks like
 * something is selected. Text fields always show it, because it says where the text goes.
 */
public class FocusVisibility implements AWTEventListener {

	private static final FocusVisibility INSTANCE = new FocusVisibility();

	private static final Predicate<JComponent> FOCUS_OWNER = FocusVisibility::isFocusVisible;

	// true after a navigation key, false after a click
	private static boolean keyboard = false;

	public static void install() {
		Toolkit.getDefaultToolkit().removeAWTEventListener(INSTANCE);
		Toolkit.getDefaultToolkit().addAWTEventListener(INSTANCE, AWTEvent.MOUSE_EVENT_MASK | AWTEvent.KEY_EVENT_MASK | AWTEvent.FOCUS_EVENT_MASK);
	}

	/**
	 * @return true if the component has the focus and should show it
	 */
	public static boolean isFocusVisible(Component c) {
		return c == getFocusOwner() && isVisibleFor(c);
	}

	/**
	 * @return true if the control that has the focus should show it
	 */
	static boolean isFocusVisible() {
		return isVisibleFor(getFocusOwner());
	}

	static boolean isVisibleFor(Component focusOwner) {
		return keyboard || focusOwner instanceof JTextComponent;
	}

	private static Component getFocusOwner() {
		return KeyboardFocusManager.getCurrentKeyboardFocusManager().getPermanentFocusOwner();
	}

	@Override
	public void eventDispatched(AWTEvent event) {
		switch (event.getID()) {
		case MouseEvent.MOUSE_PRESSED:
			setKeyboard(false);
			break;
		case KeyEvent.KEY_PRESSED:
			if (isNavigation((KeyEvent) event)) {
				setKeyboard(true);
			}
			break;
		case FocusEvent.FOCUS_GAINED:
			if (event.getSource() instanceof JComponent) {
				follow((JComponent) event.getSource());
			}
			break;
		}
	}

	private static void follow(JComponent c) {
		// lists, tables and trees show their selection in another color without the focus: only the border around them changes (see AppScrollPaneBorder)
		if (c instanceof JTextComponent || c instanceof JList || c instanceof JTable || c instanceof JTree) {
			return;
		}
		if (c.getClientProperty(FlatClientProperties.COMPONENT_FOCUS_OWNER) == null) {
			c.putClientProperty(FlatClientProperties.COMPONENT_FOCUS_OWNER, FOCUS_OWNER);
		}
	}

	private static void setKeyboard(boolean value) {
		if (keyboard == value) {
			return;
		}
		keyboard = value;

		Component focusOwner = getFocusOwner();
		if (focusOwner != null) {
			focusOwner.repaint();

			Component scrollPane = SwingUtilities.getAncestorOfClass(JScrollPane.class, focusOwner);
			if (scrollPane != null) {
				scrollPane.repaint();
			}
		}
	}

	private static boolean isNavigation(KeyEvent event) {
		if ((event.getModifiersEx() & (InputEvent.CTRL_DOWN_MASK | InputEvent.ALT_DOWN_MASK | InputEvent.META_DOWN_MASK)) != 0) {
			return false;
		}

		switch (event.getKeyCode()) {
		case KeyEvent.VK_TAB:
			return true;
		case KeyEvent.VK_UP:
		case KeyEvent.VK_DOWN:
		case KeyEvent.VK_LEFT:
		case KeyEvent.VK_RIGHT:
		case KeyEvent.VK_HOME:
		case KeyEvent.VK_END:
		case KeyEvent.VK_PAGE_UP:
		case KeyEvent.VK_PAGE_DOWN:
		case KeyEvent.VK_SPACE:
			// in a text field these keys belong to the text
			return !(event.getComponent() instanceof JTextComponent);
		default:
			return false;
		}
	}
}

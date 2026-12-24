package dev.davamu.filebotpro.ui.theme;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Component;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;

import javax.swing.JCheckBox;
import javax.swing.JTextField;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The focus is shown after a navigation key and hidden after a click, except in text fields
 */
public class FocusVisibilityTest {

	private final FocusVisibility handler = new FocusVisibility();
	private final JCheckBox checkBox = new JCheckBox();
	private final JTextField textField = new JTextField();

	@BeforeEach
	public void click() {
		handler.eventDispatched(new MouseEvent(checkBox, MouseEvent.MOUSE_PRESSED, 0, 0, 1, 1, 1, false, MouseEvent.BUTTON1));
	}

	private void press(Component c, int key, int modifiers) {
		handler.eventDispatched(new KeyEvent(c, KeyEvent.KEY_PRESSED, 0, modifiers, key, KeyEvent.CHAR_UNDEFINED));
	}

	@Test
	public void clickHidesTheFocusExceptInTextFields() {
		assertFalse(FocusVisibility.isVisibleFor(checkBox));
		assertTrue(FocusVisibility.isVisibleFor(textField));
	}

	@Test
	public void navigationKeysShowTheFocusUntilTheNextClick() {
		for (int key : new int[] { KeyEvent.VK_TAB, KeyEvent.VK_DOWN, KeyEvent.VK_SPACE }) {
			press(checkBox, key, 0);
			assertTrue(FocusVisibility.isVisibleFor(checkBox));
			click();
			assertFalse(FocusVisibility.isVisibleFor(checkBox));
		}
	}

	@Test
	public void shortcutsAndTypingDoNotShowTheFocus() {
		press(checkBox, KeyEvent.VK_A, 0);
		press(checkBox, KeyEvent.VK_RIGHT, InputEvent.CTRL_DOWN_MASK);
		press(textField, KeyEvent.VK_SPACE, 0);
		press(textField, KeyEvent.VK_LEFT, 0);
		assertFalse(FocusVisibility.isVisibleFor(checkBox));

		press(textField, KeyEvent.VK_TAB, 0);
		assertTrue(FocusVisibility.isVisibleFor(checkBox));
	}
}

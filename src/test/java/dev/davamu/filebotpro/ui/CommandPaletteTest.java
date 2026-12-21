package dev.davamu.filebotpro.ui;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.List;
import java.util.stream.Collectors;

import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.KeyStroke;

import org.junit.jupiter.api.Test;

import dev.davamu.filebotpro.ui.CommandPalette.Command;

/**
 * The command palette lists the named key bindings of a component and finds them by any of their words
 */
public class CommandPaletteTest {

	private static Action action(String name) {
		return new AbstractAction(name) {

			@Override
			public void actionPerformed(ActionEvent e) {
			}
		};
	}

	private static void bind(JComponent component, int condition, KeyStroke key, String name) {
		component.getInputMap(condition).put(key, name);
		component.getActionMap().put(name, action(name));
	}

	private static JPanel panel() {
		JPanel panel = new JPanel();
		bind(panel, JComponent.WHEN_IN_FOCUSED_WINDOW, KeyStroke.getKeyStroke(KeyEvent.VK_Z, InputEvent.CTRL_DOWN_MASK), "Undo Last Rename");
		bind(panel, JComponent.WHEN_IN_FOCUSED_WINDOW, KeyStroke.getKeyStroke(KeyEvent.VK_F2, 0), "Plain File Mode");
		bind(panel, JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT, KeyStroke.getKeyStroke(KeyEvent.VK_N, InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK), "Edit All Names");

		// a second key for the same action
		panel.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(KeyEvent.VK_F12, InputEvent.CTRL_DOWN_MASK), "Plain File Mode");

		// one binding per number key, of no use in a list
		bind(panel, JComponent.WHEN_IN_FOCUSED_WINDOW, KeyStroke.getKeyStroke('1', 0), "Preset 1");
		return panel;
	}

	private static List<String> names(List<Command> commands) {
		return commands.stream().map(c -> c.name).collect(Collectors.toList());
	}

	@Test
	public void commands() {
		List<Command> commands = CommandPalette.getCommands(panel());

		assertEquals(List.of("Edit All Names", "Plain File Mode", "Undo Last Rename"), names(commands));
		assertEquals("F2", commands.get(1).shortcut);
		assertTrue(commands.get(0).shortcut.endsWith("+N"), commands.get(0).shortcut);
	}

	@Test
	public void filter() {
		List<Command> commands = CommandPalette.getCommands(panel());

		assertEquals(3, CommandPalette.filter(commands, "").size());
		assertEquals(List.of("Undo Last Rename"), names(CommandPalette.filter(commands, "undo")));
		assertEquals(List.of("Undo Last Rename"), names(CommandPalette.filter(commands, "rename UNDO")));
		assertEquals(List.of("Edit All Names", "Plain File Mode"), names(CommandPalette.filter(commands, "i")));
		assertEquals(List.of(), names(CommandPalette.filter(commands, "nothing")));
	}

	@Test
	public void shortcutText() {
		assertEquals("F6", CommandPalette.getShortcutText(KeyStroke.getKeyStroke(KeyEvent.VK_F6, 0)));
		assertEquals("", CommandPalette.getShortcutText(null));
	}

}

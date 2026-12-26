package dev.davamu.filebotpro.ui;

import static dev.davamu.filebotpro.util.ui.SwingUI.*;
import static java.awt.event.KeyEvent.*;
import static javax.swing.KeyStroke.*;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Window;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import javax.swing.Action;
import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.InputMap;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.Timer;

import dev.davamu.filebotpro.ui.i18n.Messages;
import javax.swing.UIManager;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

import com.formdev.flatlaf.FlatClientProperties;
import com.formdev.flatlaf.util.UIScale;

/**
 * Search box for everything that can be done with the keyboard (Ctrl+K): the actions of the window and of the panel that is open, each with its shortcut. Type a
 * few letters and press Enter to run one, so the list doubles as a cheat sheet of the shortcuts.
 */
public final class CommandPalette {

	/**
	 * An action with the name and the shortcut that the palette shows
	 */
	public static class Command {

		public final String name;
		public final String shortcut;
		public final Action action;
		public final Object source;

		public Command(String name, String shortcut, Action action, Object source) {
			this.name = name;
			this.shortcut = shortcut;
			this.action = action;
			this.source = source;
		}

		@Override
		public String toString() {
			return name;
		}
	}

	// key bindings that are of no use in a list of commands (one per number key, and the same action on a second key)
	private static final Pattern IGNORE = Pattern.compile("Preset \\d|Toggle Match Details|Command Palette");

	/**
	 * Named actions that the component binds to a key, in the window or while one of its children has the focus
	 */
	public static List<Command> getCommands(JComponent component) {
		Map<Action, Command> commands = new LinkedHashMap<Action, Command>();

		for (int condition : new int[] { JComponent.WHEN_IN_FOCUSED_WINDOW, JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT }) {
			InputMap keys = component.getInputMap(condition);
			KeyStroke[] strokes = keys.keys(); // bindings of the component itself, not the ones of the look and feel
			if (strokes == null) {
				continue;
			}

			// the shortest shortcut of an action that has several (e.g. Delete rather than Backspace)
			List<KeyStroke> sorted = new ArrayList<KeyStroke>(List.of(strokes));
			sorted.sort(Comparator.comparing((KeyStroke k) -> getShortcutText(k).length()).thenComparing(CommandPalette::getShortcutText));

			for (KeyStroke stroke : sorted) {
				Object key = keys.get(stroke);
				Action action = component.getActionMap().get(key);
				Object name = action == null ? null : action.getValue(Action.NAME);

				if (name instanceof String && !IGNORE.matcher((String) name).matches()) {
					commands.putIfAbsent(action, new Command((String) name, getShortcutText(stroke), action, component));
				}
			}
		}

		List<Command> list = new ArrayList<Command>(commands.values());
		list.sort(Comparator.comparing(c -> Messages.tr(c.name), String.CASE_INSENSITIVE_ORDER));
		return list;
	}

	/**
	 * Shortcut as it is written in menus, e.g. Ctrl+Shift+N
	 */
	public static String getShortcutText(KeyStroke stroke) {
		if (stroke == null) {
			return "";
		}

		String modifiers = InputEvent.getModifiersExText(stroke.getModifiers());
		String key = stroke.getKeyCode() != VK_UNDEFINED ? KeyEvent.getKeyText(stroke.getKeyCode()) : String.valueOf(stroke.getKeyChar()).toUpperCase(Locale.ROOT);
		return modifiers.isEmpty() ? key : modifiers + "+" + key;
	}

	/**
	 * Commands whose name has every word of the query, in any order
	 */
	public static List<Command> filter(List<Command> commands, String query) {
		String[] words = query.trim().toLowerCase(Locale.ROOT).split("\\s+");

		List<Command> matches = new ArrayList<Command>();
		for (Command command : commands) {
			// in the language of the interface, and in English as in the documentation
			String name = (Messages.tr(command.name) + " " + command.name).toLowerCase(Locale.ROOT);
			boolean match = true;
			for (String word : words) {
				match &= name.contains(word);
			}
			if (match) {
				matches.add(command);
			}
		}
		return matches;
	}

	public static void show(Window owner, List<Command> commands) {
		JDialog dialog = new JDialog(owner, "Command Palette", JDialog.ModalityType.APPLICATION_MODAL);
		dialog.setUndecorated(true);

		JTextField search = new JTextField();
		search.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "Type a command");
		Accessibility.name(search, "Command");

		DefaultListModel<Command> model = new DefaultListModel<Command>();
		JList<Command> list = new JList<Command>(model);
		list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
		list.setVisibleRowCount(12);
		list.setCellRenderer(new CommandRenderer());
		list.setFocusable(false);
		Accessibility.name(list, "Commands");

		Runnable update = () -> {
			model.clear();
			filter(commands, search.getText()).forEach(model::addElement);
			if (model.size() > 0) {
				list.setSelectedIndex(0);
			}
		};

		search.getDocument().addDocumentListener(new DocumentListener() {

			@Override
			public void insertUpdate(DocumentEvent e) {
				update.run();
			}

			@Override
			public void removeUpdate(DocumentEvent e) {
				update.run();
			}

			@Override
			public void changedUpdate(DocumentEvent e) {
				update.run();
			}
		});

		Runnable run = () -> {
			Command command = list.getSelectedValue();
			dialog.dispose();

			if (command != null && command.action.isEnabled()) {
				// once the window has the focus again, like a shortcut pressed in it
				Timer timer = new Timer(150, evt -> command.action.actionPerformed(new ActionEvent(command.source, ActionEvent.ACTION_PERFORMED, command.name)));
				timer.setRepeats(false);
				timer.start();
			}
		};

		// the text field keeps the focus: the arrow keys move through the list
		installAction(search, JComponent.WHEN_FOCUSED, getKeyStroke(VK_DOWN, 0), newAction("Next", evt -> select(list, 1)));
		installAction(search, JComponent.WHEN_FOCUSED, getKeyStroke(VK_UP, 0), newAction("Previous", evt -> select(list, -1)));
		installAction(search, JComponent.WHEN_FOCUSED, getKeyStroke(VK_PAGE_DOWN, 0), newAction("Next Page", evt -> select(list, 10)));
		installAction(search, JComponent.WHEN_FOCUSED, getKeyStroke(VK_PAGE_UP, 0), newAction("Previous Page", evt -> select(list, -10)));
		installAction(search, JComponent.WHEN_FOCUSED, getKeyStroke(VK_ENTER, 0), newAction("Run", evt -> run.run()));
		installAction(search, JComponent.WHEN_FOCUSED, getKeyStroke(VK_ESCAPE, 0), newAction("Close", evt -> dialog.dispose()));

		list.addMouseListener(new MouseAdapter() {

			@Override
			public void mouseClicked(MouseEvent evt) {
				if (list.locationToIndex(evt.getPoint()) >= 0) {
					run.run();
				}
			}
		});

		JScrollPane scrollPane = new JScrollPane(list);
		scrollPane.setBorder(createPadding(6, 0, 0, 0));

		JPanel content = new JPanel(new BorderLayout());
		content.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(UIManager.getColor("Component.borderColor")), createPadding(10, 10, 10, 10)));
		content.add(search, BorderLayout.NORTH);
		content.add(scrollPane, BorderLayout.CENTER);
		dialog.setContentPane(content);

		update.run();
		dialog.pack();
		dialog.setSize(new Dimension(Math.max(UIScale.scale(480), Math.min(UIScale.scale(620), owner.getWidth() / 2)), dialog.getHeight()));

		// near the top of the window, where the eyes already are
		dialog.setLocation(owner.getX() + (owner.getWidth() - dialog.getWidth()) / 2, owner.getY() + Math.min(110, owner.getHeight() / 6));
		dialog.setVisible(true);
	}

	private static void select(JList<?> list, int step) {
		int size = list.getModel().getSize();
		if (size > 0) {
			int index = Math.max(0, Math.min(size - 1, list.getSelectedIndex() + step));
			list.setSelectedIndex(index);
			list.ensureIndexIsVisible(index);
		}
	}

	/**
	 * Name on the left and shortcut on the right
	 */
	private static class CommandRenderer extends JPanel implements javax.swing.ListCellRenderer<Command> {

		private final DefaultListCellRenderer name = new DefaultListCellRenderer();
		private final DefaultListCellRenderer shortcut = new DefaultListCellRenderer();

		public CommandRenderer() {
			super(new BorderLayout(UIScale.scale(12), 0));
			add(name, BorderLayout.CENTER);
			add(shortcut, BorderLayout.EAST);
		}

		@Override
		public Component getListCellRendererComponent(JList<? extends Command> list, Command value, int index, boolean isSelected, boolean cellHasFocus) {
			name.getListCellRendererComponent(list, Messages.tr(value.name), index, isSelected, false);
			shortcut.getListCellRendererComponent(list, value.shortcut, index, isSelected, false);

			name.setEnabled(value.action.isEnabled());

			// shortcuts in the muted color of the theme, unless the row is selected
			Color muted = UIManager.getColor("Label.disabledForeground");
			if (!isSelected && muted != null) {
				shortcut.setForeground(muted);
			}

			name.setOpaque(false);
			shortcut.setOpaque(false);
			name.setBorder(createPadding(4, 8, 4, 0));
			shortcut.setBorder(createPadding(4, 0, 4, 8));

			setOpaque(isSelected);
			setBackground(name.getBackground());
			return this;
		}
	}

	private CommandPalette() {
		throw new UnsupportedOperationException();
	}

}

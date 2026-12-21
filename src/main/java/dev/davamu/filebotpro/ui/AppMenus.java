package dev.davamu.filebotpro.ui;

import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.Settings.*;
import static dev.davamu.filebotpro.util.ui.SwingUI.*;

import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.ActionEvent;
import java.io.File;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;

import javax.swing.ButtonGroup;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPopupMenu;
import javax.swing.JRadioButtonMenuItem;
import javax.swing.UIManager;

import dev.davamu.filebotpro.ResourceManager;
import dev.davamu.filebotpro.DataUpdate;
import dev.davamu.filebotpro.Diagnostics;
import dev.davamu.filebotpro.UpdateCheck;
import dev.davamu.filebotpro.UserData;
import dev.davamu.filebotpro.UserFiles;
import dev.davamu.filebotpro.platform.mac.CommandLineTool;
import dev.davamu.filebotpro.util.FileUtilities.ExtensionFileFilter;
import dev.davamu.filebotpro.ui.theme.Accent;
import dev.davamu.filebotpro.ui.theme.Theme;
import dev.davamu.filebotpro.ui.theme.ThemeManager;
import com.formdev.flatlaf.FlatClientProperties;
import com.formdev.flatlaf.extras.FlatSVGIcon;

/**
 * Appearance (light / dark / system) and help menus shown in the navigation rail.
 */
public final class AppMenus {

	public static JButton createAppearanceButton() {
		JButton button = createRailButton(getThemeSymbol(ThemeManager.getTheme()), "Appearance");

		button.addActionListener(evt -> {
			JPopupMenu menu = new JPopupMenu();
			ButtonGroup group = new ButtonGroup();
			for (Theme theme : Theme.values()) {
				JRadioButtonMenuItem item = new JRadioButtonMenuItem(theme.getLabel(), ResourceManager.getSvgIcon(getThemeSymbol(theme), 16, AppMenus::getMenuIconColor));
				item.setSelected(theme == ThemeManager.getTheme());
				if (item.isSelected()) {
					item.putClientProperty(FlatClientProperties.STYLE_CLASS, "semibold");
				}
				item.addActionListener(e -> ThemeManager.setTheme(theme));
				group.add(item);
				menu.add(item);
			}

			// accent color
			menu.addSeparator();
			ButtonGroup accents = new ButtonGroup();
			for (Accent accent : Accent.values()) {
				JRadioButtonMenuItem item = new JRadioButtonMenuItem(accent.name(), new AccentIcon(accent.getColor()));
				item.setSelected(accent == ThemeManager.getAccent());
				if (item.isSelected()) {
					item.putClientProperty(FlatClientProperties.STYLE_CLASS, "semibold");
				}
				item.addActionListener(e -> ThemeManager.setAccent(accent));
				accents.add(item);
				menu.add(item);
			}
			showMenu(menu, button);
		});

		// keep the icon in sync with the selected theme
		ThemeManager.addThemeListener(() -> button.setIcon(createRailIcon(getThemeSymbol(ThemeManager.getTheme()))));
		return button;
	}

	/**
	 * Dot in the accent color for the Appearance menu
	 */
	private static class AccentIcon implements Icon {

		private final Color color;

		public AccentIcon(Color color) {
			this.color = color;
		}

		@Override
		public void paintIcon(Component c, Graphics g, int x, int y) {
			Graphics2D g2 = (Graphics2D) g.create();
			g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g2.setColor(color);
			g2.fillOval(x + 2, y + 2, 12, 12);
			g2.dispose();
		}

		@Override
		public int getIconWidth() {
			return 16;
		}

		@Override
		public int getIconHeight() {
			return 16;
		}
	}

	public static JButton createHelpButton() {
		JButton button = createRailButton("help", "Help");

		button.addActionListener(evt -> {
			JPopupMenu menu = new JPopupMenu();
			menu.add(createLink("Getting Started", getApplicationProperty("link.intro")));
			menu.add(createLink("Format Expressions", getApplicationProperty("link.format")));
			menu.add(createLink("FAQ", getApplicationProperty("link.faq")));
			menu.add(createLink("Troubleshooting", getApplicationProperty("link.help")));
			menu.addSeparator();

			// every action of the window and of the open panel, with its shortcut
			if (getWindow(button) instanceof MainFrame) {
				JMenuItem palette = new JMenuItem("Command palette…");
				palette.setAccelerator(javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_K, java.awt.Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()));
				palette.addActionListener(e -> ((MainFrame) getWindow(button)).showCommandPalette());
				menu.add(palette);
			}

			JMenuItem preferences = new JMenuItem("Preferences…");
			preferences.setAccelerator(javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_COMMA, java.awt.Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()));
			preferences.addActionListener(e -> dev.davamu.filebotpro.ui.prefs.PreferencesDialog.showDialog(getWindow(button)));
			menu.add(preferences);

			JMenuItem watch = new JMenuItem("Watch folders…");
			watch.setAccelerator(javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_W, java.awt.Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx() | java.awt.event.InputEvent.SHIFT_DOWN_MASK));
			watch.addActionListener(e -> dev.davamu.filebotpro.ui.watch.WatchFoldersDialog.showDialog(getWindow(button)));
			menu.add(watch);

			JMenuItem welcome = new JMenuItem("Show welcome screen");
			welcome.addActionListener(e -> WelcomeDialog.showWelcome(getWindow(button)));
			menu.add(welcome);

			JMenuItem properties = new JMenuItem("System properties…");
			properties.addActionListener(e -> SystemPropertiesDialog.show(getWindow(button)));
			menu.add(properties);

			JMenuItem diagnostics = new JMenuItem("Save diagnostic report…");
			diagnostics.addActionListener(e -> saveDiagnostics(e));
			menu.add(diagnostics);

			JMenuItem export = new JMenuItem("Export user data…");
			export.addActionListener(e -> exportUserData(e));
			menu.add(export);

			JMenuItem restore = new JMenuItem("Restore user data…");
			restore.addActionListener(e -> restoreUserData(e));
			menu.add(restore);

			if (CommandLineTool.isAvailable()) {
				menu.add(createCommandLineToolItem());
			}

			if (UpdateCheck.isAvailable()) {
				JCheckBoxMenuItem updates = new JCheckBoxMenuItem("Check for updates at startup", UpdateCheck.isEnabled());
				updates.addActionListener(e -> UpdateCheck.setEnabled(updates.isSelected()));
				menu.add(updates);
			}

			if (DataUpdate.isAvailable()) {
				JCheckBoxMenuItem data = new JCheckBoxMenuItem("Update detection data weekly", DataUpdate.isEnabled());
				data.setToolTipText("Download new movie, series, anime and disc indexes about once a week (applied on the next start)");
				data.addActionListener(e -> DataUpdate.setEnabled(data.isSelected()));
				menu.add(data);
			}

			JMenuItem about = new JMenuItem("About " + getApplicationName());
			about.addActionListener(e -> AboutDialog.showAbout(getWindow(button)));
			menu.add(about);

			showMenu(menu, button);
		});

		return button;
	}

	private static void saveDiagnostics(ActionEvent evt) {
		File zip = UserFiles.showSaveDialogSelectFile(false, new File(Diagnostics.getDefaultFileName()), "Save diagnostic report", evt);
		if (zip == null) {
			return;
		}

		// reading the versions of the native tools takes a moment
		newSwingWorker(() -> Diagnostics.export(zip), entries -> {
			log.info(String.format("Diagnostic report saved to %s. It contains the names of the files in your logs: have a look before you share it.", zip.getName()));
			UserFiles.revealFiles(List.of(zip));
		}).execute();
	}

	private static void exportUserData(ActionEvent evt) {
		File zip = UserFiles.showSaveDialogSelectFile(false, new File(UserData.getDefaultFileName()), "Export user data", evt);
		if (zip == null) {
			return;
		}

		try {
			UserData.export(zip);
			log.info(String.format("Settings, presets and history exported to %s", zip.getName()));
		} catch (Exception e) {
			log.log(Level.WARNING, "Failed to export user data: " + e.getMessage(), e);
		}
	}

	private static void restoreUserData(ActionEvent evt) {
		List<File> files = UserFiles.showLoadDialogSelectFiles(false, false, null, new ExtensionFileFilter("zip"), "Restore user data", evt);
		if (files.isEmpty()) {
			return;
		}

		Component parent = getWindow(evt.getSource());
		String message = "Settings and presets will be replaced and the history will be merged.\nRestart the application afterwards to apply all settings.\n\nOnly restore backups you made yourself: a backup can change system properties and API keys,\nso one from an untrusted source may redirect requests or run unwanted code.";
		if (JOptionPane.showConfirmDialog(parent, message, "Restore user data", JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.OK_OPTION) {
			return;
		}

		try {
			UserData.restore(files.get(0));
			log.info("User data restored. Please restart the application.");
		} catch (Exception e) {
			log.log(Level.WARNING, "Failed to restore user data: " + e.getMessage(), e);
		}
	}

	/**
	 * Install or remove the filebot-pro command in /usr/local/bin (macOS app bundle, asks for the administrator password)
	 */
	private static JMenuItem createCommandLineToolItem() {
		String command = getApplicationId();
		boolean installed = CommandLineTool.isInstalled();

		JMenuItem item = new JMenuItem(String.format(installed ? "Remove '%s' command…" : "Install '%s' command…", command));
		item.addActionListener(evt -> CompletableFuture.runAsync(() -> {
			try {
				if (installed ? CommandLineTool.remove() : CommandLineTool.install()) {
					log.info(installed ? String.format("Removed %s", CommandLineTool.getLink()) : String.format("Installed %s: run %s in the Terminal", CommandLineTool.getLink(), command));
				}
			} catch (Exception e) {
				log.log(Level.WARNING, String.format("Failed to %s the %s command: %s", installed ? "remove" : "install", command, e.getMessage()), e);
			}
		}));
		return item;
	}

	private static JMenuItem createLink(String title, String uri) {
		JMenuItem item = new JMenuItem(title);
		item.addActionListener(evt -> openURI(uri));
		return item;
	}

	private static void showMenu(JPopupMenu menu, Component invoker) {
		menu.show(invoker, invoker.getWidth() + 6, invoker.getHeight() - menu.getPreferredSize().height);
	}

	private static JButton createRailButton(String symbol, String tooltip) {
		JButton button = new JButton(createRailIcon(symbol));
		button.setToolTipText(tooltip);
		button.getAccessibleContext().setAccessibleName(tooltip);
		button.putClientProperty(FlatClientProperties.STYLE_CLASS, "ghost");
		button.putClientProperty(FlatClientProperties.STYLE, "arc: 12; margin: 8,8,8,8");
		button.setFocusable(false);
		return button;
	}

	private static FlatSVGIcon createRailIcon(String symbol) {
		return ResourceManager.getSvgIcon(symbol, 20, () -> UIManager.getColor("App.sidebar.foreground"));
	}

	private static Color getMenuIconColor() {
		return UIManager.getColor("MenuItem.foreground");
	}

	private static String getThemeSymbol(Theme theme) {
		switch (theme) {
		case Light:
			return "theme-light";
		case Dark:
			return "theme-dark";
		default:
			return "theme-system";
		}
	}

	private AppMenus() {
		throw new UnsupportedOperationException();
	}

}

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

import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JOptionPane;
import javax.swing.UIManager;

import dev.davamu.filebotpro.ResourceManager;
import dev.davamu.filebotpro.Diagnostics;
import dev.davamu.filebotpro.UserData;
import dev.davamu.filebotpro.UserFiles;
import dev.davamu.filebotpro.platform.mac.CommandLineTool;
import dev.davamu.filebotpro.ui.i18n.Messages;
import dev.davamu.filebotpro.util.FileUtilities.ExtensionFileFilter;
import com.formdev.flatlaf.FlatClientProperties;
import com.formdev.flatlaf.extras.FlatSVGIcon;

/**
 * The buttons of the navigation rail, and the actions of the Advanced page of the preferences.
 */
public final class AppMenus {

	/**
	 * The settings of the application, with what the Appearance and Help menus used to hold
	 */
	public static JButton createPreferencesButton() {
		JButton button = createRailButton("icons/gear", "Preferences");
		button.addActionListener(evt -> dev.davamu.filebotpro.ui.prefs.PreferencesDialog.showDialog(getWindow(button)));
		return button;
	}

	/**
	 * Dot in the accent color
	 */
	public static class AccentIcon implements Icon {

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

	public static void saveDiagnostics(ActionEvent evt) {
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

	public static void exportUserData(ActionEvent evt) {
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

	public static void restoreUserData(ActionEvent evt) {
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
	 * Install or remove the filebot-pro command in /usr/local/bin (macOS app bundle, asks for the administrator password), or nothing where there is no such
	 * command
	 */
	public static JButton createCommandLineToolButton() {
		if (!CommandLineTool.isAvailable()) {
			return null;
		}

		String command = getApplicationId();
		boolean installed = CommandLineTool.isInstalled();

		JButton item = new JButton(String.format(installed ? "Remove '%s' command…" : "Install '%s' command…", command));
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

	private static JButton createRailButton(String symbol, String tooltip) {
		JButton button = new JButton(createRailIcon(symbol));
		button.setToolTipText(tooltip);
		button.getAccessibleContext().setAccessibleName(Messages.tr(tooltip));
		button.putClientProperty(FlatClientProperties.STYLE_CLASS, "ghost");
		button.putClientProperty(FlatClientProperties.STYLE, "arc: 12; margin: 8,8,8,8");
		button.setFocusable(false);
		return button;
	}

	private static FlatSVGIcon createRailIcon(String symbol) {
		return ResourceManager.getSvgIcon(symbol, 20, () -> UIManager.getColor("App.sidebar.foreground"));
	}

	private AppMenus() {
		throw new UnsupportedOperationException();
	}

}

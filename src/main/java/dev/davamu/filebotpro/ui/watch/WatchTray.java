package dev.davamu.filebotpro.ui.watch;

import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.Settings.*;

import java.awt.Frame;
import java.awt.Image;
import java.awt.MenuItem;
import java.awt.PopupMenu;
import java.awt.SystemTray;
import java.awt.TrayIcon;
import java.awt.event.WindowEvent;
import java.util.Comparator;
import java.util.List;
import java.util.logging.Level;

import javax.swing.JFrame;
import javax.swing.SwingUtilities;

import dev.davamu.filebotpro.ResourceManager;
import dev.davamu.filebotpro.ui.i18n.Messages;

/**
 * While folders are watched, the window can be put away: minimizing it leaves an icon in the notification area that brings it back. The icon and its menu
 * are not Swing components, so their texts are translated here
 */
public class WatchTray {

	private final JFrame frame;
	private final WatchManager manager;

	private TrayIcon icon;

	private WatchTray(JFrame frame, WatchManager manager) {
		this.frame = frame;
		this.manager = manager;
	}

	public static void install(JFrame frame, WatchManager manager) {
		if (!SystemTray.isSupported()) {
			return;
		}

		WatchTray tray = new WatchTray(frame, manager);
		manager.addListener(() -> SwingUtilities.invokeLater(tray::update));

		frame.addWindowStateListener(evt -> {
			if ((evt.getNewState() & Frame.ICONIFIED) != 0 && tray.icon != null) {
				frame.setVisible(false);
			}
		});

		SwingUtilities.invokeLater(tray::update);
	}

	private void update() {
		try {
			if (manager.isWatching() && icon == null) {
				icon = new TrayIcon(getImage(), Messages.tr(getApplicationName() + " is watching folders"), createMenu());
				icon.setImageAutoSize(true);
				icon.addActionListener(evt -> restore());
				SystemTray.getSystemTray().add(icon);
			} else if (!manager.isWatching() && icon != null) {
				SystemTray.getSystemTray().remove(icon);
				icon = null;

				// never leave the window hidden without a way back
				if (!frame.isVisible()) {
					restore();
				}
			}
		} catch (Exception e) {
			debug.log(Level.WARNING, e, e::toString);
			icon = null;
		}
	}

	private PopupMenu createMenu() {
		PopupMenu menu = new PopupMenu();

		MenuItem open = new MenuItem(Messages.tr("Open " + getApplicationName()));
		open.addActionListener(evt -> restore());
		menu.add(open);

		MenuItem watch = new MenuItem(Messages.tr("Watch Folders…"));
		watch.addActionListener(evt -> {
			restore();
			WatchFoldersDialog.showDialog(frame);
		});
		menu.add(watch);

		menu.addSeparator();

		MenuItem exit = new MenuItem(Messages.tr("Exit"));
		exit.addActionListener(evt -> {
			restore();
			frame.dispatchEvent(new WindowEvent(frame, WindowEvent.WINDOW_CLOSING));
		});
		menu.add(exit);

		return menu;
	}

	private void restore() {
		SwingUtilities.invokeLater(() -> {
			frame.setVisible(true);
			frame.setExtendedState(frame.getExtendedState() & ~Frame.ICONIFIED);
			frame.toFront();
		});
	}

	private static Image getImage() {
		// the smallest application icon that is large enough for the notification area
		List<Image> images = ResourceManager.getApplicationIconImages();
		int size = SystemTray.getSystemTray().getTrayIconSize().height;
		return images.stream().filter(i -> i.getHeight(null) >= size).min(Comparator.comparingInt(i -> i.getHeight(null))).orElse(images.get(images.size() - 1));
	}

}

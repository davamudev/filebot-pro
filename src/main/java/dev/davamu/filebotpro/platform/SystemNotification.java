package dev.davamu.filebotpro.platform;

import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.Settings.*;

import java.awt.GraphicsEnvironment;
import java.awt.Image;
import java.awt.SystemTray;
import java.awt.Taskbar;
import java.awt.TrayIcon;
import java.awt.Window;
import java.util.List;
import java.util.logging.Level;

import javax.swing.Timer;

import com.sun.jna.Platform;

import dev.davamu.filebotpro.ResourceManager;

/**
 * Tell the user that a long task is done while they are working in another application: the window asks for attention in the taskbar or dock, and the system
 * shows a notification. Nothing happens while the window is in front, or with -Dapplication.notify=false
 */
public final class SystemNotification {

	// tasks that are done before the user has had time to switch to something else need no notification
	private static final long MIN_DURATION = 10_000;

	// time that the notification icon stays in the notification area on Windows
	private static final int TRAY_ICON_TIMEOUT = 15_000;

	public static boolean isEnabled() {
		return !"false".equalsIgnoreCase(System.getProperty("application.notify")) && !GraphicsEnvironment.isHeadless();
	}

	/**
	 * @param startTime
	 *            time the task was started, in milliseconds
	 */
	public static void taskFinished(Window window, String message, long startTime) {
		if (!isEnabled() || window == null || System.currentTimeMillis() - startTime < MIN_DURATION) {
			return;
		}

		// in the language of the interface
		String text = dev.davamu.filebotpro.ui.i18n.Messages.tr(message);

		// the window gets the focus back a moment after the progress dialog has been closed
		Timer timer = new Timer(500, evt -> {
			if (!window.isActive()) {
				requestAttention(window);
				show(getApplicationName(), text);
			}
		});
		timer.setRepeats(false);
		timer.start();
	}

	/**
	 * Tell the user about something that has happened in the background, whether or not they want to know about long tasks
	 *
	 * @param message
	 *            in the language of the interface
	 */
	public static void tell(String message) {
		if (!GraphicsEnvironment.isHeadless()) {
			javax.swing.SwingUtilities.invokeLater(() -> show(getApplicationName(), message));
		}
	}

	private static void requestAttention(Window window) {
		try {
			if (Taskbar.isTaskbarSupported() && Taskbar.getTaskbar().isSupported(Taskbar.Feature.USER_ATTENTION_WINDOW)) {
				Taskbar.getTaskbar().requestWindowUserAttention(window);
			}
		} catch (Throwable e) {
			debug.log(Level.FINE, e, e::toString);
		}
	}

	private static void show(String title, String message) {
		try {
			if (Platform.isMac()) {
				execute(List.of("osascript", "-e", String.format("display notification \"%s\" with title \"%s\"", escape(message), escape(title))));
			} else if (Platform.isWindows()) {
				showTrayMessage(title, message);
			} else {
				// notification service of the desktop (libnotify), if it is installed
				execute(List.of("notify-send", "--app-name=" + title, "--", title, message));
			}
		} catch (Throwable e) {
			debug.log(Level.FINE, e, e::toString);
		}
	}

	private static void showTrayMessage(String title, String message) throws Exception {
		if (!SystemTray.isSupported()) {
			return;
		}

		List<Image> images = ResourceManager.getApplicationIconImages();
		if (images.isEmpty()) {
			return;
		}

		TrayIcon icon = new TrayIcon(images.get(0), title);
		icon.setImageAutoSize(true);
		SystemTray.getSystemTray().add(icon);
		icon.displayMessage(title, message, TrayIcon.MessageType.INFO);

		// the icon is only there to show the message
		Timer timer = new Timer(TRAY_ICON_TIMEOUT, evt -> SystemTray.getSystemTray().remove(icon));
		timer.setRepeats(false);
		timer.start();
	}

	private static void execute(List<String> command) throws Exception {
		new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
	}

	/**
	 * Text inside of an AppleScript string
	 */
	static String escape(String text) {
		return text.replace("\\", "\\\\").replace("\"", "\\\"");
	}

	private SystemNotification() {
		throw new UnsupportedOperationException();
	}

}

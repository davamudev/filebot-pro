package dev.davamu.filebotpro.ui;

import static dev.davamu.filebotpro.util.ui.notification.Direction.*;

import java.awt.GraphicsEnvironment;
import java.util.concurrent.Callable;
import java.util.logging.Formatter;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;

import javax.swing.Icon;
import javax.swing.SwingUtilities;

import dev.davamu.filebotpro.ResourceManager;
import dev.davamu.filebotpro.util.ui.notification.MessageNotification;
import dev.davamu.filebotpro.util.ui.notification.NotificationManager;
import dev.davamu.filebotpro.util.ui.notification.QueueNotificationLayout;

public class NotificationHandler extends Handler {

	private final String title;
	private final int timeout;
	private final NotificationManager manager;

	public NotificationHandler(String title) {
		this(title, 2500, new NotificationManager(new QueueNotificationLayout(SOUTH_EAST, NORTH), 5));
	}

	public NotificationHandler(String title, int timeout, NotificationManager manager) {
		this.title = title;
		this.timeout = timeout;
		this.manager = manager;

		setFormatter(new SimpleMessageFormatter());
		setLevel(Level.INFO);
	}

	private static final ThreadLocal<Level> MUTED = new ThreadLocal<Level>();

	/**
	 * Run a task that works in the background: what it logs on this thread opens no message windows
	 */
	public static <T> T muted(Callable<T> task) throws Exception {
		return muted(Level.OFF, task);
	}

	/**
	 * Run a task that logs each file: only what goes wrong opens a message window
	 */
	public static <T> T quiet(Callable<T> task) throws Exception {
		return muted(Level.WARNING, task);
	}

	private static <T> T muted(Level level, Callable<T> task) throws Exception {
		MUTED.set(level);
		try {
			return task.call();
		} finally {
			MUTED.remove();
		}
	}

	@Override
	public void publish(LogRecord record) {
		// fail gracefully on an headless machine
		if (GraphicsEnvironment.isHeadless() || MUTED.get() != null && record.getLevel().intValue() < MUTED.get().intValue())
			return;

		String message = dev.davamu.filebotpro.ui.i18n.Messages.tr(getFormatter().format(record));
		Level level = record.getLevel();

		SwingUtilities.invokeLater(() -> {
			if (level == Level.INFO) {
				show(message, ResourceManager.getIcon("message.info"), timeout * 1);
			} else if (level == Level.WARNING) {
				show(message, ResourceManager.getIcon("message.warning"), timeout * 2);
			} else if (level == Level.SEVERE) {
				show(message, ResourceManager.getIcon("message.error"), timeout * 3);
			}
		});
	}

	protected void show(String message, Icon icon, int timeout) {
		manager.show(new MessageNotification(title, message, icon, timeout));
	}

	@Override
	public void close() throws SecurityException {

	}

	@Override
	public void flush() {

	}

	public static class SimpleMessageFormatter extends Formatter {

		@Override
		public String format(LogRecord record) {
			String message = record.getMessage();
			if (message == null && record.getThrown() != null) {
				message = record.getThrown().toString();
			}
			return message;
		}
	}

}

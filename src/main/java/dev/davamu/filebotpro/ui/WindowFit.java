package dev.davamu.filebotpro.ui;

import java.awt.AWTEvent;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.GraphicsConfiguration;
import java.awt.GraphicsEnvironment;
import java.awt.Insets;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.event.WindowEvent;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JScrollPane;
import javax.swing.RootPaneContainer;
import javax.swing.SwingUtilities;

import com.formdev.flatlaf.util.UIScale;

/**
 * Windows grow when they open if what they show does not fit, e.g. because the texts of another language are longer than the ones the window was sized for,
 * or because a window has a fixed size. They never grow beyond the screen.
 */
public final class WindowFit {

	private static boolean installed = false;

	public static synchronized void install() {
		if (installed) {
			return;
		}
		installed = true;

		Toolkit.getDefaultToolkit().addAWTEventListener(evt -> {
			if (evt.getID() == WindowEvent.WINDOW_OPENED && (evt.getSource() instanceof JDialog || evt.getSource() instanceof JFrame)) {
				// after the texts of the window have been translated
				Window window = (Window) evt.getSource();
				SwingUtilities.invokeLater(() -> fit(window));
			}
		}, AWTEvent.WINDOW_EVENT_MASK);
	}

	/**
	 * @return size of a window that goes with the size of the interface, but is not made larger than the screen
	 */
	public static Dimension scale(int width, int height) {
		Dimension size = UIScale.scale(new Dimension(width, height));
		if (UIScale.getUserScaleFactor() > 1 && !GraphicsEnvironment.isHeadless()) {
			Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
			size.width = Math.max(width, Math.min(size.width, screen.width));
			size.height = Math.max(height, Math.min(size.height, screen.height));
		}
		return size;
	}

	/**
	 * The content of a window that cannot be resized: it scrolls if the screen is too small for all of it
	 */
	public static JScrollPane scroll(JComponent content) {
		JScrollPane pane = new JScrollPane(content, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
		pane.setBorder(BorderFactory.createEmptyBorder());
		pane.getVerticalScrollBar().setUnitIncrement(UIScale.scale(16));
		return pane;
	}

	/**
	 * Make the window large enough for the smallest size its content can take, but not larger than the screen, keeping its center where it was
	 */
	public static void fit(Window window) {
		if (!window.isShowing() || !(window instanceof RootPaneContainer)) {
			return;
		}

		Dimension size = window.getSize();
		Dimension needed = getNeededSize(window);
		Rectangle screen = getScreenBounds(window);
		int width = Math.min(Math.max(size.width, needed.width), screen.width);
		int height = Math.min(Math.max(size.height, needed.height), screen.height);
		if ((width == size.width && height == size.height) || (window instanceof JFrame && width <= size.width && height <= size.height)) {
			return;
		}

		// around the center, and on the screen
		int x = window.getX() - (width - size.width) / 2;
		int y = window.getY() - (height - size.height) / 2;
		x = Math.max(screen.x, Math.min(x, screen.x + screen.width - width));
		y = Math.max(screen.y, Math.min(y, screen.y + screen.height - height));

		window.setBounds(x, y, width, height);
		window.validate();
	}

	/**
	 * The minimum size of the content (lists and text areas can shrink, fixed texts and buttons cannot), with the frame of the window around it
	 */
	static Dimension getNeededSize(Window window) {
		Container content = ((RootPaneContainer) window).getContentPane();
		Dimension minimum = measure(content);
		Insets frame = window.getInsets();

		// the content pane is not all of the window: title bar of the look and feel, menu bar
		Dimension outer = window.getSize();
		Dimension inner = content.getSize();
		int extraWidth = inner.width > 0 ? outer.width - inner.width : frame.left + frame.right;
		int extraHeight = inner.height > 0 ? outer.height - inner.height : frame.top + frame.bottom;

		return new Dimension(minimum.width + extraWidth, minimum.height + extraHeight);
	}

	static Dimension measure(Container content) {
		if (content instanceof JScrollPane && ((JScrollPane) content).getViewport().getView() instanceof Container) {
			return measure((Container) ((JScrollPane) content).getViewport().getView());
		}

		// from the start, because what MigLayout remembers depends on the current size
		content.invalidate();
		Dimension minimum = content.getMinimumSize();

		// it moves the components to measure them, and nothing else may put them back
		content.validate();
		return minimum;
	}

	private static Rectangle getScreenBounds(Window window) {
		GraphicsConfiguration gc = window.getGraphicsConfiguration();
		Rectangle bounds = gc.getBounds();
		Insets insets = Toolkit.getDefaultToolkit().getScreenInsets(gc);
		return new Rectangle(bounds.x + insets.left, bounds.y + insets.top, bounds.width - insets.left - insets.right, bounds.height - insets.top - insets.bottom);
	}

	private WindowFit() {
		throw new UnsupportedOperationException();
	}

}

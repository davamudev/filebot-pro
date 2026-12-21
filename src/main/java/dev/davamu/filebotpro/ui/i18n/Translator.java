package dev.davamu.filebotpro.ui.i18n;

import java.awt.AWTEvent;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dialog;
import java.awt.Frame;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.event.ContainerEvent;
import java.awt.event.WindowEvent;
import java.beans.PropertyChangeListener;
import java.util.Locale;

import javax.swing.AbstractButton;
import javax.swing.CellRendererPane;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.border.Border;
import javax.swing.border.CompoundBorder;
import javax.swing.border.TitledBorder;
import javax.swing.table.TableColumn;
import javax.swing.text.JTextComponent;

/**
 * Shows the interface in the language of the catalog: every label, button, tooltip, title and column heading is looked up when it comes on screen and whenever
 * its text changes. Texts that the catalog does not know (file names, titles of movies, ...) stay as they are; with the English catalog nothing is installed.
 */
public final class Translator {

	/**
	 * Client property of a component that shows data (a title, a file name), which must never be read as a text of the interface: Boolean.TRUE keeps the
	 * texts of the component itself (e.g. the titles of tabs), {@link #ALL} keeps everything inside it as well
	 */
	public static final String KEEP = "Translator.keep";
	public static final String ALL = "all";

	private static final String TRANSLATED = "Translator.source";
	private static final String PLACEHOLDER = "JTextField.placeholderText";

	private static boolean installed = false;

	// the catalog of the interface (another one in tests)
	static Messages catalog = Messages.getInstance();

	public static synchronized void install() {
		Messages messages = Messages.getInstance();

		// the dialogs of Swing itself (OK, Cancel, file choosers) in the same language
		Locale locale = Locale.forLanguageTag(Messages.getLanguage());
		UIManager.getDefaults().setDefaultLocale(locale);
		JComponent.setDefaultLocale(locale);

		if (installed || messages.isEmpty()) {
			return;
		}
		installed = true;

		Toolkit.getDefaultToolkit().addAWTEventListener(evt -> {
			if (evt.getID() == ContainerEvent.COMPONENT_ADDED) {
				Component child = ((ContainerEvent) evt).getChild();
				if (!isData(child.getParent())) {
					translate(child);
				}
			} else if (evt.getID() == WindowEvent.WINDOW_OPENED && evt.getSource() instanceof Window) {
				translate((Window) evt.getSource());
			}
		}, AWTEvent.CONTAINER_EVENT_MASK | AWTEvent.WINDOW_EVENT_MASK);
	}

	// texts that are set later (e.g. a status line) are translated as well
	private static final PropertyChangeListener CHANGE = evt -> {
		Object source = evt.getSource();
		if (source instanceof javax.swing.JComboBox && evt.getPropertyName().equals("renderer")) {
			translateItems((javax.swing.JComboBox<?>) source);
		} else if (source instanceof Component && evt.getNewValue() != null) {
			// a component that is not part of a window is being prepared to paint a cell: its text is data
			if (!((Component) source).isDisplayable() || isData((Component) source)) {
				return;
			}

			String name = evt.getPropertyName();
			if (name.equals("text") || name.equals("ToolTipText") || name.equals("title") || name.equals(PLACEHOLDER)) {
				// after the change is complete
				if (SwingUtilities.isEventDispatchThread()) {
					translateTexts((Component) source);
				} else {
					SwingUtilities.invokeLater(() -> translateTexts((Component) source));
				}
			}
		}
	};

	/**
	 * The cells of lists, tables, trees and selectors show data, and so does what a component keeps to itself
	 */
	private static boolean isData(Component c) {
		for (; c != null; c = c.getParent()) {
			if (c instanceof CellRendererPane || (c instanceof JComponent && ALL.equals(((JComponent) c).getClientProperty(KEEP)))) {
				return true;
			}
		}
		return false;
	}

	public static void translate(Component root) {
		if (root == null || root instanceof CellRendererPane) {
			return;
		}

		Object keep = root instanceof JComponent ? ((JComponent) root).getClientProperty(KEEP) : null;
		if (ALL.equals(keep)) {
			return;
		}

		if (keep == null) {
			translateTexts(root);

			// the choices of a selector (e.g. Strict, Airdate Order)
			if (root instanceof javax.swing.JComboBox) {
				translateItems((javax.swing.JComboBox<?>) root);
			}
		}

		if (keep != null) {
			// its own texts stay as they are, also when they change
		} else if (root instanceof JComponent && ((JComponent) root).getClientProperty(TRANSLATED) == null) {
			((JComponent) root).putClientProperty(TRANSLATED, Boolean.TRUE);
			root.addPropertyChangeListener(CHANGE);
		} else if (root instanceof Window && !(root instanceof JComponent)) {
			boolean listening = false;
			for (PropertyChangeListener listener : root.getPropertyChangeListeners()) {
				listening |= listener == CHANGE;
			}
			if (!listening) {
				root.addPropertyChangeListener("title", CHANGE);
			}
		}

		// editors hold what the user writes
		if (root instanceof Container && !(root instanceof JTextComponent)) {
			for (Component child : ((Container) root).getComponents()) {
				translate(child);
			}
		}
	}

	private static void translateTexts(Component c) {
		if (c instanceof JLabel) {
			JLabel label = (JLabel) c;
			String text = tr(label.getText());
			if (text != null && !text.equals(label.getText())) {
				label.setText(text);
			}
		} else if (c instanceof AbstractButton) {
			AbstractButton button = (AbstractButton) c;
			String text = tr(button.getText());
			if (text != null && !text.equals(button.getText())) {
				button.setText(text);
			}
		} else if (c instanceof JTabbedPane) {
			JTabbedPane tabs = (JTabbedPane) c;
			for (int i = 0; i < tabs.getTabCount(); i++) {
				String title = tr(tabs.getTitleAt(i));
				if (title != null && !title.equals(tabs.getTitleAt(i))) {
					tabs.setTitleAt(i, title);
				}
				String tip = tr(tabs.getToolTipTextAt(i));
				if (tip != null && !tip.equals(tabs.getToolTipTextAt(i))) {
					tabs.setToolTipTextAt(i, tip);
				}
			}
		} else if (c instanceof JTable) {
			JTable table = (JTable) c;
			for (int i = 0; i < table.getColumnModel().getColumnCount(); i++) {
				TableColumn column = table.getColumnModel().getColumn(i);
				if (column.getHeaderValue() instanceof String) {
					String heading = tr((String) column.getHeaderValue());
					if (!heading.equals(column.getHeaderValue())) {
						column.setHeaderValue(heading);
					}
				}
			}
		} else if (c instanceof Dialog) {
			Dialog dialog = (Dialog) c;
			String title = tr(dialog.getTitle());
			if (title != null && !title.equals(dialog.getTitle())) {
				dialog.setTitle(title);
			}
		} else if (c instanceof Frame) {
			Frame frame = (Frame) c;
			String title = tr(frame.getTitle());
			if (title != null && !title.equals(frame.getTitle())) {
				frame.setTitle(title);
			}
		}

		if (c instanceof JComponent) {
			JComponent component = (JComponent) c;

			String tip = component.getToolTipText();
			String translatedTip = tr(tip);
			if (tip != null && !tip.equals(translatedTip)) {
				component.setToolTipText(translatedTip);
			}

			Object hint = component.getClientProperty(PLACEHOLDER);
			if (hint instanceof String && !hint.equals(tr((String) hint))) {
				component.putClientProperty(PLACEHOLDER, tr((String) hint));
			}

			translate(component.getBorder());
		}
	}

	private static void translate(Border border) {
		if (border instanceof TitledBorder) {
			TitledBorder titled = (TitledBorder) border;
			String title = tr(titled.getTitle());
			if (title != null && !title.equals(titled.getTitle())) {
				titled.setTitle(title);
			}
		} else if (border instanceof CompoundBorder) {
			translate(((CompoundBorder) border).getOutsideBorder());
			translate(((CompoundBorder) border).getInsideBorder());
		}
	}

	/**
	 * Selectors offer fixed choices, so their items are shown in the language of the interface; a selector that offers data (e.g. what the user has searched
	 * for) keeps its items with {@link #KEEP}
	 */
	@SuppressWarnings({ "unchecked", "rawtypes" })
	private static void translateItems(javax.swing.JComboBox combo) {
		javax.swing.ListCellRenderer renderer = combo.getRenderer();
		if (renderer != null && !(renderer instanceof ItemRenderer) && combo.getClientProperty(KEEP) == null) {
			combo.setRenderer(new ItemRenderer(renderer));
		}
	}

	private static class ItemRenderer implements javax.swing.ListCellRenderer<Object> {

		private final javax.swing.ListCellRenderer<Object> renderer;

		ItemRenderer(javax.swing.ListCellRenderer<Object> renderer) {
			this.renderer = renderer;
		}

		@Override
		public Component getListCellRendererComponent(javax.swing.JList<?> list, Object value, int index, boolean selected, boolean focus) {
			Component c = renderer.getListCellRendererComponent(list, value, index, selected, focus);
			if (c instanceof JLabel) {
				JLabel label = (JLabel) c;
				String text = tr(label.getText());
				if (text != null && !text.equals(label.getText())) {
					label.setText(text);
				}
			}
			return c;
		}
	}

	private static String tr(String text) {
		return catalog.translate(text);
	}

	private Translator() {
		throw new UnsupportedOperationException();
	}

}

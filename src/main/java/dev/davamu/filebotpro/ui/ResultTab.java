
package dev.davamu.filebotpro.ui;


import static dev.davamu.filebotpro.util.ui.SwingUI.*;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;

import javax.swing.Action;
import javax.swing.Icon;
import javax.swing.JComponent;
import javax.swing.JPopupMenu;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;


public class ResultTab<T extends JComponent> extends JComponent {

	private final ClosableTabComponent tabComponent = new ClosableTabComponent();

	private final T component;


	public ResultTab(T component) {
		this.component = component;

		tabComponent.getCloseButton().addActionListener(closeAction);
		tabComponent.getCloseButton().addMouseListener(new MouseAdapter() {

			@Override
			public void mouseReleased(MouseEvent evt) {
				if (evt.getButton() == MouseEvent.BUTTON2 && evt.getComponent().contains(evt.getPoint())) {
					close();
				}
			}
		});

		setLayout(new BorderLayout());
		add(component, BorderLayout.CENTER);
	}


	public void addTo(JTabbedPane tabbedPane) {
		tabbedPane.addTab(this.getTitle(), this);
		tabbedPane.setTabComponentAt(tabbedPane.indexOfComponent(this), tabComponent);
	}


	public void close() {
		if (!isClosed()) {
			getTabbedPane().remove(this);
		}
	}


	public boolean isClosed() {
		JTabbedPane tabbedPane = getTabbedPane();

		if (tabbedPane == null)
			return true;

		return getTabbedPane().indexOfComponent(this) < 0;
	}


	private JTabbedPane getTabbedPane() {
		return (JTabbedPane) SwingUtilities.getAncestorOfClass(JTabbedPane.class, this);
	}


	public T getComponent() {
		return component;
	}


	public void setTitle(String title) {
		tabComponent.setText(title);
	}


	public String getTitle() {
		return tabComponent.getText();
	}


	public void setIcon(Icon icon) {
		tabComponent.setIcon(icon);
	}


	public Icon getIcon() {
		return tabComponent.getIcon();
	}


	public void setLoading(boolean loading) {
		tabComponent.setLoading(loading);
	}

	/**
	 * Tabs that are closed with the middle mouse button, or one, the other ones or all of them with the context menu. Tabs that are not results (e.g. the history) stay.
	 */
	public static JTabbedPane createTabbedPane() {
		return new JTabbedPane() {

			private Component pressed;

			@Override
			protected void processMouseEvent(MouseEvent evt) {
				// the middle mouse button does not select the tab before it is closed
				if (evt.getButton() == MouseEvent.BUTTON2) {
					if (evt.getID() == MouseEvent.MOUSE_PRESSED) {
						pressed = getTab(evt);
					} else if (evt.getID() == MouseEvent.MOUSE_RELEASED && pressed instanceof ResultTab && pressed == getTab(evt)) {
						((ResultTab<?>) pressed).close();
					}
					return;
				}

				super.processMouseEvent(evt);

				Component tab = evt.isPopupTrigger() ? getTab(evt) : null;
				if (tab != null) {
					createCloseMenu(this, tab).show(this, evt.getX(), evt.getY());
				}
			}

			private Component getTab(MouseEvent evt) {
				int index = indexAtLocation(evt.getX(), evt.getY());
				return index < 0 ? null : getComponentAt(index);
			}
		};
	}

	static JPopupMenu createCloseMenu(JTabbedPane tabbedPane, Component tab) {
		List<ResultTab<?>> tabs = getResultTabs(tabbedPane), others = new ArrayList<ResultTab<?>>(tabs);
		others.remove(tab);

		Action close = newAction("Close Tab", evt -> ((ResultTab<?>) tab).close());
		close.setEnabled(tab instanceof ResultTab);
		Action closeOthers = newAction("Close Other Tabs", evt -> others.forEach(ResultTab::close));
		closeOthers.setEnabled(others.size() > 0);
		Action closeAll = newAction("Close All Tabs", evt -> tabs.forEach(ResultTab::close));
		closeAll.setEnabled(tabs.size() > 0);

		JPopupMenu menu = new JPopupMenu();
		menu.add(close);
		menu.add(closeOthers);
		menu.add(closeAll);
		return menu;
	}

	private static List<ResultTab<?>> getResultTabs(JTabbedPane tabbedPane) {
		List<ResultTab<?>> tabs = new ArrayList<ResultTab<?>>();
		for (int i = 0; i < tabbedPane.getTabCount(); i++) {
			if (tabbedPane.getComponentAt(i) instanceof ResultTab) {
				tabs.add((ResultTab<?>) tabbedPane.getComponentAt(i));
			}
		}
		return tabs;
	}

	private final ActionListener closeAction = new ActionListener() {

		@Override
		public void actionPerformed(ActionEvent e) {
			close();
		}

	};

}

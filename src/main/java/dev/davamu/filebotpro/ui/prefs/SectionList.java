package dev.davamu.filebotpro.ui.prefs;

import java.awt.AlphaComposite;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.RoundRectangle2D;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import javax.swing.AbstractAction;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.KeyStroke;
import javax.swing.UIManager;
import javax.swing.border.EmptyBorder;

import com.formdev.flatlaf.util.Animator;
import com.formdev.flatlaf.util.CubicBezierEasing;
import com.formdev.flatlaf.util.UIScale;

import dev.davamu.filebotpro.ui.i18n.Messages;
import dev.davamu.filebotpro.ui.theme.FocusVisibility;
import net.miginfocom.swing.MigLayout;

/**
 * The sections of the preferences, like the navigation of the main window: the selection slides to the section that is clicked, and each entry reacts when
 * the mouse is over it and when it is pressed. Up and down arrow keys move the selection.
 */
class SectionList extends JPanel {

	private static final int ITEM_HEIGHT = 32;
	private static final int ARC = 10;

	private final List<String> names;
	private final List<Item> items = new ArrayList<Item>();
	private final List<Consumer<String>> listeners = new ArrayList<Consumer<String>>();

	private int selectedIndex = -1;

	// selection pill animation
	private float pillY = -1;
	private float pillFromY;
	private float pillToY;
	private Animator pillAnimator;

	SectionList(List<String> names) {
		super(new MigLayout("insets 8, wrap 1, gap 0 2", "[grow, fill]"));
		this.names = names;
		setOpaque(false);
		setFocusable(true);
		getAccessibleContext().setAccessibleName(Messages.tr("Sections"));

		for (int i = 0; i < names.size(); i++) {
			Item item = new Item(i, names.get(i));
			items.add(item);
			add(item, "h " + ITEM_HEIGHT + "!");
		}

		getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_UP, 0), "previous");
		getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, 0), "next");
		getActionMap().put("previous", action(() -> setSelectedIndex(Math.max(0, selectedIndex - 1))));
		getActionMap().put("next", action(() -> setSelectedIndex(Math.min(names.size() - 1, selectedIndex + 1))));

		addFocusListener(new FocusAdapter() {

			@Override
			public void focusGained(FocusEvent e) {
				repaint();
			}

			@Override
			public void focusLost(FocusEvent e) {
				repaint();
			}
		});
	}

	private static AbstractAction action(Runnable run) {
		return new AbstractAction() {

			@Override
			public void actionPerformed(java.awt.event.ActionEvent e) {
				run.run();
			}
		};
	}

	void addSelectionListener(Consumer<String> listener) {
		listeners.add(listener);
	}

	String getSelectedValue() {
		return selectedIndex < 0 ? null : names.get(selectedIndex);
	}

	void setSelectedValue(String name) {
		setSelectedIndex(names.indexOf(name));
	}

	void setSelectedIndex(int index) {
		if (index < 0 || index >= names.size() || index == selectedIndex) {
			return;
		}

		boolean first = selectedIndex < 0;
		selectedIndex = index;
		items.forEach(Item::updateState);
		animatePill(first);

		String selected = names.get(index);
		listeners.forEach(l -> l.accept(selected));
	}

	private void animatePill(boolean immediately) {
		if (immediately || pillY < 0 || !Animator.useAnimation() || !isShowing()) {
			pillY = -1; // snap to the item on the next paint
			repaint();
			return;
		}

		pillFromY = pillY;
		pillToY = items.get(selectedIndex).getY();

		if (pillAnimator == null) {
			pillAnimator = new Animator(220, fraction -> {
				pillY = pillFromY + (pillToY - pillFromY) * fraction;
				repaint();
			});
			pillAnimator.setInterpolator(CubicBezierEasing.STANDARD_EASING);
			pillAnimator.setResolution(10);
		}
		pillAnimator.restart();
	}

	@Override
	protected void paintChildren(Graphics g) {
		// the selection pill below the labels
		if (selectedIndex >= 0 && items.get(selectedIndex).getHeight() > 0) {
			Rectangle target = items.get(selectedIndex).getBounds();
			if (pillY < 0 || (pillAnimator == null || !pillAnimator.isRunning()) && pillY != target.y) {
				pillY = target.y;
			}

			Graphics2D g2 = (Graphics2D) g.create();
			try {
				g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
				float arc = UIScale.scale((float) ARC);
				g2.setColor(UIManager.getColor("App.sidebar.selectionBackground"));
				g2.fill(new RoundRectangle2D.Float(target.x, pillY, target.width, target.height, arc, arc));

				// accent indicator on the left edge
				float indicatorHeight = target.height * 0.5f;
				float indicatorWidth = UIScale.scale(3f);
				g2.setColor(UIManager.getColor("App.sidebar.indicator"));
				g2.fill(new RoundRectangle2D.Float(target.x + UIScale.scale(4f), pillY + (target.height - indicatorHeight) / 2, indicatorWidth, indicatorHeight, indicatorWidth, indicatorWidth));

				// keyboard focus
				if (FocusVisibility.isFocusVisible(this)) {
					g2.setColor(UIManager.getColor("Component.focusColor"));
					g2.setStroke(new java.awt.BasicStroke(UIScale.scale(1.5f)));
					g2.draw(new RoundRectangle2D.Float(target.x + 1, pillY + 1, target.width - 2, target.height - 2, arc, arc));
				}
			} finally {
				g2.dispose();
			}
		}

		super.paintChildren(g);
	}

	/**
	 * One section: hover fades in, and a press darkens it until the mouse is released
	 */
	private class Item extends JPanel {

		private final int index;
		private final JLabel label = new JLabel();

		private float hover = 0;
		private float hoverFrom;
		private float hoverTo;
		private Animator hoverAnimator;

		private float press = 0;
		private float pressFrom;
		private float pressTo;
		private Animator pressAnimator;

		Item(int index, String name) {
			super(new BorderLayout());
			this.index = index;
			setOpaque(false);
			setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

			// already in the language of the interface: "Red" (Network) must not become "Rojo"
			label.setText(Messages.tr("Preferences", name));
			label.putClientProperty(dev.davamu.filebotpro.ui.i18n.Translator.KEEP, Boolean.TRUE);
			label.setBorder(new EmptyBorder(0, UIScale.scale(14), 0, UIScale.scale(8)));
			getAccessibleContext().setAccessibleName(label.getText());
			add(label);

			addMouseListener(new MouseAdapter() {

				@Override
				public void mousePressed(MouseEvent e) {
					if (javax.swing.SwingUtilities.isLeftMouseButton(e)) {
						animatePress(1);
						setSelectedIndex(Item.this.index);
						SectionList.this.requestFocusInWindow();
					}
				}

				@Override
				public void mouseReleased(MouseEvent e) {
					animatePress(0);
				}

				@Override
				public void mouseEntered(MouseEvent e) {
					animateHover(1);
				}

				@Override
				public void mouseExited(MouseEvent e) {
					animateHover(0);
					animatePress(0);
				}
			});

			updateState();
		}

		private boolean isSelected() {
			return index == selectedIndex;
		}

		void updateState() {
			Font font = UIManager.getFont(isSelected() ? "semibold.font" : "defaultFont");
			if (font == null) {
				font = UIManager.getFont("Label.font");
			}
			label.setFont(font);
			label.setForeground(UIManager.getColor(isSelected() ? "App.sidebar.selectionForeground" : "App.sidebar.foreground"));
			repaint();
		}

		@Override
		public void updateUI() {
			super.updateUI();
			if (label != null) {
				updateState();
			}
		}

		private void animateHover(float target) {
			if (!Animator.useAnimation()) {
				hover = target;
				repaint();
				return;
			}
			hoverFrom = hover;
			hoverTo = target;
			if (hoverAnimator == null) {
				hoverAnimator = new Animator(140, fraction -> {
					hover = hoverFrom + (hoverTo - hoverFrom) * fraction;
					repaint();
				});
				hoverAnimator.setResolution(10);
			}
			hoverAnimator.restart();
		}

		private void animatePress(float target) {
			if (!Animator.useAnimation()) {
				press = target;
				repaint();
				return;
			}
			pressFrom = press;
			pressTo = target;
			if (pressAnimator == null) {
				pressAnimator = new Animator(110, fraction -> {
					press = pressFrom + (pressTo - pressFrom) * fraction;
					repaint();
				});
				pressAnimator.setResolution(10);
			}
			pressAnimator.restart();
		}

		@Override
		protected void paintComponent(Graphics g) {
			float alpha = Math.max(isSelected() ? 0 : hover, press * 0.6f);
			if (alpha <= 0) {
				return;
			}

			Graphics2D g2 = (Graphics2D) g.create();
			try {
				g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
				g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, Math.min(1, alpha)));
				Color color = UIManager.getColor(press > 0 ? "App.sidebar.pressedBackground" : "App.sidebar.hoverBackground");
				g2.setColor(color != null ? color : UIManager.getColor("App.sidebar.hoverBackground"));
				float arc = UIScale.scale((float) ARC);

				// a press shrinks the entry a little, like the buttons
				float inset = press * UIScale.scale(1.5f);
				g2.fill(new RoundRectangle2D.Float(inset, inset, getWidth() - 2 * inset, getHeight() - 2 * inset, arc, arc));
			} finally {
				g2.dispose();
			}
		}
	}

}

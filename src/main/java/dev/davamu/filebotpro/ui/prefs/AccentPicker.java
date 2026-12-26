package dev.davamu.filebotpro.ui.prefs;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.event.ItemEvent;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.util.EnumMap;
import java.util.Map;

import javax.swing.AbstractButton;
import javax.swing.ButtonGroup;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JColorChooser;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.UIManager;

import com.formdev.flatlaf.util.UIScale;

import dev.davamu.filebotpro.ui.Accessibility;
import dev.davamu.filebotpro.ui.i18n.Messages;
import dev.davamu.filebotpro.ui.theme.Accent;
import dev.davamu.filebotpro.ui.theme.FocusVisibility;
import dev.davamu.filebotpro.ui.theme.ThemeManager;

/**
 * The accent colors as a row of circles, and a last one for any other color. The choice applies at once.
 */
class AccentPicker extends JPanel {

	private final ButtonGroup group = new ButtonGroup();
	private final Map<Accent, JRadioButton> presets = new EnumMap<Accent, JRadioButton>(Accent.class);

	public AccentPicker() {
		super(new FlowLayout(FlowLayout.LEADING, 0, 0));
		setOpaque(false);

		for (Accent accent : Accent.values()) {
			JRadioButton button = init(new JRadioButton(new Swatch(accent)), accent.name());
			// also when the arrow keys move the selection
			button.addItemListener(evt -> {
				if (evt.getStateChange() == ItemEvent.SELECTED) {
					ThemeManager.setAccent(accent);
					repaint();
				}
			});
			group.add(button);
			presets.put(accent, button);
			add(button);
		}

		JButton custom = init(new JButton(new Swatch(null)), "Custom color…");
		custom.setContentAreaFilled(false);
		custom.setBorderPainted(false);
		custom.addActionListener(evt -> chooseColor());
		add(custom);

		showCurrent();
	}

	private static <T extends AbstractButton> T init(T button, String name) {
		button.setToolTipText(Messages.tr(name));
		button.setOpaque(false);
		button.setMargin(new Insets(0, 0, 0, 0));
		button.setBorder(null);
		button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		return Accessibility.name(button, name);
	}

	private void showCurrent() {
		if (ThemeManager.getAccent() != null) {
			presets.get(ThemeManager.getAccent()).setSelected(true);
		} else {
			group.clearSelection();
		}
		repaint();
	}

	private void chooseColor() {
		// the color as it was chosen: a light one is shown darker on screen
		Color current = ThemeManager.getCustomAccent() != null ? ThemeManager.getCustomAccent() : ThemeManager.getAccentColor();
		Color color = JColorChooser.showDialog(this, Messages.tr("Accent color"), current);
		if (color != null) {
			ThemeManager.setCustomAccent(color);
			showCurrent();
		}
	}

	/**
	 * Circle in an accent color with a ring if it is the current one, or with a plus sign for a color of the user's own
	 */
	private static class Swatch implements Icon {

		private static final int SIZE = 28;

		private final Accent accent;

		public Swatch(Accent accent) {
			this.accent = accent;
		}

		@Override
		public void paintIcon(Component c, Graphics g, int x, int y) {
			AbstractButton button = (AbstractButton) c;
			boolean focused = FocusVisibility.isFocusVisible(button);
			boolean selected = ThemeManager.getAccent() == accent;
			Color color = accent != null ? accent.getColor() : selected ? ThemeManager.getAccentColor() : null;

			Graphics2D g2 = (Graphics2D) g.create();
			g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
			g2.translate(x, y);
			UIScale.scaleGraphics(g2);

			if (color != null) {
				g2.setColor(color);
				g2.fill(circle(18));
			} else {
				g2.setColor(UIManager.getColor("App.secondaryText"));
				g2.setStroke(new BasicStroke(1));
				g2.draw(circle(17));
			}

			if (accent == null) {
				g2.setColor(UIManager.getColor(color != null ? "Button.default.foreground" : "Label.foreground"));
				g2.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
				g2.draw(new Line2D.Double(SIZE / 2.0 - 4, SIZE / 2.0, SIZE / 2.0 + 4, SIZE / 2.0));
				g2.draw(new Line2D.Double(SIZE / 2.0, SIZE / 2.0 - 4, SIZE / 2.0, SIZE / 2.0 + 4));
			}

			// the focus is visible on the current color and on the others
			if (selected || focused || button.getModel().isRollover()) {
				g2.setColor(focused ? UIManager.getColor("Label.foreground") : selected ? color : UIManager.getColor("App.secondaryText"));
				g2.setStroke(new BasicStroke(selected ? 2 : 1));
				g2.draw(circle(24));
			}
			g2.dispose();
		}

		private static Ellipse2D circle(double diameter) {
			return new Ellipse2D.Double((SIZE - diameter) / 2, (SIZE - diameter) / 2, diameter, diameter);
		}

		@Override
		public int getIconWidth() {
			return UIScale.scale(SIZE);
		}

		@Override
		public int getIconHeight() {
			return UIScale.scale(SIZE);
		}
	}
}

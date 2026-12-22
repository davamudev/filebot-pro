package dev.davamu.filebotpro.util.ui;

import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Insets;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;

import javax.swing.JPanel;

/**
 * Components in rows, like {@link FlowLayout}, but with the height that all the rows need at the width of the container, which can be as narrow as its widest
 * component
 */
public class WrapLayout extends FlowLayout {

	public WrapLayout(int align, int hgap, int vgap) {
		super(align, hgap, vgap);
	}

	/**
	 * A panel whose components move to the next row if they do not fit
	 */
	public static JPanel createPanel(int hgap, int vgap) {
		JPanel panel = new JPanel(new WrapLayout(LEFT, hgap, vgap));

		// the number of rows depends on the width, which is only known once the panel has been laid out
		panel.addComponentListener(new ComponentAdapter() {

			@Override
			public void componentResized(ComponentEvent e) {
				if (panel.getHeight() != panel.getPreferredSize().height) {
					panel.revalidate();
				}
			}
		});
		return panel;
	}

	@Override
	public Dimension preferredLayoutSize(Container target) {
		synchronized (target.getTreeLock()) {
			return getSize(target, target.getWidth() > 0 ? target.getWidth() : Integer.MAX_VALUE);
		}
	}

	@Override
	public Dimension minimumLayoutSize(Container target) {
		synchronized (target.getTreeLock()) {
			Insets insets = target.getInsets();
			int width = 0;
			for (Component c : target.getComponents()) {
				if (c.isVisible()) {
					width = Math.max(width, c.getPreferredSize().width);
				}
			}
			return new Dimension(width + insets.left + insets.right + 2 * getHgap(), preferredLayoutSize(target).height);
		}
	}

	private Dimension getSize(Container target, int targetWidth) {
		Insets insets = target.getInsets();
		int available = targetWidth - insets.left - insets.right - 2 * getHgap();

		int width = 0;
		int height = 0;
		int rowWidth = 0;
		int rowHeight = 0;

		for (Component c : target.getComponents()) {
			if (!c.isVisible()) {
				continue;
			}

			Dimension d = c.getPreferredSize();
			if (rowWidth > 0 && rowWidth + getHgap() + d.width > available) {
				height += rowHeight + getVgap();
				rowWidth = 0;
				rowHeight = 0;
			}
			rowWidth += (rowWidth > 0 ? getHgap() : 0) + d.width;
			rowHeight = Math.max(rowHeight, d.height);
			width = Math.max(width, rowWidth);
		}

		return new Dimension(width + insets.left + insets.right + 2 * getHgap(), height + rowHeight + insets.top + insets.bottom + 2 * getVgap());
	}

}

package dev.davamu.filebotpro.ui;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Dimension;
import java.awt.Rectangle;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;

import org.junit.jupiter.api.Test;

import net.miginfocom.swing.MigLayout;

/**
 * Windows are measured when they open, which must not change what they show
 */
public class WindowFitTest {

	/**
	 * Laid out like the window that asks which movie or series a file is: the box is placed next to a button
	 */
	private static JPanel content() {
		JPanel content = new JPanel(new MigLayout("insets 5 5 9 5, nogrid, novisualpadding, fill", "", "[pref!][fill][pref!]"));
		content.add(new JTextField(), "wmin 150, hmin pref, growx, wrap");
		content.add(new JScrollPane(new JList<String>(new String[] { "Silo", "Silo" })), "wmin 150, hmin 150, grow, wrap");
		content.add(new JButton("Select"), "align center, id select");
		content.add(new JButton("Skip"), "gap unrel");
		content.add(new JCheckBox(), "pos 1al select.y-3 n select.y2, w 32!, h 32!");
		content.addNotify();
		return content;
	}

	private static List<Rectangle> layout(JPanel content) {
		return Stream.of(content.getComponents()).map(it -> it.getBounds()).collect(Collectors.toList());
	}

	@Test
	public void componentsStayWhereTheyAre() {
		JPanel content = content();
		content.setSize(600, 500);
		content.validate();
		List<Rectangle> layout = layout(content);
		assertTrue(layout.get(1).width > 500, layout.toString());

		// the list has got its size since, which makes the content invalid
		content.getComponent(1).invalidate();
		WindowFit.measure(content);
		assertEquals(layout, layout(content));
	}

	@Test
	public void contentThatScrollsIsMeasuredAsAWhole() {
		JPanel content = content();
		assertEquals(WindowFit.measure(content), WindowFit.measure(WindowFit.scroll(content)));
	}

	@Test
	public void sizeOfTheWindowDoesNotMatter() {
		JPanel content = content();
		content.setSize(content.getPreferredSize());
		content.validate();
		Dimension minimum = WindowFit.measure(content);

		// or else the window would grow each time it is opened
		content.setSize(600, 500);
		content.validate();
		assertEquals(minimum, WindowFit.measure(content));
		assertTrue(minimum.height < 300, minimum.toString());
	}

}

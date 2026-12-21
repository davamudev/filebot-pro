package dev.davamu.filebotpro.ui.theme;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Color;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/**
 * Every accent color replaces all the accent shades the theme files use, so no part of the window keeps the default accent
 */
public class AccentTest {

	private static String read(String name) throws Exception {
		try (InputStream in = Accent.class.getResourceAsStream(name)) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	private static Set<String> find(String text, String regex) {
		Set<String> names = new TreeSet<String>();
		Matcher m = Pattern.compile(regex, Pattern.MULTILINE).matcher(text);
		while (m.find()) {
			names.add(m.group(1));
		}
		return names;
	}

	@Test
	public void accentsReplaceEveryShade() throws Exception {
		String themes = read("FlatLaf.properties") + read("FlatLightLaf.properties") + read("FlatDarkLaf.properties");

		// shades that the theme files define and use
		Set<String> defined = find(read("FlatLaf.properties"), "^(@accent\\w*)\\s*=");
		Set<String> used = find(themes, "(@accent\\w*)");
		assertEquals(defined, used);

		for (Accent accent : Accent.values()) {
			Map<String, String> defaults = accent.getDefaults();
			if (accent == Accent.Orange) {
				assertTrue(defaults.isEmpty(), "the default accent is the one of the theme files");
				continue;
			}

			assertEquals(defined, defaults.keySet(), accent.name());
			defaults.values().forEach(Color::decode);
		}
	}

	@Test
	public void noAccentColorOutsideOfTheVariables() throws Exception {
		// the default shades must only appear where the variables are defined
		String shades = "FFF7ED|FFEDD5|FED7AA|FDBA74|FB923C|F97316|EA580C|C2410C|9A3412|7C2D12|FFE4CC|5A3418|3A2416";
		for (String name : new String[] { "FlatLightLaf.properties", "FlatDarkLaf.properties" }) {
			assertEquals(Set.of(), find(read(name), "(?i)(#(?:" + shades + "))\\b"), name);
		}
	}

	@Test
	public void names() {
		assertEquals(Accent.Blue, Accent.forName("blue"));
		assertEquals(Accent.Orange, Accent.forName("unknown"));
		assertEquals(Accent.Orange, Accent.forName(null));
		assertEquals(new Color(0xF97316), Accent.Orange.getColor());
	}

	@Test
	public void anyColor() throws Exception {
		// the same variables as the accents
		Set<String> defined = find(read("FlatLaf.properties"), "^(@accent\\w*)\\s*=");
		Map<String, String> defaults = Accent.getDefaults(new Color(0x00897B));
		assertEquals(defined, defaults.keySet());

		// a readable color stays as it is, as the sixth shade
		assertEquals("#00897B", defaults.get("@accentColor"));

		// a light color gets darker until white text on it can be read
		Color yellow = new Color(0xFFEB3B);
		assertTrue(Accent.getContrastWithWhite(yellow) < 3);
		assertTrue(Accent.getContrastWithWhite(Accent.getReadable(yellow)) >= 3);

		assertEquals(new Color(0x1E88E5), Accent.parse("#1e88e5"));
		assertEquals(new Color(0x1E88E5), Accent.parse("1E88E5"));
		assertNull(Accent.parse("#12345"));
		assertNull(Accent.parse("blue"));
	}

}

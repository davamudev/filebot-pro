package dev.davamu.filebotpro.ui.theme;

import java.awt.Color;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Accent colors the user can choose from. Each one is a scale of ten shades, from the lightest to the darkest, that replaces the shades of the default accent in
 * the theme files (FlatLaf.properties). Orange is the color the themes were designed with.
 */
public enum Accent {

	Orange(false, "#FFF7ED", "#FFEDD5", "#FED7AA", "#FDBA74", "#FB923C", "#F97316", "#EA580C", "#C2410C", "#9A3412", "#7C2D12"),

	Blue(false, "#EFF6FF", "#DBEAFE", "#BFDBFE", "#93C5FD", "#60A5FA", "#3B82F6", "#2563EB", "#1D4ED8", "#1E40AF", "#1E3A8A"),

	// one shade darker than their scale, so that white text on the accent stays readable
	Green(true, "#DCFCE7", "#BBF7D0", "#86EFAC", "#4ADE80", "#22C55E", "#16A34A", "#15803D", "#166534", "#14532D", "#0F3D22"),

	Teal(true, "#CCFBF1", "#99F6E4", "#5EEAD4", "#2DD4BF", "#14B8A6", "#0D9488", "#0F766E", "#115E59", "#134E4A", "#0E3B38"),

	Violet(false, "#F5F3FF", "#EDE9FE", "#DDD6FE", "#C4B5FD", "#A78BFA", "#8B5CF6", "#7C3AED", "#6D28D9", "#5B21B6", "#4C1D95"),

	Pink(false, "#FDF2F8", "#FCE7F3", "#FBCFE8", "#F9A8D4", "#F472B6", "#EC4899", "#DB2777", "#BE185D", "#9D174D", "#831843"),

	Red(false, "#FEF2F2", "#FEE2E2", "#FECACA", "#FCA5A5", "#F87171", "#EF4444", "#DC2626", "#B91C1C", "#991B1B", "#7F1D1D");

	private static final String[] SHADES = { "50", "100", "200", "300", "400", "500", "600", "700", "800", "900" };

	// background of the dark palette, which the accent is mixed with for selected rows and buttons
	private static final Color DARK = new Color(0x18181B);

	private final boolean darker;
	private final String[] scale;

	/**
	 * @param darker
	 *            the scale starts one shade darker than usual
	 */
	private Accent(boolean darker, String... scale) {
		this.darker = darker;
		this.scale = scale;
	}

	public Color getColor() {
		return Color.decode(scale[5]);
	}

	/**
	 * Variables of the theme files for this accent, or nothing for the default accent
	 */
	public Map<String, String> getDefaults() {
		if (this == Orange) {
			return new LinkedHashMap<String, String>();
		}
		return getDefaults(scale, darker);
	}

	/**
	 * Variables of the theme files for any color: a scale of ten shades around it, like the ones of the presets
	 */
	public static Map<String, String> getDefaults(Color color) {
		return getDefaults(getScale(color), false);
	}

	/**
	 * Ten shades from light to dark, with the color itself (made darker if white text on it would be hard to read) as the sixth
	 */
	static String[] getScale(Color color) {
		Color base = getReadable(color);

		// share of the color in each shade: lighter ones mixed with white, darker ones with black
		float[] light = { 0.08f, 0.16f, 0.32f, 0.52f, 0.76f };
		float[] dark = { 0.86f, 0.72f, 0.58f, 0.46f };

		String[] scale = new String[10];
		for (int i = 0; i < light.length; i++) {
			scale[i] = hex(mix(base, Color.WHITE, light[i]));
		}
		scale[5] = hex(base);
		for (int i = 0; i < dark.length; i++) {
			scale[6 + i] = hex(mix(base, Color.BLACK, dark[i]));
		}
		return scale;
	}

	/**
	 * The color, darker until white text on it has a contrast of at least 3 to 1 (buttons and selected items show white text on the accent)
	 */
	static Color getReadable(Color color) {
		Color c = new Color(color.getRGB() & 0xFFFFFF);
		for (int i = 0; i < 20 && getContrastWithWhite(c) < 3; i++) {
			c = mix(c, Color.BLACK, 0.92f);
		}
		return c;
	}

	static double getContrastWithWhite(Color c) {
		return 1.05 / (getLuminance(c) + 0.05);
	}

	private static double getLuminance(Color c) {
		return 0.2126 * linear(c.getRed()) + 0.7152 * linear(c.getGreen()) + 0.0722 * linear(c.getBlue());
	}

	private static double linear(int value) {
		double v = value / 255.0;
		return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
	}

	/**
	 * A color written as #RRGGBB (or RRGGBB), or nothing
	 */
	public static Color parse(String text) {
		if (text == null || !text.trim().matches("#?[0-9a-fA-F]{6}")) {
			return null;
		}
		return new Color(Integer.parseInt(text.trim().replace("#", ""), 16));
	}

	private static Map<String, String> getDefaults(String[] scale, boolean darker) {
		Map<String, String> defaults = new LinkedHashMap<String, String>();
		for (int i = 0; i < scale.length; i++) {
			defaults.put(i == 5 ? "@accentColor" : "@accent" + SHADES[i], scale[i]);
		}

		// a soft tint for selected rows: the two lightest shades are enough for a scale that starts one shade darker
		int light = darker ? 0 : 1;
		defaults.put("@accentSelectionLight", hex(mix(Color.decode(scale[light]), Color.decode(scale[light + 1]), 0.5f)));
		defaults.put("@accentSelectionDark", hex(mix(Color.decode(scale[8]), DARK, 0.5f)));
		defaults.put("@accentSidebarDark", hex(mix(Color.decode(scale[9]), DARK, 0.35f)));
		return defaults;
	}

	public static Accent forName(String name) {
		for (Accent accent : values()) {
			if (accent.name().equalsIgnoreCase(name)) {
				return accent;
			}
		}
		return Orange;
	}

	/**
	 * @param weight
	 *            share of the first color (0..1)
	 */
	static Color mix(Color a, Color b, float weight) {
		return new Color(Math.round(a.getRed() * weight + b.getRed() * (1 - weight)), Math.round(a.getGreen() * weight + b.getGreen() * (1 - weight)), Math.round(a.getBlue() * weight + b.getBlue() * (1 - weight)));
	}

	public static String hex(Color color) {
		return String.format("#%06X", color.getRGB() & 0xFFFFFF);
	}

}

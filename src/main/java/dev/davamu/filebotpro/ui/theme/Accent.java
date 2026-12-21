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
		Map<String, String> defaults = new LinkedHashMap<String, String>();
		if (this == Orange) {
			return defaults;
		}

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

	static String hex(Color color) {
		return String.format("#%06X", color.getRGB() & 0xFFFFFF);
	}

}

package dev.davamu.filebotpro.ui.theme;

import static dev.davamu.filebotpro.Logging.*;

import java.awt.Color;
import java.awt.Window;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

import javax.swing.SwingUtilities;
import javax.swing.UIManager;

import dev.davamu.filebotpro.Settings;
import dev.davamu.filebotpro.util.PreferencesMap.PreferencesEntry;
import dev.davamu.filebotpro.util.StringUtilities;
import com.formdev.flatlaf.FlatDarkLaf;
import com.formdev.flatlaf.FlatLaf;
import com.formdev.flatlaf.FlatLightLaf;
import com.formdev.flatlaf.extras.FlatAnimatedLafChange;
import com.formdev.flatlaf.fonts.inter.FlatInterFont;
import com.formdev.flatlaf.fonts.jetbrains_mono.FlatJetBrainsMonoFont;
import com.formdev.flatlaf.util.SystemInfo;
import com.formdev.flatlaf.util.UIScale;

import net.miginfocom.swing.SwingComponentWrapper;

/**
 * Installs the FlatLaf based look and feel and switches between light and dark mode at runtime.
 */
public final class ThemeManager {

	/** Brand accent color (Tailwind orange-500) */
	public static final Color ACCENT = new Color(0xF97316);

	private static final PreferencesEntry<String> preference = Settings.forPackage(ThemeManager.class).entry("theme").defaultValue(Theme.System.name());

	private static final PreferencesEntry<String> accentPreference = Settings.forPackage(ThemeManager.class).entry("accent").defaultValue(Accent.Orange.name());

	/** Sizes of the interface that can be chosen, in percent */
	public static final List<Integer> SIZES = List.of(90, 100, 115, 125, 150, 175, 200);

	private static final PreferencesEntry<String> sizePreference = Settings.forPackage(ThemeManager.class).entry("size").defaultValue("100");

	private static final List<Runnable> listeners = new CopyOnWriteArrayList<Runnable>();

	private static Accent accent = Accent.Orange;

	// a color of the user's own instead of one of the accents, or null
	private static Color customAccent = null;

	private static Theme theme = Theme.System;
	private static boolean dark = false;

	private static ScheduledExecutorService systemAppearanceMonitor;
	private static ScheduledFuture<?> systemAppearancePolling;

	public static void install() {
		// on macOS bundled fonts get no fallback for missing glyphs, so Chinese, Japanese or Korean file names would show empty boxes,
		// while the system fonts fall back to the right font for every script
		if (!SystemInfo.isMacOS) {
			installBundledFonts();
		}

		FlatLaf.registerCustomDefaultsSource(ThemeManager.class.getPackageName());

		// MigLayout platform paddings are meant for native look and feels and would clip FlatLaf components by a pixel or two
		SwingComponentWrapper.setVisualPaddingEnabled(false);

		// on top of the scale of the screen and of the font size of the desktop
		UIScale.setZoomFactor(getInitialSize() / 100f);

		// the shades of the accent color are variables of the theme files
		String initial = System.getProperty("dev.davamu.filebotpro.accent", accentPreference.getValue());
		customAccent = Accent.parse(initial);
		accent = Accent.forName(initial);
		FlatLaf.setGlobalExtraDefaults(customAccent != null ? Accent.getDefaults(customAccent) : accent.getDefaults());

		theme = getInitialTheme();
		apply(false);
		updateSystemAppearanceMonitor();

		NativeWindowAppearance.install(dark);
	}

	private static void installBundledFonts() {
		try {
			// each family is loaded when it is needed for the first time
			FlatInterFont.installLazy();
			FlatLaf.setPreferredFontFamily(FlatInterFont.FAMILY);
			FlatLaf.setPreferredLightFontFamily(FlatInterFont.FAMILY_LIGHT);
			FlatLaf.setPreferredSemiboldFontFamily(FlatInterFont.FAMILY_SEMIBOLD);

			FlatJetBrainsMonoFont.installLazy();
			FlatLaf.setPreferredMonospacedFontFamily(FlatJetBrainsMonoFont.FAMILY);
		} catch (Throwable e) {
			debug.log(Level.WARNING, e, e::toString);
		}
	}

	/**
	 * Native window title bars follow the theme (macOS). Must be called before AWT is initialized, because the property is read only once on startup.
	 */
	public static void configureNativeAppearance() {
		if (System.getProperty("apple.awt.application.appearance") == null) {
			switch (getInitialTheme()) {
			case Dark:
				System.setProperty("apple.awt.application.appearance", "NSAppearanceNameDarkAqua");
				break;
			case Light:
				System.setProperty("apple.awt.application.appearance", "NSAppearanceNameAqua");
				break;
			default:
				System.setProperty("apple.awt.application.appearance", "system");
				break;
			}
		}
	}

	private static Theme getInitialTheme() {
		String override = System.getProperty("dev.davamu.filebotpro.theme");
		if (override != null) {
			return Theme.forName(override);
		}

		// legacy option
		if (Boolean.parseBoolean(System.getProperty("DarkMode"))) {
			return Theme.Dark;
		}

		return Theme.forName(preference.getValue());
	}

	public static Theme getTheme() {
		return theme;
	}

	/**
	 * @return the accent, or null for a color of the user's own
	 */
	/**
	 * @return size of the interface in percent of the size that fits the screen
	 */
	public static int getSize() {
		Integer percent = StringUtilities.matchInteger(sizePreference.getValue());
		return SIZES.contains(percent) ? percent : 100;
	}

	/**
	 * The size is applied when the application starts
	 */
	public static void setSize(int percent) {
		sizePreference.setValue(String.valueOf(percent));
	}

	private static int getInitialSize() {
		// not only one of the sizes that can be chosen
		Integer percent = StringUtilities.matchInteger(System.getProperty("dev.davamu.filebotpro.size", ""));
		return percent == null ? getSize() : Math.clamp(percent, 50, 300);
	}

	public static Accent getAccent() {
		return customAccent != null ? null : accent;
	}

	/**
	 * @return the color of the accent, also of one of the user's own
	 */
	public static Color getAccentColor() {
		return customAccent != null ? Accent.getReadable(customAccent) : accent.getColor();
	}

	/**
	 * @return a color of the user's own, or null for one of the accents
	 */
	public static Color getCustomAccent() {
		return customAccent;
	}

	public static void setAccent(Accent a) {
		if (a == accent && customAccent == null) {
			return;
		}

		accent = a;
		customAccent = null;
		accentPreference.setValue(a.name());
		FlatLaf.setGlobalExtraDefaults(a.getDefaults());
		reapply();
		listeners.forEach(Runnable::run);
	}

	/**
	 * Any color as accent, saved as #RRGGBB
	 */
	public static void setCustomAccent(Color color) {
		Color c = new Color(color.getRGB() & 0xFFFFFF);
		if (c.equals(customAccent)) {
			return;
		}

		customAccent = c;
		accentPreference.setValue(Accent.hex(c));
		FlatLaf.setGlobalExtraDefaults(Accent.getDefaults(c));

		// load the theme again with the new shades
		reapply();
		listeners.forEach(Runnable::run);
	}

	public static boolean isDark() {
		return dark;
	}

	public static void setTheme(Theme t) {
		theme = t;
		preference.setValue(t.name());

		apply(true);
		updateSystemAppearanceMonitor();

		// theme may change while appearance stays the same (e.g. Dark -> System)
		listeners.forEach(Runnable::run);
	}

	/**
	 * Cycle through System, Light and Dark.
	 */
	public static Theme next() {
		Theme[] values = Theme.values();
		return values[(theme.ordinal() + 1) % values.length];
	}

	public static void addThemeListener(Runnable listener) {
		listeners.add(listener);
	}

	public static void removeThemeListener(Runnable listener) {
		listeners.remove(listener);
	}

	private static boolean resolveDark() {
		switch (theme) {
		case Dark:
			return true;
		case Light:
			return false;
		default:
			return SystemAppearance.isDark();
		}
	}

	private static void apply(boolean animate) {
		apply(resolveDark(), animate);
	}

	private static void reapply() {
		apply(dark, true, true);
	}

	private static void apply(boolean darkMode, boolean animate) {
		apply(darkMode, animate, false);
	}

	/**
	 * @param force
	 *            load the look and feel again even if light or dark stays the same (e.g. another accent color)
	 */
	private static void apply(boolean darkMode, boolean animate, boolean force) {
		boolean installed = UIManager.getLookAndFeel() instanceof FlatLaf;
		if (installed && darkMode == dark && !force) {
			return;
		}

		ColorMigration migration = installed ? ColorMigration.capture(dark) : null;

		dark = darkMode;
		boolean animated = animate && installed && hasVisibleWindow();

		try {
			if (animated) {
				FlatAnimatedLafChange.showSnapshot();
			}

			FlatLaf.setup(dark ? new FlatDarkLaf() : new FlatLightLaf());

			if (installed) {
				FlatLaf.updateUI();
				migration.apply();
				NativeWindowAppearance.setDark(dark);
			}

		} catch (Throwable e) {
			log.log(Level.SEVERE, e, message("Failed to set look and feel", e));
		} finally {
			// always remove the snapshot, otherwise it stays on top of the window and blocks all input
			if (animated) {
				FlatAnimatedLafChange.hideSnapshotWithAnimation();
			}
		}

		if (!force) {
			listeners.forEach(Runnable::run);
		}
	}

	private static boolean hasVisibleWindow() {
		for (Window w : Window.getWindows()) {
			if (w.isShowing()) {
				return true;
			}
		}
		return false;
	}

	private static synchronized void updateSystemAppearanceMonitor() {
		if (theme == Theme.System) {
			if (systemAppearancePolling == null) {
				if (systemAppearanceMonitor == null) {
					systemAppearanceMonitor = Executors.newSingleThreadScheduledExecutor(r -> {
						Thread thread = new Thread(r, "SystemAppearanceMonitor");
						thread.setDaemon(true);
						return thread;
					});
				}

				int interval = SystemAppearance.getPollingInterval();
				systemAppearancePolling = systemAppearanceMonitor.scheduleWithFixedDelay(() -> {
					boolean systemDark = SystemAppearance.isDark();
					if (systemDark != dark) {
						SwingUtilities.invokeLater(() -> {
							if (theme == Theme.System) {
								apply(systemDark, true);
							}
						});
					}
				}, interval, interval, TimeUnit.MILLISECONDS);
			}
		} else if (systemAppearancePolling != null) {
			systemAppearancePolling.cancel(false);
			systemAppearancePolling = null;
		}
	}

	private ThemeManager() {
		throw new UnsupportedOperationException();
	}

}

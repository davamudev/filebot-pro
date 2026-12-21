package dev.davamu.filebotpro.ui.prefs;

import java.util.List;

/**
 * One setting of the Preferences window: where it is stored, what it is called and what it can be
 */
public class Option {

	public enum Kind {
		/** on or off */
		SWITCH,
		/** one of a few values */
		CHOICE,
		/** text */
		TEXT,
		/** whole number */
		NUMBER,
		/** path of a file */
		FILE,
		/** path of a folder */
		FOLDER,
		/** key of an online service, kept in the file of API keys */
		API_KEY
	}

	public final Kind kind;

	// more than one for a setting that the application reads under several names (e.g. the proxy for http and https)
	public final List<String> keys;

	public final String label;
	public final String help;

	// SWITCH: value to store when the switch is not in its default position, and that position
	public final boolean defaultOn;
	public final String otherValue;

	// CHOICE: stored values and their names, the first one is the default and is not stored
	public final List<String> values;
	public final List<String> names;

	private Option(Kind kind, List<String> keys, String label, String help, boolean defaultOn, String otherValue, List<String> values, List<String> names) {
		this.kind = kind;
		this.keys = keys;
		this.label = label;
		this.help = help;
		this.defaultOn = defaultOn;
		this.otherValue = otherValue;
		this.values = values;
		this.names = names;
	}

	public String getKey() {
		return keys.get(0);
	}

	/**
	 * A switch that is on unless the given value is stored
	 */
	public static Option on(String key, String offValue, String label, String help) {
		return new Option(Kind.SWITCH, List.of(key), label, help, true, offValue, null, null);
	}

	/**
	 * A switch that is off unless the given value is stored
	 */
	public static Option off(String key, String onValue, String label, String help) {
		return new Option(Kind.SWITCH, List.of(key), label, help, false, onValue, null, null);
	}

	/**
	 * @param valuesAndNames
	 *            value, name, value, name, ... with the default first (its value is not stored)
	 */
	public static Option choice(String key, String label, String help, String... valuesAndNames) {
		List<String> values = new java.util.ArrayList<String>();
		List<String> names = new java.util.ArrayList<String>();
		for (int i = 0; i + 1 < valuesAndNames.length; i += 2) {
			values.add(valuesAndNames[i]);
			names.add(valuesAndNames[i + 1]);
		}
		return new Option(Kind.CHOICE, List.of(key), label, help, false, null, values, names);
	}

	public static Option text(String label, String help, String... keys) {
		return new Option(Kind.TEXT, List.of(keys), label, help, false, null, null, null);
	}

	public static Option number(String label, String help, String... keys) {
		return new Option(Kind.NUMBER, List.of(keys), label, help, false, null, null, null);
	}

	public static Option file(String key, String label, String help) {
		return new Option(Kind.FILE, List.of(key), label, help, false, null, null, null);
	}

	public static Option folder(String key, String label, String help) {
		return new Option(Kind.FOLDER, List.of(key), label, help, false, null, null, null);
	}

	public static Option apiKey(String name, String label, String help) {
		return new Option(Kind.API_KEY, List.of(name), label, help, false, null, null, null);
	}

}

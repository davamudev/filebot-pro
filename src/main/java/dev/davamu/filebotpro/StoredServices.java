package dev.davamu.filebotpro;

import static dev.davamu.filebotpro.Logging.*;
import static java.util.stream.Collectors.*;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;

/**
 * Media servers, notification services and track languages from the preferences of the application, with the names and values that they have on the command line, e.g. plex=host:token.
 * They are for the actions after renaming, also with --apply on the command line if --def names none.
 */
public final class StoredServices {

	private static final String KEY = "services";

	/**
	 * @return value of each service that has been set up
	 */
	public static Map<String, String> load() {
		Map<String, String> services = new LinkedHashMap<String, String>();
		String stored = Settings.forPackage(StoredServices.class).get(KEY, "");
		if (stored == null || stored.isEmpty()) {
			return services;
		}

		try {
			WebServices.decodePassword(stored).lines().forEach(line -> {
				int i = line.indexOf('=');
				if (i > 0) {
					services.put(line.substring(0, i), line.substring(i + 1));
				}
			});
		} catch (Exception | LinkageError e) {
			// encrypted by another Windows user, e.g. in a backup or on a USB drive
			debug.log(Level.FINE, "Failed to decrypt services", e);
			log.warning("Please add your media servers and notification services again, because they were saved on another computer");
		}
		return services;
	}

	/**
	 * Addresses have tokens in them, so they are kept like the password of OpenSubtitles: encrypted with the Windows user account on Windows
	 */
	public static void save(Map<String, String> services) {
		String text = services.entrySet().stream().filter(it -> !it.getValue().isBlank()).map(it -> it.getKey() + "=" + it.getValue().trim()).collect(joining("\n"));
		if (text.isEmpty()) {
			Settings.forPackage(StoredServices.class).remove(KEY);
		} else {
			Settings.forPackage(StoredServices.class).put(KEY, WebServices.encodePassword(text));
		}
	}

	/**
	 * @param defines
	 *            --def parameters
	 * @param names
	 *            parameters that can stand in for one another, e.g. the media servers: none of the stored ones is used if there is any of them
	 * @param options
	 *            parameters that belong to the stored ones, unless they are given as well
	 */
	public static Map<String, String> complete(Map<String, String> defines, Collection<String> names, String... options) {
		Map<String, String> values = new LinkedHashMap<String, String>();
		if (defines != null) {
			values.putAll(defines);
		}
		if (values.entrySet().stream().anyMatch(it -> it.getValue() != null && !it.getValue().isBlank() && names.stream().anyMatch(it.getKey()::equalsIgnoreCase))) {
			return values;
		}

		Map<String, String> services = load();
		services.forEach((name, value) -> {
			if (names.contains(name)) {
				values.put(name, value);
			} else if (List.of(options).contains(name)) {
				values.putIfAbsent(name, value);
			}
		});
		return values;
	}

	private StoredServices() {
		throw new UnsupportedOperationException();
	}

}

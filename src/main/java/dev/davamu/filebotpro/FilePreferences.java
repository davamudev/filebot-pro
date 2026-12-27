package dev.davamu.filebotpro;

import static java.nio.charset.StandardCharsets.*;
import static java.util.stream.Collectors.*;

import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.util.FileUtilities.*;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.io.StringWriter;
import java.nio.channels.FileChannel;
import java.nio.charset.CharacterCodingException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.prefs.AbstractPreferences;
import java.util.prefs.BackingStoreException;
import java.util.prefs.Preferences;
import java.util.prefs.PreferencesFactory;

/**
 * Settings in a file of the user data folder instead of the registry of Windows or the store of another system
 */
public class FilePreferences implements PreferencesFactory {

	public static final String FILE_NAME = "preferences.properties";

	private static final int SAVE_DELAY = 500; // milliseconds
	private static final int CHECK_INTERVAL = 1000;

	// Windows cannot replace a file while another process reads it
	private static final int ATTEMPTS = 20;
	private static final int ATTEMPT_DELAY = 50;

	private static Store store;

	private static synchronized Store getStore() {
		if (store == null) {
			store = new Store(new File(System.getProperty("application.dir"), FILE_NAME).toPath());
			Runtime.getRuntime().addShutdownHook(new Thread(store::saveQuietly, "FilePreferencesShutdownHook"));
		}
		return store;
	}

	@Override
	public Preferences userRoot() {
		return getStore().user;
	}

	@Override
	public Preferences systemRoot() {
		return getStore().system;
	}

	/**
	 * All settings by the path of their node and their name, which other processes change as well
	 */
	static class Store {

		private static final char SEPARATOR = '|';

		private final Path file;
		private final Map<String, String> values = new TreeMap<String, String>();

		// what has been changed since the file was written: the new value, or null if there is none any more
		private final Map<String, String> changes = new HashMap<String, String>();

		final Preferences user = new Node(this, null, "", ""), system = new Node(this, null, "", "system:");

		private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(r -> {
			Thread thread = new Thread(r, "FilePreferences");
			thread.setDaemon(true);
			return thread;
		});
		private ScheduledFuture<?> task;

		private Version version;
		private long checked;

		private record Version(FileTime modified, long size) {
		}

		Store(Path file) {
			this.file = file;
			try {
				setValues(read());
			} catch (IOException e) {
				log.warning("Failed to read the settings: " + e);
			}
		}

		private Map<String, String> load() throws IOException {
			Properties properties = new Properties();
			try (Reader reader = Files.newBufferedReader(file, UTF_8)) {
				properties.load(reader);
			}
			return properties.stringPropertyNames().stream().collect(toMap(it -> it, properties::getProperty));
		}

		private Map<String, String> read() throws IOException {
			if (!Files.isRegularFile(file)) {
				return Map.of();
			}
			try {
				return load();
			} catch (CharacterCodingException | IllegalArgumentException e) {
				// e.g. a USB drive that has been pulled out: the settings start over, or with the backup of the last run
				Path backup = file.resolveSibling(FILE_NAME + ".bak");
				Files.move(file, backup, StandardCopyOption.REPLACE_EXISTING);
				log.warning(String.format("The settings cannot be read and are kept in [%s]", backup));
				return Map.of();
			}
		}

		private void setValues(Map<String, String> stored) {
			version = getVersion();
			checked = System.nanoTime();
			values.clear();
			values.putAll(stored);
			changes.forEach((name, value) -> {
				if (value == null) {
					values.remove(name);
				} else {
					values.put(name, value);
				}
			});
		}

		private Version getVersion() {
			try {
				BasicFileAttributes attributes = Files.readAttributes(file, BasicFileAttributes.class);
				return new Version(attributes.lastModifiedTime(), attributes.size());
			} catch (IOException e) {
				return null; // e.g. there is no file yet
			}
		}

		/**
		 * Other processes change the settings as well, e.g. a command in a terminal while the window is open
		 */
		private void refresh() {
			if (System.nanoTime() - checked < TimeUnit.MILLISECONDS.toNanos(CHECK_INTERVAL)) {
				return;
			}
			checked = System.nanoTime();
			Version current = getVersion();
			if (current != null && !current.equals(version)) {
				reload();
			}
		}

		private void reload() {
			try {
				setValues(load());
			} catch (IOException | IllegalArgumentException e) {
				debug.fine(e::toString); // it is read again later
			}
		}

		synchronized void sync() throws IOException {
			save();
			if (Files.isRegularFile(file)) {
				reload();
			}
		}

		synchronized String get(String path, String key) {
			refresh();
			return values.get(path + SEPARATOR + key);
		}

		synchronized void put(String path, String key, String value) {
			String name = path + SEPARATOR + key;
			if (value == null) {
				values.remove(name);
			} else {
				values.put(name, value);
			}
			changes.put(name, value);

			// several settings are often changed at the same time
			if (task != null) {
				task.cancel(false);
			}
			task = executor.schedule(this::saveQuietly, SAVE_DELAY, TimeUnit.MILLISECONDS);
		}

		synchronized String[] getKeys(String path) {
			refresh();
			String prefix = path + SEPARATOR;
			return values.keySet().stream().filter(it -> it.startsWith(prefix)).map(it -> it.substring(prefix.length())).toArray(String[]::new);
		}

		synchronized String[] getChildren(String path) {
			refresh();
			String prefix = path + "/";
			return values.keySet().stream().filter(it -> it.startsWith(prefix)).map(it -> it.substring(prefix.length()).split("[/|]", 2)[0]).distinct().toArray(String[]::new);
		}

		synchronized void saveQuietly() {
			try {
				save();
			} catch (IOException e) {
				log.warning("Failed to save the settings: " + e);
			}
		}

		synchronized void save() throws IOException {
			for (int i = 1; !changes.isEmpty(); i++) {
				try {
					write();
				} catch (FileSystemException e) {
					if (i == ATTEMPTS) {
						throw e;
					}
					try {
						wait(ATTEMPT_DELAY);
					} catch (InterruptedException interrupted) {
						throw e;
					}
				}
			}
		}

		private void write() throws IOException {
			try (FileChannel channel = FileChannel.open(file.resolveSibling("preferences.lock"), StandardOpenOption.WRITE, StandardOpenOption.CREATE)) {
				lock(channel);

				// keep what other processes have changed in the meantime
				setValues(read());

				// logins are part of the settings
				Path temp = createOwnerOnlyFile(file.resolveSibling(FILE_NAME + ".tmp"));
				Files.writeString(temp, format(values), UTF_8);
				try {
					Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
				} catch (AtomicMoveNotSupportedException e) {
					Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING); // e.g. on some USB drives
				}

				changes.clear();
				version = getVersion();
			}
		}

		private static void lock(FileChannel channel) {
			try {
				channel.lock(); // until it is closed
			} catch (IOException e) {
				debug.log(Level.FINE, "This drive has no locks", e); // e.g. some network drives
			}
		}

		private static String format(Map<String, String> values) throws IOException {
			Properties properties = new Properties();
			properties.putAll(values);
			StringWriter out = new StringWriter();
			properties.store(out, null);

			// without the date, and always in the same order
			return out.toString().lines().filter(line -> !line.startsWith("#")).sorted().collect(joining("\n", "", "\n"));
		}
	}

	private static class Node extends AbstractPreferences {

		private final Store store;
		private final String path;

		Node(Store store, Node parent, String name, String path) {
			super(parent, name);
			this.store = store;
			this.path = path;
		}

		@Override
		protected void putSpi(String key, String value) {
			store.put(path, key, value);
		}

		@Override
		protected String getSpi(String key) {
			return store.get(path, key);
		}

		@Override
		protected void removeSpi(String key) {
			store.put(path, key, null);
		}

		@Override
		protected void removeNodeSpi() {
			for (String key : store.getKeys(path)) {
				store.put(path, key, null);
			}
		}

		@Override
		protected String[] keysSpi() {
			return store.getKeys(path);
		}

		@Override
		protected String[] childrenNamesSpi() {
			return store.getChildren(path);
		}

		@Override
		protected AbstractPreferences childSpi(String name) {
			return new Node(store, this, name, path + "/" + name);
		}

		@Override
		protected void syncSpi() {
		}

		@Override
		protected void flushSpi() {
		}

		@Override
		public void flush() throws BackingStoreException {
			try {
				store.save();
			} catch (IOException e) {
				throw new BackingStoreException(e);
			}
		}

		@Override
		public void sync() throws BackingStoreException {
			try {
				store.sync();
			} catch (IOException e) {
				throw new BackingStoreException(e);
			}
		}
	}

}

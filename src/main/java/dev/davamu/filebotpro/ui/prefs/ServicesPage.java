package dev.davamu.filebotpro.ui.prefs;

import static dev.davamu.filebotpro.Logging.*;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.http.HttpTimeoutException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.logging.Level;

import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;

import com.formdev.flatlaf.FlatClientProperties;
import com.formdev.flatlaf.util.UIScale;

import dev.davamu.filebotpro.Language;
import dev.davamu.filebotpro.ResourceManager;
import dev.davamu.filebotpro.StoredServices;
import dev.davamu.filebotpro.cli.LibraryRefresh;
import dev.davamu.filebotpro.cli.Notifier;
import dev.davamu.filebotpro.media.MatroskaTracks;
import dev.davamu.filebotpro.ui.Accessibility;
import dev.davamu.filebotpro.ui.i18n.Messages;
import net.miginfocom.swing.MigLayout;

/**
 * What the actions after renaming have to know: the media servers, the services that take messages, and the languages of the default tracks
 */
class ServicesPage {

	static final String NAME = "After Renaming";

	private static final Map<String, String> LABELS = Map.of("plex", "Plex", "jellyfin", "Jellyfin", "emby", "Emby", "kodi", "Kodi", "ntfy", "ntfy", "gotify", "Gotify", "discord", "Discord", "telegram", "Telegram", "pushover", "Pushover", "webhook", "Webhook");

	private static final List<String> SERVERS = List.of("plex", "jellyfin", "emby", "kodi");

	private static final Map<String, String> EXAMPLES = Map.of("ntfy", "https://ntfy.sh/my-topic", "gotify", "https://gotify.example.org/message?token=TOKEN", "discord", "https://discord.com/api/webhooks/…", "telegram", "BOT_TOKEN:CHAT_ID", "pushover", "USER_KEY:API_TOKEN", "webhook", "https://example.org/hook");

	private static final List<String> NOTIFY_ON = List.of("success", "failure", "always");

	private final Map<String, String> stored = StoredServices.load();

	// address or languages of each service, and the tokens of the media servers
	private final Map<String, JTextField> fields = new LinkedHashMap<String, JTextField>();
	private final Map<String, JTextField> tokens = new LinkedHashMap<String, JTextField>();

	private final JComboBox<String> notifyOn = new JComboBox<String>(List.of("When files are renamed", "When a file is not renamed", "In both cases").stream().map(Messages::tr).toArray(String[]::new));

	/**
	 * @param page
	 *            three columns: label, field and button
	 */
	void addTo(JPanel page) {
		PreferencesDialog.addNote(page, "For the actions under Rename Options › After renaming. Presets and watched folders use them as well, and so does --apply on the command line. They apply at once.");

		PreferencesDialog.addHeading(page, "Media servers");
		PreferencesDialog.addNote(page, "The Media Servers action tells them to look for the new files.");
		SERVERS.forEach(name -> addServer(page, name));

		PreferencesDialog.addHeading(page, "Messages");
		PreferencesDialog.addNote(page, "The Message action sends the new names to every service that is filled in.");
		Notifier.SERVICES.forEach(name -> addField(page, name, LABELS.get(name), EXAMPLES.get(name)));

		JLabel when = new JLabel("Send a message:");
		when.setLabelFor(notifyOn);
		notifyOn.setSelectedIndex(Math.max(0, NOTIFY_ON.indexOf(stored.getOrDefault(Notifier.NOTIFY_ON, ""))));
		page.add(when, "gaptop 4");
		page.add(notifyOn, "span 2, growx 0, w 160::, gaptop 4");

		JLabel result = createResult();
		JButton test = new JButton("Send Test Message");
		test.addActionListener(evt -> test(test, result, "Sent", () -> {
			Map<String, String> services = getValues();
			services.keySet().retainAll(Notifier.SERVICES);
			if (services.isEmpty()) {
				throw new IllegalArgumentException("Fill in a service first");
			}
			for (Map.Entry<String, String> it : services.entrySet()) {
				try {
					Notifier.check(it.getKey(), it.getValue());
				} catch (Exception e) {
					throw new IllegalArgumentException(LABELS.get(it.getKey()) + ": " + describe(e), e);
				}
			}
			return null;
		}));
		page.add(test, "skip 1, span 2, growx 0, gaptop 4");
		page.add(result, "skip 1, span 2, hidemode 3");

		PreferencesDialog.addHeading(page, "Default tracks of mkv files");
		PreferencesDialog.addNote(page, "The Tracks action sets what plays at first. The languages in order of preference, e.g. spa, eng. For no subtitles at all, enter none.");
		addField(page, MatroskaTracks.AUDIO_LANGUAGE, "Audio", "As in the file");
		addField(page, MatroskaTracks.SUBTITLE_LANGUAGE, "Subtitles", "As in the file");
	}

	private void addServer(JPanel page, String name) {
		String[] value = LibraryRefresh.split(name, stored.getOrDefault(name, ""));
		JTextField address = new JTextField(value[0], 14), token = new JTextField(value[1], 14);
		address.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, Messages.tr("Address, e.g. 192.168.1.2"));
		token.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, Messages.tr(name.equals("plex") ? "Token" : name.equals("kodi") ? "user:password, if it asks" : "API key"));
		Accessibility.name(token, LABELS.get(name) + ": " + (name.equals("plex") ? "Token" : name.equals("kodi") ? "User name and password" : "API key"));
		fields.put(name, address);
		tokens.put(name, token);

		JLabel label = new JLabel(LABELS.get(name) + ":");
		label.setLabelFor(address);

		JPanel row = new JPanel(new MigLayout("insets 0, fillx, novisualpadding", "[grow, fill, sg]" + UIScale.scale(6) + "px![grow, fill, sg]"));
		row.setOpaque(false);
		row.add(address);
		row.add(token);

		JLabel result = createResult();
		JButton test = new JButton("Test");
		Accessibility.name(test, "Test " + LABELS.get(name));
		test.addActionListener(evt -> test(test, result, "Connected", () -> {
			String server = getValues().get(name);
			if (server == null) {
				throw new IllegalArgumentException("Enter the address first");
			}
			try {
				LibraryRefresh.check(name, server);
				return null;
			} catch (Exception e) {
				throw new IllegalArgumentException(describe(e), e);
			}
		}));

		page.add(label, "gaptop 4");
		page.add(row, "gaptop 4");
		page.add(test, "gaptop 4");
		page.add(result, "skip 1, span 2, hidemode 3");
	}

	private void addField(JPanel page, String name, String text, String example) {
		JTextField field = new JTextField(stored.getOrDefault(name, ""));
		field.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, Messages.tr(example));
		fields.put(name, field);

		JLabel label = new JLabel(text + ":");
		label.setLabelFor(field);
		page.add(label, "gaptop 4");
		page.add(field, "span 2, gaptop 4");
	}

	private static JLabel createResult() {
		JLabel label = new JLabel();
		label.setVisible(false);
		return label;
	}

	private static String describe(Exception e) {
		if (e instanceof IllegalArgumentException) {
			return "this is not an address";
		}
		return e instanceof ConnectException || e instanceof UnknownHostException || e instanceof SocketTimeoutException || e instanceof HttpTimeoutException ? "it cannot be reached" : Notifier.describe(e);
	}

	private static void test(JButton button, JLabel result, String success, Callable<Void> task) {
		button.setEnabled(false);
		result.setIcon(null);
		result.setText("Please wait…");
		result.setVisible(true);

		Thread thread = new Thread(() -> {
			String error = null;
			try {
				task.call();
			} catch (Exception e) {
				debug.log(Level.FINE, e, () -> "Test failed");
				error = e.getMessage();
			}

			String message = error;
			SwingUtilities.invokeLater(() -> {
				result.setIcon(ResourceManager.getIcon(message == null ? "status.ok" : "status.error"));
				result.setText(message == null ? success : message);
				button.setEnabled(true);
			});
		}, "Service test");
		thread.setDaemon(true);
		thread.start();
	}

	/**
	 * What the page says now, with the names and values of the command line
	 */
	Map<String, String> getValues() {
		Map<String, String> values = new LinkedHashMap<String, String>();
		fields.forEach((name, field) -> {
			String value = tokens.containsKey(name) ? LibraryRefresh.join(name, field.getText(), tokens.get(name).getText()) : field.getText().trim();
			if (!value.isEmpty()) {
				values.put(name, value);
			}
		});

		String when = NOTIFY_ON.get(Math.max(0, notifyOn.getSelectedIndex()));
		if (!when.equals(NOTIFY_ON.get(0))) {
			values.put(Notifier.NOTIFY_ON, when);
		}
		return values;
	}

	/**
	 * @param token
	 *            true for the second field of a media server
	 */
	void setValue(String name, boolean token, String value) {
		(token ? tokens : fields).get(name).setText(value);
	}

	/**
	 * @return what is wrong, or null if it can be saved
	 */
	String validate() {
		for (Map.Entry<String, String> it : getValues().entrySet()) {
			String name = it.getKey(), value = it.getValue();
			if (SERVERS.contains(name) && !LibraryRefresh.isValid(name, value)) {
				return String.format("%s: this is not an address", LABELS.get(name));
			}
			if (Notifier.SERVICES.contains(name) && !Notifier.isValid(name, value)) {
				return String.format("%s: a value like %s is needed", LABELS.get(name), EXAMPLES.get(name));
			}
			if (MatroskaTracks.LANGUAGES.contains(name)) {
				for (String language : value.split("[ ,;|]+")) {
					if (!language.equalsIgnoreCase(MatroskaTracks.NONE) && Language.findLanguage(language) == null) {
						return String.format("%s is not a language", language);
					}
				}
			}
		}
		return null;
	}

	boolean isChanged() {
		return !getValues().equals(stored);
	}

	void save() {
		StoredServices.save(getValues());
	}

}

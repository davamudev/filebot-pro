package dev.davamu.filebotpro.cli;

import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.Settings.*;
import static java.nio.charset.StandardCharsets.*;
import static java.util.stream.Collectors.*;

import java.io.File;
import java.io.FileNotFoundException;
import java.net.MalformedURLException;
import java.net.URL;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;

import dev.davamu.filebotpro.web.WebRequest;
import groovy.json.JsonOutput;

/**
 * Send a message when files have been renamed (--apply notify). The services are given with --def:
 *
 * <pre>
 * --def ntfy=https://ntfy.sh/topic gotify=https://host/message?token=TOKEN discord=WEBHOOK_URL telegram=BOT_TOKEN:CHAT_ID pushover=USER_KEY:API_TOKEN webhook=URL
 * </pre>
 */
public final class Notifier {

	public static final List<String> SERVICES = List.of("ntfy", "gotify", "discord", "telegram", "pushover", "webhook");

	// names of the first files in the message, so that it stays short enough for every service
	private static final int MAX_FILES = 10;

	static String telegramEndpoint = "https://api.telegram.org";
	static String pushoverEndpoint = "https://api.pushover.net";

	/**
	 * @return number of services that have received the message
	 */
	public static int send(Map<String, String> defines, Collection<File> files) {
		String title = getApplicationName();
		String message = getMessage(files);
		int count = 0;

		for (String service : SERVICES) {
			for (String value : LibraryRefresh.values(defines, service)) {
				try {
					send(service, value, title, message, files);
					log.fine(String.format("[notify] %s", service));
					count++;
				} catch (Exception e) {
					log.log(Level.WARNING, String.format("[notify] Failed to send to %s: %s", service, describe(e)));
				}
			}
		}

		if (count == 0 && SERVICES.stream().allMatch(service -> LibraryRefresh.values(defines, service).isEmpty())) {
			log.warning("[notify] No service: use --def ntfy=URL, gotify=URL, discord=URL, telegram=BOT_TOKEN:CHAT_ID, pushover=USER_KEY:API_TOKEN or webhook=URL");
		}
		return count;
	}

	/**
	 * The address of a service is a secret (it contains the token), so only the name of the server is left in an error message
	 */
	public static String describe(Exception e) {
		// the message has the whole address
		if (e instanceof MalformedURLException || String.valueOf(e.getMessage()).startsWith("Unsupported URL scheme")) {
			return "http(s) address expected";
		}

		String message = String.valueOf(e.getMessage()).replaceAll("https?://(?:[^/\\s@]+@)?(\\[[^\\]\\s]*\\]|[^/\\s:]+)\\S*", "$1");
		return (e instanceof FileNotFoundException ? "address not found" : e.getClass().getSimpleName()) + ": " + message;
	}

	static String getMessage(Collection<File> files) {
		StringBuilder message = new StringBuilder(String.format("%d %s processed", files.size(), files.size() == 1 ? "file" : "files"));
		files.stream().limit(MAX_FILES).forEach(f -> message.append('\n').append(f.getName()));
		if (files.size() > MAX_FILES) {
			message.append('\n').append(String.format("… and %d more", files.size() - MAX_FILES));
		}
		return message.toString();
	}

	private static void send(String service, String value, String title, String message, Collection<File> files) throws Exception {
		switch (service) {
		case "ntfy":
			// the address of the topic, e.g. https://ntfy.sh/mytopic
			WebRequest.post(http(value), message.getBytes(UTF_8), "text/plain; charset=utf-8", Map.of("Title", title));
			break;
		case "gotify":
			// the message address with the application token, e.g. https://host/message?token=TOKEN
			postJson(http(value), Map.of("title", title, "message", message, "priority", 5));
			break;
		case "discord":
			postJson(http(value), Map.of("content", truncate("**" + title + "**\n" + message, 2000)));
			break;
		case "telegram": {
			// the bot token has a colon of its own, e.g. 123456:ABC-DEF:-1001234567890
			int separator = value.lastIndexOf(':');
			if (separator <= 0) {
				throw new IllegalArgumentException("telegram=BOT_TOKEN:CHAT_ID expected");
			}
			Map<String, Object> parameters = new LinkedHashMap<String, Object>();
			parameters.put("chat_id", value.substring(separator + 1));
			parameters.put("text", truncate(title + "\n" + message, 4000));
			WebRequest.post(new URL(telegramEndpoint + "/bot" + value.substring(0, separator) + "/sendMessage"), parameters, null);
			break;
		}
		case "pushover": {
			String[] key = value.split(":", 2);
			if (key.length < 2) {
				throw new IllegalArgumentException("pushover=USER_KEY:API_TOKEN expected");
			}
			Map<String, Object> parameters = new LinkedHashMap<String, Object>();
			parameters.put("user", key[0]);
			parameters.put("token", key[1]);
			parameters.put("title", title);
			parameters.put("message", truncate(message, 1000));
			WebRequest.post(new URL(pushoverEndpoint + "/1/messages.json"), parameters, null);
			break;
		}
		default: {
			// any address that takes a JSON document
			Map<String, Object> json = new LinkedHashMap<String, Object>();
			json.put("application", getApplicationName());
			json.put("version", getApplicationVersion());
			json.put("title", title);
			json.put("message", message);
			json.put("files", files.stream().map(File::getPath).collect(toList()));
			postJson(http(value), json);
			break;
		}
		}
	}

	private static void postJson(URL url, Map<String, ?> json) throws Exception {
		WebRequest.post(url, JsonOutput.toJson(json).getBytes(UTF_8), "application/json", null);
	}

	private static URL http(String address) throws Exception {
		return WebRequest.requireHttp(new URL(address));
	}

	private static String truncate(String text, int limit) {
		return text.length() <= limit ? text : text.substring(0, limit - 1) + "…";
	}

	private Notifier() {
		throw new UnsupportedOperationException();
	}

}

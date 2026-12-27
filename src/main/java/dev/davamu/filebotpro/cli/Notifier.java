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

import dev.davamu.filebotpro.Cache;
import dev.davamu.filebotpro.CacheType;
import dev.davamu.filebotpro.StoredServices;
import dev.davamu.filebotpro.web.WebRequest;
import groovy.json.JsonOutput;

/**
 * Send a message when files have been renamed, or when they have not (--apply notify). The services are given with --def:
 *
 * <pre>
 * --def ntfy=https://ntfy.sh/topic gotify=https://host/message?token=TOKEN discord=WEBHOOK_URL telegram=BOT_TOKEN:CHAT_ID pushover=USER_KEY:API_TOKEN webhook=URL
 * </pre>
 */
public final class Notifier {

	/** --def notifyOn: tell about the files that have been renamed, about those that have not, or about all of them */
	public static final String NOTIFY_ON = "notifyOn";

	public enum When {
		success, failure, always;

		public static When of(Map<String, String> defines) {
			String value = defines.get(NOTIFY_ON);
			for (When it : values()) {
				if (value == null || it.name().equalsIgnoreCase(value)) {
					return it;
				}
			}
			throw new IllegalArgumentException(String.format("%s=%s is not one of success, failure or always", NOTIFY_ON, value));
		}
	}

	public static final List<String> SERVICES = List.of("ntfy", "gotify", "discord", "telegram", "pushover", "webhook");

	// names of the first files in the message, so that it stays short enough for every service
	private static final int MAX_FILES = 10;

	static String telegramEndpoint = "https://api.telegram.org";
	static String pushoverEndpoint = "https://api.pushover.net";

	/**
	 * @return number of services that have received the message
	 */
	public static int send(Map<String, String> defines, Collection<File> files) {
		if (getWhen(defines) == When.failure) {
			return 0;
		}

		Map<String, Object> details = new LinkedHashMap<String, Object>();
		details.put("files", files.stream().map(File::getPath).collect(toList()));
		details.put("event", "success");
		return send(defines, getMessage(files), details);
	}

	/**
	 * Tell about files that have not been renamed (--def notifyOn=failure or always), but only once as long as neither the file nor the reason changes, because
	 * a script may try the same files again and again
	 *
	 * @param failures
	 *            why each file has not been renamed
	 * @return number of services that have received the message
	 */
	public static int sendFailures(Map<String, String> defines, Map<File, String> failures) {
		if (getWhen(defines) == When.success || failures.isEmpty()) {
			return 0;
		}

		Map<File, String> news = getNews(failures);
		if (news.isEmpty()) {
			log.fine(String.format("[notify] %d files have not been renamed again", failures.size()));
			return 0;
		}

		Map<String, Object> details = new LinkedHashMap<String, Object>();
		details.put("files", List.of());
		details.put("event", "failure");
		details.put("failures", news.entrySet().stream().map(it -> Map.of("file", it.getKey().getPath(), "reason", it.getValue())).collect(toList()));
		int count = send(defines, getMessage(news), details);

		// try again next time if nobody has got it
		if (count > 0) {
			setTold(failures);
		}
		return count;
	}

	/**
	 * @return the files that nobody has been told about yet, with a reason that has no addresses, because they may have keys and tokens in them
	 */
	public static Map<File, String> getNews(Map<File, String> failures) {
		return getNews(failures, null);
	}

	/**
	 * @param channel
	 *            another way to tell the user, which has its own list of what the user knows, because one of them may fail
	 */
	public static Map<File, String> getNews(Map<File, String> failures, String channel) {
		Map<File, String> news = new LinkedHashMap<File, String>();
		failures.forEach((file, reason) -> {
			if (getTold().get(getKey(file, reason, channel)) == null) {
				news.put(file, truncate(removeAddresses(reason), 200));
			}
		});
		return news;
	}

	public static void setTold(Map<File, String> failures) {
		setTold(failures, null);
	}

	public static void setTold(Map<File, String> failures, String channel) {
		failures.forEach((file, reason) -> getTold().put(getKey(file, reason, channel), Boolean.TRUE));
	}

	private static Cache getTold() {
		return Cache.getCache("notify", CacheType.Monthly);
	}

	private static String getKey(File file, String reason, String channel) {
		String key = String.join("|", file.getPath(), String.valueOf(file.length()), String.valueOf(file.lastModified()), reason);
		return channel == null ? key : channel + "|" + key;
	}

	/**
	 * @return the choice of the preferences if the services are the ones of the preferences as well, unless --def says something else
	 */
	private static When getWhen(Map<String, String> defines) {
		return When.of(StoredServices.complete(defines, SERVICES, NOTIFY_ON));
	}

	/**
	 * Send a message that says nothing, to see if it arrives
	 *
	 * @throws Exception
	 *             see {@link #describe(Exception)}
	 */
	public static void check(String service, String value) throws Exception {
		send(service, value, getApplicationName(), "This is a test", Map.of("files", List.of(), "event", "test"));
	}

	public static boolean isValid(String service, String value) {
		switch (service) {
		case "telegram":
		case "pushover":
			return value.matches("[^:\\s]+:\\S+");
		default:
			return value.matches("(?i)https?://\\S+");
		}
	}

	private static int send(Map<String, String> defines, String message, Map<String, ?> details) {
		String title = getApplicationName();
		int count = 0;

		Map<String, List<String>> services = LibraryRefresh.getServices(defines, SERVICES);
		for (String service : SERVICES) {
			for (String value : services.getOrDefault(service, List.of())) {
				try {
					send(service, value, title, message, details);
					log.fine(String.format("[notify] %s", service));
					count++;
				} catch (Exception e) {
					log.log(Level.WARNING, String.format("[notify] Failed to send to %s: %s", service, describe(e)));
				}
			}
		}

		if (count == 0 && services.isEmpty()) {
			log.warning("[notify] No service: add it in the preferences of the application, or use --def ntfy=URL, gotify=URL, discord=URL, telegram=BOT_TOKEN:CHAT_ID, pushover=USER_KEY:API_TOKEN or webhook=URL");
		}
		return count;
	}

	/**
	 * The address of a service is a secret (it contains the token), so only the name of the server is left in an error message
	 */
	public static String describe(Exception e) {
		if (String.valueOf(e.getMessage()).matches("(?s).*HTTP response code: (401|403)\\b.*")) {
			return "the token or password is not accepted";
		}

		// the message has the whole address
		if (e instanceof MalformedURLException || String.valueOf(e.getMessage()).startsWith("Unsupported URL scheme")) {
			return "http(s) address expected";
		}

		return (e instanceof FileNotFoundException ? "address not found" : e.getClass().getSimpleName()) + ": " + removeAddresses(String.valueOf(e.getMessage()));
	}

	private static String removeAddresses(String message) {
		return message.replaceAll("https?://(?:[^/\\s@]+@)?(\\[[^\\]\\s]*\\]|[^/\\s:]+)\\S*", "$1");
	}

	static String getMessage(Collection<File> files) {
		return getMessage("processed", files.stream().map(File::getName).collect(toList()));
	}

	static String getMessage(Map<File, String> failures) {
		return getMessage("not renamed", failures.entrySet().stream().map(it -> it.getKey().getName() + ": " + it.getValue()).collect(toList()));
	}

	private static String getMessage(String what, List<String> files) {
		StringBuilder message = new StringBuilder(String.format("%d %s %s", files.size(), files.size() == 1 ? "file" : "files", what));
		files.stream().limit(MAX_FILES).forEach(f -> message.append('\n').append(f));
		if (files.size() > MAX_FILES) {
			message.append('\n').append(String.format("… and %d more", files.size() - MAX_FILES));
		}
		return message.toString();
	}

	/**
	 * @param details
	 *            what programs want to know, for a webhook
	 */
	private static void send(String service, String value, String title, String message, Map<String, ?> details) throws Exception {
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
			json.putAll(details);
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

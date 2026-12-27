package dev.davamu.filebotpro.cli;

import static dev.davamu.filebotpro.Logging.*;
import static java.nio.charset.StandardCharsets.*;

import java.io.File;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import dev.davamu.filebotpro.StoredServices;
import dev.davamu.filebotpro.web.WebRequest;
import groovy.json.JsonOutput;

/**
 * Tell media servers to scan their library after files have been renamed (--apply refresh). The servers are given with --def, like in fn:amc:
 *
 * <pre>
 * --def plex=host:token kodi=host emby=host:apikey jellyfin=host:apikey
 * </pre>
 *
 * A server is host, host:port or a full address (http://host:port), followed by its token or API key. Kodi has a user name and password instead (user:password@host).
 * Several servers are separated by spaces or commas.
 */
public final class LibraryRefresh {

	public static final List<String> SERVERS = List.of("plex", "kodi", "emby", "jellyfin");

	// [http(s)://][user:password@]host[:port][/path][:token]
	private static final Pattern SERVER = Pattern.compile("(?:(https?)://)?(?:(.+)@)?(\\[[\\p{XDigit}:.]+\\]|[^:/@\\[\\]\\s]+)(?::(\\d+))?(/[^:@\\s]*)?(?::([^:@\\s]*))?");

	/**
	 * Address of a server and its token or API key, if it needs one
	 */
	static class Server {

		final String protocol;
		final String host;
		final int port;
		final String path;
		final String token;
		final String user;

		Server(String protocol, String host, int port, String path, String token, String user) {
			this.protocol = protocol;
			this.host = host;
			this.port = port;
			this.path = path;
			this.token = token;
			this.user = user;
		}

		static Server parse(String value, boolean token, int httpPort, int httpsPort) {
			Matcher m = SERVER.matcher(value.trim());
			if (!m.matches()) {
				// the value may have a token in it
				throw new IllegalArgumentException("host[:port][:token] expected");
			}

			// plain http for this computer and addresses in the local network, https for host names (the same rule as fn:amc)
			String protocol = m.group(1) != null ? m.group(1) : httpsPort <= 0 || m.group(3).matches("localhost|[0-9.]+|\\[.+\\]") ? "http" : "https";
			String port = m.group(4);
			String path = m.group(5) == null ? "" : m.group(5).replaceFirst("/+$", "");
			String key = m.group(6) == null || m.group(6).isEmpty() ? null : m.group(6);

			// host:token is a token and not a port, unless the server needs no token (host:port: with nothing after it)
			if (token && m.group(5) == null && m.group(6) == null && port != null) {
				key = port;
				port = null;
			}

			return new Server(protocol, m.group(3), port != null ? Integer.parseInt(port) : protocol.equals("https") ? httpsPort : httpPort, path, key, m.group(2));
		}

		URL url(String path) throws Exception {
			return new URL(protocol, host, port, this.path + path);
		}

		@Override
		public String toString() {
			return host + ":" + port;
		}
	}

	/**
	 * @return number of servers that have been told to scan their library
	 */
	public static int refresh(Map<String, String> defines, Collection<File> files) {
		return refresh(defines, files, null, null);
	}

	/**
	 * @param title
	 *            title of the message that Kodi shows, or null for no message
	 */
	public static int refresh(Map<String, String> defines, Collection<File> files, String title, String message) {
		int count = 0;

		Map<String, List<String>> servers = getServices(defines, SERVERS);
		for (String name : SERVERS) {
			for (String value : servers.getOrDefault(name, List.of())) {
				try {
					Server server = parse(name, value);
					switch (name) {
					case "plex":
						refreshPlex(server, files);
						break;
					case "kodi":
						refreshKodi(server, title, message);
						break;
					default:
						refreshEmby(server);
						break;
					}
					count++;
				} catch (Exception e) {
					log.warning(String.format("[refresh] Failed to refresh %s: %s", name, Notifier.describe(e)));
				}
			}
		}

		if (count == 0 && servers.isEmpty()) {
			log.warning("[refresh] No media server: add it in the preferences of the application, or use --def plex=host:token, kodi=host, emby=host:apikey or jellyfin=host:apikey");
		}
		return count;
	}

	/**
	 * @throws IllegalArgumentException
	 *             if it is not the address of a server
	 */
	static Server parse(String name, String value) {
		switch (name) {
		case "plex":
			return Server.parse(value, true, 32400, 32400);
		case "kodi":
			return Server.parse(value, false, 8080, 0);
		default:
			return Server.parse(value, true, 8096, 8920);
		}
	}

	/**
	 * @return address and token of a server, or for Kodi user name and password
	 */
	public static String[] split(String name, String value) {
		Matcher m = SERVER.matcher(value.trim());
		if (!m.matches()) {
			return new String[] { value.trim(), "" };
		}
		if (name.equals("kodi")) {
			String login = m.group(2);
			return new String[] { login == null ? value.trim() : value.trim().replace(login + "@", ""), login == null ? "" : login };
		}
		String token = m.group(6) != null ? m.group(6) : m.group(5) == null ? m.group(4) : null;
		return new String[] { token == null ? value.trim() : value.trim().substring(0, value.trim().length() - token.length() - 1), token == null ? "" : token };
	}

	/**
	 * @param address
	 *            may be copied from a browser, e.g. http://192.168.1.2:32400/web/index.html
	 * @return the server as --def takes it, or an empty string if there is no address
	 */
	public static String join(String name, String address, String token) {
		address = address.trim().replaceFirst("[?#].*$", "").replaceFirst("(?i)/index[.]html$", "").replaceFirst("(?i)/web/?$", "").replaceFirst("(?<![:/])/+$", "");
		token = token.trim();
		if (address.isEmpty()) {
			return "";
		}
		if (name.equals("kodi")) {
			String[] parts = address.split("(?<=://)", 2);
			return token.isEmpty() ? address : parts.length == 2 ? parts[0] + token + "@" + parts[1] : token + "@" + address;
		}
		return token.isEmpty() && !address.matches(".*:\\d+") ? address : address + ":" + token;
	}

	public static boolean isValid(String name, String value) {
		try {
			parse(name, value);
			return true;
		} catch (IllegalArgumentException e) {
			return false;
		}
	}

	/**
	 * Ask a server for something that needs the token, but changes nothing
	 *
	 * @throws Exception
	 *             if it cannot be reached or does not take the token, see {@link Notifier#describe(Exception)}
	 */
	public static void check(String name, String value) throws Exception {
		Server server = parse(name, value);
		switch (name) {
		case "plex":
			getPlexLibraries(server, getPlexToken(server));
			break;
		case "kodi":
			postKodi(server, "JSONRPC.Ping", null);
			break;
		default:
			WebRequest.fetch(server.url("/System/Info"), 0, null, getEmbyToken(server), null);
			break;
		}
	}

	/**
	 * @param names
	 *            media servers or notification services
	 * @return values of each one that there is: those of --def, or else the ones of the preferences, which may have commas and spaces in them, e.g. in a password
	 */
	static Map<String, List<String>> getServices(Map<String, String> defines, List<String> names) {
		Map<String, List<String>> services = new LinkedHashMap<String, List<String>>();
		for (String name : names) {
			List<String> values = values(defines, name);
			if (values.size() > 0) {
				services.put(name, values);
			}
		}
		if (services.isEmpty()) {
			StoredServices.load().forEach((name, value) -> {
				if (names.contains(name)) {
					services.put(name, List.of(value));
				}
			});
		}
		return services;
	}

	/**
	 * Values of a --def parameter that takes one or more values separated by spaces, commas, semicolons or bars
	 */
	static List<String> values(Map<String, String> defines, String name) {
		List<String> values = new ArrayList<String>();
		if (defines != null) {
			for (Map.Entry<String, String> it : defines.entrySet()) {
				if (it.getKey().equalsIgnoreCase(name) && it.getValue() != null) {
					Arrays.stream(it.getValue().split("[ ,;|]+")).filter(s -> !s.isEmpty()).forEach(values::add);
				}
			}
		}
		return values;
	}

	private static void refreshKodi(Server kodi, String title, String message) throws Exception {
		log.fine(String.format("[refresh] Kodi %s", kodi));
		if (title != null) {
			Map<String, String> parameters = new LinkedHashMap<String, String>();
			parameters.put("title", title);
			parameters.put("message", message);
			parameters.put("image", "info");
			postKodi(kodi, "GUI.ShowNotification", parameters);
		}
		postKodi(kodi, "VideoLibrary.Scan", null);
	}

	private static void postKodi(Server kodi, String method, Map<String, String> parameters) throws Exception {
		Map<String, Object> json = new LinkedHashMap<String, Object>();
		json.put("jsonrpc", "2.0");
		json.put("method", method);
		if (parameters != null) {
			json.put("params", parameters);
		}
		json.put("id", 1);

		Map<String, String> headers = kodi.user == null ? null : Map.of("Authorization", "Basic " + Base64.getEncoder().encodeToString(kodi.user.getBytes(UTF_8)));
		WebRequest.post(kodi.url("/jsonrpc"), JsonOutput.toJson(json).getBytes(UTF_8), "application/json", headers);
	}

	private static void refreshEmby(Server server) throws Exception {
		log.fine(String.format("[refresh] Emby / Jellyfin %s", server));
		WebRequest.post(server.url("/Library/Refresh"), new byte[0], "application/json", getEmbyToken(server));
	}

	private static Map<String, String> getEmbyToken(Server server) {
		// Emby reads the first header and Jellyfin the second one
		Map<String, String> headers = new LinkedHashMap<String, String>();
		if (server.token != null) {
			headers.put("X-Emby-Token", server.token);
			headers.put("Authorization", "MediaBrowser Token=\"" + server.token + "\"");
		}
		return headers;
	}

	private static String getPlexToken(Server plex) {
		return plex.token == null ? "" : "X-Plex-Token=" + encode(plex.token);
	}

	private static void refreshPlex(Server plex, Collection<File> files) throws Exception {
		log.fine(String.format("[refresh] Plex %s", plex));
		String auth = getPlexToken(plex);

		// scan only the folders of the renamed files, in the libraries they belong to
		Set<String> requests = new TreeSet<String>();
		for (String[] library : getPlexLibraries(plex, auth)) {
			String key = library[0];
			String path = library[1];
			String root = last(path.split("[\\\\/]"));

			for (String folder : getFolders(files)) {
				// the library folder has another path on the server (e.g. /media/Movies), so find it by its name
				String[] names = folder.split("[\\\\/]");
				for (int i = 1; i < names.length; i++) {
					if (names[i].equals(root)) {
						String remotePath = path + (i < names.length - 1 ? "/" + String.join("/", Arrays.copyOfRange(names, i + 1, names.length)) : "");
						requests.add("/library/sections/" + key + "/refresh?path=" + encode(remotePath) + (auth.isEmpty() ? "" : "&" + auth));
					}
				}
			}
		}

		// scan every library as a last resort
		if (requests.isEmpty()) {
			requests.add("/library/sections/all/refresh" + (auth.isEmpty() ? "" : "?" + auth));
		}

		for (String request : requests) {
			WebRequest.fetch(plex.url(request));
		}
	}

	/**
	 * @return key and folder of each library folder
	 */
	private static List<String[]> getPlexLibraries(Server plex, String auth) throws Exception {
		List<String[]> libraries = new ArrayList<String[]>();

		ByteBuffer data = WebRequest.fetch(plex.url("/library/sections" + (auth.isEmpty() ? "" : "?" + auth)));
		if (data == null) {
			return libraries;
		}

		Document xml = WebRequest.getDocument(UTF_8.decode(data).toString());
		NodeList locations = xml.getElementsByTagName("Location");
		for (int i = 0; i < locations.getLength(); i++) {
			Element location = (Element) locations.item(i);
			if (location.getParentNode() instanceof Element) {
				libraries.add(new String[] { ((Element) location.getParentNode()).getAttribute("key"), location.getAttribute("path") });
			}
		}
		return libraries;
	}

	private static Set<String> getFolders(Collection<File> files) {
		Set<String> folders = new TreeSet<String>();
		for (File f : files) {
			if (f.getParentFile() != null) {
				folders.add(f.getParentFile().getPath());
			}
		}
		return folders;
	}

	private static String last(String[] values) {
		return values.length == 0 ? "" : values[values.length - 1];
	}

	private static String encode(String value) {
		return URLEncoder.encode(value, UTF_8);
	}

	private LibraryRefresh() {
		throw new UnsupportedOperationException();
	}

}

package dev.davamu.filebotpro.ui.prefs;

import static dev.davamu.filebotpro.Settings.*;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import dev.davamu.filebotpro.RecycleBin;
import dev.davamu.filebotpro.media.ExistingFolders;
import dev.davamu.filebotpro.media.ImageMetadata;
import dev.davamu.filebotpro.media.MovieVersion;
import dev.davamu.filebotpro.subtitle.SubtitleNaming;
import dev.davamu.filebotpro.subtitle.SubtitleOptions;
import dev.davamu.filebotpro.ui.prefs.Option.Kind;
import dev.davamu.filebotpro.ui.rename.RenameModel;
import dev.davamu.filebotpro.ui.watch.WatchManager;
import dev.davamu.filebotpro.web.NameAssistant;

/**
 * The settings of the Preferences window and their values. Settings are start options kept in system.properties, and the keys of the online services are kept
 * in api-keys.properties; a setting in its default position is not written, so the files only hold what the user has changed.
 */
public class PreferencesModel {

	public static final String ON = "true";
	public static final String OFF = "false";

	/** the section with the login of OpenSubtitles */
	public static final String SUBTITLES = "Subtitles";

	/** the section with the movies and series that the user has picked for a name */
	public static final String CHOICES = "Remembered Choices";

	/** the section of the file name assistant */
	public static final String AI = "AI Assistant";

	private final PropertiesFile properties;
	private final PropertiesFile apiKeys;

	private final Map<String, List<Option>> sections = new LinkedHashMap<String, List<Option>>();
	private final Map<Option, String> values = new LinkedHashMap<Option, String>();

	public PreferencesModel(File systemProperties, File apiKeysFile) throws IOException {
		this.properties = new PropertiesFile(systemProperties);
		this.apiKeys = new PropertiesFile(apiKeysFile);

		section("General", //
				Option.on("application.update", "skip", "Tell me about new versions", "Checks for a new release when the application starts."), //
				Option.on("application.data.update", "skip", "Keep the detection data up to date", "Downloads newer lists of movies, series and anime about once a week."), //
				Option.on("application.rename.history", OFF, "Keep the rename history", "Without the history, renames cannot be undone later."), //
				Option.folder(RecycleBin.PROPERTY, "Folder for replaced files", "Files that are replaced while renaming are moved there, by date. Empty: the trash of your system."), //
				Option.on("application.notify", OFF, "Notify me when a long rename is done", "A system notification, when the rename took more than ten seconds and you are working in another application."), //
				Option.choice(WatchManager.NOTIFY, "Notify me about watched folders", "A system notification about the files that arrive in them.", "", "When a file is not renamed", "success", "When files are renamed", "always", "In both cases", "never", "Never"), //
				Option.on("application.single.instance", OFF, "Use one window", "Files opened with the application go to the window that is already open."), //
				Option.choice("dev.davamu.filebotpro.UserFiles.fileChooser", "File dialogs", "The dialogs of your system, or the plain ones of the application.", "", "System", "Swing", "Application"));

		section("Appearance", //
				Option.on("flatlaf.animation", OFF, "Animations", "Buttons, navigation and notifications move smoothly."), //
				Option.on("flatlaf.animatedLafChange", OFF, "Fade when the theme changes", null));

		section("Matching", //
				Option.on("useExtendedFileAttributes", OFF, "Remember the match of renamed files", "Stored on the file itself, so artwork, tags and later renames need no new lookup."), //
				Option.folder("dev.davamu.filebotpro.xattr.store", "Keep that data in a folder", "For disks that cannot store data on files. Empty: on the files themselves."), //
				Option.on("useMediaParser", OFF, "Read the media properties of files", "Resolution, codecs and duration, for formats and for telling movies and episodes apart."), //
				Option.on("useMovieIdTags", OFF, "Read the movie ids in the tags of mkv files", "Written with the Tags action and by other programs. Files that nothing else tells apart are opened, which takes a while on a network drive."), //
				Option.on("useLocalIndex", OFF, "Use the bundled lists of movies and series", "Recognizes titles in file names without going online."), //
				Option.on("useEnglishTitles", OFF, "Use the English title of episodes that are not translated", "Instead of a title that only tells the number, e.g. Episodio 3."), //
				Option.on(RenameModel.MOVIE_WARNINGS, OFF, "Mark movies that should be checked", "Those whose title or year does not fit the name of the file or of its folder."), //
				Option.choice(ExistingFolders.PROPERTY, "Folder of a series that you already have", "New episodes go to the others, e.g. into Firefly/Season 1, although the format says Firefly (2002)/Season 01.", "", "Keep it", ExistingFolders.EXISTING, "Keep it, also in watch folders and on the command line", ExistingFolders.FORMAT, "Always as the format says"), //
				Option.choice(MovieVersion.EDITIONS, "Editions of movies in new names", "How {plex}, {jellyfin}, {emby} and {kodi} tell the extended version of a movie from the theatrical one.", "", "Always", "versions", "Only if there are several versions"), //
				Option.choice("dev.davamu.filebotpro.media.parser", "Media parser", "MediaInfo is included. ffprobe needs FFmpeg to be installed.", "", "MediaInfo", "ffprobe", "ffprobe"), //
				Option.choice(ImageMetadata.VIDEO_DATE, "Date of videos among photos", "Most devices store it in UTC, and some cameras as the time on their clock. Nothing in the file tells them apart.", "", "UTC", "camera", "Clock of the camera", "ignore", "Leave videos out"), //
				Option.number("Threads for formatting new names", "Empty: one per processor, at most four.", "parallelism"), //
				Option.number("Threads for checksums and lookups", "Empty: one per processor.", "threadPool"));

		section(CHOICES, //
				Option.off("useRememberedChoices", "true", "Use them on the command line and in watch folders", "Where nobody sees which one is used. The log tells when it happens."));

		// the names of API Configuration in other tools (Cline, ...), so that settings can be copied over
		section(AI, //
				Option.off(NameAssistant.ENABLED, "true", "Ask an AI model about names that are not recognized", "Sends the names of those files and of their folder to the provider, and nothing else. What it proposes is looked up in the database as usual."), //
				Option.choice(NameAssistant.PROVIDER, "API Provider", "OpenAI Compatible: OpenAI, OpenRouter, Groq, Mistral, DeepSeek or a local server such as Ollama or LM Studio.", "", "Anthropic", "openai", "OpenAI Compatible"), //
				Option.text("Base URL", "Empty: the API of the provider. For another service, its base URL, e.g. http://localhost:11434/v1 for Ollama.", NameAssistant.URL), //
				Option.apiKey(NameAssistant.Provider.anthropic.keyName, "API Key", "Your own key, from the Claude Console. No key is included."), //
				Option.apiKey(NameAssistant.Provider.openai.keyName, "API Key", "The key of that service. Not needed for a local server."), //
				Option.text("Model ID", "Empty: claude-haiku-5-5. OpenAI Compatible needs the name the service gives to the model, e.g. llama3.2 in Ollama.", NameAssistant.MODEL), //
				Option.choice(NameAssistant.EFFORT, "Reasoning Effort", "Low is enough to name files, and is fast and cheap. Models that do not reason ignore it.", "", "Default", "low", "Low", "medium", "Medium", "high", "High"));

		section(SUBTITLES, //
				Option.on("useSubtitleFolders", OFF, "Collect the subtitles of Subs folders", "They go next to their video and are named by language. Otherwise they stay where they are."), //
				Option.choice(SubtitleOptions.FORCED, "Forced subtitles", "They only translate the parts in a foreign language. For subtitles that you do not pick by hand.", "", "Never", "include", "As well as the full ones", "only", "Instead of the full ones"), //
				Option.choice(SubtitleOptions.HEARING_IMPAIRED, "Subtitles for the hearing impaired", "They also describe the sounds.", "", "Like any other", "exclude", "Never", "only", "Only these"), //
				Option.on(SubtitleNaming.SDH_TAG, OFF, "Mark subtitles for the hearing impaired in their names", "E.g. Avatar.eng.SDH.srt, so that media servers tell them apart."));

		section("API keys", //
				Option.apiKey("themoviedb", "TheMovieDB", "themoviedb.org › Settings › API"), //
				Option.apiKey("thetvdb", "TheTVDB", "thetvdb.com › API information (v4 project key)"), //
				Option.apiKey("fanart.tv", "Fanart.tv", "fanart.tv › Get an API key"), //
				Option.apiKey("acoustid", "AcoustID", "acoustid.org › New application"), //
				Option.apiKey("anidb", "AniDB", "Client name registered at anidb.net › Software › Add"), //
				Option.apiKey("opensubtitles", "OpenSubtitles", "opensubtitles.com › API consumers"), //
				Option.apiKey("trakt.id", "Trakt", "Client ID of an application at trakt.tv › Settings › Your API apps"), //
				Option.apiKey("omdb", "OMDb", "omdbapi.com › API key. Personal: no key is included."), //
				Option.apiKey("google.geocode", "Google Geocoding", "For the place names of photos. Personal: no key is included."));

		section("Network", //
				Option.text("Proxy server", "Host name or address. Empty: the proxy settings of your system.", "http.proxyHost", "https.proxyHost"), //
				Option.number("Proxy port", null, "http.proxyPort", "https.proxyPort"), //
				Option.text("No proxy for", "Hosts separated by |, e.g. localhost|*.example.org", "http.nonProxyHosts"), //
				Option.on("dev.davamu.filebotpro.web.WebRequest.http2", OFF, "Use HTTP/2", "Turn off if a proxy or firewall has trouble with it."));

		section("Tools", //
				Option.file("dev.davamu.filebotpro.AcoustID.fpcalc", "fpcalc", "Music fingerprints (AcoustID). Empty: the included tool, or the one on the PATH."), //
				Option.file("dev.davamu.filebotpro.media.ffprobe", "ffprobe", "Media properties, if chosen as media parser."), //
				Option.file("dev.davamu.filebotpro.media.ffmpeg", "ffmpeg", "Thumbnails of videos that have no poster. Not included: used if it is installed."), //
				Option.file("dev.davamu.filebotpro.media.mkvpropedit", "mkvpropedit", "Tags, covers and default tracks of mkv files."), //
				Option.file("dev.davamu.filebotpro.media.mkvextract", "mkvextract", "Subtitles inside mkv files."), //
				Option.file("dev.davamu.filebotpro.media.AtomicParsley", "AtomicParsley", "Tags and covers of mp4 files."), //
				Option.choice("dev.davamu.filebotpro.archive.extractor", "Archives", "The built-in 7-Zip, or the 7z and unrar programs below.", "", "Built-in", "ShellExecutables", "7z and unrar"), //
				Option.file("dev.davamu.filebotpro.archive.7z", "7z", null), //
				Option.file("dev.davamu.filebotpro.archive.unrar", "unrar", null));

		section("Logs", //
				Option.choice("dev.davamu.filebotpro.logging.debug", "Detail of the debug log", "More detail helps with bug reports and makes the log larger.", "", "Warnings", "INFO", "Information", "FINE", "Details", "ALL", "Everything"), //
				Option.number("Size of a log file in MB", "Empty: 10. The file starts over when it gets this large.", "dev.davamu.filebotpro.logging.file.limit"), //
				Option.number("Old log files to keep", "Empty: 3.", "dev.davamu.filebotpro.logging.file.count"));

		// current values
		for (List<Option> options : sections.values()) {
			for (Option option : options) {
				values.put(option, read(option));
			}
		}
	}

	private void section(String name, Option... options) {
		sections.put(name, Stream.of(options).filter(o -> !isAutoUpdateEnabled() || !o.keys.contains("application.update")).toList());
	}

	public Map<String, List<Option>> getSections() {
		return sections;
	}

	public List<Option> getOptions() {
		List<Option> options = new ArrayList<Option>();
		sections.values().forEach(options::addAll);
		return options;
	}

	public Option getOption(String key) {
		return getOptions().stream().filter(o -> o.keys.contains(key)).findFirst().orElse(null);
	}

	public File getPropertiesFile() {
		return properties.getFile();
	}

	private String read(Option option) {
		String stored = (option.kind == Kind.API_KEY ? apiKeys : properties).get(option.getKey());

		switch (option.kind) {
		case SWITCH:
			// anything but the other value is the default position
			boolean other = stored != null && stored.equalsIgnoreCase(option.otherValue);
			return (option.defaultOn != other) ? ON : OFF;
		case CHOICE:
			return stored != null && option.values.stream().anyMatch(stored::equalsIgnoreCase) ? option.values.stream().filter(stored::equalsIgnoreCase).findFirst().get() : option.values.get(0);
		default:
			return stored == null ? "" : stored;
		}
	}

	/**
	 * Value as the window shows it: {@link #ON} or {@link #OFF} for switches, the stored value of choices, text otherwise
	 */
	public String get(Option option) {
		return values.get(option);
	}

	public void set(Option option, String value) {
		values.put(option, value == null ? "" : value.trim());
	}

	/**
	 * @return what is wrong with the values, or null if they can be saved
	 */
	public String validate() {
		for (Option option : getOptions()) {
			String value = values.get(option);
			if (option.kind == Kind.NUMBER && !value.isEmpty() && !value.matches("\\d{1,9}")) {
				return String.format("%s: %s is not a number", option.label, value);
			}
			if (value.contains("\n") || value.contains("\r")) {
				return String.format("%s: more than one line", option.label);
			}
			if (option.getKey().equals(RecycleBin.PROPERTY) && !RecycleBin.isValid(value)) {
				return String.format("%s: the full path of the folder is needed", option.label);
			}
		}

		Option host = getOption("http.proxyHost");
		Option port = getOption("http.proxyPort");
		if (values.get(host).isEmpty() && !values.get(port).isEmpty()) {
			return "Proxy port: there is no proxy server";
		}
		return null;
	}

	/**
	 * @return true if a value differs from what the files say
	 */
	public boolean isChanged() {
		return getOptions().stream().anyMatch(o -> !read(o).equals(values.get(o)));
	}

	public void save() throws IOException {
		String error = validate();
		if (error != null) {
			throw new IllegalArgumentException(error);
		}

		for (Option option : getOptions()) {
			String value = values.get(option);

			// only what differs from the files is written, so values that the user typed by hand stay as they are
			if (read(option).equals(value)) {
				continue;
			}

			String stored;
			switch (option.kind) {
			case SWITCH:
				stored = ON.equals(value) == option.defaultOn ? null : option.otherValue;
				break;
			case CHOICE:
				stored = value.equals(option.values.get(0)) ? null : value;
				break;
			default:
				stored = value.isEmpty() ? null : value;
				break;
			}

			for (String key : option.keys) {
				(option.kind == Kind.API_KEY ? apiKeys : properties).set(key, stored);
			}
		}

		properties.save();
		apiKeys.save();
	}

}

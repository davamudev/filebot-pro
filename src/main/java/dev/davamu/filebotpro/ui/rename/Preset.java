package dev.davamu.filebotpro.ui.rename;

import static java.util.Collections.*;
import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.Settings.*;
import static dev.davamu.filebotpro.WebServices.*;
import static dev.davamu.filebotpro.media.XattrMetaInfo.*;
import static dev.davamu.filebotpro.util.FileUtilities.*;

import java.io.File;
import java.io.FileFilter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.prefs.Preferences;
import java.util.stream.Stream;

import javax.swing.Icon;

import dev.davamu.filebotpro.CachedResource.Transform;
import dev.davamu.filebotpro.Language;
import dev.davamu.filebotpro.Settings;
import dev.davamu.filebotpro.StandardRenameAction;
import dev.davamu.filebotpro.cli.ConflictAction;
import dev.davamu.filebotpro.cli.FileOrder;
import dev.davamu.filebotpro.cli.PostProcess.Feature;
import dev.davamu.filebotpro.format.ExpressionFileFilter;
import dev.davamu.filebotpro.format.ExpressionFileFormat;
import dev.davamu.filebotpro.format.ExpressionFilter;
import dev.davamu.filebotpro.format.ExpressionFormat;
import dev.davamu.filebotpro.media.LocalDatasource;
import dev.davamu.filebotpro.ui.PostProcessFeatures;
import dev.davamu.filebotpro.web.Datasource;
import dev.davamu.filebotpro.web.EpisodeListProvider;
import dev.davamu.filebotpro.web.MovieIdentificationService;
import dev.davamu.filebotpro.web.MusicIdentificationService;
import dev.davamu.filebotpro.web.SortOrder;

public class Preset {

	public String name;
	public String path;
	public String includes;
	public String format;
	public String database;
	public String sortOrder;
	public String matchMode;
	public String language;
	public String action;

	// number key 1..9, "none" or null for the next free number key in alphabetical order
	public String shortcut;

	// order of the selected files: name, path, date, size, resolution, a {expression} or null for the default order
	public String fileOrder;

	// folder for new names that are not a full path, or null
	public String outputFolder;

	// what watched folders and --preset do with the renamed files: names of features, e.g. artwork nfo, or null for nothing
	public String apply;

	// languages of the subtitles that watched folders download, e.g. es en, or null for none
	public String subtitles;

	// what watched folders and --preset do if there is a file with the new name: INDEX, AUTO or null to skip the file
	public String conflict;

	public static final String SHORTCUT_NONE = "none";

	/**
	 * The presets of the user by name, as they are stored. They are not part of the panel, because that one needs a screen.
	 */
	public static Map<String, Preset> getStoredPresets() {
		return STORE;
	}

	/**
	 * @param name
	 *            in upper or lower case
	 * @throws IllegalArgumentException
	 *             if there is no such preset
	 */
	public static Preset find(Map<String, Preset> presets, String name) {
		return presets.values().stream().filter(p -> p != null && p.getName() != null && p.getName().trim().equalsIgnoreCase(name.trim())).findFirst().orElseThrow(() -> {
			return new IllegalArgumentException(String.format("There is no preset with this name: %s (-list-presets prints the names)", name));
		});
	}

	private static final Map<String, Preset> STORE = Settings.forPackage(Preset.class).node("presets").asMap(Preset.class);

	// names are keys of the preferences
	public static final int MAX_NAME_LENGTH = Preferences.MAX_KEY_LENGTH;

	public Preset(String name, File path, ExpressionFilter includes, ExpressionFormat format, Datasource database, SortOrder sortOrder, String matchMode, Language language, StandardRenameAction action) {
		this.name = name;
		this.path = path == null ? null : path.getPath();
		this.includes = includes == null ? null : includes.getExpression();
		this.format = format == null ? null : format.getExpression();
		this.database = database == null ? null : database.getIdentifier();
		this.sortOrder = sortOrder == null ? null : sortOrder.name();
		this.matchMode = matchMode == null ? null : matchMode;
		this.language = language == null ? null : language.getCode();
		this.action = action == null ? null : action.name();
	}

	private static Preset of(String name, String database, String sortOrder, String format, StandardRenameAction action) {
		// set the stored values directly, so that no format is compiled just to create the presets
		Preset preset = new Preset(name, null, null, null, null, null, null, null, action);
		preset.database = database;
		preset.sortOrder = sortOrder;
		preset.format = format;
		preset.shortcut = SHORTCUT_NONE; // number keys are for the presets of the user
		return preset;
	}

	/**
	 * Presets for the usual libraries, added once for new users. The formats are relative, so files stay in their media folder.
	 */
	public static List<Preset> getDefaultPresets() {
		List<Preset> presets = new ArrayList<Preset>();
		presets.add(of("Plex · TV Shows", "TheTVDB", "Airdate", "{plex.id}", StandardRenameAction.MOVE));
		presets.add(of("Plex · Movies", "TheMovieDB", null, "{plex.id}", StandardRenameAction.MOVE));
		presets.add(of("Jellyfin · TV Shows", "TheTVDB", "Airdate", "{jellyfin.id}", StandardRenameAction.MOVE));
		presets.add(of("Jellyfin · Movies", "TheMovieDB", null, "{jellyfin.id}", StandardRenameAction.MOVE));
		presets.add(of("Kodi · TV Shows", "TheTVDB", "Airdate", "{kodi}", StandardRenameAction.MOVE));
		presets.add(of("Kodi · Movies", "TheMovieDB", null, "{kodi}", StandardRenameAction.MOVE));
		presets.add(of("Anime", "AniDB", "Absolute", "{plex.id}", StandardRenameAction.MOVE));
		presets.add(of("Downloads · Copy", "TheMovieDB::TV", "Airdate", "{plex.id}", StandardRenameAction.COPY));
		presets.add(of("Music", "ID3", null, "Music/{artist}/{album}/{pi.pad(2)} - {t}", StandardRenameAction.MOVE));
		presets.add(of("Photos", "exif", null, "Photos/{dt.format('yyyy')}/{dt.format('yyyy-MM')}/{dt.format('yyyy-MM-dd HH.mm.ss')}", StandardRenameAction.MOVE));
		return presets;
	}

	public String getName() {
		return name;
	}

	/**
	 * @return a copy with a name of its own, e.g. Movies (2), and without the number key of this one
	 */
	Preset duplicate(Set<String> names) {
		String title = name.replaceFirst(" \\(\\d+\\)$", "");
		Preset copy = new Preset(null, null, null, null, null, null, null, null, null);
		for (int i = 2; copy.name == null || names.stream().anyMatch(copy.name::equalsIgnoreCase); i++) {
			String number = " (" + i + ")";
			copy.name = title.substring(0, Math.min(title.length(), MAX_NAME_LENGTH - number.length())) + number;
		}
		copy.path = path;
		copy.includes = includes;
		copy.format = format;
		copy.database = database;
		copy.sortOrder = sortOrder;
		copy.matchMode = matchMode;
		copy.language = language;
		copy.action = action;
		copy.shortcut = getShortcut() > 0 ? null : shortcut;
		copy.fileOrder = fileOrder;
		copy.outputFolder = outputFolder;
		copy.apply = apply;
		copy.subtitles = subtitles;
		copy.conflict = conflict;
		return copy;
	}

	public File getInputFolder() {
		return getValue(path, File::new);
	}

	public ExpressionFileFilter getIncludeFilter() {
		return getInputFolder() == null ? null : getValue(includes, expression -> new ExpressionFileFilter(expression, xattr::getMetaInfo));
	}

	public ExpressionFileFormat getFormat() {
		return getValue(format, ExpressionFileFormat::new);
	}

	public String getMatchMode() {
		return getValue(matchMode, mode -> mode);
	}

	public SortOrder getSortOrder() {
		return getValue(sortOrder, SortOrder::forName);
	}

	public Language getLanguage() {
		return getValue(language, Language::getLanguage);
	}

	public StandardRenameAction getRenameAction() {
		return getValue(action, StandardRenameAction::forName);
	}

	/**
	 * @return number key 1..9, 0 for automatic or -1 for none
	 */
	public int getShortcut() {
		if (shortcut == null || shortcut.isEmpty()) {
			return 0;
		}
		if (SHORTCUT_NONE.equals(shortcut)) {
			return -1;
		}
		Integer key = getValue(shortcut, Integer::parseInt);
		return key != null && key >= 1 && key <= 9 ? key : 0;
	}

	public Preset withShortcut(String shortcut) {
		this.shortcut = shortcut;
		return this;
	}

	public String getFileOrderValue() {
		return fileOrder;
	}

	/**
	 * @return comparator for the selected files or null for the default order
	 */
	public Comparator<File> getFileOrder() {
		return getValue(fileOrder, FileOrder::forName);
	}

	public Preset withFileOrder(String fileOrder) {
		this.fileOrder = fileOrder == null || fileOrder.isBlank() ? null : fileOrder.trim();
		return this;
	}

	/**
	 * @return folder for new names that are not a full path, or null if files stay in their media folder
	 */
	public File getOutputFolder() {
		return getValue(outputFolder, File::new);
	}

	public Preset withOutputFolder(String folder) {
		this.outputFolder = folder == null || folder.isBlank() ? null : folder.trim();
		return this;
	}

	public Set<Feature> getPostProcessFeatures() {
		return PostProcessFeatures.parse(apply);
	}

	public List<Language> getSubtitleLanguages() {
		return SubtitleLanguages.parse(subtitles);
	}

	public ConflictAction getConflictAction() {
		ConflictAction action = getValue(conflict, ConflictAction::forName);
		return action == null ? ConflictAction.SKIP : action;
	}

	/**
	 * What happens without the user, i.e. in watched folders and with --preset
	 */
	public Preset withAutomation(ConflictAction conflict, Set<Feature> features, List<Language> subtitles) {
		this.conflict = conflict == null || conflict == ConflictAction.SKIP ? null : conflict.name();
		this.apply = features.isEmpty() ? null : PostProcessFeatures.format(features);
		this.subtitles = subtitles.isEmpty() ? null : SubtitleLanguages.format(subtitles);
		return this;
	}

	/**
	 * Sort files by the file order of this preset
	 */
	public List<File> sortFiles(List<File> files) {
		Comparator<File> order = getFileOrder();
		if (order == null) {
			return files;
		}

		List<File> sorted = new ArrayList<File>(files);
		sorted.sort(order);
		return sorted;
	}

	public Datasource getDatasource() {
		return getValue(database, id -> getService(id, getSupportedServices()));
	}

	public Icon getIcon() {
		return getValue(database, id -> getService(id, getSupportedServices()).getIcon());
	}

	private <T> T getValue(String s, Transform<String, T> t) {
		try {
			return s == null || s.isEmpty() ? null : t.transform(s);
		} catch (Exception e) {
			debug.log(Level.WARNING, e, e::toString);
		}
		return null;
	}

	public List<File> selectFiles() {
		File folder = getInputFolder();
		if (folder == null || !folder.isDirectory()) {
			return emptyList();
		}

		FileFilter filter = getIncludeFilter();

		return sortFiles(listFiles(folder, filter == null ? FILES : f -> FILES.accept(f) && filter.accept(f), HUMAN_NAME_ORDER));
	}

	public AutoCompleteMatcher getAutoCompleteMatcher() {
		Datasource db = getDatasource();

		if (db instanceof MovieIdentificationService) {
			return new MovieMatcher((MovieIdentificationService) db);
		}

		if (db instanceof EpisodeListProvider) {
			return new EpisodeListMatcher((EpisodeListProvider) db, isAnimeDatabase(db));
		}

		if (db instanceof MusicIdentificationService) {
			return new MusicMatcher((MusicIdentificationService) db);
		}

		if (db instanceof LocalDatasource) {
			return new LocalFileMatcher((LocalDatasource) db);
		}

		throw new IllegalStateException("Illegal datasource: " + db);
	}

	@Override
	public String toString() {
		return name;
	}

	public static Datasource[] getSupportedServices() {
		return Stream.of(getEpisodeListProviders(), getMovieIdentificationServices(), getMusicIdentificationServices(), getLocalDatasources()).flatMap(Stream::of).toArray(Datasource[]::new);
	}

	public static StandardRenameAction[] getSupportedActions() {
		if (isWindowsApp()) {
			// CoW clones not supported on Windows
			return new StandardRenameAction[] { StandardRenameAction.MOVE, StandardRenameAction.COPY, StandardRenameAction.KEEPLINK, StandardRenameAction.SYMLINK, StandardRenameAction.HARDLINK };
		} else {
			// CoW clones / reflinks supported on macOS and Linux
			return new StandardRenameAction[] { StandardRenameAction.MOVE, StandardRenameAction.COPY, StandardRenameAction.KEEPLINK, StandardRenameAction.SYMLINK, StandardRenameAction.HARDLINK, StandardRenameAction.CLONE };
		}

	}

	public static Language[] getSupportedLanguages() {
		return Stream.of(Language.preferredLanguages(), dev.davamu.filebotpro.ui.i18n.Messages.sortLanguages(Language.availableLanguages())).flatMap(List::stream).toArray(Language[]::new);
	}

	public static String[] getSupportedMatchModes() {
		return new String[] { RenamePanel.MATCH_MODE_OPPORTUNISTIC, RenamePanel.MATCH_MODE_STRICT };
	}

}

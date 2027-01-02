package dev.davamu.filebotpro.ui.rename;

import static java.util.Collections.*;
import static java.util.Comparator.*;
import static java.util.stream.Collectors.*;
import static javax.swing.BorderFactory.*;
import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.MediaTypes.*;
import static dev.davamu.filebotpro.Settings.*;
import static dev.davamu.filebotpro.WebServices.*;
import static dev.davamu.filebotpro.media.MediaDetection.*;
import static dev.davamu.filebotpro.similarity.CommonSequenceMatcher.*;
import static dev.davamu.filebotpro.similarity.Normalization.*;
import static dev.davamu.filebotpro.util.FileUtilities.*;
import static dev.davamu.filebotpro.util.StringUtilities.*;
import static dev.davamu.filebotpro.util.ui.SwingUI.*;

import java.awt.Component;
import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Function;
import java.util.stream.Stream;
import java.util.logging.Level;
import java.util.prefs.Preferences;
import java.util.regex.Pattern;

import javax.swing.Action;
import javax.swing.Icon;
import javax.swing.JLabel;

import dev.davamu.filebotpro.RememberedChoices;
import dev.davamu.filebotpro.RememberedChoices.Choice;
import dev.davamu.filebotpro.media.CompanionFiles;
import dev.davamu.filebotpro.media.DiscTitles;
import dev.davamu.filebotpro.media.SubtitleFolders;
import dev.davamu.filebotpro.similarity.EpisodeMatcher;
import dev.davamu.filebotpro.similarity.Match;
import dev.davamu.filebotpro.ui.SelectDialog;
import dev.davamu.filebotpro.web.Episode;
import dev.davamu.filebotpro.web.EpisodeListProvider;
import dev.davamu.filebotpro.web.SearchResult;
import dev.davamu.filebotpro.web.SeriesInfo;
import dev.davamu.filebotpro.web.SortOrder;
import dev.davamu.filebotpro.web.ThumbnailProvider;
import dev.davamu.filebotpro.web.ThumbnailProvider.ResolutionVariant;

class EpisodeListMatcher implements AutoCompleteMatcher {

	private EpisodeListProvider provider;
	private boolean anime;

	// remember user decisions
	private Map<String, SearchResult> selectionMemory = new TreeMap<String, SearchResult>(getLenientCollator(Locale.ENGLISH));
	private Map<String, List<String>> inputMemory = new TreeMap<String, List<String>>(getLenientCollator(Locale.ENGLISH));

	// decisions of an earlier time that have been used, by the id of the series
	private Map<Integer, Choice> remembered = new ConcurrentHashMap<Integer, Choice>();

	public EpisodeListMatcher(EpisodeListProvider provider, boolean anime) {
		this.provider = provider;
		this.anime = anime;
	}

	@Override
	public Choice getRemembered(File file, Object match) {
		SeriesInfo series = match instanceof Episode ? ((Episode) match).getSeriesInfo() : null;
		return series == null || !provider.getIdentifier().equals(series.getDatabase()) ? null : remembered.get(series.getId());
	}

	@Override
	public List<Match<File, ?>> match(Collection<File> files, boolean strict, SortOrder sortOrder, Locale locale, boolean autodetection, Component parent) throws Exception {
		if (files.isEmpty()) {
			return justFetchEpisodeList(sortOrder, locale, parent);
		}

		// ignore sample files
		List<File> fileset = autodetection ? filter(files, not(getClutterFileFilter())) : new ArrayList<File>(files);

		// focus on movie and subtitle files
		List<File> mediaFiles = filter(fileset, VIDEO_FILES, SUBTITLE_FILES);

		// the number of Subs/2_English.srt is not the number of an episode
		mediaFiles.removeAll(SubtitleFolders.mapToVideos(fileset).keySet());

		// merge episode matches
		List<Match<File, ?>> matches = new ArrayList<Match<File, ?>>();

		ExecutorService workerThreadPool = Executors.newFixedThreadPool(getPreferredThreadPoolSize());
		try {
			// detect series names and create episode list fetch tasks
			List<Future<List<Match<File, ?>>>> tasks = new ArrayList<Future<List<Match<File, ?>>>>();

			if (strict) {
				// in strict mode simply process file-by-file (ignoring all files that don't contain clear SxE patterns)
				mediaFiles.stream().filter(f -> isEpisode(f, false) || DiscTitles.isDiscRip(f)).map(f -> {
					return workerThreadPool.submit(() -> {
						return matchEpisodeSet(singletonList(f), detectSeriesNames(singleton(f), anime, locale), sortOrder, strict, locale, autodetection, parent);
					});
				}).forEach(tasks::add);
			} else {
				// in non-strict mode use the complicated (more powerful but also more error prone) match-batch-by-batch logic
				mapSeriesNamesByFiles(mediaFiles, locale, anime).forEach((f, n) -> {
					// 1. handle series name batch set all at once -> only 1 batch set
					// 2. files don't seem to belong to any series -> handle folder per folder -> multiple batch sets
					Collection<List<File>> batches = n != null && n.size() > 0 ? singleton(new ArrayList<File>(f)) : mapByFolder(f).values();

					batches.stream().flatMap(b -> autodetection ? splitBySeries(b, provider.getIdentifier()).stream() : Stream.of(b)).map(b -> {
						return workerThreadPool.submit(() -> {
							return matchEpisodeSet(b, n, sortOrder, strict, locale, autodetection, parent);
						});
					}).forEach(tasks::add);
				});
			}

			for (Future<List<Match<File, ?>>> future : tasks) {
				// make sure each episode has unique object data
				for (Match<File, ?> it : future.get()) {
					matches.add(new Match<File, Episode>(it.getValue(), ((Episode) it.getCandidate()).clone()));
				}
			}
		} finally {
			workerThreadPool.shutdownNow();
		}

		// add matches from other files that are linked via filenames
		Set<File> derivateFiles = new TreeSet<File>(fileset);
		derivateFiles.removeAll(mediaFiles);
		matches.addAll(CompanionFiles.matchEpisodeCompanionFiles(derivateFiles, matches));

		// restore original order
		matches.sort(comparing(Match::getValue, OriginalOrder.of(files)));

		return matches;
	}

	public List<Match<File, ?>> matchEpisodeSet(List<File> files, Collection<String> queries, SortOrder sortOrder, boolean strict, Locale locale, boolean autodetection, Component parent) throws Exception {
		Collection<Episode> episodes = emptySet();

		// detect series name and fetch episode list
		if (autodetection) {
			if (queries != null && queries.size() > 0) {
				// only allow one fetch session at a time so later requests can make use of cached results
				episodes = fetchEpisodeSet(files, queries, sortOrder, locale, autodetection, parent);
			}
		}

		// require user input if auto-detection has failed or has been disabled
		if (episodes.isEmpty() && !strict) {
			List<String> detectedSeriesNames = detectSeriesNames(files, anime, locale);
			String suggestion = detectedSeriesNames.size() > 0 ? join(detectedSeriesNames, "; ") : normalizePunctuation(getName(files.get(0)));

			synchronized (inputMemory) {
				List<String> input = inputMemory.get(suggestion);
				if (input == null || suggestion == null || suggestion.isEmpty()) {
					input = showMultiValueInputDialog(getQueryInputMessage("Please identify the following files:", "Enter series name or id:", files), suggestion, provider.getIdentifier(), parent);
					inputMemory.put(suggestion, input);
				}

				if (input != null && input.size() > 0) {
					// only allow one fetch session at a time so later requests can make use of cached results
					episodes = fetchEpisodeSet(files, input, sortOrder, locale, false, parent);
				}
			}
		}

		// find file/episode matches
		List<Match<File, ?>> matches = new ArrayList<Match<File, ?>>();

		// disc rips (e.g. title_t01.mkv by MakeMKV) via the episode titles of TheDiscDB
		List<File> remainingFiles = files;
		if (episodes.size() > 0) {
			matches.addAll(DiscTitles.matchEpisodes(files, episodes, locale));

			Set<File> matched = matches.stream().map(Match::getValue).collect(toSet());
			remainingFiles = filter(files, f -> !matched.contains(f));
		}

		// group by subtitles first and then by files in general
		if (episodes.size() > 0 && remainingFiles.size() > 0) {
			for (List<File> filesPerType : mapByMediaExtension(remainingFiles).values()) {
				EpisodeMatcher matcher = new EpisodeMatcher(filesPerType, episodes, strict);
				for (Match<File, Object> it : matcher.match()) {
					// in strict mode sanity check the result and only pass back good matches
					if (!strict || isEpisodeNumberMatch(it.getValue(), (Episode) it.getCandidate())) {
						matches.add(new Match<File, Episode>(it.getValue(), ((Episode) it.getCandidate()).clone()));
					}
				}
			}
		}

		return matches;
	}

	protected Set<Episode> fetchEpisodeSet(List<File> files, Collection<String> querySet, SortOrder sortOrder, Locale locale, boolean autodetection, Component parent) throws Exception {
		// only allow one fetch session at a time so later requests can make use of cached results
		// detect series names and fetch episode lists in parallel
		List<Future<List<Episode>>> tasks = querySet.stream().map(q -> {
			return requestThreadPool.submit(() -> {
				// select search result (and lookup by id for user input)
				List<SearchResult> options = autodetection ? provider.search(q, locale) : search(q, locale);

				if (options.size() > 0) {
					SearchResult selectedSearchResult = selectSearchResult(files, q, options, autodetection, parent);
					if (selectedSearchResult != null) {
						return provider.getEpisodeList(selectedSearchResult, sortOrder, locale);
					}
				}
				return (List<Episode>) EMPTY_LIST;
			});
		}).collect(toList());

		// merge all episodes
		Set<Episode> episodes = new LinkedHashSet<Episode>();
		for (Future<List<Episode>> it : tasks) {
			episodes.addAll(it.get());
		}
		return episodes;
	}

	/**
	 * Search by name and lookup by id (e.g. 76885 for TheTVDB or 23 for AniDB)
	 */
	protected List<SearchResult> search(String query, Locale locale) throws Exception {
		List<SearchResult> options = new ArrayList<SearchResult>();

		if (query.trim().matches("\\d{1,9}")) {
			try {
				SeriesInfo info = provider.getSeriesInfo(Integer.parseInt(query.trim()), locale);
				if (info != null && info.getName() != null) {
					options.add(new SearchResult(info.getId(), info.getName(), info.getAliasNames()));
				}
			} catch (Exception e) {
				debug.finest(cause("Failed to lookup series by id", e));
			}
		}

		for (SearchResult it : provider.search(query, locale)) {
			if (options.stream().noneMatch(o -> o.getId() == it.getId())) {
				options.add(it);
			}
		}

		return options;
	}

	protected SearchResult selectSearchResult(List<File> files, String query, List<SearchResult> options, boolean autodetection, Component parent) throws Exception {
		if (options.size() == 1) {
			return options.get(0);
		}

		RememberedChoices.Key key = RememberedChoices.Key.series(query, files);
		RememberedChoices choices = RememberedChoices.getInstance();
		if (autodetection) {
			// the files know best
			Set<Integer> ids = getSeriesIds(files, provider.getIdentifier());
			List<SearchResult> series = filterById(options, ids);
			if (series.size() == 1) {
				return series.get(0);
			}

			SearchResult choice = recall(choices.get(provider.getIdentifier(), key), options);
			if (choice != null) {
				return choice;
			}
		}

		// auto-select most probable search result
		List<SearchResult> probableMatches = getProbableMatches(query, options, true, true);

		// auto-select first and only probable search result
		if (probableMatches.size() == 1) {
			return probableMatches.get(0);
		}

		// from a version that did not tell apart series with the same name
		if (autodetection) {
			SearchResult choice = recall(choices.getForAnyYear(provider.getIdentifier(), key), options);
			if (choice != null) {
				return choice;
			}
		}

		// prepare thumbnail images
		Function<SearchResult, Icon> thumbnail = thumbnail(options, parent);

		// show selection dialog on EDT
		Callable<SearchResult> showSelectDialog = () -> {
			JLabel header = new JLabel(getQueryInputMessage("Failed to identify some of the following files:", null, getFilesForQuery(files, query)));
			header.setBorder(createCompoundBorder(createTitledBorder(""), createPadding(3, 3, 3, 3)));

			// multiple results have been found, user must select one
			SelectDialog<SearchResult> selectDialog = new SelectDialog<SearchResult>(parent, options, thumbnail, key != null, false, header.getText().isEmpty() ? null : header);
			selectDialog.setTitle(provider.getIdentifier());
			selectDialog.getMessageLabel().setText("<html>" + dev.davamu.filebotpro.ui.i18n.Messages.tr("Select best match for") + " <b>\"" + escapeHTML(query) + "\"</b>:</html>");
			selectDialog.getCancelAction().putValue(Action.NAME, "Skip");
			selectDialog.pack();

			// show dialog
			selectDialog.restoreState(Preferences.userNodeForPackage(EpisodeListMatcher.class));
			setOffsetLocation(selectDialog);
			selectDialog.setVisible(true);

			// remember the size of the window
			selectDialog.saveState(Preferences.userNodeForPackage(EpisodeListMatcher.class));

			if (selectDialog.getSelectedAction() == null) {
				throw new CancellationException();
			}

			if (key != null && selectDialog.getAutoRepeatCheckBox().isSelected() && selectDialog.getSelectedValue() != null) {
				choices.put(provider.getIdentifier(), key, selectDialog.getSelectedValue());
			}

			// selected value or null if the dialog was canceled by the user
			return selectDialog.getSelectedValue();
		};

		synchronized (selectionMemory) {
			// Doctor Who may be another series in the folder Doctor Who (2005)
			String selectionKey = key == null ? query : query + " " + key.year();
			if (selectionMemory.containsKey(selectionKey)) {
				return selectionMemory.get(selectionKey);
			}

			// allow only one select dialog at a time
			SearchResult userSelection = showInputDialog(showSelectDialog);

			// remember selected value
			selectionMemory.put(selectionKey, userSelection);
			return userSelection;
		}
	}

	private static List<SearchResult> filterById(List<SearchResult> options, Set<Integer> ids) {
		return options.stream().filter(it -> ids.contains(it.getId())).collect(toList());
	}

	private SearchResult recall(Choice choice, List<SearchResult> options) {
		SearchResult value = choice == null ? null : choice.select(options);
		if (value != null) {
			remembered.put(value.getId(), choice);
		}
		return value;
	}

	protected Function<SearchResult, Icon> thumbnail(List<SearchResult> options, Component parent) {
		if (provider instanceof ThumbnailProvider) {
			try {
				Map<SearchResult, Icon> thumbnails = ((ThumbnailProvider) provider).getThumbnails(options, ResolutionVariant.fromScaleFactor(parent));
				if (thumbnails.size() > 0) {
					return key -> thumbnails.getOrDefault(key, BlankThumbnail.BLANK_POSTER);
				}
			} catch (Exception e) {
				debug.log(Level.SEVERE, e, e::toString);
			}
		}
		return null;
	}

	protected Collection<File> getFilesForQuery(Collection<File> files, String query) {
		Pattern pattern = Pattern.compile(query.isEmpty() ? ".+" : normalizePunctuation(query).replaceAll("\\W+", ".+"), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS);
		List<File> selection = files.stream().filter(f -> find(f.getPath(), pattern)).collect(toList());
		return selection.size() > 0 ? selection : files;
	}

	protected String getQueryInputMessage(String header, String message, Collection<File> files) throws Exception {
		List<File> selection = files.stream().sorted(comparing(File::length).reversed()).limit(4).sorted(HUMAN_NAME_ORDER).collect(toList());
		if (selection.isEmpty()) {
			return "";
		}

		StringBuilder html = new StringBuilder(512);
		html.append("<html>");
		if (header != null) {
			html.append(escapeHTML(header)).append("<br>");
		}

		TextColorizer colorizer = new TextColorizer("<nobr>• ", "</nobr><br>");
		for (File file : selection) {
			File path = getStructurePathTail(file);
			if (path == null) {
				path = getRelativePathTail(file, 3);
			}
			colorizer.colorizePath(html, path, true);
		}
		if (selection.size() < files.size()) {
			html.append("• ").append("…").append("<br>");
		}
		html.append("<br>");

		if (message != null) {
			html.append(escapeHTML(message));
		}
		html.append("</html>");
		return html.toString();
	}

	/**
	 * Ask the user for a series
	 */
	public SearchResult selectSeries(File file, String name, Locale locale, Component parent) throws Exception {
		String query = showInputDialog("Enter series name or id:", name, "Other Series", parent);
		if (query == null || query.isBlank()) {
			throw new CancellationException();
		}

		List<SearchResult> options = search(query.trim(), locale);
		if (options.isEmpty()) {
			throw new Exception(String.format("'%s' has not been found.", query.trim()));
		}

		SearchResult selection = selectSearchResult(singletonList(file), query.trim(), options, false, parent);
		if (selection == null) {
			throw new CancellationException();
		}
		return selection;
	}

	public List<Match<File, ?>> justFetchEpisodeList(SortOrder sortOrder, Locale locale, Component parent) throws Exception {
		// require user input
		List<String> input = showMultiValueInputDialog("Enter series name or id:", "", "Fetch Episode List", parent);

		List<Match<File, ?>> matches = new ArrayList<Match<File, ?>>();
		if (input.size() > 0) {
			Collection<Episode> episodes = fetchEpisodeSet(emptyList(), input, sortOrder, locale, false, parent);
			for (Episode it : episodes) {
				matches.add(new Match<File, Episode>(null, it));
			}
		}
		return matches;
	}

}

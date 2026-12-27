package dev.davamu.filebotpro.cli;

import static java.nio.charset.StandardCharsets.*;
import static java.util.Arrays.*;
import static java.util.Collections.*;
import static java.util.stream.Collectors.*;
import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.MediaTypes.*;
import static dev.davamu.filebotpro.Settings.*;
import static dev.davamu.filebotpro.WebServices.*;
import static dev.davamu.filebotpro.hash.VerificationUtilities.*;
import static dev.davamu.filebotpro.media.MediaDetection.*;
import static dev.davamu.filebotpro.media.XattrMetaInfo.*;
import static dev.davamu.filebotpro.similarity.Normalization.*;
import static dev.davamu.filebotpro.subtitle.SubtitleUtilities.*;
import static dev.davamu.filebotpro.util.FileUtilities.*;

import java.io.File;
import java.io.FileFilter;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.Comparator;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;
import java.util.logging.Level;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import groovy.lang.Closure;

import dev.davamu.filebotpro.CacheManager;
import dev.davamu.filebotpro.CopyPlan;
import dev.davamu.filebotpro.CreatedFiles;
import dev.davamu.filebotpro.ExitCode;
import dev.davamu.filebotpro.History;
import dev.davamu.filebotpro.HistorySpooler;
import dev.davamu.filebotpro.RecycleBin;
import dev.davamu.filebotpro.RememberedChoices;
import dev.davamu.filebotpro.RenameService;
import dev.davamu.filebotpro.Language;
import dev.davamu.filebotpro.RenameAction;
import dev.davamu.filebotpro.StandardRenameAction;
import dev.davamu.filebotpro.archive.Archive;
import dev.davamu.filebotpro.archive.FileMapper;
import dev.davamu.filebotpro.format.ExpressionFileFormat;
import dev.davamu.filebotpro.format.ExpressionFilter;
import dev.davamu.filebotpro.format.ExpressionFormat;
import dev.davamu.filebotpro.format.ExpressionMapper;
import dev.davamu.filebotpro.format.MatchContext;
import dev.davamu.filebotpro.format.MediaBindingBean;
import dev.davamu.filebotpro.format.SubtitleNames;
import dev.davamu.filebotpro.hash.HashType;
import dev.davamu.filebotpro.hash.VerificationFileReader;
import dev.davamu.filebotpro.hash.VerificationFileWriter;
import dev.davamu.filebotpro.media.AutoDetection;
import dev.davamu.filebotpro.media.AutoDetection.Group;
import dev.davamu.filebotpro.media.AutoDetection.Type;
import dev.davamu.filebotpro.media.CompanionFiles;
import dev.davamu.filebotpro.media.DiscTitles;
import dev.davamu.filebotpro.media.ExistingFolders;
import dev.davamu.filebotpro.media.LocalDatasource;
import dev.davamu.filebotpro.media.MovieVersions;
import dev.davamu.filebotpro.media.SubtitleFolders;
import dev.davamu.filebotpro.media.VideoQuality;
import dev.davamu.filebotpro.platform.windows.SessionEndHandler;
import dev.davamu.filebotpro.similarity.CommonSequenceMatcher;
import dev.davamu.filebotpro.similarity.EpisodeMatcher;
import dev.davamu.filebotpro.similarity.Match;
import dev.davamu.filebotpro.similarity.NameSimilarityMetric;
import dev.davamu.filebotpro.subtitle.SubtitleFormat;
import dev.davamu.filebotpro.subtitle.SubtitleNaming;
import dev.davamu.filebotpro.subtitle.SubtitleOptions;
import dev.davamu.filebotpro.util.EntryList;
import dev.davamu.filebotpro.util.FileUtilities.ParentFilter;
import dev.davamu.filebotpro.vfs.FileInfo;
import dev.davamu.filebotpro.vfs.MemoryFile;
import dev.davamu.filebotpro.vfs.SimpleFileInfo;
import dev.davamu.filebotpro.web.AudioTrack;
import dev.davamu.filebotpro.web.Datasource;
import dev.davamu.filebotpro.web.Episode;
import dev.davamu.filebotpro.web.EpisodeListProvider;
import dev.davamu.filebotpro.web.MappedEpisode;
import dev.davamu.filebotpro.web.Movie;
import dev.davamu.filebotpro.web.MovieIdentificationService;
import dev.davamu.filebotpro.web.MusicIdentificationService;
import dev.davamu.filebotpro.web.OpenSubtitlesClient;
import dev.davamu.filebotpro.web.SearchResult;
import dev.davamu.filebotpro.web.SortOrder;
import dev.davamu.filebotpro.web.SubtitleDescriptor;
import dev.davamu.filebotpro.web.SubtitleProvider;
import dev.davamu.filebotpro.web.VideoHashSubtitleService;

public class CmdlineOperations implements CmdlineInterface {

	// database for the anime that are found when no database is given
	private EpisodeListProvider animeDatabase = TheTVDB;

	public void setAnimeDatabase(EpisodeListProvider animeDatabase) {
		this.animeDatabase = animeDatabase;
	}

	@Override
	public List<File> rename(Collection<File> files, Datasource db, String query, SortOrder order, Locale locale, ExpressionFilter filter, ExpressionMapper mapper, boolean strict, ExpressionFileFormat format, File output, RenameAction action, ConflictAction conflict, ExecCommand exec) throws Exception {
		// before anything is read from the files
		files.forEach(allowedFolders::checkSource);

		// what has happened to them before does not matter any more
		files.forEach(finished::remove);
		files.stream().filter(CmdlineOperations::isMedia).forEach(failures::remove);

		try {
			return renameByMode(files, db, query, order, locale, filter, mapper, strict, format, output, action, conflict, exec);
		} catch (Exception e) {
			setFailed(files, e);
			throw e;
		}
	}

	/**
	 * What has kept these files from being renamed, except for those that have been renamed and those that have a reason of their own
	 */
	void setFailed(Collection<File> files, Exception error) {
		String reason = error.getMessage() == null ? error.toString() : error.getMessage();
		files.stream().filter(CmdlineOperations::isMedia).filter(f -> !finished.contains(f)).forEach(f -> failures.putIfAbsent(f, reason));
	}

	private List<File> renameByMode(Collection<File> files, Datasource db, String query, SortOrder order, Locale locale, ExpressionFilter filter, ExpressionMapper mapper, boolean strict, ExpressionFileFormat format, File output, RenameAction action, ConflictAction conflict, ExecCommand exec) throws Exception {
		// movie mode
		if (db instanceof MovieIdentificationService) {
			return renameMovie(files, action, conflict, output, format, (MovieIdentificationService) db, query, filter, locale, strict, exec);
		}

		// series mode
		if (db instanceof EpisodeListProvider) {
			return renameSeries(files, action, conflict, output, format, (EpisodeListProvider) db, query, order, filter, mapper, locale, strict, exec);
		}

		// music mode
		if (db instanceof MusicIdentificationService) {
			return renameMusic(files, action, conflict, output, format, singletonList((MusicIdentificationService) db), exec);
		}

		// photo / xattr / plain file mode
		if (db instanceof LocalDatasource) {
			return renameFiles(files, action, conflict, output, format, (LocalDatasource) db, filter, strict, exec);
		}

		// auto-detect mode for each fileset
		AutoDetection auto = new AutoDetection(files, false, locale);
		List<File> results = new ArrayList<File>();

		for (Entry<Group, Set<File>> it : auto.group().entrySet()) {
			if (it.getKey().types().length == 1) {
				for (Type key : it.getKey().types()) {
					switch (key) {
					case Movie:
						results.addAll(renameMovie(it.getValue(), action, conflict, output, format, TheMovieDB, query, filter, locale, strict, exec));
						break;
					case Series:
						results.addAll(renameSeries(it.getValue(), action, conflict, output, format, TheTVDB, query, order, filter, mapper, locale, strict, exec));
						break;
					case Anime:
						results.addAll(renameSeries(it.getValue(), action, conflict, output, format, animeDatabase, query, SortOrder.Absolute, filter, mapper, locale, strict, exec));
						break;
					case Music:
						results.addAll(renameMusic(it.getValue(), action, conflict, output, format, asList(MediaInfoID3, AcoustID), exec)); // prefer existing ID3 tags and use acoustid only when necessary
						break;
					}
				}
			} else {
				debug.warning(format("Failed to process group: %s => %s", it.getKey(), it.getValue()));
			}
		}

		if (results.isEmpty()) {
			throw new CmdlineException("Failed to identify or process any files");
		}

		return results;
	}

	@Override
	public List<File> renameLinear(List<File> files, EpisodeListProvider db, String query, SortOrder order, Locale locale, ExpressionFilter filter, ExpressionMapper mapper, ExpressionFileFormat format, File output, RenameAction action, ConflictAction conflict, ExecCommand exec) throws Exception {
		// match files and episodes in linear order
		List<Episode> episodes = fetchEpisodeList(db, query, filter, mapper, order, locale, false);

		// the mapper only changes the order, the new names are always formatted with the original episode data (same as -rename)
		List<Match<File, ?>> matches = new ArrayList<Match<File, ?>>();
		for (int i = 0; i < files.size() && i < episodes.size(); i++) {
			matches.add(unmap(new Match<File, Episode>(files.get(i), episodes.get(i))));
		}

		// rename episodes
		return renameAll(formatMatches(matches, format, output), action, conflict, matches, exec);
	}

	@Override
	public List<File> rename(Map<File, File> renameMap, RenameAction renameAction, ConflictAction conflict) throws Exception {
		// generic rename function that can be passed any set of files
		return renameAll(renameMap, renameAction, conflict, null, null);
	}

	public List<File> renameSeries(Collection<File> files, RenameAction renameAction, ConflictAction conflictAction, File outputDir, ExpressionFileFormat format, EpisodeListProvider db, String query, SortOrder sortOrder, ExpressionFilter filter, ExpressionMapper mapper, Locale locale, boolean strict, ExecCommand exec) throws Exception {
		log.config(format("Rename episodes using [%s] with [%s]", db.getName(), db.vetoRequestParameter(sortOrder)));

		// ignore sample files
		List<File> fileset = sortByUniquePath(filter(files, not(getClutterFileFilter())));

		List<File> mediaFiles = filter(fileset, VIDEO_FILES, SUBTITLE_FILES);
		if (mediaFiles.isEmpty()) {
			throw new CmdlineException("No media files: " + files);
		}

		// the number of Subs/2_English.srt is not the number of an episode
		mediaFiles.removeAll(SubtitleFolders.mapToVideos(fileset).keySet());

		// similarity metrics for matching
		List<Match<File, ?>> matches = new ArrayList<Match<File, ?>>();

		// auto-determine optimal batch sets
		List<List<File>> batchSets = new ArrayList<List<File>>();

		for (Entry<Set<File>, Set<String>> sameSeriesGroup : mapSeriesNamesByFiles(mediaFiles, locale, isAnimeDatabase(db)).entrySet()) {
			if (sameSeriesGroup.getValue() != null && sameSeriesGroup.getValue().size() > 0) {
				// handle series name batch set all at once
				batchSets.add(new ArrayList<File>(sameSeriesGroup.getKey()));
			} else {
				// these files don't seem to belong to any series -> handle folder per folder
				batchSets.addAll(mapByFolder(sameSeriesGroup.getKey()).values());
			}
		}

		// a remembered choice is not for files that tell their series
		if (rememberedChoices) {
			batchSets = batchSets.stream().flatMap(it -> splitBySeries(it, db.getIdentifier()).stream()).collect(toList());
		}

		// fetch the episode data of all the series at the same time
		List<Future<List<Episode>>> episodeData = fetchEpisodeData(batchSets, db, query, sortOrder, locale, strict);

		for (int i = 0; i < batchSets.size(); i++) {
			List<File> batch = batchSets.get(i);
			List<Episode> episodes = await(episodeData.get(i));

			if (episodes.isEmpty()) {
				continue;
			}

			// filter episodes and apply custom mappings
			episodes = applyExpressionFilter(episodes, filter);
			episodes = applyEpisodeExpressionMapper(episodes, mapper);

			// disc rips (e.g. title_t01.mkv by MakeMKV) via the episode titles of TheDiscDB
			List<File> batchFiles = filter(batch, VIDEO_FILES, SUBTITLE_FILES);
			List<Match<File, ?>> discMatches = DiscTitles.matchEpisodes(batchFiles, episodes, locale);
			discMatches.stream().map(this::unmap).forEach(matches::add);

			Set<File> discFiles = discMatches.stream().map(Match::getValue).collect(toSet());
			batchFiles = filter(batchFiles, f -> !discFiles.contains(f));

			for (List<File> filesPerType : mapByMediaExtension(batchFiles).values()) {
				matchEpisodes(filesPerType, episodes, strict).stream().map(this::unmap).forEach(matches::add);
			}
		}

		if (matches.isEmpty()) {
			throw new CmdlineException("Failed to match files to episode data");
		}

		// add matches from other files that are linked via filenames
		SortedSet<File> derivateFiles = new TreeSet<File>(fileset);
		derivateFiles.removeAll(mediaFiles);
		matches.addAll(CompanionFiles.matchEpisodeCompanionFiles(derivateFiles, matches));

		// rename episodes
		return renameAll(formatMatches(matches, format, outputDir), renameAction, conflictAction, matches, exec);
	}

	/**
	 * Detect the series of each batch of files and fetch its episodes, on several threads. Lookups are limited by the request limit of each database.
	 */
	private List<Future<List<Episode>>> fetchEpisodeData(List<List<File>> batchSets, EpisodeListProvider db, String query, SortOrder sortOrder, Locale locale, boolean strict) throws InterruptedException {
		List<Future<List<Episode>>> tasks = new ArrayList<Future<List<Episode>>>(batchSets.size());
		ExecutorService threadPool = newWorkerThreadPool(Math.min(batchSets.size(), getPreferredThreadPoolSize()));
		try {
			for (List<File> batch : batchSets) {
				tasks.add(threadPool.submit(() -> fetchEpisodes(batch, db, query, sortOrder, locale, strict)));
			}
			threadPool.shutdown();
			threadPool.awaitTermination(Long.MAX_VALUE, TimeUnit.NANOSECONDS);
		} finally {
			threadPool.shutdownNow();
		}
		return tasks;
	}

	/**
	 * @return the episodes that the given files may be, or no episodes if there is nothing to look up
	 */
	private List<Episode> fetchEpisodes(List<File> batch, EpisodeListProvider db, String query, SortOrder sortOrder, Locale locale, boolean strict) throws Exception {
		if (query == null) {
			Collection<String> seriesNames = detectSeriesNames(batch, isAnimeDatabase(db), locale); // detect series name by common word sequence
			log.config("Auto-detected query: " + seriesNames);

			if (seriesNames.size() == 0) {
				log.warning("Failed to detect query for files: " + batch);
				return emptyList();
			}

			if (strict && seriesNames.size() > 1 && !isRemembered(db, seriesNames, batch)) {
				throw new CmdlineException("Multiple queries: Processing multiple shows at once requires -non-strict matching: " + seriesNames);
			}

			// a movie file can still be matched to some episode (e.g. -non-strict with the folder name as query), so point out a likely wrong --db
			filter(batch, VIDEO_FILES).stream().filter(f -> isMovie(f, true)).forEach(f -> log.warning(format("[%s] looks like a movie, not an episode (check --db)", f)));

			return fetchEpisodeSet(db, seriesNames, batch, sortOrder, locale, strict, 5); // consider episodes of up to N search results for each query
		}

		Set<Episode> episodeSet = new LinkedHashSet<Episode>();
		for (String q : splitQuery(query)) {
			Integer id = getSeriesID(q);
			if (id != null) {
				episodeSet.addAll(db.getEpisodeList(id, sortOrder, locale));
			} else {
				episodeSet.addAll(fetchEpisodeSet(db, singleton(q), null, sortOrder, locale, false, 1)); // use --q option and pick first result
			}
		}
		return new ArrayList<Episode>(episodeSet);
	}

	private Match<File, ?> unmap(Match<File, ?> match) {
		// add matches and unmap mapped episodes
		if (match.getCandidate() instanceof MappedEpisode) {
			MappedEpisode mapping = (MappedEpisode) match.getCandidate();
			log.fine(format("Reverse Map [%s] to [%s]", mapping.getMapping(), mapping.getOriginal()));
			return new Match<File, Episode>(match.getValue(), mapping.getOriginal());
		}
		return match;
	}

	private List<Match<File, Object>> matchEpisodes(Collection<File> files, Collection<Episode> episodes, boolean strict) throws Exception {
		// always use strict fail-fast matcher
		EpisodeMatcher matcher = new EpisodeMatcher(files, episodes, strict);
		List<Match<File, Object>> matches = matcher.match();

		for (File failedMatch : matcher.remainingValues()) {
			log.warning("No matching episode: " + failedMatch.getName());
			failures.put(failedMatch, "no matching episode");
		}

		// in non-strict mode just pass back results as we got it from the matcher
		if (!strict) {
			return matches;
		}

		// in strict mode sanity check the result and only pass back good matches
		List<Match<File, Object>> validMatches = new ArrayList<Match<File, Object>>();
		for (Match<File, Object> it : matches) {
			if (isEpisodeNumberMatch(it.getValue(), (Episode) it.getCandidate())) {
				validMatches.add(it);
			}
		}
		return validMatches;
	}

	/**
	 * @param files
	 *            files that the names have been found for, or null if the user has given the names
	 */
	private List<Episode> fetchEpisodeSet(EpisodeListProvider db, Collection<String> names, Collection<File> files, SortOrder sortOrder, Locale locale, boolean strict, int limit) throws Exception {
		Set<SearchResult> shows = new LinkedHashSet<SearchResult>();
		Set<Episode> episodes = new LinkedHashSet<Episode>();
		Set<RememberedChoices.Key> recalled = new HashSet<RememberedChoices.Key>();

		// detect series names and create episode list fetch tasks
		for (String query : names) {
			// e.g. Doctor Who and doctor who 2005
			RememberedChoices.Key key = files == null || !rememberedChoices ? null : RememberedChoices.Key.series(query, files);
			if (key != null && recalled.contains(key)) {
				continue;
			}

			List<SearchResult> results = db.search(query, locale);

			// select search result
			if (results.size() > 0) {
				SearchResult choice = recallSeries(db, query, files, key, results);
				if (choice != null) {
					recalled.add(key);
				}
				List<SearchResult> selectedSearchResults = choice != null ? singletonList(choice) : selectSearchResult(query, results, true, true, strict, limit);

				if (selectedSearchResults != null) {
					for (SearchResult it : selectedSearchResults) {
						if (shows.add(it)) {
							try {
								log.fine(format("Fetching episode data for [%s]", it.getName()));
								episodes.addAll(db.getEpisodeList(it, sortOrder, locale));
							} catch (IOException e) {
								throw new CmdlineException(String.format("Failed to fetch episode data for [%s]: %s", it, e.getMessage()), e);
							}
						}
					}
				}
			}
		}

		if (episodes.isEmpty()) {
			log.warning("Failed to fetch episode data: " + names);
		}

		return new ArrayList<Episode>(episodes);
	}

	public List<File> renameMovie(Collection<File> files, RenameAction renameAction, ConflictAction conflictAction, File outputDir, ExpressionFileFormat format, MovieIdentificationService service, String query, ExpressionFilter filter, Locale locale, boolean strict, ExecCommand exec) throws Exception {
		log.config(format("Rename movies using [%s]", service.getName()));

		// ignore sample files
		List<File> fileset = sortByUniquePath(filter(files, not(getClutterFileFilter())));

		// handle movie files
		Set<File> movieFiles = new TreeSet<File>(filter(fileset, VIDEO_FILES));
		Set<File> nfoFiles = new TreeSet<File>(filter(fileset, NFO_FILES));

		List<File> orphanedFiles = new ArrayList<File>(filter(fileset, FILES));
		orphanedFiles.removeAll(movieFiles);
		orphanedFiles.removeAll(nfoFiles);

		Map<File, List<File>> derivatesByMovieFile = new HashMap<File, List<File>>();
		for (File movieFile : movieFiles) {
			derivatesByMovieFile.put(movieFile, new ArrayList<File>());
		}
		Map<File, File> movieFileByDerivate = CompanionFiles.mapToMediaFiles(orphanedFiles, movieFiles);
		movieFileByDerivate.forEach((file, movieFile) -> derivatesByMovieFile.get(movieFile).add(file));
		orphanedFiles.removeAll(movieFileByDerivate.keySet());

		// e.g. Subs/2_English.srt if it is not known which movie it belongs to
		orphanedFiles.removeIf(SubtitleFolders::isTrack);

		// match movie hashes online
		Map<File, Movie> movieByFile = new TreeMap<File, Movie>();
		List<Movie> queryOptions = null;
		if (query == null) {
			// collect useful nfo files even if they are not part of the selected fileset
			Set<File> effectiveNfoFileSet = new TreeSet<File>(nfoFiles);
			for (File dir : mapByFolder(movieFiles).keySet()) {
				effectiveNfoFileSet.addAll(getChildren(dir, NFO_FILES));
			}
			for (File dir : filter(fileset, FOLDERS)) {
				effectiveNfoFileSet.addAll(getChildren(dir, NFO_FILES));
			}

			for (File nfo : effectiveNfoFileSet) {
				try {
					Movie movie = grepMovie(nfo, service, locale);

					// ignore illegal nfos
					if (movie == null) {
						continue;
					}

					if (nfoFiles.contains(nfo)) {
						movieByFile.put(nfo, movie);
					}

					if (isDiskFolder(nfo.getParentFile())) {
						// special handling for disk folders
						for (File folder : fileset) {
							if (nfo.getParentFile().equals(folder)) {
								movieByFile.put(folder, movie);
							}
						}
					} else {
						// match movie info to movie files that match the nfo file name
						SortedSet<File> siblingMovieFiles = new TreeSet<File>(filter(movieFiles, new ParentFilter(nfo.getParentFile())));
						String baseName = stripReleaseInfo(getName(nfo)).toLowerCase();

						for (File movieFile : siblingMovieFiles) {
							if (!baseName.isEmpty() && stripReleaseInfo(getName(movieFile)).toLowerCase().startsWith(baseName)) {
								movieByFile.put(movieFile, movie);
							}
						}
					}
				} catch (Exception e) {
					log.log(Level.WARNING, "Failed to grep IMDbID: " + nfo.getName(), e);
				}
			}

			// lookup movies by file hash (e.g. --db OpenSubtitles)
			if (service instanceof OpenSubtitlesClient) {
				try {
					List<File> remaining = movieFiles.stream().filter(f -> !movieByFile.containsKey(f)).collect(toList());
					((OpenSubtitlesClient) service).getMovieDescriptors(remaining, locale).forEach((f, movie) -> {
						if (movie != null) {
							log.finest(format("Movie hash match: %s => %s", f.getName(), movie));
							movieByFile.put(f, movie);
						}
					});
				} catch (Exception e) {
					// continue with file name matching
					log.warning(format("Failed to lookup movie hashes: %s", e.getMessage()));
				}
			}
		} else {
			log.fine(format("Looking up movie by query [%s]", query));
			List<Movie> results = searchMovieByQuery(service, query, locale);
			List<Movie> options = applyExpressionFilter(results, filter);
			if (options.isEmpty()) {
				throw new CmdlineException("Failed to find a valid match: " + results);
			}

			if (splitQuery(query).size() == 1) {
				// force all mappings
				Movie movie = selectMovie(query, options);
				for (File file : files) {
					movieByFile.put(file, movie);
				}
			} else {
				// multiple queries: match each file against the movies of all queries
				queryOptions = options;
			}
		}

		// disc rips (e.g. title_t01.mkv by MakeMKV) of movies that can be identified by their disc titles (TheDiscDB)
		Map<File, Movie> discRips = new LinkedHashMap<File, Movie>(DiscTitles.matchMovies(movieFiles, movieByFile, locale));
		discRips.forEach(movieByFile::putIfAbsent);

		// collect files that will be matched one by one
		List<File> movieMatchFiles = new ArrayList<File>();
		movieMatchFiles.addAll(movieFiles);
		movieMatchFiles.addAll(nfoFiles);
		movieMatchFiles.addAll(filter(files, FOLDERS));
		movieMatchFiles.addAll(filter(orphanedFiles, SUBTITLE_FILES)); // run movie detection only on orphaned subtitle files

		// sanity check that we have something to do
		if (fileset.isEmpty() || movieMatchFiles.isEmpty()) {
			throw new CmdlineException("No media files: " + files);
		}

		// map movies to (possibly multiple) files (in natural order)
		Map<Movie, SortedSet<File>> filesByMovie = new HashMap<Movie, SortedSet<File>>();

		// look up all files that are not matched yet at the same time (the files are still processed one by one and in order below)
		Map<File, Future<List<Movie>>> detection = queryOptions != null ? emptyMap() : detectMovies(filter(movieMatchFiles, f -> movieByFile.get(f) == null), service, locale, strict);

		// map all files by movie
		for (File file : movieMatchFiles) {
			Movie movie = movieByFile.get(file);

			// multiple queries: pick the movie that is most similar to the file or folder name
			if (movie == null && queryOptions != null) {
				movie = selectMovieByName(file, queryOptions);
				log.fine(format("Select [%s] for [%s]", movie, file.getName()));
				movie = getLocalizedMovie(service, movie, locale);
			}

			// unknown hash, try via imdb id from nfo file
			if (movie == null) {
				log.fine(format("Auto-detect movie from context: [%s]", file));
				List<Movie> options = detection.containsKey(file) ? await(detection.get(file)) : detectMovieWithYear(file, service, locale, strict);

				// ignore files that cannot yield any acceptable matches (e.g. movie files without year in strict mode)
				if (options == null) {
					log.warning(format("Skip [%s]: no year in file or folder name (strict mode)", file));
					failures.put(file, "no year in file or folder name");
					continue;
				}

				// apply filter if defined
				options = applyExpressionFilter(options, filter);

				if (options.isEmpty()) {
					log.warning(format("Skip [%s]: no movie found (use --q to specify the movie)", file));
				}

				// what the user has picked for the same name, unless the file tells which movie it is
				RememberedChoices.Choice remembered = rememberedChoices && options.size() > 1 ? RememberedChoices.getInstance().get(service.getIdentifier(), RememberedChoices.Key.movie(file)) : null;
				Movie choice = remembered != null && !hasMovieInfo(file) ? recall(remembered, options) : null;
				if (choice != null) {
					options = singletonList(choice);
				}

				// reduce options to perfect matches if possible
				List<Movie> perfectMatches = matchMovieByWordSequence(getName(file), options, 0);

				// narrow down options if possible
				if (perfectMatches.size() > 0) {
					options = perfectMatches;
				}

				try {
					// select first element if matches are reliable
					if (options.size() > 0) {
						movie = selectMovie(checkMovieStripReleaseInfo(file, strict), options);

						// make sure to get the language-specific movie object for the selected option
						movie = getLocalizedMovie(service, movie, locale);
					}
				} catch (Exception e) {
					log.warning(cause(e));
				}
			}

			// check if we managed to lookup the movie descriptor
			if (movie != null) {
				// add to file list for movie
				filesByMovie.computeIfAbsent(movie, k -> new TreeSet<File>()).add(file);
			}
		}

		// main movie and extras of the disc rips of detected movies
		Map<File, Movie> detected = new HashMap<File, Movie>();
		filesByMovie.forEach((movie, fs) -> fs.forEach(f -> detected.put(f, movie)));
		discRips.putAll(DiscTitles.matchMovies(filter(movieFiles, f -> !discRips.containsKey(f)), detected, locale));

		// collect all File/MoviePart matches
		List<Match<File, ?>> matches = new ArrayList<Match<File, ?>>();

		// disc rips are never movie parts
		discRips.forEach((f, movie) -> {
			filesByMovie.values().forEach(fs -> fs.remove(f));
			matches.add(new Match<File, Movie>(f, movie.clone()));
			derivatesByMovieFile.getOrDefault(f, emptyList()).forEach(derivate -> matches.add(new Match<File, Movie>(derivate, movie.clone())));
		});
		filesByMovie.values().removeIf(Set::isEmpty);

		filesByMovie.forEach((movie, fs) -> {
			MovieVersions.groupMovieFiles(movie, fs).forEach(moviePartFiles -> {
				// resolve movie parts
				List<Movie> movieParts = MovieVersions.getMovieParts(movie, moviePartFiles);
				for (int i = 0; i < moviePartFiles.size(); i++) {
					Movie moviePart = movieParts.get(i);
					matches.add(new Match<File, Movie>(moviePartFiles.get(i), moviePart.clone()));

					// automatically add matches for derived files
					List<File> derivates = derivatesByMovieFile.get(moviePartFiles.get(i));
					if (derivates != null) {
						for (File derivate : derivates) {
							matches.add(new Match<File, Movie>(derivate, moviePart.clone()));
						}
					}
				}
			});
		});

		// rename movies
		return renameAll(formatMatches(matches, format, outputDir), renameAction, conflictAction, matches, exec);
	}

	/**
	 * Detect the movie options of each file on several threads and wait for all of them. Lookups are limited by the request limit of each database.
	 */
	private Map<File, Future<List<Movie>>> detectMovies(List<File> files, MovieIdentificationService service, Locale locale, boolean strict) throws InterruptedException {
		// nothing to gain for a single file
		if (files.size() < 2) {
			return emptyMap();
		}

		Map<File, Future<List<Movie>>> tasks = new LinkedHashMap<File, Future<List<Movie>>>();
		ExecutorService threadPool = newWorkerThreadPool(Math.min(files.size(), getPreferredThreadPoolSize()));
		try {
			for (File file : files) {
				tasks.computeIfAbsent(file, f -> threadPool.submit(() -> detectMovieWithYear(f, service, locale, strict)));
			}
			threadPool.shutdown();
			threadPool.awaitTermination(Long.MAX_VALUE, TimeUnit.NANOSECONDS);
		} finally {
			threadPool.shutdownNow();
		}
		return tasks;
	}

	private static ExecutorService newWorkerThreadPool(int threads) {
		return Executors.newFixedThreadPool(Math.max(1, threads), r -> {
			Thread thread = new Thread(r, "CmdlineOperations-worker");
			thread.setDaemon(true);
			return thread;
		});
	}

	/**
	 * Result of a worker task, or the exception the task has failed with
	 */
	private static <T> T await(Future<T> task) throws Exception {
		try {
			return task.get();
		} catch (ExecutionException e) {
			if (e.getCause() instanceof Exception) {
				throw (Exception) e.getCause();
			}
			throw e;
		}
	}

	protected Movie selectMovieByName(File file, List<Movie> options) throws Exception {
		NameSimilarityMetric metric = new NameSimilarityMetric();
		List<String> names = Stream.of(file, guessMovieFolder(file)).filter(Objects::nonNull).map(f -> stripReleaseInfo(getName(f))).filter(s -> s.length() > 0).collect(toList());

		ToDoubleFunction<Movie> similarity = m -> names.stream().flatMap(n -> m.getEffectiveNamesWithoutYear().stream().map(it -> metric.getSimilarity(n, it))).mapToDouble(Float::doubleValue).max().orElse(0);
		return options.stream().max(Comparator.comparingDouble(similarity)).orElse(null);
	}

	protected Movie selectMovie(String query, Collection<Movie> options) throws Exception {
		query = normalizePunctuation(query).toLowerCase();

		// auto-select perfect match
		for (Movie movie : options) {
			String movieIdentifier = normalizePunctuation(movie.getNameWithYear()).toLowerCase();
			if (query.startsWith(movieIdentifier)) {
				return movie;
			}
		}

		List<Movie> selection = selectSearchResult(query, options, false, false, false, 1);
		return selection.isEmpty() ? null : selection.get(0);
	}

	public List<File> renameMusic(Collection<File> files, RenameAction renameAction, ConflictAction conflictAction, File outputDir, ExpressionFileFormat format, List<MusicIdentificationService> services, ExecCommand exec) throws Exception {
		List<File> audioFiles = sortByUniquePath(filter(files, AUDIO_FILES, VIDEO_FILES));

		// check audio files against all services if necessary
		List<Match<File, ?>> matches = new ArrayList<Match<File, ?>>();
		LinkedHashSet<File> remaining = new LinkedHashSet<File>(audioFiles);

		// check audio files against all services
		for (MusicIdentificationService service : services) {
			if (remaining.size() > 0) {
				log.config(format("Rename music using %s", service.getIdentifier()));
				service.lookup(remaining).forEach((file, music) -> {
					if (music != null) {
						matches.add(new Match<File, AudioTrack>(file, music.clone()));
						remaining.remove(file);
					}
				});
			}
		}

		// error logging
		remaining.forEach(f -> log.warning(format("Failed to process music file: %s", f)));

		// companion files (e.g. lyrics) are renamed along with their music file
		matches.addAll(CompanionFiles.matchMusicCompanionFiles(files, matches));

		// rename music
		return renameAll(formatMatches(matches, format, outputDir), renameAction, conflictAction, matches, exec);
	}

	public List<File> renameFiles(Collection<File> files, RenameAction renameAction, ConflictAction conflictAction, File outputDir, ExpressionFileFormat format, LocalDatasource service, ExpressionFilter filter, boolean strict, ExecCommand exec) throws Exception {
		log.config(format("Rename files using [%s]", service.getName()));

		Map<File, File> renameMap = new LinkedHashMap<File, File>();

		// match to xattr metadata object or the file itself
		Map<File, Object> matches = service.match(files, strict);

		service.match(files, strict).forEach((k, v) -> {
			MediaBindingBean bindingBean = new MediaBindingBean(v, k, matches);

			if (filter == null || filter.matches(bindingBean)) {
				String destinationPath = format != null ? format.format(bindingBean) : v instanceof File ? v.toString() : validateFileName(v.toString());
				renameMap.put(k, getExistingFolder(v, k, getDestinationFile(k, destinationPath, outputDir), matches.keySet()));
			}
		});

		return renameAll(renameMap, renameAction, conflictAction, null, exec);
	}

	private Map<File, Object> getContext(List<Match<File, ?>> matches) {
		return new MatchContext(matches.stream().collect(toMap(it -> it.getValue(), it -> (Object) it.getCandidate(), (a, b) -> a, LinkedHashMap::new)));
	}

	private static String getDefaultName(Object object, File file, Map<File, Object> context) {
		String name = object.toString();
		if (object instanceof Movie) {
			// e.g. Avatar (2009) - Extended [CD1], if there are several versions of the movie
			String title = ((Movie) object).getNameWithYear();
			if (name.startsWith(title)) {
				name = new MediaBindingBean(object, file, context).getMovieVersion(false).appendTo(title) + name.substring(title.length());
			}
		}
		return validateFileName(name);
	}

	private File getExistingFolder(Object object, File file, File destination, Collection<File> files) {
		if (!existingFolders) {
			return destination;
		}
		File existing = ExistingFolders.find(object, file, destination, files);
		if (!existing.equals(destination)) {
			log.fine(format("Use the folder that the series already has: [%s] instead of [%s]", existing.getParentFile(), destination.getParentFile()));
		}
		return existing;
	}

	private File getDestinationFile(File original, String newName, File outputDir) {
		String extension = getExtension(original);
		File newFile = new File(extension != null ? newName + '.' + extension.toLowerCase() : newName);

		// strip invalid characters before resolving against the output dir (e.g. a : in a title would fail the path check below on Windows)
		if (isInvalidFilePath(newFile) && !isUnixFS()) {
			log.config("Stripping invalid characters from new path: " + newName);
			newFile = validateFilePath(newFile);
		}

		return resolveOutputFolder(original, newFile, outputDir);
	}

	/**
	 * @return the path in the output folder, unless the new name is a full path
	 */
	public static File resolveOutputFolder(File original, File newFile, File outputDir) {
		if (outputDir == null || newFile.isAbsolute()) {
			return newFile;
		}
		newFile = new File(outputDir, newFile.getPath());

		// values from online databases must not be able to move files out of the output folder (e.g. with ../ in a title)
		if (!newFile.toPath().toAbsolutePath().normalize().startsWith(outputDir.toPath().toAbsolutePath().normalize())) {
			throw new CmdlineException(String.format("Failed to process [%s] because the destination [%s] is outside of the output folder [%s]", original, newFile, outputDir));
		}

		// ... and neither can a symbolic link that already exists in the output folder
		try {
			FileMapper.checkRealPath(outputDir, newFile);
		} catch (IOException e) {
			throw new CmdlineException(String.format("Failed to process [%s] because the destination [%s] is outside of the output folder [%s]", original, newFile, outputDir));
		}
		return newFile;
	}

	private Map<File, File> formatMatches(List<Match<File, ?>> matches, ExpressionFileFormat format, File outputDir) throws Exception {
		Map<File, Object> context = getContext(matches);
		Map<File, File> renameMap = formatMatches(matches, context, format, outputDir);

		// two libraries may have the same movie in another resolution, and only one of the files can keep the name of the movie
		Set<File> destinations = new TreeSet<File>(CASE_INSENSITIVE_PATH_ORDER), others = new LinkedHashSet<File>();
		renameMap.forEach((file, destination) -> {
			if (context.get(file) instanceof Movie && VIDEO_FILES.accept(file) && !destinations.add(resolve(file, destination))) {
				others.add(file);
			}
		});
		return others.isEmpty() ? renameMap : formatMatches(matches, new MatchContext(context, others), format, outputDir);
	}

	private Map<File, File> formatMatches(List<Match<File, ?>> matches, Map<File, Object> context, ExpressionFileFormat format, File outputDir) throws Exception {
		// map old files to new paths by applying formatting and validating filenames
		Map<File, File> renameMap = new LinkedHashMap<File, File>();

		for (Match<File, ?> match : matches) {
			File file = match.getValue();
			Object object = match.getCandidate();
			SubtitleNames.NameFormat names = other -> MatchContext.getName(context, other, "", it -> getNewName(object, it, context, format));
			String destinationPath = SubtitleNames.addTags(file, object, names.format(file), context, outputDir, names);

			File destination = getDestinationFile(file, destinationPath, outputDir);
			File video = SubtitleFolders.getVideo(file, object);
			if (video != null) {
				// next to the video, and not in the Subs folder
				destination = resolve(video, destination);
			}

			renameMap.put(file, getExistingFolder(object, video != null ? video : file, destination, context.keySet()));
		}

		SubtitleNames.setNumbers(renameMap, context::get);
		return renameMap;
	}

	private static String getNewName(Object object, File file, Map<File, Object> context, ExpressionFileFormat format) throws Exception {
		return format != null ? format.format(new MediaBindingBean(object, file, context)) : getDefaultName(object, file, context);
	}

	private Map<File, File> renameLog = emptyMap();

	// what happened to each file of every rename of this run, for the result of -json
	private final List<Map<String, Object>> report = new ArrayList<Map<String, Object>>();

	public static final String PROCESSED = "processed";
	public static final String SKIPPED = "skipped";
	public static final String FAILED = "failed";

	/**
	 * One entry per file: from, to, action, status (processed, skipped or failed), the reason if it was not processed and the matched movie, episode or track
	 */
	public List<Map<String, Object>> getReport() {
		return unmodifiableList(report);
	}

	// files that have been dealt with, and why others have not been renamed or extracted
	private final Set<File> finished = ConcurrentHashMap.newKeySet();
	private final Map<File, String> failures = new ConcurrentHashMap<File, String>();

	// files that are where they should be
	private static final Set<String> NOTHING_TO_DO = Set.of("already has its new name", "link to the same file", "exact copy already exists");

	/**
	 * @return why the last attempt has not renamed these files, by file. Files that nobody expects to be renamed, such as samples, are left out.
	 */
	public Map<File, String> getNotRenamed(Collection<File> files) {
		Map<File, String> result = new LinkedHashMap<File, String>();
		for (File file : filter(files, not(getClutterFileFilter()))) {
			// archives do not have to be renamed, but it matters if they cannot be extracted
			if (!finished.contains(file) && (isMedia(file) || failures.containsKey(file)) && file.exists()) {
				result.put(file, failures.getOrDefault(file, "no match found"));
			}
		}
		return result;
	}

	private static boolean isMedia(File file) {
		return VIDEO_FILES.accept(file) || AUDIO_FILES.accept(file) || SUBTITLE_FILES.accept(file) || isDiskFolder(file);
	}

	private void report(File from, File to, Object action, String status, String reason, Object match) {
		if (reason == null || NOTHING_TO_DO.contains(reason)) {
			finished.add(from);
			failures.remove(from);
		} else {
			failures.put(from, reason);
		}

		Map<String, Object> entry = new LinkedHashMap<String, Object>();
		entry.put("from", from.getPath());
		entry.put("to", to == null ? null : to.getPath());
		entry.put("action", String.valueOf(action));
		entry.put("status", status);
		if (reason != null) {
			entry.put("reason", reason);
		}
		if (match != null) {
			entry.put("match", match);
		}
		report.add(entry);
	}

	private int execFailures = 0;

	/**
	 * Number of -exec commands of the last rename that did not succeed
	 */
	public int getExecFailures() {
		return execFailures;
	}

	private Closure<?> conflictResolver = null;

	private Comparator<File> fileOrder = null;

	/**
	 * @param fileOrder
	 *            process files in this order (e.g. best quality first, so that it wins any conflicts), or null
	 */
	public void setFileOrder(Comparator<File> fileOrder) {
		this.fileOrder = fileOrder;
	}

	private AllowedFolders allowedFolders = new AllowedFolders(emptyList());

	public void setAllowedFolders(AllowedFolders allowedFolders) {
		this.allowedFolders = allowedFolders;
	}

	public AllowedFolders getAllowedFolders() {
		return allowedFolders;
	}

	/**
	 * @param conflictResolver
	 *            custom conflict action that is called with the source and the existing destination, and returns a new
	 *            destination, a conflict action (e.g. 'override' or 'index') or a boolean (true for override, false for
	 *            skip)
	 */
	public void setConflictResolver(Closure<?> conflictResolver) {
		this.conflictResolver = conflictResolver;
	}

	private static ConflictAction getConflictAction(Object resolution) {
		if (resolution instanceof ConflictAction) {
			return (ConflictAction) resolution;
		}
		if (resolution instanceof Boolean) {
			return (Boolean) resolution ? ConflictAction.OVERRIDE : ConflictAction.SKIP;
		}
		return resolution == null ? ConflictAction.SKIP : ConflictAction.forName(resolution.toString());
	}

	@Override
	public Map<File, File> getRenameLog() {
		return unmodifiableMap(renameLog);
	}

	protected List<File> renameAll(Map<File, File> renameMap, RenameAction renameAction, ConflictAction conflictAction, List<Match<File, ?>> matches, ExecCommand exec) throws Exception {
		// flush all memory caches to disk (before starting any long running file system operations that might be cancelled by the user)
		CacheManager.getInstance().flushAll();

		if (renameMap.isEmpty()) {
			throw new CmdlineException("Failed to identify or process any files");
		}

		// nothing is renamed if any of the files would leave the folders, e.g. with an absolute path in the format
		for (Entry<File, File> it : renameMap.entrySet()) {
			allowedFolders.checkSource(it.getKey());
			allowedFolders.checkDestination(it.getKey(), resolve(it.getKey(), it.getValue()));
		}

		// custom file order (e.g. --file-order resolution)
		if (fileOrder != null) {
			Map<File, File> sortedMap = new LinkedHashMap<File, File>();
			renameMap.entrySet().stream().sorted(Entry.comparingByKey(fileOrder)).forEach(it -> sortedMap.put(it.getKey(), it.getValue()));
			renameMap = sortedMap;
		}

		// rename files
		Map<File, File> renameLog = new LinkedHashMap<File, File>();
		this.renameLog = renameLog;
		this.execFailures = 0;

		// matched info of each file for xattr metadata
		Map<File, Object> metaInfo = new HashMap<File, Object>();
		if (matches != null) {
			for (Match<File, ?> match : matches) {
				if (match.getCandidate() != null) {
					metaInfo.put(match.getValue(), match.getCandidate());
				}
			}
		}

		// matched info of each file for the report: without a lookup (e.g. --db xattr) it is the match that is stored on the file
		Map<File, Object> matchInfo = new HashMap<File, Object>(metaInfo);
		if (matches == null) {
			for (File file : renameMap.keySet()) {
				Object stored = xattr.getMetaInfo(file);
				if (stored != null) {
					matchInfo.put(file, stored);
				}
			}
		}

		// history entry of this batch, written after each renamed file so that nothing is lost if the process is killed (e.g. long running fn:watcher)
		History.Sequence historySequence = null;

		// Windows: ask the user to wait before logging off or shutting down until all files are renamed
		SessionEndHandler.Block shutdownBlock = SessionEndHandler.block("Renaming files");

		// files that are there already are skipped, unless they are replaced or get a number for sure
		if (renameAction != StandardRenameAction.TEST) {
			Map<File, File> copies = new LinkedHashMap<File, File>(renameMap);
			copies.entrySet().removeIf(it -> conflictAction != ConflictAction.OVERRIDE && conflictAction != ConflictAction.INDEX && resolve(it.getKey(), it.getValue()).exists());
			new CopyPlan(renameAction, copies).getShortages().forEach(it -> log.warning(it.toString()));
		}

		try {
			for (Entry<File, File> it : renameMap.entrySet()) {
				try {
					File source = it.getKey();
					File destination = it.getValue();
					ConflictAction action = conflictAction;
					RecycleBin.Aside overridden = null;
					File replaced = null;

					// resolve destination
					if (!destination.isAbsolute()) {
						// same folder, different name
						destination = resolve(source, destination);
					}
					File original = destination;

					if (!destination.equals(source) && existsNoFollowLinks(destination) && conflictResolver != null) {
						// custom conflict action may choose another destination or a standard conflict action
						Object resolution = conflictResolver.call(source, destination);
						if (resolution instanceof File) {
							log.fine(format("[CONFLICT] Resolve [%s] to [%s]", destination, resolution));
							destination = ((File) resolution).isAbsolute() ? (File) resolution : resolve(source, (File) resolution);
						} else {
							action = getConflictAction(resolution);
							log.fine(format("[CONFLICT] Resolve [%s] with [%s]", destination, action));
						}
					}

					if (!destination.equals(source) && existsNoFollowLinks(destination)) {
						if (action == ConflictAction.FAIL) {
							report(source, destination, renameAction, FAILED, "destination already exists", matchInfo.get(source));
							throw new CmdlineException(String.format("Failed to process [%s] because [%s] already exists", source, destination));
						}

						// do not allow abuse of online databases by repeatedly processing the same files
						if (matches != null && renameAction.canRevert() && source.length() > 0 && equalsLastModified(source, destination, 2000) && equalsFileContent(source, destination)) {
							log.info(format("Skipped [%s] because [%s] is an exact copy and already exists [Last-Modified: %tc]", source, destination, destination.lastModified()));
							report(source, destination, renameAction, SKIPPED, "exact copy already exists", matchInfo.get(source));
							continue;
						}

						// destination is already a link to the source file (e.g. hardlink action applied twice) so there is nothing to override or index
						if (isSameFile(source, destination)) {
							log.info(format("Skipped [%s] because [%s] is a link to the same file", source, destination));
							report(source, destination, renameAction, SKIPPED, "link to the same file", matchInfo.get(source));
							continue;
						}

						// the format does not tell the editions of a movie apart
						if (action != ConflictAction.INDEX && isOtherEdition(source, destination, metaInfo, renameLog)) {
							log.warning(format("Skipped [%s] because another edition of the movie has just been renamed to [%s] (use {edition} in the format to keep both)", source, destination));
							report(source, destination, renameAction, SKIPPED, "another edition has this name", matchInfo.get(source));
							continue;
						}

						// delete existing destination path if necessary
						if (action == ConflictAction.OVERRIDE || (action == ConflictAction.AUTO && VideoQuality.isBetter(source, destination))) {
							log.fine(format("[%s] Replace [%s]", action, destination));

							// do not actually replace files in test mode
							if (renameAction != StandardRenameAction.TEST) {
								try {
									overridden = recycleBin.putAside(destination);
								} catch (Exception e) {
									throw new IOException(String.format("[%s] Failed to replace [%s]: %s", action, destination, e), e);
								}
							}
						}

						// generate indexed destination path if necessary
						if (action == ConflictAction.INDEX) {
							destination = nextAvailableIndexedName(destination);
						}
					}

					// rename file, throw exception on failure
					if (!destination.equals(source) && !destination.exists()) {
						log.info(format("[%s] from [%s] to [%s]", renameAction, source, destination));
						List<File> folders = CreatedFiles.getMissingFolders(destination);
						File renamed;
						try {
							renamed = RenameService.rename(renameAction, source, destination);
						} catch (Exception e) {
							if (overridden != null) {
								overridden.restore();
							}
							throw e;
						}
						if (renamed == null) {
							if (overridden != null) {
								overridden.restore();
							}
							report(source, destination, renameAction, SKIPPED, "file no longer exists", matchInfo.get(source));
							continue;
						}
						destination = renamed;
						if (overridden != null) {
							replaced = overridden.discard(true);
							if (replaced != null) {
								log.info(format("[%s] Moved the replaced file [%s] to [%s]", action, original, replaced));
							}
						}

						// in-memory xattr metadata of both paths is outdated now
						xattr.invalidate(source, destination);

						// remember successfully renamed matches for history entry and possible revert
						renameLog.put(source, destination);
						report(source, destination, renameAction, PROCESSED, null, matchInfo.get(source));
						if (replaced != null) {
							report.get(report.size() - 1).put("replaced", replaced.getPath());
						}

						// update history and xattr metadata right away
						historySequence = writeHistory(renameAction, source, destination, folders, metaInfo.get(source), historySequence);
					} else {
						if (overridden != null) {
							overridden.restore();
						}
						log.info(format("Skipped [%s] because [%s] already exists", source, destination));
						report(source, destination, renameAction, SKIPPED, destination.equals(source) ? "already has its new name" : "destination already exists", matchInfo.get(source));
					}
				} catch (IOException e) {
					log.warning(format("[%s] Failure: %s", renameAction, e instanceof RenameService.RenameFailure ? e.getMessage() : e));
					report(it.getKey(), it.getValue(), renameAction, FAILED, e.getMessage() == null ? e.toString() : e.getMessage(), matchInfo.get(it.getKey()));
					throw e;
				}
			}
		} finally {
			// make sure the history of this batch is written to disk
			if (historySequence != null) {
				HistorySpooler.getInstance().commit();
			}

			// print number of processed files
			log.fine(format(renameLog.size() == renameMap.size() ? "Processed %d files" : "Processed %d of %d files", renameLog.size(), renameMap.size()));

			shutdownBlock.close();
		}

		// execute command
		if (exec != null) {
			execFailures = (int) exec.execute(renameLog.values().stream().map(f -> new MediaBindingBean(xattr.getMetaInfo(f), f))).filter(r -> r != ExitCode.SUCCESS).count();
			if (execFailures > 0) {
				log.warning(format("-exec failed for %d files", execFailures));
			}
		}

		return new ArrayList<File>(renameLog.values());
	}

	/**
	 * @return true if this run has renamed another edition of the same movie to that path
	 */
	private static boolean isOtherEdition(File source, File destination, Map<File, Object> metaInfo, Map<File, File> renameLog) {
		if (!(metaInfo.get(source) instanceof Movie)) {
			return false;
		}
		return renameLog.entrySet().stream().filter(it -> it.getValue().equals(destination) && metaInfo.get(it.getKey()) instanceof Movie).anyMatch(it -> {
			String edition = MovieVersions.getVersionName((Movie) metaInfo.get(source), source), other = MovieVersions.getVersionName((Movie) metaInfo.get(it.getKey()), it.getKey());
			return !String.valueOf(edition).equalsIgnoreCase(String.valueOf(other));
		});
	}

	protected History.Sequence writeHistory(RenameAction action, File source, File destination, List<File> folders, Object metaInfo, History.Sequence sequence) {
		// write xattr metadata
		if (metaInfo != null && destination.isFile()) {
			// remember Last Modified date
			long timestamp = source.isFile() ? source.lastModified() : destination.lastModified();

			// store xattr
			xattr.setMetaInfo(destination, metaInfo, source.getName());

			// restore Last Modified date
			destination.setLastModified(timestamp);
		}

		// write rename history
		return RenameService.appendHistory(action, sequence, source, destination, folders);
	}

	protected File nextAvailableIndexedName(File file) {
		File parent = file.getParentFile();
		String name = getName(file);
		String ext = getExtension(file);
		return IntStream.range(1, 100).mapToObj(i -> new File(parent, name + '.' + i + '.' + ext)).filter(f -> !f.exists()).findFirst().get();
	}

	// actions of -revert in the report
	private static final String REVERT = "REVERT", REMOVE = "REMOVE";

	private boolean keepCreatedFiles = false;

	/**
	 * @param keepCreatedFiles
	 *            true to leave the artwork, NFO files and subtitles alone that have been made for files that are reverted
	 */
	public void setKeepCreatedFiles(boolean keepCreatedFiles) {
		this.keepCreatedFiles = keepCreatedFiles;
	}

	private RecycleBin recycleBin = RecycleBin.getDefault();

	/**
	 * @param recycleBin
	 *            where replaced files go
	 */
	public void setRecycleBin(RecycleBin recycleBin) {
		this.recycleBin = recycleBin;
	}

	private boolean existingFolders = ExistingFolders.isEnabled(false);

	/**
	 * @param existingFolders
	 *            true for new episodes to go into the folder that their series already has, although the format gives it another name
	 */
	public void setExistingFolders(boolean existingFolders) {
		this.existingFolders = existingFolders;
	}

	private boolean rememberedChoices = useRememberedChoices();

	/**
	 * @param rememberedChoices
	 *            use the movies and series that the user has picked in the window for the same name
	 */
	public void setRememberedChoices(boolean rememberedChoices) {
		this.rememberedChoices = rememberedChoices;
	}

	/**
	 * @return true if it is known which series all of these names stand for, which are the same but for the year
	 */
	private boolean isRemembered(EpisodeListProvider db, Collection<String> names, Collection<File> files) {
		if (!rememberedChoices) {
			return false;
		}
		Set<RememberedChoices.Key> keys = names.stream().map(it -> RememberedChoices.Key.series(it, files)).collect(toCollection(HashSet::new));
		if (keys.size() != 1) {
			return false;
		}
		RememberedChoices choices = RememberedChoices.getInstance();
		RememberedChoices.Key key = keys.iterator().next();
		return choices.get(db.getIdentifier(), key) != null || choices.getForAnyYear(db.getIdentifier(), key) != null || getSeriesIds(files, db.getIdentifier()).size() == 1;
	}

	private SearchResult recallSeries(EpisodeListProvider db, String query, Collection<File> files, RememberedChoices.Key key, List<SearchResult> options) {
		if (key == null || options.size() < 2) {
			return null;
		}

		// the files know best
		Set<Integer> ids = getSeriesIds(files, db.getIdentifier());
		List<SearchResult> series = options.stream().filter(it -> ids.contains(it.getId())).collect(toList());
		if (series.size() == 1) {
			return series.get(0);
		}

		// the choices of earlier versions did not tell the years apart, so they only count if nothing else tells which series it is
		RememberedChoices choices = RememberedChoices.getInstance();
		RememberedChoices.Choice choice = choices.get(db.getIdentifier(), key);
		if (choice == null && getProbableMatches(query, options, true, true).size() != 1) {
			choice = choices.getForAnyYear(db.getIdentifier(), key);
		}
		return recall(choice, options);
	}

	private <T extends SearchResult> T recall(RememberedChoices.Choice choice, Collection<T> options) {
		T value = choice == null ? null : choice.select(options);
		if (value != null) {
			log.info(format("Use the remembered choice for [%s]: %s", choice.name(), value));
		}
		return value;
	}

	private SubtitleOptions subtitleOptions = SubtitleOptions.getDefault();

	/**
	 * @param subtitleOptions
	 *            which subtitles to download, e.g. no forced ones
	 */
	public void setSubtitleOptions(SubtitleOptions subtitleOptions) {
		this.subtitleOptions = subtitleOptions;
	}

	@Override
	public List<File> getSubtitles(Collection<File> files, String query, Language language, SubtitleFormat output, Charset encoding, SubtitleNaming format, boolean strict) throws Exception {
		List<File> subtitleFiles = new ArrayList<File>();
		for (boolean forced : subtitleOptions.getKinds(format)) {
			subtitleFiles.addAll(getSubtitles(files, forced, query, language, output, encoding, format, strict));
		}
		return subtitleFiles;
	}

	private List<File> getSubtitles(Collection<File> files, boolean forced, String query, Language language, SubtitleFormat output, Charset encoding, SubtitleNaming format, boolean strict) throws Exception {
		// ignore anything that is not a video
		files = filter(files, VIDEO_FILES);

		// ignore sample files
		files = sortByUniquePath(filter(files, not(getClutterFileFilter())));

		// try to find subtitles for each video file
		List<File> remainingVideos = new ArrayList<File>(files);

		// parallel download
		List<File> subtitleFiles = new ArrayList<File>();

		String kind = forced ? "forced subtitles" : "subtitles";
		Predicate<SubtitleDescriptor> filter = subtitleOptions.getFilter(forced);

		log.finest(format("Get [%s] %s for %d files", language.getName(), kind, remainingVideos.size()));
		if (remainingVideos.isEmpty()) {
			throw new CmdlineException("No video files: " + files);
		}

		// lookup subtitles by hash
		for (VideoHashSubtitleService service : getVideoHashSubtitleServices(language.getLocale())) {
			if (remainingVideos.isEmpty() || !requireLogin(service)) {
				continue;
			}

			try {
				log.fine(format("Looking up %s by hash via %s", kind, service.getName()));
				Map<File, List<SubtitleDescriptor>> options = lookupSubtitlesByHash(service, remainingVideos, language.getLocale(), filter, false, strict);
				Map<File, File> downloads = downloadSubtitleBatch(service, options, output, encoding, format);
				remainingVideos.removeAll(downloads.keySet());
				subtitleFiles.addAll(downloads.values());
			} catch (Exception e) {
				log.warning("Lookup by hash failed: " + e.getMessage());
			}
		}

		for (SubtitleProvider service : getSubtitleProviders(language.getLocale())) {
			if (strict || remainingVideos.isEmpty() || !requireLogin(service)) {
				continue;
			}

			try {
				log.fine(format("Looking up %s by name via %s", kind, service.getName()));
				Map<File, List<SubtitleDescriptor>> options = findSubtitlesByName(service, remainingVideos, language.getLocale(), query, filter, false, strict);
				Map<File, File> downloads = downloadSubtitleBatch(service, options, output, encoding, format);
				remainingVideos.removeAll(downloads.keySet());
				subtitleFiles.addAll(downloads.values());
			} catch (Exception e) {
				log.warning(format("Search by name failed: %s", e.getMessage()));
			}
		}

		// no subtitles for remaining video files
		for (File it : remainingVideos) {
			// most videos have no forced subtitles
			log.log(forced && subtitleOptions.forced() == SubtitleOptions.Choice.include ? Level.FINE : Level.WARNING, format("No matching %s found: %s", kind, it));
		}

		return subtitleFiles;
	}

	private static boolean anonymousNotice = false;

	protected static boolean requireLogin(Object service) {
		if (service instanceof OpenSubtitlesClient) {
			OpenSubtitlesClient osdb = (OpenSubtitlesClient) service;
			if (osdb.isAnonymous() && !anonymousNotice) {
				anonymousNotice = true;
				// anonymous downloads are allowed, but limited
				log.fine(String.format("%s: Anonymous downloads are limited to 5 subtitles per day. Enter your login details by calling `%s -script fn:configure` to download more.", osdb.getName(), getApplicationId()));
			}
		}
		return true;
	}

	@Override
	public List<File> getMissingSubtitles(Collection<File> files, String query, Language language, SubtitleFormat output, Charset encoding, SubtitleNaming format, boolean strict) throws Exception {
		List<File> subtitleFiles = new ArrayList<File>();
		boolean complete = true;

		for (boolean forced : subtitleOptions.getKinds(format)) {
			// save time on repeating filesystem calls
			Map<File, List<File>> subtitlesByFolder = new HashMap<File, List<File>>();

			List<File> videoFiles = filter(filter(files, VIDEO_FILES), video -> {
				return video.isFile() && isMissing(video, subtitlesByFolder.computeIfAbsent(video.getParentFile(), folder -> getChildren(folder, SUBTITLE_FILES)), language, forced, format, subtitleOptions);
			});

			if (videoFiles.size() > 0) {
				complete = false;
				subtitleFiles.addAll(getSubtitles(videoFiles, forced, query, language, output, encoding, format, strict));
			}
		}

		if (complete) {
			log.info("No missing subtitles");
		}
		HistorySpooler.getInstance().commit();
		return subtitleFiles;
	}

	/**
	 * @param subtitles
	 *            subtitles in the folder of the video
	 */
	static boolean isMissing(File video, List<File> subtitles, Language language, boolean forced, SubtitleNaming naming, SubtitleOptions options) {
		// can't tell which subtitle belongs to which file -> if any subtitles exist skip the whole folder
		if (naming == SubtitleNaming.ORIGINAL) {
			return subtitles.isEmpty();
		}

		return subtitles.stream().filter(f -> isDerived(f, video)).noneMatch(f -> {
			// the name says neither which language nor which kind of subtitle it is
			if (naming == SubtitleNaming.MATCH_VIDEO) {
				return true;
			}

			// e.g. .eng.forced of Avatar.eng.forced.2.srt
			String tags = getName(f).substring(getName(video).length()).replaceFirst("[.]\\d{1,2}$", "");

			Language suffix = Language.getLanguage(releaseInfo.getSubtitleLanguageTag(tags));
			return isLanguage(suffix, language) && options.isSatisfiedBy(releaseInfo.getSubtitleCategoryTag(tags), forced);
		}) && SubtitleFolders.getSubtitles(video).stream().map(SubtitleFolders::getTrack).noneMatch(it -> isLanguage(it.getLanguage(), language) && options.isSatisfiedBy(it.getCategory(), forced));
	}

	private static boolean isLanguage(Language subtitle, Language language) {
		return subtitle != null && (subtitle.getCode().equals(language.getCode()) || subtitle.getCode().equals(COMMON_LANGUAGES.get(language.getCode())));
	}

	// most subtitles in Latin American Spanish are tagged as Spanish, and OpenSubtitles has no language of their own for the other ones
	private static final Map<String, String> COMMON_LANGUAGES = Map.of("mx", "es", "qc", "fr", "hk", "tw");

	private Map<File, File> downloadSubtitleBatch(Datasource service, Map<File, List<SubtitleDescriptor>> subtitles, SubtitleFormat outputFormat, Charset outputEncoding, SubtitleNaming naming) {
		// flush all memory caches to disk (before starting any long running file system operations that might be cancelled by the user)
		CacheManager.getInstance().flushAll();

		Map<File, File> downloads = new LinkedHashMap<File, File>();

		// fetch subtitle
		subtitles.forEach((movie, options) -> {
			if (options.size() > 0) {
				SubtitleDescriptor subtitle = options.get(0);
				try {
					downloads.put(movie, downloadSubtitle(service, subtitle, movie, outputFormat, outputEncoding, naming));
				} catch (Exception e) {
					log.warning(format("Failed to download %s: %s", subtitle, e));
				}
			}
		});

		return downloads;
	}

	private File downloadSubtitle(Datasource service, SubtitleDescriptor descriptor, File movieFile, SubtitleFormat outputFormat, Charset outputEncoding, SubtitleNaming naming) throws Exception {
		// fetch subtitle archive
		String tag = descriptor.isForced() ? "forced " : descriptor.isHearingImpaired() ? "SDH " : "";
		log.config(format("Fetching [%s] %ssubtitles [%s] from [%s]", descriptor.getLanguageName(), tag, descriptor.getPath(), service.getName()));
		MemoryFile subtitleFile = fetchSubtitle(descriptor);

		// subtitle filename is based on movie filename
		String extension = getExtension(subtitleFile.getName());
		ByteBuffer data = subtitleFile.getData();

		if (outputFormat != null || outputEncoding != null) {
			// adjust extension of the output file
			if (outputFormat != null) {
				extension = outputFormat.getFilter().extension();
			}

			// default to UTF-8 if no other encoding is given
			if (outputEncoding == null) {
				outputEncoding = UTF_8;
			}

			log.finest(format("Export [%s] as [%s / %s]", subtitleFile.getName(), outputFormat, outputEncoding));
			data = exportSubtitles(subtitleFile, outputFormat, 0, outputEncoding);
		}

		File destination = new File(movieFile.getParentFile(), naming.format(movieFile, descriptor, extension));
		log.info(format("Writing [%s] to [%s]", subtitleFile.getName(), destination.getName()));

		ByteBuffer content = data;
		return CreatedFiles.write(destination, () -> writeFile(content, destination));
	}

	protected <T> List<T> applyExpressionFilter(List<T> input, ExpressionFilter filter) {
		if (filter == null) {
			return input;
		}

		log.fine(formatSingleLine("Apply filter [%s] on [%d] items", filter.getExpression(), input.size()));

		// support context bindings
		Map<File, ?> context = new EntryList<File, T>(null, input);

		return input.stream().filter(it -> {
			if (filter.matches(new MediaBindingBean(it, null, context))) {
				log.finest(format("Include [%s]", it));
				return true;
			}
			return false;
		}).collect(toList());
	}

	protected List<Episode> applyEpisodeExpressionMapper(List<Episode> episodes, ExpressionMapper mapper) {
		if (mapper == null) {
			return episodes;
		}

		log.fine(formatSingleLine("Apply mapper [%s] on [%d] items", mapper.getExpression(), episodes.size()));

		// support episode list context
		Map<File, Episode> context = new EntryList<File, Episode>(null, episodes);

		return episodes.stream().flatMap(episode -> {
			try {
				Episode[] mapping = mapper.map(new MediaBindingBean(episode, null, context), Episode[].class);
				log.finest(format("Map [%s] to [%s]", episode, stream(mapping).map(Objects::toString).collect(joining(" | "))));
				return stream(mapping).map(e -> new MappedEpisode(episode, e));
			} catch (Exception e) {
				debug.warning(format("Exclude [%s] due to map failure: %s", episode, e));
				return Stream.empty();
			}
		}).filter(Objects::nonNull).collect(toList());
	}

	protected <T extends SearchResult> List<T> selectSearchResult(String query, Collection<T> options, boolean sort, boolean alias, boolean strict, int limit) throws Exception {
		List<T> probableMatches = getProbableMatches(sort ? query : null, options, alias, strict);

		if (probableMatches.isEmpty() || (strict && probableMatches.size() != 1)) {
			// allow single search results to just pass through in non-strict mode even if match confidence is low
			if (options.size() == 1 && !strict) {
				return options.stream().collect(toList());
			}

			if (strict) {
				throw new CmdlineException("Multiple options: Advanced auto-selection requires -non-strict matching: " + probableMatches);
			}

			// just pick the best N matches
			if (sort) {
				probableMatches = sortBySimilarity(options, singleton(query), getSeriesMatchMetric()).stream().collect(toList());
			}
		}

		// return first and only value
		return probableMatches.size() <= limit ? probableMatches : probableMatches.subList(0, limit); // trust that the correct match is in the Top N
	}

	@Override
	public boolean check(Collection<File> files) throws Exception {
		// only check existing hashes
		boolean result = true;

		for (File it : filter(files, VERIFICATION_FILES)) {
			result &= check(it, it.getParentFile());
		}

		return result;
	}

	@Override
	public File compute(Collection<File> files, HashType hash, File output, Charset encoding) throws Exception {
		// ignore folders and any sort of special files
		files = filter(files, FILES);

		if (files.isEmpty()) {
			throw new CmdlineException("No files: " + files);
		}

		// find common parent folder of all files
		File[] fileList = files.toArray(new File[0]);
		File[][] pathArray = new File[fileList.length][];
		for (int i = 0; i < fileList.length; i++) {
			pathArray[i] = listPath(fileList[i].getParentFile()).toArray(new File[0]);
		}

		CommonSequenceMatcher csm = new CommonSequenceMatcher(null, 0, true);
		File[] common = csm.matchFirstCommonSequence(pathArray);

		if (common == null) {
			throw new CmdlineException("All paths must be on the same filesystem: " + files);
		}

		// last element in the common sequence must be the root folder
		File root = common[common.length - 1];

		if (output == null) {
			output = new File(root, root.getName() + '.' + hash.getFilter().extension());
		} else if (!output.isAbsolute()) {
			output = new File(root, output.getPath());
		}

		log.info(format("Compute %s hash for %s files [%s]", hash, files.size(), output));
		compute(root, files, output, hash, encoding);

		return output;
	}

	private boolean check(File verificationFile, File root) throws Exception {
		HashType type = getHashType(verificationFile);

		// check if type is supported
		if (type == null) {
			throw new CmdlineException("Unsupported format: " + verificationFile);
		}

		// add all file names from verification file
		log.fine(format("Checking [%s]", verificationFile.getName()));
		VerificationFileReader parser = new VerificationFileReader(createTextReader(verificationFile), type.getFormat());
		List<Entry<File, String>> entries = new ArrayList<Entry<File, String>>();

		try {
			while (parser.hasNext()) {
				entries.add(parser.next());
			}
		} finally {
			parser.close();
		}

		// hash several files at the same time and report them in the order of the verification file
		boolean status = true;
		ExecutorService threadPool = newHashThreadPool(entries.size());

		try {
			List<Future<String>> hashes = new ArrayList<Future<String>>();
			for (Entry<File, String> it : entries) {
				hashes.add(threadPool.submit(() -> computeHash(new File(root, it.getKey().getPath()), type)));
			}

			for (int i = 0; i < entries.size(); i++) {
				Entry<File, String> it = entries.get(i);
				try {
					File file = new File(root, it.getKey().getPath()).getAbsoluteFile();
					String current = await(hashes.get(i));
					log.info(format("%s %s", current, file));

					if (current.compareToIgnoreCase(it.getValue()) != 0) {
						throw new IOException(String.format("Corrupted file found: %s [hash mismatch: %s vs %s]", it.getKey(), current, it.getValue()));
					}
				} catch (IOException e) {
					status = false;
					log.warning(e.getMessage());
				}
			}
		} finally {
			threadPool.shutdownNow();
		}

		return status;
	}

	/**
	 * Hashing is limited by the disk as much as by the processor, so only a few files are read at the same time (like in the SFV panel)
	 */
	private static ExecutorService newHashThreadPool(int files) {
		return newWorkerThreadPool(Math.min(files, (int) Math.round(Math.sqrt(getPreferredThreadPoolSize()))));
	}

	private void compute(File root, Collection<File> files, File outputFile, HashType hashType, Charset encoding) throws IOException, Exception {
		// compute hashes recursively and write to file
		VerificationFileWriter out = new VerificationFileWriter(outputFile, hashType.getFormat(), encoding != null ? encoding : UTF_8);

		// hash several files at the same time and write them in the given order
		List<File> hashFiles = filter(files, f -> !f.isHidden() && !VERIFICATION_FILES.accept(f));
		ExecutorService threadPool = newHashThreadPool(hashFiles.size());

		try {
			List<Future<String>> hashes = new ArrayList<Future<String>>();
			for (File it : hashFiles) {
				hashes.add(threadPool.submit(() -> computeHash(it, hashType)));
			}

			for (int i = 0; i < hashFiles.size(); i++) {
				String relativePath = VerificationFileWriter.getRelativePath(hashFiles.get(i), outputFile.getAbsoluteFile().getParentFile()); // relative to the verification file
				String hash = await(hashes.get(i));
				log.info(format("%s %s", hash, relativePath));

				out.write(relativePath, hash);
			}
		} catch (Exception e) {
			outputFile.deleteOnExit(); // delete only partially written files
			throw e;
		} finally {
			threadPool.shutdownNow();
			out.close();
		}
	}

	private List<Episode> fetchEpisodeList(EpisodeListProvider db, String query, ExpressionFilter filter, ExpressionMapper mapper, SortOrder order, Locale locale, boolean strict) throws Exception {
		// sanity check
		if (query == null) {
			throw new CmdlineException(String.format("%s: query parameter is required", db.getName()));
		}

		// collect all episode objects first
		Set<Episode> episodeSet = new LinkedHashSet<Episode>();

		for (String q : splitQuery(query)) {
			Integer id = getSeriesID(q);
			if (id != null) {
				// lookup by id
				episodeSet.addAll(db.getEpisodeList(id, order, locale));
			} else {
				// search by name and select search result
				List<SearchResult> options = selectSearchResult(q, db.search(q, locale), true, true, false, strict ? 1 : 5);

				// fetch episodes
				for (SearchResult option : options) {
					episodeSet.addAll(db.getEpisodeList(option, order, locale));
				}
			}
		}

		List<Episode> episodes = new ArrayList<Episode>(episodeSet);

		// sanity check
		if (episodes.isEmpty()) {
			throw new CmdlineException(String.format("%s: no results", db.getName()));
		}

		// filter episodes and apply custom mappings
		episodes = applyExpressionFilter(episodes, filter);
		episodes = applyEpisodeExpressionMapper(episodes, mapper);

		return episodes;
	}

	/**
	 * --q may contain multiple queries separated by | (e.g. "Firefly | Serenity")
	 */
	protected List<String> splitQuery(String query) {
		return stream(query.split("\\|")).map(String::trim).filter(s -> s.length() > 0).collect(toList());
	}

	// e.g. id:1234, tvdb:73255, tmdb=1399, anidb:69 (the database is selected via --db)
	private static final Pattern ID_QUERY = Pattern.compile("(?i)(?:id|tvdb|tmdb|anidb|tvmaze)\\s*[:=]\\s*(\\d+)");

	// e.g. tt0379786 or imdb:379786
	private static final Pattern IMDB_QUERY = Pattern.compile("(?i)(?:imdb\\s*[:=]\\s*)?(?:tt)?(\\d{1,8})");

	/**
	 * Series id given as id:1234 or as plain number with 5 to 9 digits (shorter numbers are usually names, e.g. 24 or 1923)
	 */
	protected Integer getSeriesID(String query) {
		Matcher id = ID_QUERY.matcher(query);
		if (id.matches()) {
			return Integer.parseInt(id.group(1));
		}
		if (query.matches("\\d{5,9}")) {
			return Integer.parseInt(query);
		}
		return null;
	}

	/**
	 * Movie id given as IMDb id (tt0379786, imdb:379786) or TheMovieDB id (id:16320, tmdb:16320), plain numbers are always names (e.g. 1917)
	 */
	protected Movie getMovieID(String query, Locale locale) {
		Matcher id = ID_QUERY.matcher(query);
		if (id.matches()) {
			return new Movie(null, new String[0], 0, 0, Integer.parseInt(id.group(1)), locale);
		}
		Matcher imdb = IMDB_QUERY.matcher(query);
		if (imdb.matches() && !query.matches("\\d+")) {
			return new Movie(Integer.parseInt(imdb.group(1)));
		}
		return null;
	}

	protected List<Movie> searchMovieByQuery(MovieIdentificationService service, String query, Locale locale) throws Exception {
		Set<Movie> options = new LinkedHashSet<Movie>();
		for (String q : splitQuery(query)) {
			Movie id = getMovieID(q, locale);
			if (id != null) {
				Movie movie = service.getMovieDescriptor(id, locale);
				if (movie != null) {
					options.add(movie);
				} else {
					log.warning(format("Movie not found: %s", q));
				}
			} else {
				options.addAll(service.searchMovie(q, locale));
			}
		}
		return new ArrayList<Movie>(options);
	}

	@Override
	public Stream<String> fetchEpisodeList(EpisodeListProvider db, String query, SortOrder order, Locale locale, ExpressionFilter filter, ExpressionMapper mapper, ExpressionFormat format, boolean strict) throws Exception {
		// collect all episode objects first
		List<Episode> episodes = fetchEpisodeList(db, query, filter, mapper, order, locale, strict);

		// instant format
		if (format == null) {
			return episodes.stream().map(Episode::toString);
		}

		// lazy format
		return episodes.stream().map(episode -> {
			try {
				return format.format(new MediaBindingBean(episode, null, new EntryList<File, Episode>(null, episodes)));
			} catch (Exception e) {
				debug.warning(e::getMessage);
			}
			return null;
		}).filter(Objects::nonNull);
	}

	@Override
	public Stream<String> getMediaInfo(Collection<File> files, FileFilter filter, ExpressionFormat format) throws Exception {
		// use default expression format if not set
		if (format == null) {
			return getMediaInfo(files, filter, new ExpressionFormat("{fn} [{resolution} {vc} {channels} {ac} {hours} {mbps}]"));
		}

		return files.stream().filter(filter::accept).map(f -> {
			try {
				return format.format(new MediaBindingBean(xattr.getMetaInfo(f), f));
			} catch (Exception e) {
				debug.warning(e::getMessage);
			}
			return null;
		}).filter(Objects::nonNull);
	}

	@Override
	public IntStream execute(Collection<File> files, FileFilter filter, ExpressionFormat format, ExecCommand exec) {
		// filter / map / execute
		return exec.execute(files.stream().filter(filter::accept).map(f -> new MediaBindingBean(xattr.getMetaInfo(f), f)).peek(b -> {
			if (format != null) {
				try {
					log.info(format.format(b));
				} catch (Exception e) {
					debug.warning(e::getMessage);
				}
			}
		}));
	}

	@Override
	public List<File> revert(Collection<File> files, FileFilter filter, RenameAction action) throws Exception {
		History history = HistorySpooler.getInstance().getCompleteHistory();

		// no input paths: revert the most recent operation, otherwise revert everything that was renamed from or into the given paths
		List<Entry<File, File>> revertList;
		if (files.isEmpty()) {
			List<History.Sequence> operation = history.getLastOperation();
			if (operation.isEmpty()) {
				throw new CmdlineException("History is empty");
			}
			log.fine(format("Revert most recent operation [%tc]", operation.get(operation.size() - 1).date()));
			revertList = History.getRevertList(operation);
		} else {
			Set<File> whitelist = new HashSet<File>(files);
			revertList = History.getRevertList(history.sequences()).stream().filter(it -> {
				return Stream.of(it.getValue(), it.getKey()).flatMap(f -> listPath(f).stream()).anyMatch(whitelist::contains);
			}).collect(toList());
		}

		return revert(history, revertList, filter, action);
	}

	/**
	 * Undo a single operation, e.g. a job of the REST API
	 *
	 * @param session
	 *            id of the operation, see {@link HistorySpooler#startSession()}
	 */
	public List<File> revert(String session) throws Exception {
		History history = HistorySpooler.getInstance().getCompleteHistory();
		List<Entry<File, File>> revertList = History.getRevertList(history.getOperation(session));
		if (revertList.isEmpty()) {
			throw new CmdlineException("Nothing has been renamed");
		}
		for (Entry<File, File> it : revertList) {
			allowedFolders.checkDestination(it.getValue(), it.getKey());
		}
		return revert(history, revertList, FILES, StandardRenameAction.MOVE);
	}

	private List<File> revert(History history, List<Entry<File, File>> revertList, FileFilter filter, RenameAction action) {
		Map<File, File> revertMap = new LinkedHashMap<File, File>();
		Set<File> replaced = new HashSet<File>(history.getReplacedPaths(revertList));

		// a test run changes nothing: files that would not be there anymore, and files that would be back, with the path where they really are
		Set<File> gone = new HashSet<File>();
		Map<File, File> back = new HashMap<File, File>();

		// revert most recent renames first, so that files renamed multiple times (A to B, B to C) are reverted step by step (C to B, B to A)
		List<File> reverted = new ArrayList<File>();
		for (Entry<File, File> it : revertList) {
			File original = it.getKey();
			File current = it.getValue();

			// renamed folders (e.g. disk folders) are reverted as well, the filter only applies to files
			File file = back.getOrDefault(current, current);
			if (!file.exists() || gone.contains(current) || !(file.isDirectory() || filter.accept(file))) {
				continue;
			}

			// e.g. an earlier job of the REST API, and a later one has replaced the movie with a better version
			if (replaced.contains(current)) {
				log.warning(format("Cannot revert [%s] to [%s], because another file has been renamed to this path since", current, original));
				report(current, original, REVERT, FAILED, "another file has been renamed to this path since", null);
				continue;
			}

			log.info(format("Revert [%s] to [%s]", current, original));
			if (action.canRevert()) {
				try {
					File result = StandardRenameAction.revert(current, original);
					if (result != null) {
						// metadata of the match moved back with the file and is no longer valid (copies are trashed and the original is left alone)
						xattr.invalidate(current, result);
						if (result.isFile() && !current.exists()) {
							xattr.clear(result);
						}
						reverted.add(result);
						revertMap.put(current, original);
						report(current, original, REVERT, PROCESSED, null, null);
					}
				} catch (Exception e) {
					// an earlier file with the same new name must not get this one instead
					replaced.add(current);
					log.warning("Failed to revert file: " + e);
					report(current, original, REVERT, FAILED, e.getMessage() == null ? e.toString() : e.getMessage(), null);
				}
			} else {
				gone.add(current);
				gone.remove(original);
				back.put(original, file);
				reverted.add(original);
				revertMap.put(current, original);
				report(current, original, action, PROCESSED, null, null);
			}
		}

		// artwork, NFO files, subtitles and folders that have been made for them
		if (!keepCreatedFiles) {
			for (File created : action.canRevert() ? CreatedFiles.remove(history, revertMap, recycleBin) : CreatedFiles.find(history, revertMap)) {
				log.info(format("Remove [%s]", created));
				report(created, null, action.canRevert() ? REMOVE : action, PROCESSED, null, null);
			}
		}
		return reverted;
	}

	@Override
	public List<File> extract(Collection<File> files, File output, ConflictAction conflict, FileFilter filter, boolean forceExtractAll) throws Exception {
		// only keep single-volume archives or first part of multi-volume archives
		List<File> archiveFiles = filter(files, Archive.VOLUME_ONE_FILTER);
		List<File> extractedFiles = new ArrayList<File>();

		for (File file : archiveFiles) {
			failures.put(file, "cannot be extracted");
			Archive archive = Archive.open(file);
			try {
				File outputFolder = output;

				if (outputFolder == null || !outputFolder.isAbsolute()) {
					outputFolder = new File(file.getParentFile(), outputFolder == null ? getName(file) : outputFolder.getPath()).getCanonicalFile();
				}

				log.info(format("Read archive [%s] and extract to [%s]", file.getName(), outputFolder));

				createFolders(outputFolder);
				FileMapper outputMapper = new FileMapper(outputFolder);

				List<FileInfo> outputMapping = new ArrayList<FileInfo>();
				for (FileInfo it : archive.listFiles()) {
					File outputPath = outputMapper.getOutputFile(it.toFile());
					outputMapping.add(new SimpleFileInfo(outputPath.getPath(), it.getLength()));
				}

				// print warning message if archive appears empty
				if (outputMapping.isEmpty()) {
					log.warning(format("[%s] contains [%s] files", file.getName(), outputMapping.size()));
				}

				Set<FileInfo> selection = new TreeSet<FileInfo>();
				for (FileInfo future : outputMapping) {
					if (filter == null || filter.accept(future.toFile())) {
						selection.add(future);
					}
				}

				// check if there is anything to extract at all
				if (selection.isEmpty()) {
					failures.remove(file);
					continue;
				}

				// apply the conflict action to each file so that existing files are only replaced if requested
				extractedFiles.addAll(ExtractOperation.extract(archive, outputMapper, filter == null || forceExtractAll ? outputMapping : selection, conflict, recycleBin));
				failures.remove(file);
			} finally {
				archive.close();
			}
		}

		return extractedFiles;
	}

}

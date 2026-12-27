package dev.davamu.filebotpro.ui.watch;

import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.MediaTypes.*;
import static dev.davamu.filebotpro.util.FileUtilities.*;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.regex.Pattern;

import dev.davamu.filebotpro.HistorySpooler;
import dev.davamu.filebotpro.Language;
import dev.davamu.filebotpro.RecycleBin;
import dev.davamu.filebotpro.RenameAction;
import dev.davamu.filebotpro.Settings;
import dev.davamu.filebotpro.StandardRenameAction;
import dev.davamu.filebotpro.cli.CmdlineOperations;
import dev.davamu.filebotpro.cli.FolderWatchService;
import dev.davamu.filebotpro.cli.Notifier;
import dev.davamu.filebotpro.cli.PostProcess;
import dev.davamu.filebotpro.cli.PostProcess.Feature;
import dev.davamu.filebotpro.format.ExpressionFileFilter;
import dev.davamu.filebotpro.format.ExpressionFileFormat;
import dev.davamu.filebotpro.media.Downloads;
import dev.davamu.filebotpro.media.SubtitleFolders;
import dev.davamu.filebotpro.platform.SystemNotification;
import dev.davamu.filebotpro.subtitle.SubtitleFormat;
import dev.davamu.filebotpro.subtitle.SubtitleNaming;
import dev.davamu.filebotpro.ui.NotificationHandler;
import dev.davamu.filebotpro.ui.i18n.Messages;
import dev.davamu.filebotpro.ui.rename.Preset;
import dev.davamu.filebotpro.ui.rename.RenamePanel;

/**
 * Watch the input folders of presets while the application is open: files that arrive are matched and renamed with their preset, one batch after the other, and
 * every batch is kept as a job with its log.
 */
public class WatchManager {

	/**
	 * Milliseconds without changes in a folder before its new files are processed (files that are still being copied keep changing)
	 */
	public static final String SETTLE_DELAY = "dev.davamu.filebotpro.watch.delay";

	/**
	 * Which files a system notification tells about: those that have not been renamed unless it is success, always or never
	 */
	public static final String NOTIFY = "dev.davamu.filebotpro.watch.notify";

	private static final int MAX_JOBS = 200;

	/**
	 * Match and rename the files with the preset
	 */
	public interface Processor {

		/**
		 * @param strict
		 *            only accept reliable matches
		 * @return the new files
		 */
		List<File> process(Preset preset, List<File> files, boolean strict) throws Exception;
	}

	private static WatchManager instance;

	public static synchronized WatchManager getInstance() {
		if (instance == null) {
			Settings settings = Settings.forPackage(WatchManager.class);
			instance = new WatchManager(Preset::getStoredPresets, settings.node("watched").asMap(), settings.node("mode").asMap(), WatchManager::rename, WatchManager::isRenamed, Long.getLong(SETTLE_DELAY, 10_000));

			// what a job logs goes into the job
			log.addHandler(new JobLogHandler());
		}
		return instance;
	}

	private final Supplier<Map<String, Preset>> presets;
	private final Map<String, String> watched;
	private final Map<String, String> modes;
	private final Processor processor;
	private final Function<RenameAction, Predicate<File>> renamed;
	private final long settleDelay;

	private final Map<String, FolderWatchService> services = new ConcurrentHashMap<String, FolderWatchService>();
	private final Map<String, File> folders = new ConcurrentHashMap<String, File>();

	// files that another program is still working on, by preset
	private final Map<String, Set<File>> incomplete = new ConcurrentHashMap<String, Set<File>>();
	private final List<WatchJob> jobs = new CopyOnWriteArrayList<WatchJob>();
	private final List<Runnable> listeners = new CopyOnWriteArrayList<Runnable>();

	// everything that jobs have written in this session, also without a rename history, and when it had last been modified: this is not input of a watched folder
	private final Map<File, Long> written = new ConcurrentHashMap<File, Long>();

	// where the user is told about jobs (another one in tests)
	Consumer<String> notification = SystemNotification::tell;

	private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
		Thread thread = new Thread(r, "WatchManager");
		thread.setDaemon(true);
		return thread;
	});

	private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
		Thread thread = new Thread(r, "WatchManager-timer");
		thread.setDaemon(true);
		return thread;
	});

	/**
	 * @param watched
	 *            names of the watched presets (kept between sessions)
	 * @param modes
	 *            match mode of each watched preset that is not Strict (kept between sessions)
	 * @param renamed
	 *            tells the files that have been renamed before with an action, also in earlier sessions
	 */
	public WatchManager(Supplier<Map<String, Preset>> presets, Map<String, String> watched, Map<String, String> modes, Processor processor, Function<RenameAction, Predicate<File>> renamed, long settleDelay) {
		this.presets = presets;
		this.watched = watched;
		this.modes = modes;
		this.processor = processor;
		this.renamed = renamed;
		this.settleDelay = settleDelay;
	}

	/**
	 * Presets that have an input folder, in the order of their names
	 */
	public List<Preset> getPresets() {
		List<Preset> list = new ArrayList<Preset>();
		presets.get().values().stream().filter(p -> p.getInputFolder() != null).sorted((a, b) -> a.getName().compareToIgnoreCase(b.getName())).forEach(list::add);
		return list;
	}

	public boolean isWatched(String preset) {
		return watched.containsKey(preset);
	}

	/**
	 * Nobody checks the new names of a watched folder before the files are renamed, so only reliable matches are accepted unless the user has chosen otherwise for
	 * the folder. The match mode of the preset is for the Rename panel, where the new names are shown first.
	 */
	public boolean isStrict(String preset) {
		return !RenamePanel.MATCH_MODE_OPPORTUNISTIC.equals(modes.get(preset));
	}

	public void setStrict(String preset, boolean strict) {
		if (strict) {
			modes.remove(preset);
		} else {
			modes.put(preset, RenamePanel.MATCH_MODE_OPPORTUNISTIC);
		}
		fireChanged();
	}

	public boolean isWatching() {
		return !services.isEmpty();
	}

	public List<WatchJob> getJobs() {
		return jobs;
	}

	public void addListener(Runnable listener) {
		listeners.add(listener);
	}

	public void removeListener(Runnable listener) {
		listeners.remove(listener);
	}

	private void fireChanged() {
		listeners.forEach(Runnable::run);
	}

	/**
	 * Watch the folders that were watched in the last session
	 */
	public synchronized void start() {
		for (String name : new ArrayList<String>(watched.keySet())) {
			Preset preset = presets.get().get(name);
			if (preset == null || preset.getInputFolder() == null) {
				// the preset is gone or has no folder anymore
				watched.remove(name);
				continue;
			}
			startWatching(preset);
		}
		for (String name : new ArrayList<String>(modes.keySet())) {
			if (!presets.get().containsKey(name)) {
				modes.remove(name);
			}
		}
		fireChanged();
	}

	public synchronized void stop() {
		new ArrayList<String>(services.keySet()).forEach(this::stopWatching);
		fireChanged();
	}

	public synchronized void setWatched(String name, boolean enabled) {
		Preset preset = presets.get().get(name);

		if (enabled && preset != null && preset.getInputFolder() != null) {
			watched.put(name, "true");
			startWatching(preset);
		} else {
			watched.remove(name);
			stopWatching(name);
		}
		fireChanged();
	}

	/**
	 * A preset that has been edited: its folder may be another one, and it is still watched if it has another name
	 */
	public synchronized void update(String from, String to) {
		boolean enabled = isWatched(from);
		String mode = modes.get(from);
		File folder = folders.get(from);
		Preset preset = presets.get().get(to);

		// nothing changes for the folder: each batch of files takes the preset as it is then
		if (enabled && from.equals(to) && preset != null && folder != null && folder.equals(preset.getInputFolder())) {
			fireChanged();
			return;
		}

		// files that have just arrived
		List<File> pending = new ArrayList<File>(incomplete.getOrDefault(from, Set.of()));
		if (services.containsKey(from)) {
			pending.addAll(services.get(from).getPendingFiles());
		}

		if (!from.equals(to)) {
			forget(from);
			if (mode != null) {
				modes.put(to, mode);
			}
		}
		if (enabled) {
			setWatched(to, true);
			if (folder != null && folder.equals(folders.get(to))) {
				services.get(to).addPendingFiles(pending);
			}
		}
	}

	/**
	 * A preset that has been deleted: another one with the same name is not watched because of it
	 */
	public synchronized void forget(String name) {
		watched.remove(name);
		modes.remove(name);
		stopWatching(name);
		fireChanged();
	}

	private void startWatching(Preset preset) {
		String name = preset.getName();
		File folder = preset.getInputFolder();

		stopWatching(name);

		if (!folder.isDirectory()) {
			log.warning(String.format("Watch folder not found: %s", folder));
			return;
		}

		FolderWatchService service = new FolderWatchService(true) {

			@Override
			public void processCommitSet(File[] files, File dir) {
				// the preset may have been edited since
				Preset current = presets.get().get(name);
				if (current != null) {
					submit(current, select(current, List.of(files)));
				}
			}
		};

		try {
			service.setCommitPerFolder(false);
			service.setCommitDelay(settleDelay);
			service.watchFolder(folder);
			services.put(name, service);
			folders.put(name, folder);
		} catch (Exception e) {
			log.log(Level.WARNING, e, () -> String.format("Failed to watch %s: %s", folder, e.getMessage()));
		}
	}

	private void stopWatching(String name) {
		folders.remove(name);
		incomplete.remove(name);
		FolderWatchService service = services.remove(name);
		if (service != null) {
			try {
				service.close();
			} catch (Exception e) {
				debug.log(Level.WARNING, e, e::toString);
			}
		}
	}

	/**
	 * Process the files that are in the folder of the preset now, except for the ones that have been renamed already: with a format that is relative to the
	 * folder of the file, they would end up in one more folder each time
	 */
	public WatchJob runNow(String name) {
		Preset preset = presets.get().get(name);
		if (preset == null || preset.getInputFolder() == null) {
			return null;
		}

		List<File> files = new ArrayList<File>(preset.selectFiles());
		files.removeAll(written.keySet());
		files.removeIf(f -> Downloads.isTemporary(f) || Downloads.isIncomplete(f));
		files.removeIf(renamed.apply(preset.getRenameAction()));
		return submit(preset, files);
	}

	static Predicate<File> isRenamed(RenameAction action) {
		try {
			return HistorySpooler.getInstance().isRenamed(action);
		} catch (Exception e) {
			debug.log(Level.WARNING, e, e::toString);
			return f -> false;
		}
	}

	/**
	 * The new files that the preset takes: not the files that jobs have written, and only the files that the preset includes
	 */
	List<File> select(Preset preset, Collection<File> files) {
		ExpressionFileFilter filter = preset.getIncludeFilter();

		List<File> selection = new ArrayList<File>();
		for (File file : files) {
			if (file.isFile() && !Downloads.isTemporary(file) && !isWritten(file) && !RecycleBin.isRecycled(file) && (filter == null || filter.accept(file))) {
				if (Downloads.isIncomplete(file)) {
					await(preset.getName(), file);
				} else {
					selection.add(file);
				}
			}
		}
		return preset.sortFiles(selection);
	}

	/**
	 * Nothing happens to the file itself when the other program is done with it, so it is looked at from time to time
	 */
	private void await(String name, File file) {
		incomplete.computeIfAbsent(name, k -> ConcurrentHashMap.newKeySet()).add(file);
		timer.schedule(() -> {
			FolderWatchService service = services.get(name);
			Set<File> files = incomplete.getOrDefault(name, Set.of());
			if (service != null && files.remove(file) && file.isFile()) {
				service.addPendingFiles(List.of(file));
			}
		}, Math.max(settleDelay, 1000), TimeUnit.MILLISECONDS);
	}

	private boolean isWritten(File file) {
		// another file with the same name is new
		return Objects.equals(written.get(file), file.lastModified());
	}

	private WatchJob submit(Preset preset, List<File> files) {
		if (files.isEmpty()) {
			return null;
		}

		WatchJob job = new WatchJob(preset.getName(), preset.getInputFolder(), files);
		jobs.add(0, job);
		while (jobs.size() > MAX_JOBS) {
			jobs.remove(jobs.size() - 1);
		}
		fireChanged();

		executor.submit(() -> run(preset, job));
		return job;
	}

	private void run(Preset preset, WatchJob job) {
		// files of an earlier job, which was still running when they were noticed
		if (job.getFiles().removeIf(this::isWritten) && job.getFiles().isEmpty()) {
			jobs.remove(job);
			fireChanged();
			return;
		}

		job.start();
		fireChanged();

		JobLogHandler.CURRENT.set(job);
		try {
			// jobs run in the background: no message windows
			List<File> results = NotificationHandler.muted(() -> processor.process(preset, job.getFiles(), isStrict(preset.getName())));
			results.forEach(f -> written.put(f, f.lastModified()));
			job.done(results.size());
		} catch (Throwable e) {
			String error = e.getMessage() != null ? e.getMessage() : e.toString();
			job.failed(error);
			if (job.getNotRenamed().isEmpty()) {
				// e.g. the drive of the output folder is not connected
				Map<File, String> failures = new LinkedHashMap<File, String>();
				job.getFiles().forEach(f -> failures.put(f, error));
				job.setNotRenamed(failures);
			}
			debug.log(Level.WARNING, e, e::toString);
		} finally {
			JobLogHandler.CURRENT.remove();
			job.getCreatedFiles().forEach(f -> written.put(f, f.lastModified()));
		}
		fireChanged();

		// both tell about a file only once
		Map<File, String> news = Notifier.getNews(job.getNotRenamed());
		if (news.size() > 0 && preset.getPostProcessFeatures().contains(Feature.notify)) {
			try {
				NotificationHandler.muted(() -> Notifier.sendFailures(Map.of(), job.getNotRenamed()));
			} catch (Exception e) {
				debug.log(Level.WARNING, e, e::toString);
			}
		}

		String message = getMessage(job, news, System.getProperty(NOTIFY, "failure"));
		if (message != null) {
			notification.accept(preset.getName() + ": " + message);
		}
	}

	/**
	 * @param failures
	 *            files that have not been renamed, and that the user does not know about yet
	 * @return what the user is told about the job, or null for nothing
	 */
	private static String getMessage(WatchJob job, Map<File, String> failures, String notify) {
		List<String> messages = new ArrayList<String>(2);
		if (job.getProcessed() > 0 && (notify.equals("success") || notify.equals("always"))) {
			messages.add(Messages.tr(job.getProcessed() == 1 ? "1 file renamed" : job.getProcessed() + " files renamed"));
		}
		if (notify.equals("failure") || notify.equals("always")) {
			// once for each file, which may be tried again
			Notifier.setTold(job.getNotRenamed());

			if (failures.size() == 1) {
				failures.forEach((file, reason) -> messages.add(Messages.tr(String.format("%s has not been renamed (%s)", file.getName(), reason))));
			} else if (failures.size() > 1) {
				messages.add(Messages.tr(String.format("%d files have not been renamed", failures.size())));
			}
		}
		return messages.isEmpty() ? null : String.join(", ", messages);
	}

	/**
	 * The same steps as the command line takes: match the files, format the new names, rename, write the history and store the matches
	 */
	static List<File> rename(Preset preset, List<File> files, boolean strict) throws Exception {
		ExpressionFileFormat format = preset.getFormat();
		if (format == null) {
			throw new IllegalStateException("The preset has no format");
		}

		// nobody is watching: the folder of a drive that is not connected is not created
		File outputFolder = preset.getOutputFolder();
		if (outputFolder != null && !outputFolder.isDirectory()) {
			throw new IllegalStateException("Folder not found: " + outputFolder);
		}

		Locale locale = preset.getLanguage() == null ? Locale.ENGLISH : preset.getLanguage().getLocale();

		CmdlineOperations operations = new CmdlineOperations();
		try {
			List<File> results = renameEach(files, operations, batch -> operations.rename(batch, preset.getDatasource(), null, preset.getSortOrder(), locale, null, null, strict, format, outputFolder, preset.getRenameAction(), preset.getConflictAction(), null));
			if (results.size() > 0 && preset.getRenameAction() != StandardRenameAction.TEST) {
				postProcess(preset, results, operations, strict);
			}
			return results;
		} finally {
			WatchJob job = JobLogHandler.CURRENT.get();
			if (job != null && preset.getRenameAction() != StandardRenameAction.TEST) {
				job.setNotRenamed(operations.getNotRenamed(files));
			}
		}
	}

	private interface Batch {

		List<File> rename(List<File> files) throws Exception;
	}

	// attempts in a row that fail for the same reason, e.g. because there is no connection
	private static final int MAX_FAILURES = 3;

	/**
	 * One file that fails does not keep the others from being renamed, e.g. because another program is still using it
	 *
	 * @return the new files, also those that have been renamed before one of them failed
	 */
	private static List<File> renameEach(List<File> files, CmdlineOperations operations, Batch batch) throws Exception {
		try {
			return batch.rename(files);
		} catch (Exception e) {
			// what is not in the report has not been tried yet
			Set<File> reported = new HashSet<File>();
			operations.getReport().forEach(it -> reported.add(new File(String.valueOf(it.get("from")))));

			// subtitles in a Subs folder go together with their video
			Map<File, List<File>> groups = new LinkedHashMap<File, List<File>>();
			for (File file : files) {
				if (!reported.contains(file) && file.exists()) {
					File video = SubtitleFolders.getVideo(file);
					groups.computeIfAbsent(video == null ? file : video, k -> new ArrayList<File>()).add(file);
				}
			}

			int failures = 0;
			for (List<File> group : groups.values()) {
				if (group.size() == files.size() || failures == MAX_FAILURES) {
					break;
				}
				try {
					batch.rename(group);
					failures = 0;
				} catch (Exception again) {
					failures = Objects.equals(again.getMessage(), e.getMessage()) ? failures + 1 : 0;
				}
			}

			List<File> results = new ArrayList<File>();
			for (Map<String, Object> it : operations.getReport()) {
				if (CmdlineOperations.PROCESSED.equals(it.get("status"))) {
					results.add(new File(String.valueOf(it.get("to"))));
				}
			}
			if (results.isEmpty()) {
				throw e;
			}
			return results;
		}
	}

	/**
	 * Artwork, NFO files, subtitles, ... as in the Rename panel, but as the preset says
	 */
	private static void postProcess(Preset preset, List<File> files, CmdlineOperations operations, boolean strict) {
		Set<Feature> features = preset.getPostProcessFeatures();
		List<Language> languages = preset.getSubtitleLanguages();
		if (features.isEmpty() && languages.isEmpty()) {
			return;
		}

		// what is written into a watched folder must not be taken for a download
		Set<File> before = listCompanionFiles(files);
		Set<File> extras = new HashSet<File>();
		try {
			if (features.contains(Feature.extras)) {
				Map<File, File> videos = new LinkedHashMap<File, File>();
				for (Map<String, Object> it : operations.getReport()) {
					if (CmdlineOperations.PROCESSED.equals(it.get("status"))) {
						videos.put(new File(String.valueOf(it.get("from"))), new File(String.valueOf(it.get("to"))));
					}
				}
				extras.addAll(PostProcess.importExtras(videos, preset.getRenameAction()).values());
			}

			PostProcess.apply(files, features);

			// after subtitles inside mkv files have been saved, so that only missing ones are downloaded
			List<File> videos = files.stream().filter(VIDEO_FILES::accept).toList();
			for (Language language : videos.isEmpty() ? List.<Language> of() : languages) {
				operations.getMissingSubtitles(videos, null, language, features.contains(Feature.srt) ? SubtitleFormat.SubRip : null, null, SubtitleNaming.MATCH_VIDEO_ADD_LANGUAGE_TAG, strict);
			}
		} catch (Exception e) {
			// the files have been renamed anyway
			log.log(Level.WARNING, e, cause(e));
		} finally {
			WatchJob job = JobLogHandler.CURRENT.get();
			if (job != null) {
				Set<File> created = listCompanionFiles(files);
				created.removeAll(before);
				created.removeIf(f -> !isCompanionFile(f, files));
				created.addAll(extras);
				job.setCreatedFiles(created);
			}
		}
	}

	/**
	 * Files next to the given ones and in the folder above them, e.g. the poster of a series, but no videos and no music
	 */
	private static Set<File> listCompanionFiles(List<File> files) {
		Set<File> folders = new HashSet<File>();
		for (File file : files) {
			File folder = file.getParentFile();
			folders.add(folder);
			if (folder.getParentFile() != null) {
				folders.add(folder.getParentFile());
			}
		}

		Set<File> companions = new HashSet<File>();
		for (File folder : folders) {
			companions.addAll(getChildren(folder, f -> f.isFile() && !VIDEO_FILES.accept(f) && !AUDIO_FILES.accept(f)));
		}
		return companions;
	}

	// what fn:artwork, fn:nfo and the other features write next to the files, by name
	private static final Pattern ARTWORK = Pattern.compile("(poster|folder|cover|backdrop|fanart|banner|series|season|seasonwide|landscape|clearart|logo|disc)[.](jpg|png)|(tvshow|movie)[.]nfo", Pattern.CASE_INSENSITIVE);

	/**
	 * Another program may have written the file in the meantime
	 */
	static boolean isCompanionFile(File file, List<File> files) {
		return ARTWORK.matcher(file.getName()).matches() || files.stream().anyMatch(f -> f.getParentFile().equals(file.getParentFile()) && file.getName().startsWith(getNameWithoutExtension(f.getName()) + "."));
	}

	private static class JobLogHandler extends Handler {

		static final ThreadLocal<WatchJob> CURRENT = new ThreadLocal<WatchJob>();

		@Override
		public void publish(LogRecord record) {
			WatchJob job = CURRENT.get();
			if (job != null && record.getMessage() != null && record.getLevel().intValue() >= Level.INFO.intValue()) {
				job.log(record.getMessage());
			}
		}

		@Override
		public void flush() {
		}

		@Override
		public void close() {
		}
	}

}

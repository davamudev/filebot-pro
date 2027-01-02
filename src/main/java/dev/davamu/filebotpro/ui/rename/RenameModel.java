package dev.davamu.filebotpro.ui.rename;

import static java.util.Arrays.*;
import static java.util.Collections.*;
import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.Settings.*;
import static dev.davamu.filebotpro.util.ExceptionUtilities.*;
import static dev.davamu.filebotpro.util.FileUtilities.*;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;

import javax.swing.SwingWorker;
import javax.swing.SwingWorker.StateValue;

import ca.odell.glazedlists.EventList;
import ca.odell.glazedlists.TransformedList;
import ca.odell.glazedlists.event.ListEvent;
import dev.davamu.filebotpro.RememberedChoices.Choice;
import dev.davamu.filebotpro.cli.CmdlineOperations;
import dev.davamu.filebotpro.format.MatchContext;
import dev.davamu.filebotpro.format.SubtitleNames;
import dev.davamu.filebotpro.media.ExistingFolders;
import dev.davamu.filebotpro.media.MovieNameCheck;
import dev.davamu.filebotpro.media.SubtitleFolders;
import dev.davamu.filebotpro.similarity.EpisodeMetrics;
import dev.davamu.filebotpro.similarity.Match;
import dev.davamu.filebotpro.util.ui.SwingUI;
import dev.davamu.filebotpro.web.AudioTrack;
import dev.davamu.filebotpro.web.Episode;
import dev.davamu.filebotpro.web.Movie;

public class RenameModel extends MatchModel<Object, File> {

	/** start option: false to never tell the user to check a movie */
	public static final String MOVIE_WARNINGS = "dev.davamu.filebotpro.ui.rename.movieWarnings";

	private final FormattedFutureEventList names = new FormattedFutureEventList(this.values());

	private final Map<Object, MatchFormatter> formatters = new LinkedHashMap<Object, MatchFormatter>();

	private final MatchFormatter defaultFormatter = new MatchFormatter() {

		@Override
		public boolean canFormat(Match<?, ?> match) {
			return true;
		}

		@Override
		public String preview(Match<?, ?> match) {
			return replacePathSeparators(String.valueOf(match.getValue())).trim(); // clean up path separators like / or \
		}

		@Override
		public String format(Match<?, ?> match, boolean extension, Map<?, ?> context) {
			return preview(match);
		}
	};

	private boolean preserveExtension = true;

	// folder for new names that are not a full path, or null if files stay in their media folder
	private File outputFolder = null;

	// matches that the user has picked by hand
	private final Set<Match<Object, File>> confirmed = new HashSet<Match<Object, File>>();

	// matches that the user has picked for the same name at an earlier time
	private final Map<Match<Object, File>, Choice> remembered = new HashMap<Match<Object, File>, Choice>();

	// names that the user has typed, by the object of the match, so that they go along when it is moved to another row
	private final Map<Object, MatchFormatter> editedNames = new IdentityHashMap<Object, MatchFormatter>();

	/**
	 * Give a file the name that the user has typed. The file keeps its match, e.g. for artwork and NFO files.
	 */
	public void setName(int index, String name) {
		Match<Object, File> match = getMatch(index);
		File file = match.getCandidate();

		// the name may have been typed with or without the extension
		String extension = getExtension(file);
		if (extension != null && name.toLowerCase().endsWith('.' + extension.toLowerCase())) {
			name = name.substring(0, name.length() - extension.length() - 1);
		}

		// files may share the object of their match, e.g. a video and its subtitles
		Object value = copy(match.getValue());
		if (value == null) {
			// there is nothing to keep
			matches().set(index, new Match<Object, File>(extension == null ? name : name + '.' + extension, file));
			return;
		}

		Match<Object, File> edited = new Match<Object, File>(value, file);
		if (confirmed.contains(match)) {
			confirmed.add(edited);
		}
		if (remembered.containsKey(match)) {
			remembered.put(edited, remembered.get(match));
		}
		editedNames.put(value, new EditedNameFormatter(name));
		matches().set(index, edited);
	}

	private static Object copy(Object value) {
		if (value instanceof Episode) {
			return ((Episode) value).clone();
		}
		if (value instanceof Movie) {
			return ((Movie) value).clone();
		}
		if (value instanceof AudioTrack) {
			return ((AudioTrack) value).clone();
		}
		if (value instanceof File) {
			return new File(((File) value).getPath());
		}
		return null;
	}

	/**
	 * Never tell the user to check this match
	 */
	public void confirm(Match<Object, File> match) {
		confirmed.add(match);
		remembered.remove(match);
	}

	/**
	 * @param choice
	 *            what the match comes from, or null
	 */
	public void setRemembered(Match<Object, File> match, Choice choice) {
		if (choice == null) {
			remembered.remove(match);
		} else {
			remembered.put(match, choice);
		}
	}

	public Choice getRemembered(int index) {
		return hasComplement(index) ? remembered.get(getMatch(index)) : null;
	}

	/**
	 * The matches of this choice stay, and are like any other match from now on
	 */
	public void forget(Choice choice) {
		remembered.values().removeIf(choice::equals);
	}

	/**
	 * Give a file the match that the user has picked by hand. A file without a match moves up to the ones that have one.
	 *
	 * @return the row of the file, or -1 if it is not in the list any more
	 */
	public int choose(File file, Object value) {
		int index = files().indexOf(file);
		if (index < 0) {
			return -1;
		}

		int row = Math.min(index, values().size());
		Match<Object, File> match = new Match<Object, File>(value, file);
		if (row < index) {
			// both rows change, because the lists do not support a match that is added in the middle
			Match<Object, File> other = getMatch(row);
			matches().set(row, match);
			matches().set(index, other);
		} else {
			matches().set(row, match);
		}
		confirm(match);
		return row;
	}

	/**
	 * How well the file fits its match: 1 for a good match (or if it is not known yet), less for a match that should be checked
	 */
	public float getMatchProbability(int index) {
		return hasComplement(index) && index < names.size() && !confirmed.contains(getMatch(index)) ? names.get(index).probability : 1;
	}

	private static float getMatchProbability(Match<Object, File> match) {
		if (match.getValue() == null || match.getCandidate() == null) {
			return 1; // assume match is ok
		}

		try {
			// subtitles in a Subs folder have the match of their video
			File video = SubtitleFolders.getVideo(match.getCandidate(), match.getValue());
			if (video != null) {
				return getMatchProbability(new Match<Object, File>(match.getValue(), video));
			}

			if (match.getValue() instanceof Movie) {
				return !"false".equals(System.getProperty(MOVIE_WARNINGS)) && MovieNameCheck.isDoubtful((Movie) match.getValue(), match.getCandidate()) ? 0.5f : 1;
			}

			// check match probability by running a few metrics, such as checking if episode numbers / file size / etc match
			EpisodeMetrics metrics = new EpisodeMetrics();

			if (match.getValue() instanceof Episode) {
				float f = metrics.verification().getSimilarity(match.getValue(), match.getCandidate());
				return (f + 1) / 2; // normalize -1..1 to 0..1
			}

			float f = metrics.sanity().getSimilarity(match.getValue(), match.getCandidate());
			if (f != 0) {
				return (Math.max(f, 0)); // normalize -1..1 and boost by 0.25 (because file <-> file matches are not necessarily about Episodes)
			}
		} catch (Exception e) {
			debug.log(Level.WARNING, e, e::toString);
		}

		return 1; // assume match is OK
	}

	public EventList<FormattedFuture> names() {
		return names;
	}

	public EventList<File> files() {
		return candidates();
	}

	public boolean preserveExtension() {
		return preserveExtension;
	}

	public void setPreserveExtension(boolean preserveExtension) {
		this.preserveExtension = preserveExtension;

		// update formatted names
		names.refresh();
	}

	public File getOutputFolder() {
		return outputFolder;
	}

	public void setOutputFolder(File outputFolder) {
		if (!Objects.equals(this.outputFolder, outputFolder)) {
			this.outputFolder = outputFolder;

			// update formatted names
			names.refresh();
		}
	}

	public Map<File, File> getRenameMap() {
		Map<File, File> map = new LinkedHashMap<File, File>();
		Map<File, Object> matches = new HashMap<File, Object>();

		for (int i = 0; i < names.size(); i++) {
			if (hasComplement(i)) {
				// make sure we're dealing with regular File objects form here on out
				File source = new File(files().get(i).getPath());

				FormattedFuture task = names.get(i);
				StringBuilder destination = new StringBuilder();

				// append formatted name, throw exception if not ready
				try {
					destination.append(task.get(0, TimeUnit.SECONDS));
				} catch (ExecutionException e) {
					throw new IllegalStateException(String.format("\"%s\" could not be formatted: %s.", task.preview(), e.getCause().getMessage()));
				} catch (TimeoutException e) {
					throw new IllegalStateException(String.format("\"%s\" has not been formatted yet. Applying custom formats may take a while.", task.preview()));
				} catch (InterruptedException e) {
					throw new RuntimeException(e);
				}

				// append extension, if desired
				if (preserveExtension) {
					String extension = getExtension(source);
					if (extension != null) {
						destination.append('.').append(extension.toLowerCase());
					}
				}

				// next to the video, and not in the Subs folder
				File target = new File(destination.toString());
				File video = SubtitleFolders.getVideo(source, task.getMatch().getValue());
				if (video != null) {
					target = resolve(video, target);
				}

				// insert mapping
				if (map.put(source, target) != null) {
					throw new IllegalStateException("Duplicate source file: " + source.getName());
				}
				matches.put(source, task.getMatch().getValue());
			}
		}

		SubtitleNames.setNumbers(map, matches::get);
		return map;
	}

	public void useFormatter(Object key, MatchFormatter formatter) {
		if (formatter != null) {
			formatters.put(key, formatter);
		} else {
			formatters.remove(key);
		}

		// reformat matches
		names.refresh();
	}

	private MatchFormatter getFormatter(Match<Object, File> match) {
		MatchFormatter editedName = editedNames.get(match.getValue());
		if (editedName != null) {
			return editedName;
		}

		for (MatchFormatter formatter : formatters.values()) {
			if (formatter.canFormat(match)) {
				return formatter;
			}
		}

		return defaultFormatter;
	}

	public Map<File, Object> getMatchContext(Match<Object, File> match) {
		// incomplete matches have no context
		if (match.getValue() == null || match.getCandidate() == null) {
			return emptyMap();
		}

		// the matches at the time when the name is formatted
		return MatchContext.of(this::getContext);
	}

	// goes up when a file or a match changes
	private final AtomicInteger revision = new AtomicInteger();

	private record Context(int revision, MatchContext matches) {
	}

	private volatile Context currentContext;

	{
		values().addListEventListener(evt -> revision.incrementAndGet());
		candidates().addListEventListener(evt -> revision.incrementAndGet());
	}

	private MatchContext getContext() {
		int current = revision.get();
		Context context = currentContext;
		if (context == null || context.revision != current) {
			Map<File, Object> map = new LinkedHashMap<File, Object>();
			for (Match<Object, File> it : matches()) {
				if (it.getValue() != null && it.getCandidate() != null) {
					map.putIfAbsent(it.getCandidate(), it.getValue());
				}
			}
			context = new Context(current, new MatchContext(map));
			currentContext = context;
		}
		return context.matches;
	}

	private class FormattedFutureEventList extends TransformedList<Object, FormattedFuture> {

		private final List<FormattedFuture> futures = new ArrayList<FormattedFuture>();

		private final Executor backgroundFormatter = Executors.newFixedThreadPool(getPreferredParallelism(), r -> {
			Thread thread = new Thread(r, "RenameModel-formatter");
			thread.setDaemon(true);
			return thread;
		});

		public FormattedFutureEventList(EventList<Object> source) {
			super(source);
			this.source.addListEventListener(this);
		}

		@Override
		public FormattedFuture get(int index) {
			return futures.get(index);
		}

		@Override
		protected boolean isWritable() {
			// can't write to source directly
			return false;
		}

		@Override
		public void add(int index, FormattedFuture value) {
			source.add(index, value.getMatch().getValue());
		}

		@Override
		public FormattedFuture set(int index, FormattedFuture value) {
			FormattedFuture obsolete = get(index);

			source.set(index, value.getMatch().getValue());

			return obsolete;
		}

		@Override
		public FormattedFuture remove(int index) {
			FormattedFuture obsolete = get(index);

			source.remove(index);

			return obsolete;
		}

		@Override
		public void listChanged(ListEvent<Object> listChanges) {
			revision.incrementAndGet();
			updates.beginEvent(true);

			while (listChanges.next()) {
				int index = listChanges.getIndex();
				int type = listChanges.getType();

				if (type == ListEvent.INSERT || type == ListEvent.UPDATE) {
					Match<Object, File> match = getMatch(index);

					// create new future
					FormattedFuture future = new FormattedFuture(match, !preserveExtension, getFormatter(match), getMatchContext(match), outputFolder);

					// update data
					if (type == ListEvent.INSERT) {
						futures.add(index, future);
						updates.elementInserted(index, future);
					} else if (type == ListEvent.UPDATE) {
						// set new future, dispose old future
						FormattedFuture obsolete = futures.set(index, future);

						cancel(obsolete);

						// Don't update view immediately, to avoid irritating flickering,
						// caused by a rapid succession of change events.
						// The worker may only need a couple of milliseconds to complete,
						// so the view will be notified of the change soon enough.
						SwingUI.invokeLater(50, new Runnable() {

							@Override
							public void run() {
								// task has not been started, no change events have been sent as of yet,
								// fire change event now
								if (future.getState() == StateValue.PENDING) {
									future.firePropertyChange("state", null, StateValue.PENDING);
								}
							}
						});
					}

					// observe and enqueue worker task
					submit(future);
				} else if (type == ListEvent.DELETE) {
					// remove future from data and formatter queue
					FormattedFuture obsolete = futures.remove(index);
					cancel(obsolete);
					updates.elementDeleted(index, obsolete);
				}
			}

			updates.commitEvent();
		}

		public void refresh() {
			updates.beginEvent(true);

			for (int i = 0; i < size(); i++) {
				FormattedFuture obsolete = futures.get(i);
				Match<Object, File> match = obsolete.getMatch();
				FormattedFuture future = new FormattedFuture(match, !preserveExtension, getFormatter(match), getMatchContext(match), outputFolder);
				future.probability = obsolete.probability;

				// replace and cancel old future
				cancel(futures.set(i, future));

				// submit new future
				submit(future);

				updates.elementUpdated(i, obsolete, future);
			}

			updates.commitEvent();
		}

		private void submit(FormattedFuture future) {
			// observe and enqueue worker task
			future.addPropertyChangeListener(futureListener);
			backgroundFormatter.execute(future);
		}

		private void cancel(FormattedFuture future) {
			// remove listener and cancel worker task
			future.removePropertyChangeListener(futureListener);
			future.cancel(true);
		}

		private final PropertyChangeListener futureListener = new PropertyChangeListener() {

			@Override
			public void propertyChange(PropertyChangeEvent evt) {
				int index = futures.indexOf(evt.getSource());

				// sanity check
				if (index >= 0 && index < size()) {
					FormattedFuture future = (FormattedFuture) evt.getSource();

					updates.beginEvent(true);
					updates.elementUpdated(index, future, future);
					updates.commitEvent();
				}
			}
		};
	}

	public static class FormattedFuture extends SwingWorker<String, Void> {

		private final Match<Object, File> match;
		private final boolean extension;
		private final Map<File, Object> context;
		private final File outputFolder;

		private final MatchFormatter formatter;

		private volatile float probability = 1;

		private FormattedFuture(Match<Object, File> match, boolean extension, MatchFormatter formatter, Map<File, Object> context, File outputFolder) {
			this.match = match;
			this.extension = extension;
			this.formatter = formatter;
			this.context = context;
			this.outputFolder = outputFolder;
		}

		public boolean isComplexFormat() {
			return formatter instanceof ExpressionFormatter;
		}

		public Match<Object, File> getMatch() {
			return match;
		}

		public String preview() {
			return formatter.preview(match).trim();
		}

		@Override
		protected String doInBackground() throws Exception {
			probability = getMatchProbability(match);
			String name = formatter.format(match, extension, context, outputFolder).trim();
			if (formatter instanceof EditedNameFormatter) {
				return resolvePath(name); // as it has been typed, without another folder or language
			}
			return resolve(SubtitleNames.addTags(match.getCandidate(), match.getValue(), name, context, outputFolder, other -> {
				return MatchContext.getName(context, other, asList(formatter, extension, outputFolder), it -> formatter.format(new Match<Object, File>(match.getValue(), it), extension, context, outputFolder).trim());
			}));
		}

		private volatile boolean existingFolder = false;

		/**
		 * @return true if the format has another name for the folder that the series already has
		 */
		public boolean isExistingFolder() {
			return existingFolder;
		}

		private String resolve(String name) {
			String path = resolvePath(name);
			if (match.getCandidate() == null || !ExistingFolders.isEnabled(true)) {
				return path;
			}

			File source = match.getCandidate(), video = SubtitleFolders.getVideo(source, match.getValue());
			String existing = ExistingFolders.find(match.getValue(), video != null ? video : source, new File(path), context.keySet()).getPath();
			if (existing.equals(new File(path).getPath())) {
				return path;
			}
			existingFolder = true;
			return existing;
		}

		private String resolvePath(String name) {
			File file = new File(name);
			if (outputFolder == null || file.isAbsolute()) {
				return name;
			}

			// characters that are not allowed are replaced before renaming
			boolean invalid = isInvalidFilePath(file) && !isUnixFS();
			File path = CmdlineOperations.resolveOutputFolder(match.getCandidate(), invalid ? validateFilePath(file) : file, outputFolder);
			return invalid ? new File(outputFolder, name).getPath() : path.getPath();
		}

		@Override
		public String toString() {
			if (isDone()) {
				try {
					return get(0, TimeUnit.SECONDS);
				} catch (Throwable t) {
					// find the original exception
					if (t.getCause() != null && t instanceof ExecutionException) {
						t = t.getCause();
					}
					return String.format("[%s] %s", getMessage(t), preview());
				}
			}

			// use preview if we are not ready yet
			return preview();
		}
	}

}

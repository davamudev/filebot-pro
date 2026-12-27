package dev.davamu.filebotpro.ui.watch;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * One run of a preset on the files that have arrived in its folder
 */
public class WatchJob {

	public enum Status {
		QUEUED, RUNNING, DONE, NOTHING, FAILED
	}

	private final String preset;
	private final File folder;
	private final List<File> files;
	private final long time = System.currentTimeMillis();

	private final List<String> log = new ArrayList<String>();

	private volatile Status status = Status.QUEUED;
	private volatile int processed = 0;
	private volatile String error;
	private volatile Map<File, String> notRenamed = Map.of();
	private volatile Set<File> createdFiles = Set.of();

	public WatchJob(String preset, File folder, List<File> files) {
		this.preset = preset;
		this.folder = folder;
		this.files = new CopyOnWriteArrayList<File>(files);
	}

	public String getPreset() {
		return preset;
	}

	public File getFolder() {
		return folder;
	}

	public List<File> getFiles() {
		return files;
	}

	public long getTime() {
		return time;
	}

	public Status getStatus() {
		return status;
	}

	public int getProcessed() {
		return processed;
	}

	/**
	 * Files that have not been renamed, and why
	 */
	public Map<File, String> getNotRenamed() {
		return notRenamed;
	}

	void setNotRenamed(Map<File, String> notRenamed) {
		this.notRenamed = notRenamed;
	}

	/**
	 * Artwork, NFO files, subtitles, ... that have been written after renaming
	 */
	Set<File> getCreatedFiles() {
		return createdFiles;
	}

	void setCreatedFiles(Set<File> createdFiles) {
		this.createdFiles = createdFiles;
	}

	void start() {
		status = Status.RUNNING;
	}

	void done(int processed) {
		this.processed = processed;
		this.status = processed > 0 ? Status.DONE : Status.NOTHING;
	}

	void failed(String error) {
		this.error = error;
		this.status = Status.FAILED;
		log(error);
	}

	void log(String message) {
		synchronized (log) {
			log.add(message);
		}
	}

	public String getLog() {
		synchronized (log) {
			return String.join("\n", log);
		}
	}

	/**
	 * What happened, in a few words
	 */
	public String getResult() {
		switch (status) {
		case QUEUED:
			return "Waiting";
		case RUNNING:
			return "Running…";
		case DONE:
			String done = processed == 1 ? "1 file done" : processed + " files done";
			return notRenamed.isEmpty() ? done : done + ", " + notRenamed.size() + " not renamed";
		case NOTHING:
			return notRenamed.isEmpty() ? "Nothing to do" : notRenamed.size() == 1 ? "1 file not renamed" : notRenamed.size() + " files not renamed";
		default:
			return error == null ? "Failed" : "Failed: " + error;
		}
	}

}

#!/usr/bin/env filebot-pro -script
// Modified for FileBot Pro on 2026-12-26, licensed under the GPL-3.0, see README.md

import dev.davamu.filebotpro.cli.PostProcess


// --output folder must be a valid folder
outputFolder = _args.absoluteOutputFolder

if (outputFolder == null || !outputFolder.isDirectory() || !outputFolder.canWrite()) {
	die "Invalid usage: output folder must exist and must be a writable directory: $outputFolder"
}


// --def poll=60 scans the folders every 60 seconds instead of waiting for file system events (network shares such as SMB or NFS mounts do not send events)
poll = tryQuietly{ poll as int }

// --def settle=30 waits until a file has not changed for 30 seconds
settle = (tryQuietly{ settle as int } ?: 5) * 1000L

// --def existing=n leaves the files alone that are in a folder when the watcher starts
existing = tryQuietly{ existing.toBoolean() }

// --def ignore=pattern skips files by their path
ignore = tryQuietly{ ignore }

if (ignore && !tryQuietly{ java.util.regex.Pattern.compile(ignore) }) {
	die "Invalid usage: --def ignore=$ignore is not a regular expression"
}


folders = args.collect{ it.absoluteFile }.unique()

if (!folders || folders.any{ it.isFile() } || (!poll && !folders.any{ it.isDirectory() })) {
	die "Invalid usage: folders to watch must exist: $folders"
}

// the names of subtitles such as Subs/2_English.srt only tell something together with their video, unless each file is renamed on its own
needsVideo = !(_args.db =~ /(?i)^(file|xattr|exif|id3)$/)

outputInside = folders.any{ it.canonicalFile != outputFolder && outputFolder.toPath().startsWith(it.canonicalFile.toPath()) }

lock = new Object()
watchService = null

// folders that are there, folders that are not, and folders that have been there at some time
watched = [] as Set
missing = [] as Set
started = [] as Set

// file: when it had last been modified when it was processed
processed = [:] as java.util.concurrent.ConcurrentHashMap

// files that have not been renamed, e.g. because the new name is taken
failed = java.util.concurrent.ConcurrentHashMap.newKeySet()

// file: when it was renamed or extracted by an earlier session
renamed = [:]

// file: the copy of it in the library, or the link to it
copies = [:]

// files that are not complete according to another file
waiting = java.util.concurrent.ConcurrentHashMap.newKeySet()


// a folder that is in the output folder may be the library itself, or the folder of the downloads: then most of its files have been renamed to another folder
score = folders.collectEntries{ [it, 0] }
history = []

HistorySpooler.instance.completeHistory.sequences().each{ sequence ->
	sequence.elements().each{ e ->
		def from = new File(e.dir(), e.from())
		def to = e.to() as File
		if (!to.isAbsolute()) {
			to = new File(e.dir(), e.to())
		}
		if (to.toPath().startsWith(outputFolder.toPath())) {
			history << to
		}

		// the original stays where it is if it is copied or linked
		if (_args.renameAction != StandardRenameAction.MOVE) {
			renamed[from] = sequence.date().time
			copies[from] = to
		}

		folders.each{ f ->
			score[f] += to.toPath().startsWith(f.toPath()) ? 1 : from.toPath().startsWith(f.toPath()) ? -1 : 0
		}
	}
}

def isLibrary(File folder) {
	return folder.canonicalFile.toPath().startsWith(outputFolder.toPath()) && score[folder] >= 0
}

// but a file that has been renamed in the folder of the downloads still has to go into the library
def downloads = folders.findAll{ it != outputFolder && !isLibrary(it) && it.toPath().startsWith(outputFolder.toPath()) }
history.each{ to ->
	if (!downloads.any{ to.toPath().startsWith(it.toPath()) }) {
		renamed[to] = Long.MAX_VALUE
	}
}


// archives are not in the rename history
archiveLog = ApplicationFolder.AppData.resolve('watcher-archives.txt')
if (_args.extract && archiveLog.isFile()) {
	archiveLog.eachLine('UTF-8'){ line ->
		def fields = line.split('\t', 2)
		if (fields.length == 2 && fields[0].isLong()) {
			renamed[fields[1] as File] = fields[0] as long
		}
	}
}


def isNew(File f) {
	def time = f.lastModified()
	return processed[f] != time && !(renamed[f] >= time)
}


/**
 * Another file with the name of one that has been copied before, but an older date
 */
def isReplaced(File f) {
	def copy = copies[f]
	return processed[f] != f.lastModified() && copy?.isFile() && copy.length() != f.length()
}


def isInput(File f) {
	// hidden files, incomplete downloads and what the user does not want
	if (!f.isFile() || f.isHidden() || [f, f.parentFile].any{ it.name =~ /(?i)[.](part|partial|filepart|crdownload|download|aria2|tmp|!qb|!ut|bc!)$/ } || (ignore && f.path.findMatch(ignore))) {
		return false
	}

	// the output folder may be in a folder that is watched
	if (outputInside && f.canonicalFile.toPath().startsWith(outputFolder.toPath())) {
		return false
	}

	// some programs give the file its name before it is complete (e.g. Firefox and aria2)
	if (['.part', '.aria2'].any{ new File(f.path + it).exists() }) {
		waiting << f
		return false
	}

	if (needsVideo && SubtitleFolders.isTrack(f)) {
		// a Subs folder among all downloads could belong to any video that comes along
		if (SubtitleFolders.isSubtitleFolder(f.parentFile) && SubtitleFolders.getVideoFolder(f) in folders) {
			return false
		}

		// the video may arrive later
		def video = SubtitleFolders.getVideo(f)
		if (!video || !isInput(video)) {
			waiting << f
			return false
		}
	}

	return true
}


/**
 * @return false if the files could not be renamed
 */
def process(files) {
	// log input files
	files.each{ f -> log.fine "Input: $f" }
	files.each{ processed[it] = it.lastModified() }

	def changes = files as List
	def destinationFiles = []

	try {
		// extract archives to output directory, one by one because one of them may be damaged. An earlier run may have extracted them already.
		def archives = _args.extract ? files.findAll{ it.archive } : []
		def extracted = archives.collectEntries{ [it, extract(file: it, output: outputFolder / 'Archive', conflict: 'auto')] }.findAll{ it.value != null }
		extracted.values().each{ changes += it }

		// rename input files
		if (_args.rename) {
			destinationFiles = rename(file: changes)
		}

		if (destinationFiles == null) {
			return false
		}
		if (_args.renameAction == StandardRenameAction.TEST) {
			return true
		}

		// not before the extracted files are in their place
		extracted.keySet().each{ archiveLog.append("${System.currentTimeMillis()}\t$it\n", 'UTF-8') }

		// post-process renamed files (e.g. --apply artwork nfo prune)
		def features = _args.postProcessFeatures
		if (destinationFiles && features) {
			PostProcess.apply(destinationFiles, features, _args.postProcessOptions)

			// delete left-behind empty folders, but never the watched folder itself
			if (features.contains(PostProcess.Feature.prune) && _args.renameAction == StandardRenameAction.MOVE) {
				PostProcess.prune(changes, folders)
			}
		}
		return true
	} finally {
		// the new files may be in a folder that is watched, also those that were renamed before one of them failed
		def renameLog = getRenameLog()
		changes.collect{ renameLog[it] }.findAll().each{ processed[it] = it.lastModified() }

		files.each{ f ->
			if (!f.exists()) {
				// a file that is moved back has to be renamed again
				processed.remove(f)
				failed.remove(f)
			} else if (_args.renameAction == StandardRenameAction.MOVE || !renameLog[f]) {
				failed.add(f)
			}
		}
	}
}


def getVideo(File f) {
	return needsVideo ? SubtitleFolders.getVideo(f) : null
}


def processAll(files) {
	synchronized (lock) {
		// and what has been waiting for one of these videos
		def late = waiting.findAll{ getVideo(it) in files }
		waiting.removeAll(late)

		def input = (files + late).unique().findAll{ processed[it] != it.lastModified() && isInput(it) }.split{ isNew(it) || isReplaced(it) }
		input[1].each{ f ->
			log.fine "Skip $f because it has been renamed before"
			processed[f] = f.lastModified()
		}

		// subtitles in a Subs folder go together with their video
		def ready = input[0] as LinkedHashSet
		input[0].each{ f ->
			def video = getVideo(f)
			if (video && !(video in input[0])) {
				if (isNew(video)) {
					// it is still being copied
					ready.remove(f)
					waiting << f
				} else {
					// it has been copied or linked before, and is still there
					ready << video
				}
			}
		}

		// files of the same download, e.g. a movie and its Subs folder, so that one that fails does not stop the others
		def downloads = ready.groupBy{ f ->
			def file = (getVideo(f) ?: f).toPath()
			def folder = folders.find{ file.startsWith(it.toPath()) }.toPath()
			def path = folder.relativize(file)
			path.nameCount > 1 ? folder.resolve(path.getName(0)) : folder
		}
		downloads.each{ folder, group ->
			if (!tryLogCatch{ process(group) } && group.size() > 1) {
				// e.g. only one of them is still in use
				group.findAll{ it.exists() }.groupBy{ getVideo(it) ?: it }.each{ f, fs -> tryLogCatch{ process(fs) } }
			}
		}
	}
}


/**
 * A file that comes back has to be renamed again, and also if the folder it is in comes back
 */
def forget(File deleted) {
	if (processed.remove(deleted) == null) {
		def folder = deleted.path + File.separator
		processed.keySet().removeIf{ it.path.startsWith(folder) }
	}
}


def startWatching(File folder) {
	try {
		if (watchService == null) {
			watchService = folder.watchFolder(true, false, settle, { forget(it) }){ changes -> processAll(changes) }
		} else {
			watchService.watchFolder(folder)
		}
	} catch (IOException e) {
		// e.g. Linux only watches a limited number of folders
		poll = 60
		log.warning "Cannot wait for changes in $folder ($e.message): scan the folders every $poll seconds instead"
	}
}


/**
 * Start watching the folders that are there now but have not been there before
 *
 * @return folders that may have files that nobody knows about
 */
def findFolders() {
	return folders.findAll{ folder ->
		if (!folder.isDirectory()) {
			watched.remove(folder)
			if (missing.add(folder)) {
				log.warning "Folder not found, waiting for it: $folder"
			}
			return false
		}
		missing.remove(folder)

		// the folder may have been deleted and created again
		if (!watched.add(folder) && (poll || tryQuietly{ watchService.isWatching(folder) })) {
			return false
		}

		if (!poll) {
			startWatching(folder)
		}

		// a library that is renamed in place: nobody knows where the files come from that are there when the watcher starts
		if (started.add(folder) && (existing == null ? isLibrary(folder) : !existing)) {
			log.info "Files that are already in $folder are left alone" + (existing == null ? " (use --def existing=y to rename them as well)" : "")
			synchronized (lock) {
				folder.getFiles().each{ processed[it] = it.lastModified() }
			}
		}
		return true
	}
}


def findFiles() {
	def newFolders = findFolders()
	def files = (poll ? folders : newFolders).getFiles() as LinkedHashSet
	if (poll) {
		// forget the files that are gone, unless the whole folder is gone or empty (e.g. a network share that is not connected), because all of them would be new when it is back
		def connected = watched.findAll{ folder -> files.any{ it.toPath().startsWith(folder.toPath()) } }
		processed.keySet().removeIf{ f -> !(f in files) && (f in failed ? watched : connected).any{ f.toPath().startsWith(it.toPath()) } && !f.exists() }
	}

	files += waiting
	waiting.removeAll(files)
	return files.findAll{ isNew(it) && isInput(it) }
}


def watch() {
	while (true) {
		def files = tryLogCatch{ findFiles() }
		if (files) {
			// leave out the files that are still being copied: they are found again when they are complete
			def before = files.collectEntries{ [it, [it.length(), it.lastModified()]] }
			Thread.sleep(settle)
			processAll(files.findAll{ before[it] == [it.length(), it.lastModified()] })
		}
		Thread.sleep((poll ?: 60) * 1000L)
	}
}


log.info "Watching $folders" + (poll ? " (scan every $poll seconds)" : "")

try {
	if (System.console() != null && System.console().isTerminal()) {
		Thread.startDaemon{ watch() }
		println "Press ENTER to exit..."
		console.readLine()
	} else {
		// no interactive console (e.g. Docker container or background service): keep watching until the process is stopped
		watch()
	}
} finally {
	watchService?.close()
}

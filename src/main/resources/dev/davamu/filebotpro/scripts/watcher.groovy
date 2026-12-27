#!/usr/bin/env filebot-pro -script
// Modified for FileBot Pro on 2026-12-27, licensed under the GPL-3.0, see README.md

import dev.davamu.filebotpro.cli.Notifier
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


// an option that cannot be right stops the watcher now, and not with every file that arrives
_args.with{ [language, datasource, sortOrder, conflictAction, renameAction, postProcessFeatures] }
[format: { _args.expressionFileFormat }, filter: { _args.expressionFilter }, mapper: { _args.expressionMapper }].each{ name, expression ->
	try {
		expression()
	} catch (e) {
		die "Invalid --$name: $e.message"
	}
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

// what the current batch has tried to rename, also the files in archives
attempts = [] as LinkedHashSet

// files that are not complete according to another file
waiting = java.util.concurrent.ConcurrentHashMap.newKeySet()


// files that have been moved into each folder, and to another one
arrived = folders.collectEntries{ [it, 0] }
moved = folders.collectEntries{ [it, 0] }
movedTypes = folders.collectEntries{ [it, [] as Set] }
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
			if (to.toPath().startsWith(f.toPath())) {
				arrived[f]++
			} else if (from.toPath().startsWith(f.toPath()) && !from.exists()) {
				// not e.g. a movie that has been copied from the library to a USB drive
				moved[f]++
				movedTypes[f] << from.extension?.toLowerCase()
			}
		}
	}
}

/**
 * A folder in the output folder may be the library itself, or the folder of the downloads: then most of the files that have ever been there have been moved to another folder
 */
isLibrary = { File folder ->
	if (!folder.canonicalFile.toPath().startsWith(outputFolder.canonicalFile.toPath())) {
		return false
	}
	return folder.canonicalFile == outputFolder.canonicalFile || moved[folder] <= arrived[folder] || moved[folder] <= folder.getFiles{ it.extension?.toLowerCase() in movedTypes[folder] }.size()
}.memoize()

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


/**
 * Each archive has a folder of its own, because the files in many archives have the same names
 */
def getArchiveFolder(File f) {
	def folder = folders.find{ f.toPath().startsWith(it.toPath()) }
	def path = folder ? folder.toPath().relativize(f.toPath()) as String : f.name
	return outputFolder / 'Archive' / path.replaceFirst(/(?i)([.]part\d+)?[.]\w+$/, '')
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


/**
 * @return the video in the library, or null if the video has never been renamed, or if the user has deleted it from the library
 */
def getCopy(File video) {
	def renameLog = getRenameLog()
	def copy = renameLog[video] ?: copies[video] ?: (renamed[video] == Long.MAX_VALUE || renameLog.containsValue(video) ? video : null)
	return copy?.isFile() ? copy : null
}


def isInput(File f) {
	// hidden files, incomplete downloads and what the user does not want
	if (!f.isFile() || f.isHidden() || [f, f.parentFile].any{ it.name =~ /(?i)[.](part|partial|filepart|crdownload|download|aria2|tmp|!qb|!ut|bc!)$/ } || (ignore && f.path.findMatch(ignore))) {
		return false
	}

	// --preset only takes the files that it includes
	if (_args.presetFilter && !_args.presetFilter.accept(f) && !(_args.extract && f.archive)) {
		return false
	}

	// files that have been replaced
	if (RecycleBin.isRecycled(f)) {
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
 * @param names
 *            new name of each file, or null to look them up
 * @return false if the files could not be renamed
 */
def process(files, names = null) {
	// log input files
	files.each{ f -> log.fine "Input: $f" }
	files.each{ processed[it] = it.lastModified() }

	def changes = files as List
	def destinationFiles = []

	try {
		// extract archives to output directory, one by one because one of them may be damaged. An earlier run may have extracted them already.
		def archives = _args.extract ? files.findAll{ it.archive } : []
		def extracted = archives.collectEntries{ [it, extract(file: it, output: getArchiveFolder(it), conflict: 'auto')] }.findAll{ it.value != null }
		extracted.values().each{ changes += it }

		// rename input files
		if (_args.rename) {
			destinationFiles = names ? rename(map: names) : rename(file: changes)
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
		attempts.addAll(changes)

		// empty folders that the archives have left behind
		if (_args.extract && _args.renameAction == StandardRenameAction.MOVE) {
			files.findAll{ it.archive }.each{ deleteEmptyFolders(getArchiveFolder(it)) }
		}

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


def deleteEmptyFolders(File folder) {
	folder.listFiles()?.findAll{ it.isDirectory() }.each{ deleteEmptyFolders(it) }
	// a folder that is not empty is not deleted
	while (folder != outputFolder && folder.toPath().startsWith(outputFolder.toPath()) && java.nio.file.Files.isDirectory(folder.toPath()) && !folder.list() && folder.delete()) {
		folder = folder.parentFile
	}
}


def getVideo(File f) {
	return needsVideo ? SubtitleFolders.getVideo(f) : null
}


def processAll(files) {
	synchronized (lock) {
		attempts.clear()

		// and what has been waiting for one of these videos
		def late = waiting.findAll{ getVideo(it) in files }
		waiting.removeAll(files + late)

		def input = (files + late).unique().findAll{ processed[it] != it.lastModified() && isInput(it) }.split{ isNew(it) || isReplaced(it) }
		input[1].each{ f ->
			log.fine "Skip $f because it has been renamed before"
			processed[f] = f.lastModified()
		}

		// subtitles in a Subs folder go together with their video
		def ready = new LinkedHashSet(input[0])
		def names = [:]
		input[0].each{ f ->
			def video = getVideo(f)
			if (video && !(video in input[0])) {
				if (isNew(video)) {
					// it is still being copied
					ready.remove(f)
					waiting << f
				} else {
					// the video is in the library already, and is not renamed again
					def copy = getCopy(video)
					ready.remove(f)
					if (copy) {
						names[f] = new File(copy.parentFile, copy.nameWithoutExtension + SubtitleFolders.getTags(f, video) + '.' + f.extension.toLowerCase())
					} else {
						log.fine "Skip $f because $video is left alone"
						processed[f] = f.lastModified()
					}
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
		names.groupBy{ it.value.parentFile }.each{ folder, group -> tryLogCatch{ process(group.keySet(), group) } }
		downloads.each{ folder, group ->
			if (!tryLogCatch{ process(group) } && group.size() > 1) {
				// e.g. only one of them is still in use
				group.findAll{ it.exists() }.groupBy{ getVideo(it) ?: it }.each{ f, fs -> tryLogCatch{ process(fs) } }
			}
		}

		// after the last attempt
		if (_args.rename && _args.renameAction != StandardRenameAction.TEST && _args.postProcessFeatures?.contains(PostProcess.Feature.notify)) {
			tryLogCatch{ Notifier.sendFailures(_def, getNotRenamed(attempts)) }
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

	// they are not taken off the list before they are processed, because their video may arrive at this moment
	waiting.removeIf{ !it.exists() }
	files += waiting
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

#!/usr/bin/env filebot-pro -script
// FileBot Pro, licensed under the GPL-3.0, see README.md

/*
 * Check a library and list what is missing: videos without a stored match, folders without artwork or NFO, videos
 * without subtitles in a language, videos below a resolution and empty video files. Nothing is changed and nothing is
 * looked up online.
 *
 *   filebot-pro -script fn:health /media --def subtitles=spa minHeight=720
 */


// sanity checks
if (args.size() == 0) {
	die "Illegal usage: no input"
}


// checks to run (all of them by default): metadata, artwork, nfo, subtitles, quality, empty
def checks = any{ check.split(/[ ,;|]+/).findAll{ it }*.toLowerCase() }{ ['metadata', 'artwork', 'nfo', 'subtitles', 'quality', 'empty'] }

// language of the subtitles every video should have (e.g. spa), or "any" for subtitles in any language
def subtitleLanguage = any{ subtitles.toString() }{ null }

// videos below this height are listed (e.g. 720)
def minVideoHeight = any{ minHeight as int }{ 0 }


// names of a language as they show up in file names and in media files (e.g. es, spa, spanish)
def languageNames = { lang ->
	def l = Language.findLanguage(lang)
	return (l == null ? [lang] : [l.code, l.ISO2, l.ISO3, l.ISO3B, l.name]).findAll{ it }*.toLowerCase().unique()
}

def hasFile = { folder, names ->
	return names.any{ name -> folder.resolve(name).exists() }
}

def hasSubtitles = { f ->
	def names = subtitleLanguage.equalsIgnoreCase('any') ? null : languageNames(subtitleLanguage)

	// subtitle files next to the video, named like the video. Forced subtitles only translate a few lines.
	def files = f.dir.listFiles{ it.isSubtitle() && it.isDerived(f) }.findAll{ s -> !(releaseInfo.getSubtitleCategoryTag(s.nameWithoutExtension) =~ /(?i)forced|foreign/) }
	if (files.any{ s ->
		def words = s.nameWithoutExtension.substring(f.nameWithoutExtension.length()).toLowerCase().split(/[^\p{L}]+/) as List
		def language = Language.getLanguage(releaseInfo.getSubtitleLanguageTag(s.nameWithoutExtension))
		// a subtitle in Latin American Spanish (es-419) is one in Spanish as well
		return names == null || (language ? [language.code, language.regionalTag?.take(2)] : words).any{ it in names }
	}) {
		return true
	}

	// subtitle tracks inside the video
	def embedded = any{ f.mediaCharacteristics.subtitleLanguage }{ null }
	if (embedded == null || embedded.empty) {
		return false
	}
	return names == null || embedded.toLowerCase().split(/[^\p{L}]+/).any{ code -> languageNames(code).any{ it in names } }
}


def issues = [:].withDefault{ [] as LinkedHashSet }
def videos = args.getFiles{ it.isVideo() && !it.isClutter() }

if (videos.size() == 0) {
	die "No video files"
}


videos.each{ f ->
	def m = f.metadata

	if ('empty' in checks && f.length() == 0) {
		issues['Empty video files'] << f
		return
	}

	if ('metadata' in checks && !(m instanceof Movie || m instanceof Episode)) {
		issues['Videos without a stored match (rename them, or use Set Attributes)'] << f
	}

	if (m instanceof Movie) {
		if ('artwork' in checks && !hasFile(f.dir, ['poster.jpg', 'folder.jpg', 'cover.jpg', f.nameWithoutExtension + '-poster.jpg', f.nameWithoutExtension + '-cover.jpg'])) {
			issues['Movie folders without a poster (--apply artwork)'] << f.dir
		}
		if ('nfo' in checks && !hasFile(f.dir, [f.nameWithoutExtension + '.nfo', 'movie.nfo'])) {
			issues['Movies without an NFO file (--apply nfo)'] << f
		}
	}

	if (m instanceof Episode) {
		// Series/Season 01/Episode.mkv, or Series/Episode.mkv
		def seriesFolder = m.getSeriesFolder(f)
		if (seriesFolder != null) {
			if ('artwork' in checks && ![seriesFolder, f.dir].any{ hasFile(it, ['poster.jpg', 'folder.jpg', 'cover.jpg']) }) {
				issues['Series folders without a poster (--apply artwork)'] << seriesFolder
			}
			if ('nfo' in checks && !hasFile(seriesFolder, ['tvshow.nfo'])) {
				issues['Series folders without an NFO file (--apply nfo)'] << seriesFolder
			}
		}
	}

	if ('subtitles' in checks && subtitleLanguage != null && !hasSubtitles(f)) {
		issues["Videos without ${subtitleLanguage.equalsIgnoreCase('any') ? '' : subtitleLanguage + ' '}subtitles (-get-subtitles)".toString()] << f
	}

	if ('quality' in checks && minVideoHeight > 0) {
		def height = any{ f.mediaCharacteristics.height }{ null }
		if (height != null && height < minVideoHeight) {
			issues["Videos below ${minVideoHeight}p".toString()] << f
		}
	}
}


// print what is missing, one group per kind of problem
issues.each{ title, files ->
	println "${title}: ${files.size()}"
	files.each{ println "  ${it}" }
	println ''
}

def total = issues.values().sum{ it.size() } ?: 0
log.info "${videos.size()} videos checked: ${total == 0 ? 'nothing is missing' : total + ' ' + (total == 1 ? 'problem' : 'problems') + ' in ' + issues.size() + ' ' + (issues.size() == 1 ? 'group' : 'groups')}"

#!/usr/bin/env filebot-pro -script
// FileBot Pro, licensed under the GPL-3.0, see README.md

/*
 * Show the lines of subtitle files earlier or later, for subtitles that are out of step with the video. Only the times
 * change, in the format of the file, and a copy of the original is kept next to it (~Movie.eng.srt.bak).
 *
 *   filebot-pro -script fn:subshift "/media/Movie (2020)/Movie (2020).eng.srt" --def offset=-1500
 *
 *   --def offset=-1500           1500 milliseconds earlier, or offset=2.5s for 2.5 seconds later
 *   --def speed=25/23.976        subtitles for 25 frames per second, and a video with 23.976
 *   --def sync=3@12.5,250@21:04  line 3 belongs at 12.5 seconds, and line 250 at 21:04 (one file at a time)
 *   --def restore=y              bring back the original
 *   --def backup=n               do not keep a copy of the original
 *   --action test                only show the new times
 */

import dev.davamu.filebotpro.subtitle.SubtitleTiming
import dev.davamu.filebotpro.subtitle.SubtitleTiming.Change


// sanity checks
if (args.size() == 0) {
	die "Illegal usage: no input"
}

def offsetValue = any{ offset.toString().trim() }{ null }
def speedValue = any{ speed.toString().trim() }{ null }
def syncValue = any{ sync.toString().trim() }{ null }
def restoreOriginal = any{ restore.toBoolean() }{ false }
def keepOriginal = any{ backup.toBoolean() }{ true }
def testRun = 'TEST'.equalsIgnoreCase(_args.action)

if (!offsetValue && !speedValue && !syncValue && !restoreOriginal) {
	die "Illegal usage: --def offset is missing (e.g. offset=-1500 or offset=2.5s)"
}
if (syncValue && (offsetValue || speedValue)) {
	die "Illegal usage: sync does not need offset or speed"
}

def subtitles = args.getFiles{ it.isSubtitle() }
if (subtitles.size() == 0) {
	die "No subtitle files: $args"
}


// milliseconds (e.g. -1500), or seconds (e.g. 2.5s)
def millis = !offsetValue ? 0 : offsetValue ==~ /(?i)[+-]?\d+(\.\d+)?s/ ? Math.round(offsetValue[0..-2].toDouble() * 1000) : offsetValue ==~ /[+-]?\d+/ ? offsetValue.toLong() : die("Illegal offset: $offsetValue")

def change = null
try {
	change = new Change(millis, speedValue ? SubtitleTiming.parseSpeed(speedValue) : 1)
} catch (IllegalArgumentException e) {
	die "Illegal speed: $speedValue"
}

if (syncValue) {
	if (subtitles.size() > 1) {
		die "Illegal usage: sync works on one file at a time"
	}
	try {
		def lines = SubtitleTiming.getLines(subtitles[0])
		def points = syncValue.split(',').collect{ point ->
			def (number, time) = point.trim().split('@') as List
			if (!(number ==~ /\d{1,6}/) || !time || number.toInteger() < 1 || number.toInteger() > lines.size()) {
				die "Illegal usage: sync=$syncValue (e.g. 3@12.5 for line 3 of ${lines.size()})"
			}
			return [lines[number.toInteger() - 1].start, SubtitleTiming.parseTime(time)]
		}
		if (points.size() > 2) {
			die "Illegal usage: sync takes one or two lines"
		}
		change = points.size() == 1 ? new Change(points[0][1] - points[0][0], 1) : Change.between(points[0][0], points[0][1], points[1][0], points[1][1])
	} catch (IOException | IllegalArgumentException e) {
		// e.g. pictures, or two lines in another order
		die "[${subtitles[0].name}] sync=$syncValue: $e.message"
	}
}

if (change.none && !restoreOriginal) {
	die "Illegal usage: there is nothing to change"
}

def time = { ms -> String.format(Locale.ROOT, '%02d:%02d:%02d,%03d', ms.intdiv(3600000), ms.intdiv(60000) % 60, ms.intdiv(1000) % 60, ms % 1000) }


subtitles.each{ f ->
	try {
		if (testRun) {
			def lines = SubtitleTiming.getLines(f)
			[lines.first(), lines.last()].unique().each{ log.info "[TEST] [$f.name] ${time(it.start)} => ${time(change.apply(it.start))} $it.text" }
		} else if (restoreOriginal) {
			log.info SubtitleTiming.restore(f) ? "Restored [$f.name]" : "There is no copy of the original of [$f.name]"
		} else if (SubtitleTiming.adjust(f, change, keepOriginal)) {
			log.info "Changed the times of [$f.name]: ${change.offset} ms" + (change.speed == 1 ? '' : String.format(Locale.ROOT, ', speed %.5f', change.speed))
		}
	} catch (e) {
		log.warning "Failed to change the times of [$f.name]: $e.message"
	}
}

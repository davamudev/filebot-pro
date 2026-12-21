#!/usr/bin/env filebot-pro -script
// FileBot Pro, licensed under the GPL-3.0, see README.md

/*
 * Move the lines of subtitle files earlier or later, for subtitles that are out of step with the video by the same
 * time from start to end. SubRip files are changed in place; for other formats a SubRip file is written next to them.
 *
 *   filebot-pro -script fn:subshift "/media/Movie (2020)/Movie (2020).eng.srt" --def offset=-1500
 *   filebot-pro -script fn:subshift "/media/Show/Season 01" --def offset=2.5s
 */


// sanity checks
if (args.size() == 0) {
	die "Illegal usage: no input"
}

// milliseconds (e.g. -1500), or seconds (e.g. 2.5s); negative values show the subtitles earlier
def value = any{ offset.toString().trim() }{ die "Illegal usage: --def offset is missing (e.g. offset=-1500 or offset=2.5s)" }
def millis = value ==~ /(?i)[+-]?\d+(\.\d+)?s/ ? Math.round(value[0..-2].toDouble() * 1000) : value ==~ /[+-]?\d+/ ? value.toLong() : die("Illegal offset: $value")

if (millis == 0) {
	die "Illegal offset: $value"
}


// subtitles in another format that already have a SubRip file next to them are left alone: that file is shifted instead
def subtitles = args.getFiles{ it.isSubtitle() }.findAll{ f ->
	f.hasExtension('srt') || !new File(f.parentFile, f.name.replaceFirst(/\.[^.]+$/, '') + '.srt').exists()
}
if (subtitles.size() == 0) {
	die "No subtitle files: $args"
}

subtitles.each{ f ->
	try {
		def target = dev.davamu.filebotpro.subtitle.SubtitleUtilities.shiftSubtitles(f, millis)
		log.info "Shift [$f.name] by ${millis} ms" + (target == f ? '' : " to [$target.name]")
	} catch (e) {
		log.warning "Failed to shift [$f.name]: $e.message"
	}
}

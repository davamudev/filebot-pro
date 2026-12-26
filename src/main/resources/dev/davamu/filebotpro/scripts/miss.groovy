#!/usr/bin/env filebot-pro -script
// Modified for FileBot Pro on 2026-12-26, licensed under the GPL-3.0, see README.md

/*
 * List the episodes that are missing in a library, by the matches that are stored on the files.
 *
 *   filebot-pro -script fn:miss "/media/TV Shows"
 *
 *   --def unaired=y  also episodes that have not been aired yet
 */

def listUnaired = any{ unaired.toBoolean() }{ false }


// sanity checks
if (args.size() == 0) {
	die "Illegal usage: no input"
}


def episodes = []
def shows = [] as LinkedHashSet

args.getFiles().each{ f ->
	if (f.isVideo()) {
		def episode = f.metadata
		def seriesInfo = any{ episode.seriesInfo }{ null }

		if (episode instanceof Episode && seriesInfo instanceof SeriesInfo) {
			log.finest "$seriesInfo | $episode | $f"

			shows += seriesInfo

			if (episode instanceof MultiEpisode) {
				episodes += episode.episodes as List
			} else {
				episodes += episode
			}
		}
	}
}


if (episodes.size() == 0) {
	die "No xattr tagged files"
}


def isPast = { date -> !date.toLocalDate().isAfter(LocalDate.now()) }


def episodeList = shows.collectMany{
	def db = getService(it.database)
	def locale = it.language ? Locale.forLanguageTag(it.language) : Locale.ENGLISH
	def el = db.getEpisodeList(it.id, it.order as SortOrder, locale)
	// ignore special episodes
	el = el.findAll{ it.regular }

	// ignore episodes that have not been aired yet: one without a date has been aired if a later one has, or if there are no dates at all
	def last = el.any{ it.airdate } ? el.findLastIndexOf{ it.airdate && isPast(it.airdate) } : el.size()
	return listUnaired ? el : el.withIndex().findAll{ e, i -> e.airdate ? isPast(e.airdate) : i < last }*.first()
} as LinkedHashSet


// print missing episodes
def missingEpisodes = episodeList - episodes


if (missingEpisodes.size() == 0) {
	log.finest "No missing episodes"
}


missingEpisodes.each{
	println it
}

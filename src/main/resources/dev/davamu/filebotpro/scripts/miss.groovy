#!/usr/bin/env filebot-pro -script
// Modified for FileBot Pro on 2026-12-27, licensed under the GPL-3.0, see README.md

/*
 * List the episodes that are missing in a library, by the matches that are stored on the files.
 *
 *   filebot-pro -script fn:miss "/media/TV Shows"
 *
 *   --def unaired=y      also episodes that have not been aired yet
 *   --def collections=y  also the movies that are missing in a collection, e.g. The Matrix Reloaded (looks up every movie)
 */

def listUnaired = any{ unaired.toBoolean() }{ false }
def listCollections = any{ collections.toBoolean() }{ false }


// sanity checks
if (args.size() == 0) {
	die "Illegal usage: no input"
}


def episodes = []
def shows = [] as LinkedHashSet
def movies = [] as LinkedHashSet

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
		} else if (episode instanceof Movie) {
			movies << new Movie(episode)
		}
	}
}


if (episodes.size() == 0 && movies.size() == 0) {
	die "No xattr tagged files"
}
if (episodes.size() == 0 && !listCollections) {
	die "No episodes, only movies: use --def collections=y to list the movies that are missing in their collections"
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


if (missingEpisodes.size() == 0 && episodes.size() > 0) {
	log.finest "No missing episodes"
}


missingEpisodes.each{
	println it
}


// print missing movies
if (listCollections) {
	def known = [] as Set

	// movies that nobody can tell about right now, e.g. because there is no connection
	def failed = [:]
	def lookup = { movie, request ->
		try {
			return request()
		} catch (FileNotFoundException e) {
			return null // e.g. a movie that is part of no collection
		} catch (e) {
			failed[movie] = e.message
			return null
		}
	}

	// some movies only have an id of IMDb
	movies = movies.collect{ m -> m.tmdbId > 0 || m.imdbId <= 0 ? m : lookup(m){ TheMovieDB.getMovieDescriptor(m, m.language ?: Locale.ENGLISH) } ?: m } as LinkedHashSet
	movies.findAll{ it.tmdbId > 0 }.each{ m ->
		if (m in known) {
			return
		}
		def locale = m.language ?: Locale.ENGLISH
		def collection = (lookup(m){ TheMovieDB.getCollection(m.tmdbId, locale) } ?: []).collect{ new Movie(it) }
		collection.findAll{ !(it in known) && !(it in movies) && it.year <= Year.now().value }.each{ part ->
			// only the year is known
			def released = part.year < Year.now().value ? null : lookup(part){ TheMovieDB.getMovieInfo(part, locale, false) }?.released
			if (part.year < Year.now().value || (released && any{ isPast(released) }{ false })) {
				println part
			}
		}
		known += collection
	}

	if (failed) {
		die "There may be more: ${failed.size()} ${failed.size() == 1 ? 'movie' : 'movies'} could not be looked up (${failed.values().first()})", ExitCode.FAILURE
	}
}

package dev.davamu.filebotpro.media;

import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.util.FileUtilities.*;

import java.io.File;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.jaudiotagger.audio.AudioFile;
import org.jaudiotagger.audio.AudioFileIO;
import org.jaudiotagger.tag.FieldKey;
import org.jaudiotagger.tag.Tag;
import org.jaudiotagger.tag.images.ArtworkFactory;

import dev.davamu.filebotpro.web.AudioTrack;
import dev.davamu.filebotpro.web.SimpleDate;

/**
 * Write the matched song into the tags of an audio file (ID3 for mp3, wav and aiff, Vorbis comments for flac and ogg, atoms for m4a, ASF for wma). Tags that the
 * match does not know are kept as they are.
 */
public class AudioTags {

	// the tag library logs every file it reads and writes, also as errors (kept in a field, since loggers that are not referenced lose their level)
	private static final Logger LIBRARY_LOG = Logger.getLogger("org.jaudiotagger");

	static {
		LIBRARY_LOG.setLevel(Level.OFF);
	}

	public static boolean isSupported(File f) {
		return hasExtension(f, "mp3", "flac", "ogg", "oga", "m4a", "m4b", "wma", "wav", "aif", "aiff", "dsf");
	}

	/**
	 * @param cover
	 *            cover image to embed (replaces the previous one), or null
	 */
	public static void write(File file, AudioTrack track, File cover) throws Exception {
		AudioFile audio = AudioFileIO.read(file);
		Tag tag = audio.getTagOrCreateAndSetDefault();

		set(tag, FieldKey.ARTIST, track.getArtist());
		set(tag, FieldKey.TITLE, track.getTrackTitle() != null ? track.getTrackTitle() : track.getTitle());
		set(tag, FieldKey.ALBUM, track.getAlbum());
		set(tag, FieldKey.ALBUM_ARTIST, track.getAlbumArtist());
		set(tag, FieldKey.GENRE, track.getGenre());
		set(tag, FieldKey.YEAR, getYear(track.getAlbumReleaseDate()));
		set(tag, FieldKey.TRACK, track.getTrack());
		set(tag, FieldKey.TRACK_TOTAL, track.getTrackCount());
		set(tag, FieldKey.DISC_NO, track.getMedium());
		set(tag, FieldKey.DISC_TOTAL, track.getMediumCount());

		// the identifier is the recording for MusicBrainz matches and the fingerprint for AcoustID matches
		if ("MusicBrainz".equals(track.getDatabase())) {
			set(tag, FieldKey.MUSICBRAINZ_TRACK_ID, track.getMBID());
		} else if ("AcoustID".equals(track.getDatabase())) {
			set(tag, FieldKey.ACOUSTID_ID, track.getMBID());
		}
		set(tag, FieldKey.MUSICBRAINZ_RELEASEID, track.getAlbumMBID());

		if (cover != null) {
			try {
				tag.deleteArtworkField();
				tag.setField(ArtworkFactory.createArtworkFromFile(cover));
			} catch (Exception e) {
				// e.g. tags of wav files that cannot hold pictures
				debug.warning(() -> String.format("Failed to embed cover into %s: %s", file.getName(), e.getMessage()));
			}
		}

		log.fine(String.format("[metadata] Write tags to [%s]", file));
		audio.commit();
	}

	private static void set(Tag tag, FieldKey key, Object value) {
		if (value == null || value.toString().isBlank()) {
			return;
		}
		try {
			tag.setField(key, value.toString());
		} catch (Exception e) {
			// not every kind of tag has every field
			debug.finest(() -> String.format("Tag %s not written: %s", key, e.getMessage()));
		}
	}

	/**
	 * Release day, or just the year if the day is not known (albums that only have a year are dated on January 1st)
	 */
	private static String getYear(SimpleDate date) {
		if (date == null) {
			return null;
		}
		return date.getMonth() == 1 && date.getDay() == 1 ? String.valueOf(date.getYear()) : date.toString();
	}

	private AudioTags() {
		throw new UnsupportedOperationException();
	}

}

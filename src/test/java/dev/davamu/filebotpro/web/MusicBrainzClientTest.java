package dev.davamu.filebotpro.web;

import static dev.davamu.filebotpro.util.JsonUtilities.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import dev.davamu.filebotpro.cli.CoverArt;
import dev.davamu.filebotpro.web.MusicBrainzClient.Hint;

/**
 * What file names say about a song, and MusicBrainz answers as they come from the service, read without a network
 */
public class MusicBrainzClientTest {

	private static Hint hint(String path) {
		return MusicBrainzClient.getHint(new File(path), null);
	}

	@Test
	public void hintsFromFileAndFolderNames() {
		assertEquals("Radiohead | OK Computer | null | 6 | Karma Police", hint("/music/Radiohead/OK Computer (1997)/06 - Karma Police.mp3").toString());
		assertEquals("Radiohead | OK Computer | null | 6 | Karma Police", hint("/music/Radiohead - OK Computer (1997)/06. Karma Police.flac").toString());
		assertEquals("Radiohead | OK Computer | null | 10 | No Surprises", hint("/music/Radiohead/[1997] OK Computer/10 No Surprises.mp3").toString());
		assertEquals("Radiohead | OK Computer | null | 6 | Karma Police", hint("/downloads/Radiohead - OK Computer - 06 - Karma Police.mp3").toString());
		assertEquals("Pink Floyd | The Wall | 2 | 3 | Hey You", hint("/music/Pink Floyd/The Wall/CD2/03 - Hey You.mp3").toString());
		assertEquals("Pink Floyd | The Wall | 2 | 3 | Hey You", hint("/music/Pink Floyd/The Wall/2-03 Hey You.mp3").toString());

		// a song on its own
		assertEquals("Queen | null | null | null | Bohemian Rhapsody", hint("/downloads/Queen - Bohemian Rhapsody.mp3").toString());
		assertEquals("null | null | null | null | Bohemian Rhapsody", hint("/downloads/Bohemian_Rhapsody.mp3").toString());

		// a number that belongs to the title
		assertEquals("Blink-182 | null | null | null | 1999", hint("/downloads/Blink-182 - 1999.mp3").toString());
	}

	@Test
	public void hintsFromTagsComeFirst() {
		AudioTrack tags = new AudioTrack("Radiohead", "Karma Police", "OK Computer", null, null, null, null, 1, 1, 6, 12, null, "ID3");
		assertEquals("Radiohead | OK Computer | 1 | 6 | Karma Police", MusicBrainzClient.getHint(new File("/x/track06.mp3"), tags).toString());
	}

	@Test
	public void titlesAreComparedWithoutAccentsAndPunctuation() {
		assertEquals(1, MusicBrainzClient.getSimilarity("Señorita!", "senorita"));
		assertEquals(0.8, MusicBrainzClient.getSimilarity("Karma Police", "Karma Police (Remastered)"));
		assertTrue(MusicBrainzClient.getSimilarity("Paranoid Andriod", "Paranoid Android") > 0.8);
		assertTrue(MusicBrainzClient.getSimilarity("Airbag", "Lucky") < 0.5);
	}

	@Test
	public void datesMayBeIncomplete() {
		assertEquals(new SimpleDate(1997, 6, 16), MusicBrainzClient.parseDate("1997-06-16"));
		assertEquals(new SimpleDate(1997, 6, 1), MusicBrainzClient.parseDate("1997-06"));
		assertEquals(new SimpleDate(1997, 1, 1), MusicBrainzClient.parseDate("1997"));
		assertNull(MusicBrainzClient.parseDate(""));
		assertNull(MusicBrainzClient.parseDate(null));
	}

	private static final String ARTIST = "\"artist-credit\":[{\"name\":\"Radiohead\",\"joinphrase\":\"\",\"artist\":{\"name\":\"Radiohead\"}}]";

	private static final String RELEASES = "{\"releases\":[" + "{\"id\":\"live\",\"score\":100,\"title\":\"OK Computer\",\"status\":\"Bootleg\",\"date\":\"1998\",\"track-count\":12}," + "{\"id\":\"single\",\"score\":100,\"title\":\"OK Computer\",\"status\":\"Official\",\"date\":\"1997\",\"track-count\":2}," + "{\"id\":\"album\",\"score\":100,\"title\":\"OK Computer\",\"status\":\"Official\",\"date\":\"1997-06-16\",\"track-count\":12}," + "{\"id\":\"other\",\"score\":60,\"title\":\"OK\",\"status\":\"Official\",\"date\":\"1990\",\"track-count\":12}]}";

	private static final String RELEASE = "{\"id\":\"album\",\"title\":\"OK Computer\",\"date\":\"1997-06-16\"," + ARTIST + ",\"genres\":[{\"name\":\"art rock\",\"count\":15},{\"name\":\"alternative rock\",\"count\":28}],\"release-group\":{\"id\":\"group\",\"primary-type\":\"Album\",\"genres\":[]},\"media\":[{\"position\":1,\"track-count\":3,\"tracks\":[" + "{\"position\":1,\"title\":\"Airbag\"," + ARTIST + ",\"recording\":{\"id\":\"rec-1\"}}," + "{\"position\":2,\"title\":\"Paranoid Android\"," + ARTIST + ",\"recording\":{\"id\":\"rec-2\"}},"
			+ "{\"position\":6,\"title\":\"Karma Police\",\"artist-credit\":[{\"name\":\"Radiohead\",\"joinphrase\":\" feat. \"},{\"name\":\"Guest\",\"joinphrase\":\"\"}],\"recording\":{\"id\":\"rec-6\"}}]}]}";

	private static final String RECORDINGS = "{\"recordings\":[{\"id\":\"rec-q\",\"score\":100,\"title\":\"Bohemian Rhapsody\",\"artist-credit\":[{\"name\":\"Queen\"}],\"releases\":[" + "{\"id\":\"hits\",\"title\":\"Greatest Hits\",\"status\":\"Official\",\"date\":\"1981\",\"release-group\":{\"primary-type\":\"Album\",\"secondary-types\":[\"Compilation\"]},\"media\":[{\"position\":1,\"track-offset\":0,\"track-count\":17}]},"
			+ "{\"id\":\"opera\",\"title\":\"A Night at the Opera\",\"status\":\"Official\",\"date\":\"1975-11-21\",\"artist-credit\":[{\"name\":\"Queen\"}],\"release-group\":{\"primary-type\":\"Album\",\"secondary-types\":[]},\"media\":[{\"position\":1,\"track-offset\":10,\"track-count\":12}]}]}," + "{\"id\":\"rec-x\",\"score\":40,\"title\":\"Something Else\",\"artist-credit\":[{\"name\":\"Nobody\"}]}]}";

	private static class MusicBrainz extends MusicBrainzClient {

		final List<String> requests = new ArrayList<String>();

		MusicBrainz() {
			super("test", null);
		}

		@Override
		protected Object request(String resource) {
			requests.add(resource);
			return readJson(resource.startsWith("release?") ? RELEASES : resource.startsWith("release/") ? RELEASE : RECORDINGS);
		}
	}

	@Test
	public void filesOfAnAlbumAreMatchedToOneRelease() throws Exception {
		MusicBrainz db = new MusicBrainz();

		List<File> files = List.of(new File("/music/Radiohead/OK Computer (1997)/01 - Airbag.mp3"), new File("/music/Radiohead/OK Computer (1997)/02 - Paranoid Andriod.mp3"), new File("/music/Radiohead/OK Computer (1997)/06 - Karma Police.flac"), new File("/music/Radiohead/OK Computer (1997)/09 - Something Else.mp3"));
		Map<File, Hint> hints = new LinkedHashMap<File, Hint>();
		files.forEach(f -> hints.put(f, MusicBrainzClient.getHint(f, null)));

		Map<File, AudioTrack> tracks = db.lookupAlbum(files, hints);

		// the official release that has room for track 9, and its tracks in one more request
		assertEquals(2, db.requests.size());
		assertTrue(db.requests.get(1).startsWith("release/album?"), db.requests.get(1));

		assertEquals(3, tracks.size());
		AudioTrack karma = tracks.get(files.get(2));
		assertEquals("Radiohead feat. Guest", karma.getArtist());
		assertEquals("Karma Police", karma.getTitle());
		assertEquals("OK Computer", karma.getAlbum());
		assertEquals("Radiohead", karma.getAlbumArtist());
		assertEquals("Alternative Rock", karma.getGenre());
		assertEquals(new SimpleDate(1997, 6, 16), karma.getAlbumReleaseDate());
		assertEquals(6, karma.getTrack());
		assertEquals(3, karma.getTrackCount());
		assertEquals(1, karma.getMedium());
		assertEquals("rec-6", karma.getMBID());
		assertEquals("album", karma.getAlbumMBID());
		assertEquals("group", karma.getAlbumGroupMBID());

		// the cover of this edition, or else of another one
		assertEquals(List.of("https://coverartarchive.org/release/album/front-500", "https://coverartarchive.org/release-group/group/front-500"), CoverArt.findRemote(karma).stream().map(String::valueOf).toList());
		assertEquals("MusicBrainz", karma.getDatabase());

		// a typing mistake in the title is fine, a different song with a number that the album does not have is not
		assertEquals("Paranoid Android", tracks.get(files.get(1)).getTitle());
		assertNull(tracks.get(files.get(3)));
	}

	@Test
	public void songsAreLookedUpWithTheAlbumTheyWereFirstReleasedOn() throws Exception {
		MusicBrainz db = new MusicBrainz();

		AudioTrack track = db.lookupRecording(hint("/downloads/Queen - Bohemian Rhapsody.mp3"));

		assertEquals("Queen", track.getArtist());
		assertEquals("Bohemian Rhapsody", track.getTitle());
		assertEquals("A Night at the Opera", track.getAlbum());
		assertEquals("Queen", track.getAlbumArtist());
		assertEquals(11, track.getTrack());
		assertEquals(12, track.getTrackCount());
		assertEquals(new SimpleDate(1975, 11, 21), track.getAlbumReleaseDate());
		assertEquals("rec-q", track.getMBID());
		assertEquals("opera", track.getAlbumMBID());

		assertNull(db.lookupRecording(hint("/downloads/Nobody - Unknown Song.mp3")));
	}

}

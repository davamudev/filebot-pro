package dev.davamu.filebotpro.web;

import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.MediaTypes.*;
import static dev.davamu.filebotpro.util.FileUtilities.*;
import static dev.davamu.filebotpro.util.JsonUtilities.*;
import static dev.davamu.filebotpro.web.WebRequest.*;
import static java.nio.charset.StandardCharsets.*;
import static java.util.stream.Collectors.*;

import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import javax.swing.Icon;

import dev.davamu.filebotpro.Cache;
import dev.davamu.filebotpro.CacheType;
import dev.davamu.filebotpro.ResourceManager;

/**
 * Music from MusicBrainz (no key). Files are looked up by what is known about them: their tags, or else their file and folder names. The files of an album are
 * matched to the tracks of one release, so that they all get the same album; other files are looked up song by song.
 */
public class MusicBrainzClient implements MusicIdentificationService {

	// the API allows one request per second
	private static final FloodLimit REQUEST_LIMIT = new FloodLimit(1, 1100, TimeUnit.MILLISECONDS);

	private static final int MIN_SCORE = 85;
	private static final double MIN_TITLE_SIMILARITY = 0.75;

	private final String userAgent;
	private final Function<File, AudioTrack> tags;

	/**
	 * @param userAgent
	 *            application name, version and contact, which the API asks for
	 * @param tags
	 *            reads the tags of a file, or null
	 */
	public MusicBrainzClient(String userAgent, Function<File, AudioTrack> tags) {
		this.userAgent = userAgent;
		this.tags = tags;
	}

	@Override
	public String getIdentifier() {
		return "MusicBrainz";
	}

	@Override
	public Icon getIcon() {
		return ResourceManager.getIcon("search.musicbrainz");
	}

	@Override
	public Map<File, AudioTrack> lookup(Collection<File> files) throws Exception {
		Map<File, Hint> hints = new LinkedHashMap<File, Hint>();
		for (File file : filter(files, AUDIO_FILES)) {
			Hint hint = getHint(file, tags == null ? null : tags.apply(file));
			if (hint.title != null) {
				hints.put(file, hint);
			}
		}

		Map<File, AudioTrack> results = new LinkedHashMap<File, AudioTrack>();

		// albums first: one release for all the files of the album
		Map<String, List<File>> albums = hints.keySet().stream().filter(f -> hints.get(f).album != null).collect(groupingBy(f -> normalize(hints.get(f).artist) + '\n' + normalize(hints.get(f).album), LinkedHashMap::new, toList()));

		for (List<File> album : albums.values()) {
			try {
				results.putAll(lookupAlbum(album, hints));
			} catch (IOException e) {
				debug.warning(() -> String.format("%s: %s", getName(), e.getMessage()));
			}
		}

		// then song by song
		for (File file : hints.keySet()) {
			if (!results.containsKey(file)) {
				try {
					AudioTrack track = lookupRecording(hints.get(file));
					if (track != null) {
						results.put(file, track);
					}
				} catch (IOException e) {
					debug.warning(() -> String.format("%s: %s", getName(), e.getMessage()));
				}
			}
		}

		// in the order of the files
		Map<File, AudioTrack> ordered = new LinkedHashMap<File, AudioTrack>();
		hints.keySet().stream().filter(results::containsKey).forEach(f -> ordered.put(f, results.get(f)));
		return ordered;
	}

	protected Map<File, AudioTrack> lookupAlbum(List<File> files, Map<File, Hint> hints) throws Exception {
		Hint first = hints.get(files.get(0));
		int highestTrack = files.stream().map(f -> hints.get(f).track).filter(Objects::nonNull).reduce(files.size(), Math::max);

		String query = "release:" + quote(first.album) + (first.artist == null ? "" : " AND artist:" + quote(first.artist));
		Object response = request("release?query=" + encode(query, true) + "&limit=10&fmt=json");

		// the release that fits the files best: a good match by name with at least as many tracks as there are files
		Map<?, ?> release = streamJsonObjects(response, "releases").filter(r -> {
			Integer score = getInteger(r, "score");
			return score != null && score >= MIN_SCORE;
		}).min(Comparator.<Map<?, ?>, Boolean> comparing(r -> getTrackCount(r) < highestTrack).thenComparing(r -> !"Official".equals(getString(r, "status"))).thenComparing(r -> Math.abs(getTrackCount(r) - highestTrack)).thenComparing(r -> -getInteger(r, "score")).thenComparing(r -> Objects.toString(getString(r, "date"), "9999"))).orElse(null);

		Map<File, AudioTrack> results = new LinkedHashMap<File, AudioTrack>();
		if (release == null) {
			return results;
		}

		Object details = request("release/" + getString(release, "id") + "?inc=recordings+artist-credits+release-groups+genres&fmt=json");
		Map<?, ?>[] media = getMapArray(details, "media");

		for (File file : files) {
			Hint hint = hints.get(file);
			Map<?, ?> bestMedium = null;
			Map<?, ?> bestTrack = null;
			double bestScore = 0;

			for (Map<?, ?> medium : media) {
				for (Map<?, ?> track : getMapArray(medium, "tracks")) {
					double similarity = getSimilarity(hint.title, getString(track, "title"));
					boolean sameNumber = hint.track != null && hint.track.equals(getInteger(track, "position")) && (hint.disc == null || media.length == 1 || hint.disc.equals(getInteger(medium, "position")));

					// the track number counts if the title does not contradict it
					double score = similarity >= MIN_TITLE_SIMILARITY ? similarity + (sameNumber ? 1 : 0) : sameNumber && similarity >= 0.4 ? similarity : 0;
					if (score > bestScore) {
						bestScore = score;
						bestMedium = medium;
						bestTrack = track;
					}
				}
			}

			if (bestTrack != null) {
				results.put(file, getAudioTrack(asMap(details), bestMedium, bestTrack, media.length));
			}
		}

		return results;
	}

	protected AudioTrack lookupRecording(Hint hint) throws Exception {
		String query = "recording:" + quote(hint.title) + (hint.artist == null ? "" : " AND artist:" + quote(hint.artist));
		Object response = request("recording?query=" + encode(query, true) + "&limit=10&fmt=json");

		List<Map<?, ?>> recordings = streamJsonObjects(response, "recordings").filter(r -> {
			Integer score = getInteger(r, "score");
			return score != null && score >= MIN_SCORE && getSimilarity(hint.title, getString(r, "title")) >= MIN_TITLE_SIMILARITY && getArtist(r) != null;
		}).collect(toList());

		if (recordings.isEmpty()) {
			return null;
		}

		// the album the song was first released on: an official album that is no compilation, live album or soundtrack
		Comparator<Map<?, ?>> preferred = Comparator.<Map<?, ?>, Boolean> comparing(r -> hint.album == null || getSimilarity(hint.album, getString(r, "title")) < MIN_TITLE_SIMILARITY).thenComparing(r -> Objects.toString(getString(r, "date"), "9999"));

		Map<?, ?> recording = recordings.get(0);
		Map<?, ?> release = null;

		// the same song is often listed several times (studio, live, remaster): take the one with the earliest album
		for (Map<?, ?> candidate : recordings) {
			Map<?, ?> album = streamJsonObjects(candidate, "releases").filter(r -> {
				Map<?, ?> group = getMap(r, "release-group");
				return "Official".equals(getString(r, "status")) && "Album".equals(getString(group, "primary-type")) && getArray(group, "secondary-types").length == 0;
			}).min(preferred).orElse(null);

			if (album != null && (release == null || preferred.compare(album, release) < 0)) {
				recording = candidate;
				release = album;
			}
		}

		String artist = getArtist(recording);
		String title = getString(recording, "title");

		AudioTrack track = new AudioTrack(artist, title, null, getIdentifier());
		track.mbid = getString(recording, "id");

		if (release != null) {
			Map<?, ?> medium = getFirstMap(release, "media");
			Integer offset = getInteger(medium, "track-offset");

			track.album = getString(release, "title");
			track.albumMbid = getString(release, "id");
			track.albumGroupMbid = getString(getMap(release, "release-group"), "id");
			track.albumArtist = getArtist(release);
			track.albumReleaseDate = parseDate(getString(release, "date"));
			track.trackTitle = title;
			track.mediumIndex = getInteger(medium, "position");
			track.trackIndex = offset == null ? null : offset + 1;
			track.trackCount = getInteger(medium, "track-count");
		}

		return track;
	}

	protected AudioTrack getAudioTrack(Map<?, ?> release, Map<?, ?> medium, Map<?, ?> track, int mediumCount) {
		Map<?, ?> recording = getMap(track, "recording");
		String title = getString(track, "title");
		String artist = getArtist(track);
		String albumArtist = getArtist(release);

		// most played genre of the release, or of all its editions
		String genre = Stream.of(release, getMap(release, "release-group")).flatMap(it -> streamJsonObjects(it, "genres")).max(Comparator.comparing(g -> getInteger(g, "count") == null ? 0 : getInteger(g, "count"))).map(g -> getString(g, "name")).map(MusicBrainzClient::capitalize).orElse(null);

		AudioTrack audioTrack = new AudioTrack(artist != null ? artist : albumArtist, title, getString(release, "title"), albumArtist, title, genre, parseDate(getString(release, "date")), getInteger(medium, "position"), mediumCount, getInteger(track, "position"), getInteger(medium, "track-count"), getString(recording, "id"), getIdentifier());
		audioTrack.albumMbid = getString(release, "id");
		audioTrack.albumGroupMbid = getString(getMap(release, "release-group"), "id");
		return audioTrack;
	}

	private static int getTrackCount(Map<?, ?> release) {
		Integer count = getInteger(release, "track-count");
		return count == null ? 0 : count;
	}

	/**
	 * Artists as credited, e.g. Queen &amp; David Bowie
	 */
	protected static String getArtist(Map<?, ?> entity) {
		String artist = streamJsonObjects(entity, "artist-credit").map(it -> {
			String name = getString(it, "name");
			String join = Objects.toString(it.get("joinphrase"), "");
			return name == null ? "" : name + join;
		}).collect(joining());
		return artist.isBlank() ? null : artist.trim();
	}

	/**
	 * Dates may be a year, a year and month, or a day
	 */
	protected static SimpleDate parseDate(String date) {
		if (date == null) {
			return null;
		}
		Matcher m = DATE.matcher(date);
		if (!m.matches()) {
			return null;
		}
		return new SimpleDate(Integer.parseInt(m.group(1)), m.group(2) == null ? 1 : Integer.parseInt(m.group(2)), m.group(3) == null ? 1 : Integer.parseInt(m.group(3)));
	}

	private static final Pattern DATE = Pattern.compile("(\\d{4})(?:-(\\d{1,2}))?(?:-(\\d{1,2}))?");

	private static String capitalize(String s) {
		return Stream.of(s.split(" ")).map(w -> w.isEmpty() ? w : Character.toUpperCase(w.charAt(0)) + w.substring(1)).collect(joining(" "));
	}

	private static String quote(String s) {
		return '"' + s.replace("\\", " ").replace("\"", " ").trim() + '"';
	}

	/**
	 * What a file says about itself
	 */
	public static class Hint {

		public String artist;
		public String album;
		public String title;
		public Integer track;
		public Integer disc;

		@Override
		public String toString() {
			return String.format("%s | %s | %s | %s | %s", artist, album, disc, track, title);
		}
	}

	private static final Pattern TRACK_NUMBER = Pattern.compile("^(?:(\\d)[-.](?=\\d{2}\\b))?(\\d{1,3})(?:\\s*[-._]\\s*|\\s+)(?=\\S)");
	private static final Pattern DISC_FOLDER = Pattern.compile("(?:cd|dis[ck])\\s*(\\d{1,2})", Pattern.CASE_INSENSITIVE);
	private static final Pattern YEAR = Pattern.compile("^(?:[\\[(]?(?:19|20)\\d{2}[\\])]?\\s*[-.]?\\s+)|\\s*[\\[(](?:19|20)\\d{2}[\\])]\\s*$");
	private static final Pattern SEPARATOR = Pattern.compile("\\s+-\\s+");

	/**
	 * Artist, album, title and track number of a file: from its tags, or else from names like Artist/Album (Year)/03 - Title.mp3 or Artist - Album - 03 -
	 * Title.mp3
	 */
	public static Hint getHint(File file, AudioTrack tags) {
		Hint hint = new Hint();

		if (tags != null && tags.getTitle() != null) {
			hint.artist = tags.getAlbumArtist() != null ? tags.getAlbumArtist() : tags.getArtist();
			hint.album = tags.getAlbum();
			hint.title = tags.getTrackTitle() != null ? tags.getTrackTitle() : tags.getTitle();
			hint.track = tags.getTrack();
			hint.disc = tags.getMedium();
			return hint;
		}

		// file name: [disc-]track, then names
		String name = getNameWithoutExtension(file.getName()).replace('_', ' ').trim();
		List<String> parts = new ArrayList<String>();
		for (String part : SEPARATOR.split(name)) {
			Matcher number = TRACK_NUMBER.matcher(part + " ");
			if (hint.track == null && part.trim().matches("\\d{1,3}")) {
				hint.track = Integer.parseInt(part.trim());
			} else if (hint.track == null && parts.isEmpty() && number.find()) {
				hint.disc = number.group(1) == null ? null : Integer.parseInt(number.group(1));
				hint.track = Integer.parseInt(number.group(2));
				parts.add(part.substring(Math.min(number.end(), part.length())).trim());
			} else {
				parts.add(part.trim());
			}
		}
		parts.removeIf(String::isEmpty);

		if (parts.isEmpty()) {
			return hint;
		}

		hint.title = parts.get(parts.size() - 1);
		if (parts.size() >= 3) {
			hint.artist = parts.get(0);
			hint.album = parts.get(1);
		} else if (parts.size() == 2) {
			hint.artist = parts.get(0);
		}

		// folders: Artist/Album/Disc 1
		File folder = file.getParentFile();
		if (folder != null) {
			Matcher disc = DISC_FOLDER.matcher(folder.getName());
			if (disc.matches()) {
				hint.disc = Integer.parseInt(disc.group(1));
				folder = folder.getParentFile();
			}
		}

		if (folder != null && hint.album == null && hint.track != null) {
			String[] names = SEPARATOR.split(YEAR.matcher(folder.getName().replace('_', ' ')).replaceAll("").trim());
			if (names.length == 2) {
				hint.artist = hint.artist != null ? hint.artist : names[0].trim();
				hint.album = YEAR.matcher(names[1]).replaceAll("").trim();
			} else if (names.length == 1 && !names[0].isBlank()) {
				hint.album = names[0].trim();
				if (hint.artist == null && folder.getParentFile() != null && folder.getParentFile().getParentFile() != null) {
					hint.artist = folder.getParentFile().getName();
				}
			}
		}

		return hint;
	}

	protected static double getSimilarity(String a, String b) {
		String x = normalize(a);
		String y = normalize(b);
		if (x.isEmpty() || y.isEmpty()) {
			return 0;
		}
		if (x.equals(y)) {
			return 1;
		}

		// e.g. Karma Police (Remastered) or Karma Police - Live
		if (x.startsWith(y) || y.startsWith(x)) {
			return 0.8;
		}

		// edit distance
		int[] previous = new int[y.length() + 1];
		for (int j = 0; j <= y.length(); j++) {
			previous[j] = j;
		}
		for (int i = 1; i <= x.length(); i++) {
			int[] current = new int[y.length() + 1];
			current[0] = i;
			for (int j = 1; j <= y.length(); j++) {
				current[j] = Math.min(Math.min(current[j - 1], previous[j]) + 1, previous[j - 1] + (x.charAt(i - 1) == y.charAt(j - 1) ? 0 : 1));
			}
			previous = current;
		}
		return 1 - (double) previous[y.length()] / Math.max(x.length(), y.length());
	}

	private static String normalize(String s) {
		if (s == null) {
			return "";
		}
		return Normalizer.normalize(s, Normalizer.Form.NFKD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
	}

	protected Object request(String resource) throws Exception {
		String json = (String) Cache.getCache(getName(), CacheType.Weekly).computeIfAbsent(resource, it -> {
			Map<String, String> headers = new LinkedHashMap<String, String>();
			headers.put("User-Agent", userAgent);
			headers.put("Accept", "application/json");

			// the server asks to try again when it is busy
			for (int retry = 0;; retry++) {
				REQUEST_LIMIT.acquirePermit();
				try {
					return UTF_8.decode(fetch(new URL("https://musicbrainz.org/ws/2/" + resource), 0, null, headers, null)).toString();
				} catch (IOException e) {
					if (retry >= 4 || !e.getMessage().contains("response code: 503")) {
						throw e;
					}
					Thread.sleep(2000L << retry);
				}
			}
		});
		return readJson(json);
	}

}

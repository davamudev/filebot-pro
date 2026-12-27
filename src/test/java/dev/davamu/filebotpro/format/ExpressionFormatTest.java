package dev.davamu.filebotpro.format;

import static org.junit.jupiter.api.Assertions.*;

import java.util.stream.Stream;

import javax.script.ScriptException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import dev.davamu.filebotpro.Corpus;
import dev.davamu.filebotpro.media.MetaAttributes;

/**
 * Format expressions evaluated for an episode, a movie and a song without a file, so only bindings that need neither the file nor an online lookup are covered
 */
public class ExpressionFormatTest {

	private static final String EPISODE = "{\"@type\":\"Episode\",\"seriesName\":\"Firefly\",\"season\":1,\"episode\":1,\"title\":\"Serenity\",\"absolute\":1,\"airdate\":{\"year\":2002,\"month\":12,\"day\":20},\"id\":297999,\"seriesInfo\":{\"database\":\"TheTVDB\",\"order\":\"DVD\",\"language\":\"en\",\"type\":\"TV Series\",\"id\":78874,\"name\":\"Firefly\",\"aliasNames\":[\"Serenity\"],\"certification\":\"TV-14\",\"startDate\":{\"year\":2002,\"month\":9,\"day\":20},\"genres\":[\"Drama\",\"Science-Fiction\"],\"network\":\"FOX (US)\",\"rating\":9.5,\"ratingCount\":485,\"runtime\":45,\"status\":\"Ended\"}}";
	private static final String MOVIE = "{\"@type\":\"Movie\",\"year\":2009,\"imdbId\":499549,\"tmdbId\":19995,\"language\":\"en\",\"id\":19995,\"name\":\"Avatar\",\"aliasNames\":[]}";
	private static final String MOVIE_PART = "{\"@type\":\"MoviePart\",\"partIndex\":1,\"partCount\":2,\"year\":2009,\"imdbId\":499549,\"tmdbId\":19995,\"language\":\"en\",\"id\":19995,\"name\":\"Avatar\",\"aliasNames\":[]}";

	private static final String MUSIC = "{\"@type\":\"AudioTrack\",\"database\":\"ID3\",\"artist\":\"Leona Lewis\",\"title\":\"I See You\",\"album\":\"Avatar\",\"albumArtist\":\"James Horner\",\"trackTitle\":\"I See You\",\"albumReleaseDate\":{\"year\":2009,\"month\":12,\"day\":11},\"trackIndex\":14,\"trackCount\":14}";

	private static Object sample(String object) {
		switch (object) {
		case "episode":
			return MetaAttributes.toObject(EPISODE);
		case "movie":
			return MetaAttributes.toObject(MOVIE);
		case "moviepart":
			return MetaAttributes.toObject(MOVIE_PART);
		case "music":
			return MetaAttributes.toObject(MUSIC);
		default:
			throw new IllegalArgumentException("Unknown sample: " + object);
		}
	}

	private static String format(String format, String object) throws ScriptException {
		String value = new ExpressionFormat(format).format(new MediaBindingBean(sample(object), null));

		// folders are separated by the separator of the system
		return value.replace('\\', '/');
	}

	static Stream<Arguments> formats() {
		return Corpus.read("formats.tsv", 3);
	}

	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("formats")
	public void formats(String object, String format, String result) throws Exception {
		assertEquals(result, format(format, object));
	}

	@Test
	public void emptyValue() {
		// a format that yields nothing is an error and never an empty file name
		assertThrows(Exception.class, () -> format("{missing}", "movie"));
	}

	@Test
	public void syntaxError() {
		assertThrows(ScriptException.class, () -> new ExpressionFormat("{n"));
		assertThrows(ScriptException.class, () -> new ExpressionFormat("{n.}"));
	}

	@Test
	public void listsHaveTheirValues() throws Exception {
		assertEquals("[WEB-DL, WEB-DL]", format("{('Show.WEB-DL.x265' =~ /(?i)(web-dl|bluray)/)[0]}", "movie"));
		assertEquals("[[WEB-DL, WEB-DL]]", format("{('Show.WEB-DL.x265' =~ /(?i)(web-dl|bluray)/).findAll()}", "movie"));
		assertEquals("[Drama, Crime]", format("{['Drama', 'Crime']}", "movie"));
	}

}

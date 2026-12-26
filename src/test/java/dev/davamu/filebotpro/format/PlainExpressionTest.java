package dev.davamu.filebotpro.format;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import dev.davamu.filebotpro.ui.rename.Preset;

/**
 * Formats that can be taken from others, and formats that are code
 */
public class PlainExpressionTest {

	@ParameterizedTest
	@ValueSource(strings = { //
			"{plex}", //
			"{jellyfin.year.id}", //
			"Movies/{n} ({y})/{n} ({y}){subt}", //
			"Movies/{az}/{collection}/{n} ({y}) {edition} [{vf} {hdr} {acf}]", //
			"Anime/{n}/{n} - {absolute.pad(3)} - {t}", //
			"Photos/{dt.format('yyyy')}/{dt.format('yyyy-MM-dd HH.mm.ss')} {d.year}", //
			"{n.space('.').lower()}.{s00e00}.{vf}", //
			"{n.colon(' - ')} { t } {n.colon('.', \" - \")}", //
			"{order.DVD.sxe} {AnimeList.TheTVDB.sxe} {db.TheTVDB.s00e00} {db.TheTVDB.d.year} {localize.spa.n} {seasonize.s00e00}", //
			"{video.codecID} {media.Title} {mediaTags.Comment} {info.status} {info.certifications.DE} {series.name} {disc.title}", //
			"{bytes.GB} {bytes.format()} {vbr.Mbps} {fps.round()} {fps.format()} {runtime}", //
			"{f.name} {folder.name} {f.structurePathTail}", //
			"{genres.join(', ')} {tags.first()} {n.pad( 3 )}", //
			"{duration} {duration.format('HH_mm')} {lang.ISO3} {audioLanguages.ISO2} {plex.name} {jellyfin.id.tail}", //
			"/media/{n}", //
			"no expression", //
	})
	public void valuesAndTextFunctions(String format) {
		assertTrue(PlainExpression.isPlainFormat(format));
	}

	@Test
	public void defaultPresets() {
		for (Preset preset : Preset.getDefaultPresets()) {
			assertTrue(PlainExpression.isPlainFormat(preset.format), preset.format);
		}
	}

	@ParameterizedTest
	@ValueSource(strings = { //
			"{'calc'.execute()}", //
			"{n.execute()}", //
			"{[n].execute()}", //
			"{new File('x').text = 'y'}", //
			"{f.delete()}", //
			"{f.text = 'x'}", //
			"{System.env.PATH}", //
			"{System.exit(0)}", //
			"{java.lang.System.env}", //
			"{Runtime.runtime}", // a class, but {runtime} is a binding
			"{Runtime}", //
			"{n.class.forName('x')}", //
			"{evaluate('1')}", //
			"{include 'x'}", //
			"{unknown}", //
			"{any{n}{t}}", //
			"{n.pad({1})}", //
			"{n.space(\"${'calc'.execute()}\")}", //
			"{n.space(\"$n\")}", //
			"{n.space('\\u0027)'.execute())}", //
			"{n.pad(e)}", //
			"{n; t}", //
			"{n\n'calc'.execute()}", //
			"{n\n}", //
			"{n.space('a\nb')}", //
			"{n + t}", //
			"{n.&execute}", //
			"{n.@value}", //
			"{n?.t}", //
			"{n*.t}", //
			"{n./x/}", //
			"{n.'execute'()}", //
			"{n.\"${t}\"}", //
			"{}", //
			"{n", //
			"n}", //
			"{n}}", //
			"{{n}", //
	})
	public void code(String format) {
		assertFalse(PlainExpression.isPlainFormat(format));
	}

	/**
	 * Groovy gives every object properties that lead to its class, and from there to files of the application
	 */
	@ParameterizedTest
	@ValueSource(strings = { //
			"{n.class}", //
			"{n.metaClass}", //
			"{fn.properties}", //
			"{fn.metaPropertyValues.type}", //
			"{today.metaPropertyValues.value}", //
			"{today.metaPropertyValues.value.drop(4).first}", //
			"{today.year.class}", //
			"{info.class}", //
			"{info.properties}", //
			"{exif.metaClass}", //
			"{exif.metaPropertyValues.value}", //
			"{camera.Class}", //
			"{info.status.class}", //
			"{series.class}", //
			"{series.name.class}", //
			"{plex.class}", //
			"{plex.text}", //
			"{plex.parentFile}", //
			"{order.DVD.class}", //
			"{order.DVD.f.text}", //
			"{order.DVD.self}", //
			"{seasonize.class}", //
	})
	public void waysToTheClassOfAnObject(String format) {
		assertFalse(PlainExpression.isPlainFormat(format));
	}

	/**
	 * Other files, and what the server was started with (e.g. the tokens of media servers)
	 */
	@ParameterizedTest
	@ValueSource(strings = { //
			"{f.text}", //
			"{f.bytes}", //
			"{f.parentFile}", //
			"{f.parent.text}", //
			"{folder.files}", //
			"{folder.parentFile.files.first().text}", //
			"{files.first().text}", //
			"{files}", //
			"{home}", //
			"{drive}", //
			"{output}", //
			"{defines}", //
			"{defines.discord}", //
			"{label}", //
			"{self}", //
			"{self.defines}", //
			"{model}", //
			"{ffprobe}", //
			"{photo}", //
	})
	public void otherFilesAndSettings(String format) {
		assertFalse(PlainExpression.isPlainFormat(format));
	}

	/**
	 * A regular expression, a very long text or an endless loop would block all jobs that come after it
	 */
	@ParameterizedTest
	@ValueSource(strings = { //
			"{fn.pad(50000)}", //
			"{fn.truncate(1, '0*0*x')}", //
			"{fn.format('%999999999%')}", //
			"{n.pad(9, '')}", //
			"{n.replaceAll('(a*)*b', 'x')}", //
			"{n.after('(a*)*b')}", //
			"{n.match('(a*)*b')}", //
			"{n.replace('', 'xxxxxxxxxx')}", //
			"{n.space('a a').space('a a').space('a a').space('a a').space('a a')}", //
	})
	public void expressionsThatBlockTheServer(String format) {
		assertFalse(PlainExpression.isPlainFormat(format));
	}

	@Test
	public void longTextsAreCheckedAtOnce() {
		assertTimeoutPreemptively(java.time.Duration.ofSeconds(5), () -> {
			for (int length : new int[] { 1900, 1_000_000 }) {
				assertFalse(PlainExpression.isPlainExpression("n.pad(" + " ".repeat(length)));
				assertFalse(PlainExpression.isPlainExpression("n" + ".n".repeat(length / 2)));
				assertFalse(PlainExpression.isPlainFormat("{" + " ".repeat(length)));
				assertFalse(PlainExpression.isPlainFormat("{n.space('" + "(".repeat(length)));
			}
		});
	}

	@ParameterizedTest
	@ValueSource(strings = { "db.AniDB", "AnimeList.AniDB", "XEM.AniDB", "anime", " regular " })
	public void plainExpressions(String expression) {
		assertTrue(PlainExpression.isPlainExpression(expression));
	}

	@ParameterizedTest
	@ValueSource(strings = { "", " ", "{db.AniDB}", "y > 2000", "episode.derive('x')", "'calc'.execute()", "db.AniDB 'x'", "db", "db.AniDB.class" })
	public void codeExpressions(String expression) {
		assertFalse(PlainExpression.isPlainExpression(expression));
	}

}

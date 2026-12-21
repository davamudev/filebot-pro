package dev.davamu.filebotpro.ui.rename;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Words of the new name that the original path does not have are emphasized in the Rename panel
 */
public class TextColorizerTest {

	@ParameterizedTest(name = "{0} => {1}")
	@CsvSource(delimiter = '|', value = {
			// the new name only rearranges what the file name says
			"Inception.2010.1080p.BluRay.x264-SPARKS.mkv | Inception (2010) | Inception (2010)",
			"Firefly.S01E02.The.Train.Job.720p.mkv | Firefly - S01E02 - The Train Job | Firefly - S01E02 - The Train Job",
			"Firefly 1x02.mkv | Firefly - S01E02 | Firefly - S01E02",
			"Amelie.2001.FRENCH.DVDRip.avi | Amélie (2001) | Amélie (2001)",
			"Pans.Labyrinth.2006.mkv | Pan's Labyrinth (2006) | Pan&#39;s Labyrinth (2006)",
			"Season 1/01.mkv | Show - S01E01 | <b>Show</b> - S01E01",

			// the database adds the title
			"Firefly.S01E02.720p.mkv | Firefly - S01E02 - The Train Job | Firefly - S01E02 - <b>The</b> <b>Train</b> <b>Job</b>",

			// a match that does not fit the file name
			"Firefly.S01E02.720p.mkv | Firefly - S01E03 | Firefly - <b>S01E03</b>",
			"Inception.2010.mkv | Interstellar (2014) | <b>Interstellar</b> (<b>2014</b>)",
	})
	public void newWords(String original, String name, String html) {
		StringBuilder text = new StringBuilder();
		new TextColorizer("", "").colorizePath(text, new File(name), false, TextColorizer.words(original));

		assertEquals(html, text.toString());
	}

}

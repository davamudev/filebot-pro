package dev.davamu.filebotpro.subtitle;

import static dev.davamu.filebotpro.media.MediaDetection.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import dev.davamu.filebotpro.Language;
import dev.davamu.filebotpro.format.ExpressionFormat;
import dev.davamu.filebotpro.format.MediaBindingBean;
import dev.davamu.filebotpro.web.Movie;
import dev.davamu.filebotpro.web.OpenSubtitlesSubtitleDescriptor;
import dev.davamu.filebotpro.web.SubtitleDescriptor;

/**
 * The language and the tags in the names of subtitle files
 */
public class SubtitleTagsTest {

	private static String getLanguage(String name) {
		Language language = Language.getLanguage(releaseInfo.getSubtitleLanguageTag(name));
		return language == null ? null : language.getCode();
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', nullValues = "-", value = { //
			"Movie.eng | en | -", //
			"Movie.en | en | -", //
			"Movie_en | en | -", //
			"Movie.spa.forced | es | forced", //
			"Movie.spa-forced | es | forced", //
			"Movie.eng.FORCED | en | forced", //
			"Movie.eng.sdh | en | SDH", //
			"Movie.eng.hi | en | HI", //
			"Movie.eng.cc | en | cc", //
			"Movie.en.foreign | en | foreign", //
			"Movie.eng.default | en | default", //
			"Movie.eng.default.forced | en | default.forced", //
			"Movie.eng.sdh.forced | en | SDH.forced", //
			"Movie.forced.es | es | forced", //
			// languages of a region
			"Movie.mxn | mx | -", //
			"Movie.mxn.forced | mx | forced", //
			"Movie.es-419 | mx | -", //
			"Movie.es-MX | mx | -", //
			"Movie.pob | pb | -", //
			"Movie.pt-BR | pb | -", //
			"Movie.pt_br.forced | pb | forced", //
			"Movie.pt-PT | pt | -", //
			"Movie.en-US | en | -", //
			"Movie.en-GB | en | -", //
			"Movie.ca-ES | ca | -", //
			"Movie.fr-CA | qc | -", //
			"Movie.zh-CN | zh | -", //
			"Movie.zh-Hans | zh | -", //
			"Movie.zh-TW | tw | -", //
			"Movie.zh-Hant | tw | -", //
			// not a language
			"Movie | - | -", //
			"Movie.2009 | - | -", //
			"Movie.hi | - | -", //
			"Movie.forced | - | -", //
			"Movie.default | - | -", //
			"Eng.Default.2019 | - | -", //
			"English.2019.1080p | - | -" //
	})
	public void tags(String name, String language, String category) {
		assertEquals(language, getLanguage(name));
		assertEquals(category, releaseInfo.getSubtitleCategoryTag(name));
	}

	@Test
	public void everyLanguageThatIsDownloadedIsRecognized() {
		for (Language language : Language.availableLanguages()) {
			for (String name : language.getNames()) {
				assertEquals(language.getCode(), getLanguage(SubtitleUtilities.formatSubtitle("Movie", name, null)), name);
			}
		}
	}

	@ParameterizedTest
	@CsvSource({ "English, eng", "German, deu", "Portuguese (BR), pt-BR", "Spanish (LA), es-419", "Chinese (simplified), zho", "Chinese (traditional), zh-TW", "French (CA), fr-CA" })
	public void languageOfDownloads(String name, String code) {
		assertEquals("Movie." + code + ".srt", SubtitleUtilities.formatSubtitle("Movie", name, "srt"));
	}

	private static SubtitleDescriptor subtitle(Boolean forced, Boolean hearingImpaired) {
		Map<String, Object> attributes = new HashMap<String, Object>();
		attributes.put("release", "Avatar.2009.1080p");
		attributes.put("language", "en");
		attributes.put("foreign_parts_only", forced);
		attributes.put("hearing_impaired", hearingImpaired);
		return new OpenSubtitlesSubtitleDescriptor(attributes, Map.of("file_id", 1L), "English");
	}

	@Test
	public void namesOfDownloads() {
		File video = new File("Avatar (2009).mkv");
		assertEquals("Avatar (2009).eng.srt", SubtitleNaming.MATCH_VIDEO_ADD_LANGUAGE_TAG.format(video, subtitle(null, null), "srt"));
		assertEquals("Avatar (2009).eng.srt", SubtitleNaming.MATCH_VIDEO_ADD_LANGUAGE_TAG.format(video, subtitle(false, false), "srt"));
		assertEquals("Avatar (2009).eng.forced.srt", SubtitleNaming.MATCH_VIDEO_ADD_LANGUAGE_TAG.format(video, subtitle(true, false), "srt"));
		assertEquals("Avatar (2009).eng.forced.srt", SubtitleNaming.MATCH_VIDEO_ADD_LANGUAGE_TAG.format(video, subtitle(true, true), "srt"));
		assertEquals("Avatar (2009).eng.SDH.srt", SubtitleNaming.MATCH_VIDEO_ADD_LANGUAGE_TAG.format(video, subtitle(false, true), "srt"));
		assertEquals("Avatar (2009).srt", SubtitleNaming.MATCH_VIDEO.format(video, subtitle(true, true), "srt"));

		System.setProperty(SubtitleNaming.SDH_TAG, "false");
		try {
			assertEquals("Avatar (2009).eng.srt", SubtitleNaming.MATCH_VIDEO_ADD_LANGUAGE_TAG.format(video, subtitle(false, true), "srt"));
		} finally {
			System.clearProperty(SubtitleNaming.SDH_TAG);
		}
	}

	@Test
	public void languageOfTheUser() {
		assertEquals("mx", Language.findLanguage("es-419").getCode());
		assertEquals("pb", Language.findLanguage("pt-br").getCode());
		assertEquals("en", Language.findLanguage("eng").getCode());
	}

	@Test
	public void newNamesKeepTheTags(@TempDir Path folder) throws Exception {
		File file = Files.createFile(folder.resolve("Avatar.2009.eng.sdh.forced.srt")).toFile();
		assertEquals("Avatar.eng.SDH.forced", new ExpressionFormat("{n}{subt}").format(new MediaBindingBean(new Movie("Avatar", 2009), file, Map.of())));

		// codes that only this application knows
		File regional = Files.createFile(folder.resolve("Avatar.2009.mxn.forced.srt")).toFile();
		assertEquals("Avatar.es-419.forced", new ExpressionFormat("{n}{subt}").format(new MediaBindingBean(new Movie("Avatar", 2009), regional, Map.of())));
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = { //
			"Avatar.2009.mkv | Avatar.2009.eng.2.srt | .eng.2", //
			"Avatar.2009.mkv | Avatar.2009.eng.forced.2.srt | .eng.forced.2", //
			"Avatar.2009.mkv | Avatar.2009.en.12.srt | .eng.12", //
			"Avatar.2009.mkv | Avatar.2009.eng.srt | .eng", //
			// the number belongs to the title
			"Kill.Bill.Vol.2.mkv | Kill.Bill.Vol.2.eng.srt | .eng", //
			"Kill.Bill.Vol.2.mkv | Kill.Bill.Vol.2.eng.3.srt | .eng.3", //
			"Kill.Bill.Vol.2.mkv | Kill.Bill.Vol.2.srt | ", //
			"Avatar.2009.mkv | Avatar.2009.2.srt | " //
	})
	public void numbers(String video, String subtitle, String tags, @TempDir Path folder) throws Exception {
		Files.createFile(folder.resolve(video));
		File file = Files.createFile(folder.resolve(subtitle)).toFile();
		assertEquals("Avatar" + (tags == null ? "" : tags), new ExpressionFormat("{n}{subt}").format(new MediaBindingBean(new Movie("Avatar", 2009), file, Map.of())));
	}

	@Test
	public void forcedSubtitlesAreNotTheSecondPart(@TempDir Path folder) throws Exception {
		StringBuilder text = new StringBuilder();
		for (int i = 10; i < 60; i++) {
			text.append(String.format("%d\n00:00:%d,000 --> 00:00:%d,500\nText\n\n", i, i, i));
		}
		File full = Files.writeString(folder.resolve("Avatar.2009.eng.srt"), text).toFile(), forced = Files.writeString(folder.resolve("Avatar.2009.eng.forced.srt"), text).toFile();
		assertEquals(2, groupByMediaCharacteristics(List.of(full, forced)).size());
	}

}

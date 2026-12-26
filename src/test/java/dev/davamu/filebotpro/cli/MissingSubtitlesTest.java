package dev.davamu.filebotpro.cli;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

import javax.swing.Icon;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import dev.davamu.filebotpro.Language;
import dev.davamu.filebotpro.subtitle.SubtitleNaming;
import dev.davamu.filebotpro.subtitle.SubtitleOptions;
import dev.davamu.filebotpro.subtitle.SubtitleUtilities;
import dev.davamu.filebotpro.web.OpenSubtitlesSubtitleDescriptor;
import dev.davamu.filebotpro.web.SubtitleDescriptor;
import dev.davamu.filebotpro.web.VideoHashSubtitleService;

/**
 * Which subtitles a video still needs, and which ones are taken
 */
public class MissingSubtitlesTest {

	private static final File VIDEO = new File("/media/Avatar (2009).mkv");

	@ParameterizedTest
	@CsvSource(delimiter = '|', nullValues = "-", value = { //
			// options | language | subtitles that are there | full one missing | forced one missing
			"- | en | - | true | true", //
			"- | en | Avatar (2009).eng.srt | false | true", //
			"- | en | Avatar (2009).en.srt | false | true", //
			"- | en | Avatar (2009).eng.SDH.srt | false | true", //
			"- | en | Avatar (2009).eng.2.srt | false | true", //
			"- | en | Avatar (2009).eng.forced.2.srt | true | false", //
			"- | en | Avatar (2009).spa.srt | true | true", //
			"- | en | Avatar (2009).srt | true | true", //
			"- | en | Avatar 2 (2022).eng.srt | true | true", //
			// a forced subtitle is not the subtitle of a video
			"- | en | Avatar (2009).eng.forced.srt | true | false", //
			"- | en | Avatar (2009).eng.sdh.forced.srt | true | false", //
			"- | en | Avatar (2009).eng.srt, Avatar (2009).eng.forced.srt | false | false", //
			// only for the hearing impaired
			"hearingImpairedSubtitles=only | en | Avatar (2009).eng.srt | true | true", //
			"hearingImpairedSubtitles=only | en | Avatar (2009).eng.cc.srt | false | true", //
			"hearingImpairedSubtitles=exclude | en | Avatar (2009).eng.SDH.srt | false | true", //
			// Spanish from Latin America is mostly tagged as Spanish
			"- | mx | Avatar (2009).es-419.srt | false | true", //
			"- | mx | Avatar (2009).mxn.srt | false | true", //
			"- | mx | Avatar (2009).spa.srt | false | true", //
			"- | es | Avatar (2009).es-419.srt | true | true", //
			// OpenSubtitles does not tell these languages apart
			"- | qc | Avatar (2009).fra.srt | false | true", //
			"- | qc | Avatar (2009).fr-CA.srt | false | true", //
			"- | fr | Avatar (2009).fr-CA.srt | true | true", //
			"- | hk | Avatar (2009).zh-TW.srt | false | true" //
	})
	public void missing(String define, String language, String files, boolean full, boolean forced) {
		Map<String, String> defines = define == null ? Map.of() : Map.of(define.split("=")[0], define.split("=")[1]);
		List<File> subtitles = files == null ? List.of() : Stream.of(files.split(", ")).map(f -> new File(VIDEO.getParentFile(), f)).toList();
		assertEquals(full, CmdlineOperations.isMissing(VIDEO, subtitles, Language.getLanguage(language), false, SubtitleNaming.MATCH_VIDEO_ADD_LANGUAGE_TAG, SubtitleOptions.of(defines)));
		assertEquals(forced, CmdlineOperations.isMissing(VIDEO, subtitles, Language.getLanguage(language), true, SubtitleNaming.MATCH_VIDEO_ADD_LANGUAGE_TAG, SubtitleOptions.of(defines)));
	}

	@Test
	public void namesWithoutLanguage() {
		List<File> forced = List.of(new File("/media/Avatar (2009).eng.forced.srt")), other = List.of(new File("/media/Titanic.srt"));
		assertFalse(CmdlineOperations.isMissing(VIDEO, forced, Language.getLanguage("en"), false, SubtitleNaming.MATCH_VIDEO, SubtitleOptions.getDefault()));
		assertTrue(CmdlineOperations.isMissing(VIDEO, other, Language.getLanguage("en"), false, SubtitleNaming.MATCH_VIDEO, SubtitleOptions.getDefault()));
		assertFalse(CmdlineOperations.isMissing(VIDEO, other, Language.getLanguage("en"), false, SubtitleNaming.ORIGINAL, SubtitleOptions.getDefault()));
	}

	@Test
	public void kinds() {
		assertEquals(List.of(false), SubtitleOptions.getDefault().getKinds(SubtitleNaming.MATCH_VIDEO_ADD_LANGUAGE_TAG));
		assertEquals(List.of(false, true), SubtitleOptions.of(Map.of("forcedSubtitles", "include")).getKinds(SubtitleNaming.MATCH_VIDEO_ADD_LANGUAGE_TAG));
		assertEquals(List.of(true), SubtitleOptions.of(Map.of("forcedSubtitles", "Only")).getKinds(SubtitleNaming.MATCH_VIDEO_ADD_LANGUAGE_TAG));

		// both would have the same name
		assertEquals(List.of(false), SubtitleOptions.of(Map.of("forcedSubtitles", "include")).getKinds(SubtitleNaming.MATCH_VIDEO));
		assertThrows(IllegalArgumentException.class, () -> SubtitleOptions.of(Map.of("forcedSubtitles", "yes")));
	}

	private static SubtitleDescriptor subtitle(int id, boolean forced, boolean hearingImpaired) {
		Map<String, Object> attributes = new HashMap<String, Object>();
		attributes.put("release", "Avatar (2009)");
		attributes.put("foreign_parts_only", forced);
		attributes.put("hearing_impaired", hearingImpaired);
		return new OpenSubtitlesSubtitleDescriptor(attributes, Map.of("file_id", id), "English");
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = { //
			"exclude | include | false | 2, 3", //
			"exclude | exclude | false | 3", //
			"exclude | only | false | 2", //
			"include | exclude | true | 1, 4", //
			"only | include | true | 1, 4" //
	})
	public void downloads(String forced, String hearingImpaired, boolean kind, String expected) throws Exception {
		VideoHashSubtitleService service = new VideoHashSubtitleService() {

			@Override
			public Map<File, List<SubtitleDescriptor>> getSubtitleList(File[] files, Locale locale) {
				return Map.of(VIDEO, List.of(subtitle(1, true, false), subtitle(2, false, true), subtitle(3, false, false), subtitle(4, true, true)));
			}

			@Override
			public String getName() {
				return "Test";
			}

			@Override
			public String getIdentifier() {
				return "Test";
			}

			@Override
			public URI getLink() {
				return null;
			}

			@Override
			public Icon getIcon() {
				return null;
			}
		};

		SubtitleOptions options = SubtitleOptions.of(Map.of("forcedSubtitles", forced, "hearingImpairedSubtitles", hearingImpaired));
		List<String> ids = new ArrayList<String>();
		SubtitleUtilities.lookupSubtitlesByHash(service, List.of(VIDEO), Locale.ENGLISH, options.getFilter(kind), true, true).values().forEach(v -> v.forEach(s -> ids.add(String.valueOf(((OpenSubtitlesSubtitleDescriptor) s).getFileId()))));
		assertEquals(List.of(expected.split(", ")), ids.stream().sorted().toList());
	}

}

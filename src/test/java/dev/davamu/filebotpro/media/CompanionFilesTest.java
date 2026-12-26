package dev.davamu.filebotpro.media;

import static java.util.stream.Collectors.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import dev.davamu.filebotpro.format.MediaBindingBean;
import dev.davamu.filebotpro.similarity.Match;
import dev.davamu.filebotpro.web.Episode;
import dev.davamu.filebotpro.web.Movie;

/**
 * The video that subtitles, artwork and other files belong to
 */
public class CompanionFilesTest {

	private static final File MEDIA = new File("/volume1/media").getAbsoluteFile();

	private static File file(String path) {
		return new File(MEDIA, path);
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', nullValues = "-", value = { //
			"A/Avatar.en.srt | A/Avatar.mkv", //
			"A/Subs/Avatar.en.srt | A/Avatar.mkv", //
			// the video with the longest name, and not the first one
			"A/Avatar.Uncut.srt | A/Avatar.Uncut.mkv", //
			"A/Avatar.Uncut.en.srt | A/Avatar.Uncut.mkv", //
			"A/Avatar.Uncut.CD1.en.srt | A/Avatar.Uncut.mkv", //
			"A/Avatar.Unrated.en.srt | A/Avatar.mkv", //
			"A/Avatar.Uncut2.en.srt | A/Avatar.mkv", //
			// the closest one
			"A/Extras/Avatar.en.srt | A/Extras/Avatar.mkv", //
			// nothing in common
			"A/Avatar2.en.srt | -", //
			"A/Subs/2_English.srt | -", //
			"B/Avatar.en.srt | -", //
			"Avatar.en.srt | -" //
	})
	public void mediaFile(String path, String mediaFile) {
		List<File> videos = Stream.of("A/Avatar.mkv", "A/Avatar.mp4", "A/Avatar.Uncut.mkv", "A/Extras/Avatar.mkv").map(CompanionFilesTest::file).collect(toList());
		assertEquals(mediaFile == null ? null : file(mediaFile), CompanionFiles.getMediaFile(file(path), videos));
	}

	@Test
	public void episodes() {
		Episode pilot = new Episode("Firefly", 1, 1, "Serenity"), extra = new Episode("Firefly", 0, 1, "Here's How It Was");
		List<Match<File, ?>> matches = List.of(new Match<File, Episode>(file("Firefly.S01E01.mkv"), pilot), new Match<File, Episode>(file("Firefly.S01E01.Extra.mkv"), extra));
		Map<File, Object> companions = CompanionFiles.matchEpisodeCompanionFiles(List.of(file("Firefly.S01E01.jpg"), file("Firefly.S01E01.Extra.jpg"), file("Firefly.jpg")), matches).stream().collect(toMap(Match::getValue, Match::getCandidate));
		assertEquals(Map.of(file("Firefly.S01E01.jpg"), pilot, file("Firefly.S01E01.Extra.jpg"), extra), companions);
	}

	@Test
	public void subtitlesReadTheMediaInfoOfTheirOwnVersion() {
		Movie avatar = new Movie("Avatar", 2009);
		File subtitles = file("Avatar.2009.Uncut.en.srt"), video = file("Avatar.2009.mkv"), uncut = file("Avatar.2009.Uncut.mkv");
		Map<File, Object> context = new java.util.LinkedHashMap<File, Object>();
		Stream.of(video, uncut, subtitles).forEach(f -> context.put(f, avatar));
		assertEquals(uncut, new MediaBindingBean(avatar, subtitles, context).getInferredMediaFile());
	}

}

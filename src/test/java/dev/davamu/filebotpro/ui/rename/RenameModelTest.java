package dev.davamu.filebotpro.ui.rename;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.davamu.filebotpro.media.ExistingFolders;
import dev.davamu.filebotpro.similarity.Match;
import dev.davamu.filebotpro.web.Episode;
import dev.davamu.filebotpro.web.Movie;
import dev.davamu.filebotpro.web.SeriesInfo;

/**
 * Which rows are marked as ones to check
 */
public class RenameModelTest {

	private static final File MATRIX = new File("/media/Movies/The.Matrix.1999.mkv");

	private final RenameModel model = new RenameModel();

	private float probability(int index) throws Exception {
		// the match is checked when the new name is written
		model.names().get(index).get(10, TimeUnit.SECONDS);
		return model.getMatchProbability(index);
	}

	private void add(Object value, File file) {
		model.matches().add(new Match<Object, File>(value, file));
	}

	@AfterEach
	public void restore() {
		System.clearProperty(RenameModel.MOVIE_WARNINGS);
	}

	@Test
	public void moviesThatDoNotFitTheirFile() throws Exception {
		add(new Movie("The Matrix", 1999), MATRIX);
		add(new Movie("Inception", 2010), MATRIX);
		assertEquals(1, probability(0));
		assertEquals(0.5f, probability(1));

		// also after the names have been written again
		model.setPreserveExtension(false);
		assertEquals(0.5f, probability(1));
	}

	@Test
	public void seriesThatAlreadyHaveAFolder(@TempDir Path folder) throws Exception {
		SeriesInfo info = new SeriesInfo();
		info.setDatabase("TheTVDB");
		info.setId(78874);
		info.setName("Firefly");
		Episode episode = new Episode("Firefly", 1, 2, "The Train Job", null, null, null, null, info);

		Files.createDirectories(folder.resolve("Firefly [tvdbid-78874]/Season 1"));
		File file = Files.writeString(folder.resolve("firefly.s01e02.mkv"), "video").toFile();
		model.useFormatter(Episode.class, new ExpressionFormatter("{n} (2002)/Season {s.pad(2)}/{n} - {s00e00}", null, Episode.class));
		model.setOutputFolder(folder.toFile());
		add(episode, file);

		assertEquals(folder.resolve("Firefly [tvdbid-78874]/Season 1/Firefly - S01E02").toString(), model.names().get(0).get(20, TimeUnit.SECONDS));
		assertTrue(model.names().get(0).isExistingFolder());

		// as the format says
		System.setProperty(ExistingFolders.PROPERTY, ExistingFolders.FORMAT);
		try {
			model.setPreserveExtension(!model.preserveExtension());
			assertTrue(model.names().get(0).get(20, TimeUnit.SECONDS).startsWith(folder.resolve("Firefly (2002)/Season 01/Firefly - S01E02").toString()));
			assertFalse(model.names().get(0).isExistingFolder());
		} finally {
			System.clearProperty(ExistingFolders.PROPERTY);
		}
	}

	@Test
	public void moviesThatTheUserHasPicked() throws Exception {
		add(new Movie("Inception", 2010), MATRIX);
		assertEquals(0.5f, probability(0));

		model.confirm(model.getMatch(0));
		assertEquals(1, probability(0));

		// but not another movie for that file
		model.values().set(0, new Movie("Titanic", 1997));
		assertEquals(0.5f, probability(0));
	}

	@Test
	public void warningsCanBeTurnedOff() throws Exception {
		System.setProperty(RenameModel.MOVIE_WARNINGS, "false");
		add(new Movie("Inception", 2010), MATRIX);
		assertEquals(1, probability(0));
	}

	@Test
	public void subtitlesOfASubsFolder(@TempDir Path folder) throws Exception {
		Files.createDirectories(folder.resolve("Subs"));
		File video = Files.createFile(folder.resolve("The.Matrix.1999.mkv")).toFile(), subtitle = Files.createFile(folder.resolve("Subs/2_English.srt")).toFile(), other = Files.createFile(folder.resolve("Subs/3_English.srt")).toFile();
		Movie matrix = new Movie("The Matrix", 1999);
		add(matrix, video);
		add(matrix.clone(), subtitle);
		add(matrix.clone(), other);

		assertEquals(1, probability(0));
		assertEquals(1, probability(1));
		assertEquals("The Matrix (1999)", model.names().get(0).toString());
		assertEquals("The Matrix (1999).eng", model.names().get(1).toString());
		assertEquals("The Matrix (1999).eng.2", model.names().get(2).get(10, TimeUnit.SECONDS));

		// next to the video
		assertEquals(Map.of(video, new File("The Matrix (1999).mkv"), subtitle, new File(folder.toFile(), "The Matrix (1999).eng.srt"), other, new File(folder.toFile(), "The Matrix (1999).eng.2.srt")), model.getRenameMap());

		// a name that the user has typed is what it is
		model.values().set(1, "My name");
		model.names().get(1).get(10, TimeUnit.SECONDS);
		assertEquals(new File("My name.srt"), model.getRenameMap().get(subtitle));
	}

	@Test
	public void namesThatTheUserHasTyped() throws Exception {
		Movie matrix = new Movie("The Matrix", 1999);
		File subtitle = new File("/media/Movies/The.Matrix.1999.en.srt");
		add(matrix, MATRIX);
		add(matrix, subtitle);

		// the match stays, and the other file with the same match has its own name
		model.setName(0, "My 1.5 name");
		assertEquals(matrix, model.getMatch(0).getValue());
		assertEquals("My 1.5 name", model.names().get(0).get(10, TimeUnit.SECONDS));
		assertEquals("The Matrix (1999)", model.names().get(1).get(10, TimeUnit.SECONDS));
		assertEquals(new File("My 1.5 name.mkv"), model.getRenameMap().get(MATRIX));

		// also with another format, and with the extension
		model.useFormatter(Movie.class, new ExpressionFormatter("{n}", null, Movie.class));
		assertEquals("My 1.5 name", model.names().get(0).get(10, TimeUnit.SECONDS));
		model.setPreserveExtension(false);
		assertEquals("My 1.5 name.mkv", model.names().get(0).get(10, TimeUnit.SECONDS));
		model.setName(0, "Another name.mkv");
		assertEquals("Another name.mkv", model.names().get(0).get(10, TimeUnit.SECONDS));
		model.setPreserveExtension(true);
		assertEquals("Another name", model.names().get(0).get(10, TimeUnit.SECONDS));

		// the name goes along with the match if the rows are moved
		Object value = model.values().get(0);
		model.values().set(0, model.values().get(1));
		model.values().set(1, value);
		assertEquals("The Matrix", model.names().get(0).get(10, TimeUnit.SECONDS));
		assertEquals("Another name", model.names().get(1).get(10, TimeUnit.SECONDS));

		// a new match has the name of the format
		model.values().set(1, matrix.clone());
		assertEquals("The Matrix", model.names().get(1).get(10, TimeUnit.SECONDS));
	}

	@Test
	public void typedNamesOfFilesWithoutMatch() throws Exception {
		add("Some name.mkv", MATRIX);
		model.setName(0, "My name");
		assertEquals("My name.mkv", model.getMatch(0).getValue());
	}

	@Test
	public void typedNamesKeepWhatTheUserHasPicked() throws Exception {
		add(new Movie("Inception", 2010), MATRIX);
		model.confirm(model.getMatch(0));
		model.setName(0, "My name");
		assertEquals(1, probability(0));
	}

	@Test
	public void subtitlesInSeveralLanguages() throws Exception {
		Movie matrix = new Movie("The Matrix", 1999);
		add(matrix, MATRIX);
		add(matrix.clone(), new File("/media/Movies/The.Matrix.1999.en.srt"));
		assertEquals("The Matrix (1999)", model.names().get(1).get(10, TimeUnit.SECONDS));

		add(matrix.clone(), new File("/media/Movies/The.Matrix.1999.es.srt"));
		assertEquals("The Matrix (1999).spa", model.names().get(2).get(10, TimeUnit.SECONDS));
	}

	@Test
	public void subtitlesInTheSameLanguage(@TempDir Path folder) throws Exception {
		Files.createDirectories(folder.resolve("Subs"));
		File video = Files.createFile(folder.resolve("The.Matrix.1999.mkv")).toFile(), first = Files.createFile(folder.resolve("Subs/2_English.srt")).toFile(), second = Files.createFile(folder.resolve("Subs/3_English.srt")).toFile();
		model.useFormatter(Movie.class, new ExpressionFormatter("{ny}{'.'+lang.ISO2}", null, Movie.class));
		Movie matrix = new Movie("The Matrix", 1999);
		add(matrix, video);
		add(matrix.clone(), first);
		add(matrix.clone(), second);
		for (int i = 0; i < 3; i++) {
			model.names().get(i).get(10, TimeUnit.SECONDS);
		}

		// as in the command line, none of them is left behind
		assertEquals(Map.of(video, new File("The Matrix (1999).mkv"), first, new File(folder.toFile(), "The Matrix (1999).en.srt"), second, new File(folder.toFile(), "The Matrix (1999).en.2.srt")), model.getRenameMap());
	}

	@Test
	public void outputFolder(@TempDir Path folder) throws Exception {
		File output = folder.resolve("Library").toFile(), file = new File("/media/Movies/The.Matrix.1999.mkv"), subtitle = new File("/media/Movies/The.Matrix.1999.es.srt");
		Movie matrix = new Movie("The Matrix", 1999);
		add(matrix, file);
		add(matrix.clone(), subtitle);
		model.useFormatter(Movie.class, new ExpressionFormatter("Movies/{ny}/{ny}", null, Movie.class));
		model.setOutputFolder(output);
		assertEquals(Map.of(file, new File(output, "Movies/The Matrix (1999)/The Matrix (1999).mkv"), subtitle, new File(output, "Movies/The Matrix (1999)/The Matrix (1999).srt")), names());

		// a full path in the format comes first
		File other = folder.resolve("Other/movie").toFile();
		model.useFormatter(Movie.class, new ExpressionFormatter(other.getPath().replace('\\', '/'), null, Movie.class));
		assertEquals(new File(other.getPath() + ".mkv"), names().get(file));

		// but nothing gets out of the folder by accident
		model.useFormatter(Movie.class, new ExpressionFormatter("../{ny}", null, Movie.class));
		assertThrows(ExecutionException.class, () -> model.names().get(0).get(10, TimeUnit.SECONDS));

		model.useFormatter(Movie.class, null);
		assertEquals(new File(output, "The Matrix (1999).mkv"), names().get(file));
		model.setOutputFolder(null);
		assertEquals(new File("The Matrix (1999).mkv"), names().get(file));
	}

	private Map<File, File> names() throws Exception {
		for (int i = 0; i < model.names().size(); i++) {
			model.names().get(i).get(10, TimeUnit.SECONDS);
		}
		return model.getRenameMap();
	}

	@Test
	public void episodesThatTheUserHasPicked() throws Exception {
		File one = new File("/media/TV/Firefly S01E01.mkv"), wrong = new File("/media/TV/Firefly S01E30.mkv"), first = new File("/media/TV/first.mkv"), second = new File("/media/TV/second.mkv");
		add(new Episode("Firefly", 1, 1, "Serenity"), one);
		add(new Episode("Firefly", 1, 7, "Jaynestown"), wrong);
		add(null, first);
		add(null, second);
		assertTrue(probability(1) < 1);

		assertEquals(1, model.choose(wrong, new Episode("Firefly", 1, 3, "Our Mrs. Reynolds")));
		assertEquals(1, probability(1));
		assertEquals("Firefly - 1x03 - Our Mrs. Reynolds", model.names().get(1).toString());

		// also after the names have been written again
		model.setPreserveExtension(false);
		assertEquals(1, probability(1));

		// a file without a match moves up, and none of the others is lost
		assertEquals(2, model.choose(second, new Episode("Firefly", 1, 4, "Shindig")));
		assertEquals(List.of(one, wrong, second, first), model.files());
		assertEquals(3, model.names().size());
		assertEquals(3, model.values().size());
		probability(2);
		assertEquals(Set.of(one, wrong, second), model.getRenameMap().keySet());

		assertEquals(3, model.choose(first, new Episode("Firefly", 1, 5, "Safe")));
		probability(3);
		assertEquals(4, model.getRenameMap().size());
		assertEquals(-1, model.choose(new File("/media/TV/gone.mkv"), new Episode("Firefly", 1, 5, "Safe")));
	}

	@Test
	public void episodes() throws Exception {
		add(new Episode("Firefly", 1, 2, "Bushwhacked"), new File("/media/TV/Firefly S01E02.mkv"));
		add(new Episode("Firefly", 1, 2, "Bushwhacked"), new File("/media/TV/Firefly S01E03.mkv"));
		assertEquals(1, probability(0));
		assertTrue(probability(1) < 1);
	}

}

package dev.davamu.filebotpro.ui.rename;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dev.davamu.filebotpro.similarity.Match;
import dev.davamu.filebotpro.web.Episode;
import dev.davamu.filebotpro.web.Movie;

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
	public void episodes() throws Exception {
		add(new Episode("Firefly", 1, 2, "Bushwhacked"), new File("/media/TV/Firefly S01E02.mkv"));
		add(new Episode("Firefly", 1, 2, "Bushwhacked"), new File("/media/TV/Firefly S01E03.mkv"));
		assertEquals(1, probability(0));
		assertTrue(probability(1) < 1);
	}

}

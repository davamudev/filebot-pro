package dev.davamu.filebotpro.cli;

import static java.util.Collections.*;
import static java.util.stream.Collectors.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import javax.swing.Icon;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.davamu.filebotpro.RenameAction;
import dev.davamu.filebotpro.StandardRenameAction;
import dev.davamu.filebotpro.format.ExpressionFileFormat;
import dev.davamu.filebotpro.web.Movie;
import dev.davamu.filebotpro.web.MovieIdentificationService;

/**
 * Renames several files of a movie on disk, with a database that only knows Avatar
 */
public class RenameMovieTest {

	@TempDir
	Path folder;

	private static final MovieIdentificationService DATABASE = new MovieIdentificationService() {

		@Override
		public List<Movie> searchMovie(String query, Locale locale) {
			return singletonList(new Movie("Avatar", new String[0], 2009, 499549, 19995, Locale.ENGLISH));
		}

		@Override
		public Movie getMovieDescriptor(Movie movie, Locale locale) {
			return movie;
		}

		@Override
		public String getIdentifier() {
			return "Test";
		}

		@Override
		public Icon getIcon() {
			return null;
		}
	};

	private List<String> rename(String format, ConflictAction conflict, String... names) throws Exception {
		List<File> files = new ArrayList<File>();
		for (String name : names) {
			Files.createDirectories(folder.resolve(name).getParent());
			files.add(Files.writeString(folder.resolve(name), name).toFile());
		}

		new CmdlineOperations().renameMovie(files, StandardRenameAction.MOVE, conflict, folder.toFile(), format == null ? null : new ExpressionFileFormat(format), DATABASE, "Avatar", null, Locale.ENGLISH, true, null);

		try (Stream<Path> tree = Files.walk(folder)) {
			// the new name, and what is in the file
			List<String> result = new ArrayList<String>();
			for (Path file : tree.filter(Files::isRegularFile).sorted().collect(toList())) {
				result.add(folder.relativize(file).toString().replace('\\', '/') + " = " + Files.readString(file));
			}
			return result;
		}
	}

	@Test
	public void editionsWithoutFormat() throws Exception {
		assertEquals(List.of("Avatar (2009) - Extended.mkv = Avatar.2009.Extended.mkv", "Avatar (2009).mkv = Avatar.2009.mkv"), rename(null, ConflictAction.AUTO, "Avatar.2009.mkv", "Avatar.2009.Extended.mkv"));
	}

	@Test
	public void onlyFileWithoutFormat() throws Exception {
		assertEquals(List.of("Avatar (2009).mkv = Avatar.2009.Extended.mkv"), rename(null, ConflictAction.AUTO, "Avatar.2009.Extended.mkv"));
	}

	@Test
	public void partsWithoutFormat() throws Exception {
		assertEquals(List.of("Avatar (2009) [CD1].avi = Avatar.2009.CD1.avi", "Avatar (2009) [CD2].avi = Avatar.2009.CD2.avi"), rename(null, ConflictAction.AUTO, "Avatar.2009.CD1.avi", "Avatar.2009.CD2.avi"));
	}

	@Test
	public void editionsAreNotReplacedByEachOther() throws Exception {
		for (ConflictAction action : List.of(ConflictAction.AUTO, ConflictAction.OVERRIDE, ConflictAction.SKIP)) {
			List<String> files = rename("{n} ({y})", action, "Avatar.2009.mkv", "Avatar.2009.Extended.mkv");
			assertEquals(2, files.size(), action + ": " + files);
			Files.delete(folder.resolve("Avatar (2009).mkv"));
		}
	}

	@Test
	public void subtitlesGoWithTheirVersion() throws Exception {
		assertEquals(List.of( //
				"Movies/Avatar (2009) {edition-Uncut}/Avatar (2009) {edition-Uncut}.eng.srt = Avatar.2009.Uncut.en.srt", //
				"Movies/Avatar (2009) {edition-Uncut}/Avatar (2009) {edition-Uncut}.mkv = Avatar.2009.Uncut.mkv", //
				"Movies/Avatar (2009)/Avatar (2009).eng.srt = Avatar.2009.en.srt", //
				"Movies/Avatar (2009)/Avatar (2009).mkv = Avatar.2009.mkv" //
		), rename("{plex}", ConflictAction.AUTO, "Avatar.2009.mkv", "Avatar.2009.en.srt", "Avatar.2009.Uncut.mkv", "Avatar.2009.Uncut.en.srt"));
	}

}

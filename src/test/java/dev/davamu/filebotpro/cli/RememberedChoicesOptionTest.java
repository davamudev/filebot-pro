package dev.davamu.filebotpro.cli;

import static java.util.stream.Collectors.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.davamu.filebotpro.RememberedChoices;
import dev.davamu.filebotpro.RememberedChoices.Key;
import dev.davamu.filebotpro.StandardRenameAction;
import dev.davamu.filebotpro.format.ExpressionFileFormat;
import dev.davamu.filebotpro.web.Episode;
import dev.davamu.filebotpro.web.EpisodeListProvider;
import dev.davamu.filebotpro.web.Movie;
import dev.davamu.filebotpro.web.MovieIdentificationService;
import dev.davamu.filebotpro.web.SearchResult;
import dev.davamu.filebotpro.web.SeriesInfo;
import dev.davamu.filebotpro.web.SortOrder;

/**
 * The command line only uses the choices of the window if it is told to
 */
public class RememberedChoicesOptionTest {

	private static final String DATABASE = "RememberedChoicesOptionTest";

	@TempDir
	Path folder;

	private final RememberedChoices choices = RememberedChoices.getInstance();

	@BeforeEach
	public void remember() {
		choices.put(DATABASE, new Key("zorblax", ""), new Movie("Zorblax", new String[0], 2021, 0, 438631, null));
		choices.put(DATABASE, new Key("zorblax files", "2005"), new SearchResult(2, "Zorblax Files"));
	}

	@AfterEach
	public void forget() {
		choices.remove(choices.list().stream().filter(it -> it.database().equals(DATABASE)).collect(toList()));
	}

	private static <T> T database(Class<T> type, SearchResult... options) {
		return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, (proxy, method, args) -> {
			switch (method.getName()) {
			case "searchMovie":
			case "search":
				return List.of(options);
			case "getMovieDescriptor":
				return args[0];
			case "getEpisodeList":
				SearchResult show = (SearchResult) args[0];
				SeriesInfo info = new SeriesInfo((EpisodeListProvider) proxy, SortOrder.Airdate, Locale.ENGLISH, show.getId(), SeriesInfo.TYPE_SERIES);
				return List.of(new Episode(show.getName(), 1, 1, "Title", 1, null, null, 1000 + show.getId(), info));
			case "getIdentifier":
			case "getName":
				return DATABASE;
			default:
				return null;
			}
		}));
	}

	private String rename(boolean remembered, boolean strict, String name) throws Exception {
		File file = Files.writeString(Files.createDirectories(folder.resolve(name).getParent()).resolve(folder.resolve(name).getFileName()), name).toFile();

		CmdlineOperations cli = new CmdlineOperations();
		cli.setRememberedChoices(remembered);
		ExpressionFileFormat format = new ExpressionFileFormat("{n} {id}");
		if (name.contains("S01")) {
			cli.renameSeries(List.of(file), StandardRenameAction.COPY, ConflictAction.OVERRIDE, folder.resolve("out").toFile(), format, database(EpisodeListProvider.class, new SearchResult(1, "Zorblax Files"), new SearchResult(2, "Zorblax Files")), null, SortOrder.Airdate, null, null, Locale.ENGLISH, strict, null);
		} else {
			cli.renameMovie(List.of(file), StandardRenameAction.COPY, ConflictAction.OVERRIDE, folder.resolve("out").toFile(), format, database(MovieIdentificationService.class, new Movie("Zorblax", new String[0], 1984, 0, 841, null), new Movie("Zorblax", new String[0], 2021, 0, 438631, null)), null, null, Locale.ENGLISH, strict, null);
		}

		try (Stream<Path> files = Files.list(folder.resolve("out"))) {
			Path result = files.findFirst().get();
			Files.delete(result);
			return result.getFileName().toString();
		}
	}

	@Test
	public void movies() throws Exception {
		// not right in the temporary folder, because its name has a random number and may tell something about the movie
		assertEquals("Zorblax 841.mkv", rename(false, false, "Movies/Zorblax.mkv"));
		assertEquals("Zorblax 438631.mkv", rename(true, false, "Movies/Zorblax.mkv"));
		assertEquals("Zorblax 841.mkv", rename(true, false, "Movies/Zorblax (1984)/Zorblax.mkv"));
	}

	@Test
	public void series() throws Exception {
		// Zorblax Files and zorblax files 2005 are two names for the same series
		assertThrows(CmdlineException.class, () -> rename(false, true, "Zorblax.Files.2005.S01E01.mkv"));
		assertEquals("Zorblax Files 2.mkv", rename(true, true, "Zorblax.Files.2005.S01E01.mkv"));
		assertEquals("Zorblax Files 2.mkv", rename(true, false, "Zorblax Files (2005)/Season 1/Zorblax.Files.S01E01.mkv"));

		// a choice of an earlier version is for any year
		choices.remove(choices.list().stream().filter(it -> it.database().equals(DATABASE) && !it.year().isEmpty()).collect(toList()));
		choices.put(DATABASE, new Key("zorblax files", "*"), new SearchResult(2, "Zorblax Files"));
		for (String name : new String[] { "Zorblax.Files.S01E01.mkv", "Zorblax.Files.2005.S01E01.mkv" }) {
			assertEquals("Zorblax Files 2.mkv", rename(true, true, name));
			assertEquals("Zorblax Files 2.mkv", rename(true, false, name));
		}
		forget();
		remember();

		// not a name with a choice
		assertThrows(CmdlineException.class, () -> rename(true, true, "Zorblax.Files.S01E01.mkv"));
	}

}

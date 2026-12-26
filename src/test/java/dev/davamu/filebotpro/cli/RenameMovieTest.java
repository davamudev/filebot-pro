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
import java.util.Map;
import java.util.stream.Stream;

import javax.swing.Icon;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.davamu.filebotpro.RecycleBin;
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
		return rename(folder.toFile(), format, conflict, names);
	}

	private List<String> rename(File output, String format, ConflictAction conflict, String... names) throws Exception {
		List<File> files = new ArrayList<File>();
		for (String name : names) {
			Files.createDirectories(folder.resolve(name).getParent());
			files.add(Files.writeString(folder.resolve(name), name).toFile());
		}

		new CmdlineOperations().renameMovie(files, StandardRenameAction.MOVE, conflict, output, format == null ? null : new ExpressionFileFormat(format), DATABASE, "Avatar", null, Locale.ENGLISH, true, null);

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
	public void twoLibrariesWithTheSameMovie() throws Exception {
		// both have the name of the movie already
		String hd = "hd/Avatar (2009) 1080p/Avatar (2009)", uhd = "uhd/Avatar (2009) 2160p/Avatar (2009)";
		for (ConflictAction action : List.of(ConflictAction.AUTO, ConflictAction.OVERRIDE)) {
			assertEquals(List.of( //
					action + "/Movies/Avatar (2009)/Avatar (2009) - 2160p.eng.srt = " + uhd + ".eng.srt", //
					action + "/Movies/Avatar (2009)/Avatar (2009) - 2160p.mkv = " + uhd + ".mkv", //
					action + "/Movies/Avatar (2009)/Avatar (2009).mkv = " + hd + ".mkv" //
			), rename(folder.resolve(action.name()).toFile(), "{plex}", action, hd + ".mkv", uhd + ".mkv", uhd + ".eng.srt").stream().filter(it -> it.startsWith(action.name())).collect(toList()));
		}
	}

	@Test
	public void librariesKeepTheirNames() throws Exception {
		// in place, so that they do not replace each other
		String hd = "hd/Avatar (2009) 1080p/Avatar (2009).mkv", uhd = "uhd/Avatar (2009) 2160p/Avatar (2009).mkv";
		assertEquals(List.of(hd + " = " + hd, uhd + " = " + uhd), rename(null, "{ny}", ConflictAction.AUTO, hd, uhd));
	}

	@Test
	public void filesThatAnEarlierRunHasPutAsideStay() throws Exception {
		Files.writeString(folder.resolve("Avatar (2009).mkv"), "old");
		Files.writeString(folder.resolve("Avatar (2009).mkv.filebot-old"), "from a run that was killed");
		assertEquals(List.of("Avatar (2009).mkv = Avatar.2009.mkv", "Avatar (2009).mkv.filebot-old = from a run that was killed"), rename("{ny}", ConflictAction.OVERRIDE, "Avatar.2009.mkv"));
	}

	@Test
	public void replacedFilesAreKeptInAFolder() throws Exception {
		Files.writeString(folder.resolve("Avatar (2009).mkv"), "old");
		CmdlineOperations cli = new CmdlineOperations();
		cli.setRecycleBin(RecycleBin.of(Map.of("trash", folder.resolve("bin").toString())));
		cli.renameMovie(List.of(Files.writeString(folder.resolve("Avatar.2009.mkv"), "new").toFile()), StandardRenameAction.MOVE, ConflictAction.OVERRIDE, null, null, DATABASE, "Avatar", null, Locale.ENGLISH, true, null);
		assertEquals("new", Files.readString(folder.resolve("Avatar (2009).mkv")));

		File replaced = new File((String) cli.getReport().get(0).get("replaced"));
		assertTrue(replaced.toPath().startsWith(folder.resolve("bin")));
		assertEquals("Avatar (2009).mkv = old", replaced.getName() + " = " + Files.readString(replaced.toPath()));
	}

	private static final String[] ALIEN = { "Alien/Alien.1979.mkv", "Alien/Subs/2_English.srt", "Alien/Subs/3_English(SDH).srt", "Alien/Subs/4_Latin American.spa.srt", "Alien/Subs/5_English.srt" };

	@Test
	public void subtitlesOfASubsFolder() throws Exception {
		assertEquals(List.of( //
				"Movies/Avatar (2009)/Avatar (2009).eng.2.srt = Alien/Subs/5_English.srt", //
				"Movies/Avatar (2009)/Avatar (2009).eng.SDH.srt = Alien/Subs/3_English(SDH).srt", //
				"Movies/Avatar (2009)/Avatar (2009).eng.srt = Alien/Subs/2_English.srt", //
				"Movies/Avatar (2009)/Avatar (2009).es-419.srt = Alien/Subs/4_Latin American.spa.srt", //
				"Movies/Avatar (2009)/Avatar (2009).mkv = Alien/Alien.1979.mkv" //
		), rename("{plex}", ConflictAction.OVERRIDE, ALIEN));
	}

	@Test
	public void subtitlesOfASubsFolderWithoutFormat() throws Exception {
		// next to the video, and not in the Subs folder
		List<String> names = rename(null, null, ConflictAction.OVERRIDE, ALIEN).stream().map(s -> s.replaceFirst(" = .*", "")).collect(toList());
		assertEquals(List.of("Alien/Avatar (2009).eng.2.srt", "Alien/Avatar (2009).eng.SDH.srt", "Alien/Avatar (2009).eng.srt", "Alien/Avatar (2009).es-419.srt", "Alien/Avatar (2009).mkv"), names);
	}

	@Test
	public void noSubtitleIsReplacedByAnotherOne() throws Exception {
		// the format does not tell the English subtitles apart
		List<String> names = rename("{ny}{'.'+lang.ISO2}", ConflictAction.OVERRIDE, ALIEN).stream().map(s -> s.replaceFirst(" = .*", "")).collect(toList());
		assertEquals(List.of("Avatar (2009).en.2.srt", "Avatar (2009).en.3.srt", "Avatar (2009).en.srt", "Avatar (2009).mkv", "Avatar (2009).mx.srt"), names);
	}

	@Test
	public void languagesOfSubtitlesWithoutFormat() throws Exception {
		assertEquals(List.of( //
				"Avatar (2009).eng.srt = Avatar.2009.en.srt", //
				"Avatar (2009).mkv = Avatar.2009.mkv", //
				"Avatar (2009).spa.forced.srt = Avatar.2009.spa.forced.srt", //
				"Avatar (2009).spa.srt = Avatar.2009.spa.srt" //
		), rename(null, ConflictAction.OVERRIDE, "Avatar.2009.mkv", "Avatar.2009.en.srt", "Avatar.2009.spa.srt", "Avatar.2009.spa.forced.srt"));
	}

	@Test
	public void onlySubtitleWithoutFormat() throws Exception {
		// nothing to tell it from
		assertEquals(List.of("Avatar (2009).mkv = Avatar.2009.mkv", "Avatar (2009).srt = Avatar.2009.en.srt"), rename(null, ConflictAction.OVERRIDE, "Avatar.2009.mkv", "Avatar.2009.en.srt"));
	}

	@Test
	public void subtitlesNextToTheVideoAreNotReplacedByTheOnesInSubs() throws Exception {
		for (ConflictAction action : List.of(ConflictAction.OVERRIDE, ConflictAction.AUTO, ConflictAction.SKIP)) {
			String name = action.name().toLowerCase();
			String[] files = { name + "/Avatar.2009.1080p.mkv", name + "/Avatar.eng.srt", name + "/Subs/2_English.srt" };
			List<String> result = rename(null, null, action, files).stream().filter(it -> it.startsWith(name)).collect(toList());
			assertEquals(List.of(name + "/Avatar (2009).eng.srt = " + files[2], name + "/Avatar (2009).mkv = " + files[0], name + "/Avatar (2009).srt = " + files[1]), result);
		}

		// the second subtitle has a name that the one in the Subs folder would get
		assertEquals(List.of( //
				"Alien/Avatar (2009).eng.2.srt = Alien/Alien.1979.eng.2.srt", //
				"Alien/Avatar (2009).eng.3.srt = Alien/Subs/2_English.srt", //
				"Alien/Avatar (2009).eng.srt = Alien/Alien.1979.eng.srt", //
				"Alien/Avatar (2009).mkv = Alien/Alien.1979.mkv" //
		), rename(null, null, ConflictAction.OVERRIDE, "Alien/Alien.1979.mkv", "Alien/Alien.1979.eng.srt", "Alien/Alien.1979.eng.2.srt", "Alien/Subs/2_English.srt").stream().filter(it -> it.startsWith("Alien")).collect(toList()));
	}

	@Test
	public void formatsThatTellTheLanguageAreLeftAlone() throws Exception {
		assertEquals(List.of("Avatar (2009).en.srt = Avatar (2009).en.srt", "Avatar (2009).es.srt = Avatar (2009).es.srt", "Avatar (2009).mkv = Avatar (2009).mkv"), rename("{ny}{'.'+lang.ISO2}", ConflictAction.OVERRIDE, "Avatar (2009).mkv", "Avatar (2009).en.srt", "Avatar (2009).es.srt"));
	}

	@Test
	public void sameLanguageTwice() throws Exception {
		assertEquals(List.of("Avatar (2009).eng.2.srt = Avatar.2009.en.srt", "Avatar (2009).eng.srt = Avatar (2009).eng.srt", "Avatar (2009).mkv = Avatar.2009.mkv"), rename("{ny}{subt}", ConflictAction.OVERRIDE, "Avatar.2009.mkv", "Avatar.2009.en.srt", "Avatar (2009).eng.srt"));
	}

	@Test
	public void standardNamesHaveTheLanguage() throws Exception {
		assertEquals(List.of( //
				"Movies/Avatar (2009)/Avatar (2009).eng.2.srt = Movie/Subs/2_English.srt", //
				"Movies/Avatar (2009)/Avatar (2009).eng.srt = Movie/Avatar.eng.srt", //
				"Movies/Avatar (2009)/Avatar (2009).mkv = Movie/Avatar.2009.1080p.mkv" //
		), rename("{plex}", ConflictAction.OVERRIDE, "Movie/Avatar.2009.1080p.mkv", "Movie/Avatar.eng.srt", "Movie/Subs/2_English.srt"));
	}

	@Test
	public void folderOfTheVideo() throws Exception {
		assertEquals(List.of( //
				"Alien/Avatar (2009).eng.2.srt = Alien/Subs/5_English.srt", //
				"Alien/Avatar (2009).eng.SDH.srt = Alien/Subs/3_English(SDH).srt", //
				"Alien/Avatar (2009).eng.srt = Alien/Subs/2_English.srt", //
				"Alien/Avatar (2009).es-419.srt = Alien/Subs/4_Latin American.spa.srt", //
				"Alien/Avatar (2009).mkv = Alien/Alien.1979.mkv" //
		), rename(null, "{folder}/{ny}", ConflictAction.OVERRIDE, ALIEN));
	}

	@Test
	public void subtitlesThatHaveTheirNameKeepIt() throws Exception {
		assertEquals(List.of( //
				"Avatar (2009)/Avatar (2009).fre.srt = Avatar (2009)/Subs/2_French.srt", //
				"Avatar (2009)/Avatar (2009).mkv = Avatar (2009)/Avatar (2009).mkv", //
				"Avatar (2009)/Avatar (2009).srt = Avatar (2009)/Avatar (2009).srt" //
		), rename(null, null, ConflictAction.OVERRIDE, "Avatar (2009)/Avatar (2009).mkv", "Avatar (2009)/Avatar (2009).srt", "Avatar (2009)/Subs/2_French.srt"));

		// and only the other one gets a language
		assertEquals(List.of("B/Avatar (2009).mkv = B/Avatar (2009).mkv", "B/Avatar (2009).spa.srt = B/Avatar.es.srt", "B/Avatar (2009).srt = B/Avatar (2009).srt"), rename(null, null, ConflictAction.OVERRIDE, "B/Avatar (2009).mkv", "B/Avatar (2009).srt", "B/Avatar.es.srt").stream().filter(it -> it.startsWith("B")).collect(toList()));
	}

	@Test
	public void copiesOfSubsFoldersAreNotMadeTwice() throws Exception {
		List<File> files = new ArrayList<File>();
		for (String name : ALIEN) {
			Files.createDirectories(folder.resolve(name).getParent());
			files.add(Files.writeString(folder.resolve(name.replace("Alien.1979", "Avatar (2009)")), name).toFile());
		}
		for (int i = 0; i < 2; i++) {
			new CmdlineOperations().renameMovie(files, StandardRenameAction.COPY, ConflictAction.SKIP, null, null, DATABASE, "Avatar", null, Locale.ENGLISH, true, null);
			try (Stream<Path> tree = Files.list(folder.resolve("Alien"))) {
				assertEquals(List.of("Avatar (2009).eng.2.srt", "Avatar (2009).eng.SDH.srt", "Avatar (2009).eng.srt", "Avatar (2009).es-419.srt", "Avatar (2009).mkv", "Subs"), tree.map(it -> it.getFileName().toString()).sorted().collect(toList()));
			}
		}
	}

	@Test
	public void subtitlesOfAnUnknownVideoStay() throws Exception {
		List<String> files = rename("{n} {vf}{subt}", ConflictAction.AUTO, "Avatar/Avatar.2009.1080p.mkv", "Avatar/Avatar.2009.2160p.mkv", "Avatar/Subs/2_English.srt");
		assertTrue(files.contains("Avatar/Subs/2_English.srt = Avatar/Subs/2_English.srt"), files.toString());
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

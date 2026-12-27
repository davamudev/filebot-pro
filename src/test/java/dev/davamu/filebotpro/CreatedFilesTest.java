package dev.davamu.filebotpro;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.davamu.filebotpro.History.Created;
import dev.davamu.filebotpro.History.Sequence;
import dev.davamu.filebotpro.cli.ArgumentBean;
import dev.davamu.filebotpro.cli.ArgumentProcessor;
import dev.davamu.filebotpro.cli.CmdlineOperations;
import dev.davamu.filebotpro.cli.PostProcess;

/**
 * Undo of a rename: the artwork, NFO files, subtitles and folders that have been made for the files are taken away as well, but nothing else
 */
public class CreatedFilesTest {

	@TempDir
	Path folder;

	private Path file(String path) throws Exception {
		Path file = folder.resolve(path);
		Files.createDirectories(file.getParent());
		return Files.writeString(file, path);
	}

	/**
	 * A rename as in the window, and what is written after it
	 */
	private Map<File, File> rename(StandardRenameAction action, Map<String, String> names, String... created) throws Exception {
		Map<File, File> reverted = new LinkedHashMap<File, File>();
		Sequence sequence = null;
		for (Map.Entry<String, String> it : names.entrySet()) {
			File from = file(it.getKey()).toFile(), to = folder.resolve(it.getValue()).toFile();
			List<File> folders = CreatedFiles.getMissingFolders(to);
			sequence = RenameService.appendHistory(action, sequence, from, RenameService.rename(action, from, to), folders);
			reverted.put(to, from);
		}
		for (String path : created) {
			write(path);
		}
		return reverted;
	}

	private void write(String path) throws Exception {
		Path file = folder.resolve(path);
		CreatedFiles.write(file.toFile(), () -> Files.writeString(file, "made for " + path));
	}

	private List<String> revert(Map<File, File> reverted) throws Exception {
		for (Map.Entry<File, File> it : reverted.entrySet()) {
			StandardRenameAction.revert(it.getKey(), it.getValue());
		}
		History history = HistorySpooler.getInstance().getCompleteHistory();
		return names(CreatedFiles.remove(history, reverted, RecycleBin.of(Map.of(RecycleBin.DEFINE, "delete"))));
	}

	private List<String> names(List<File> files) {
		return files.stream().map(f -> folder.relativize(f.toPath()).toString().replace('\\', '/')).sorted().toList();
	}

	/**
	 * Files, and folders with a slash
	 */
	private List<String> tree() throws Exception {
		try (var files = Files.walk(folder)) {
			return files.filter(f -> !f.equals(folder)).map(f -> folder.relativize(f).toString().replace('\\', '/') + (Files.isDirectory(f) ? "/" : "")).sorted().toList();
		}
	}

	@Test
	public void everythingIsAsItWasBefore() throws Exception {
		Files.createDirectories(folder.resolve("library"));
		Map<File, File> reverted = rename(StandardRenameAction.MOVE, Map.of("in/movie.mkv", "library/Movies/Avatar (2009)/Avatar (2009).mkv"), //
				"library/Movies/Avatar (2009)/poster.jpg", "library/Movies/Avatar (2009)/movie.nfo", "library/Movies/Avatar (2009)/Avatar (2009).eng.srt");

		// what will be removed is known before anything is touched
		assertEquals(3, CreatedFiles.find(HistorySpooler.getInstance().getCompleteHistory(), reverted).size());

		assertEquals(3, revert(reverted).size());

		// the folder of the user is empty, but it has been there before
		assertEquals(List.of("in/", "in/movie.mkv", "library/"), tree());
	}

	@Test
	public void copiesAsWell() throws Exception {
		Map<File, File> reverted = rename(StandardRenameAction.COPY, Map.of("in/movie.mkv", "out/Avatar (2009).mkv"), "out/Avatar (2009).nfo");
		assertEquals(List.of("out/Avatar (2009).nfo"), revert(reverted));
		assertEquals(List.of("in/", "in/movie.mkv"), tree());
	}

	@Test
	public void filesOfTheUserStay() throws Exception {
		file("out/Avatar (2009)/poster.jpg");
		file("out/Avatar (2009)/notes.txt");
		Map<File, File> reverted = rename(StandardRenameAction.MOVE, Map.of("in/movie.mkv", "out/Avatar (2009)/Avatar (2009).mkv"), //
				"out/Avatar (2009)/poster.jpg", "out/Avatar (2009)/movie.nfo", "out/Avatar (2009)/fanart.jpg");

		// e.g. Jellyfin has written its own file
		Files.writeString(folder.resolve("out/Avatar (2009)/movie.nfo"), "<movie>and more</movie>");
		Path fanart = folder.resolve("out/Avatar (2009)/fanart.jpg");
		Files.setLastModifiedTime(fanart, FileTime.fromMillis(Files.getLastModifiedTime(fanart).toMillis() + 60_000));

		assertEquals(List.of(), revert(reverted));
		assertEquals(List.of("in/", "in/movie.mkv", "out/", "out/Avatar (2009)/", "out/Avatar (2009)/fanart.jpg", "out/Avatar (2009)/movie.nfo", "out/Avatar (2009)/notes.txt", "out/Avatar (2009)/poster.jpg"), tree());
	}

	@Test
	public void thePosterOfTheSeriesStaysAsLongAsThereAreEpisodes() throws Exception {
		Map<File, File> first = rename(StandardRenameAction.MOVE, Map.of("in/1.mkv", "TV/Firefly/Season 01/Firefly - S01E01.mkv"), //
				"TV/Firefly/tvshow.nfo", "TV/Firefly/poster.jpg", "TV/Firefly/Season 01/Firefly - S01E01.jpg", "TV/Firefly/Season 01/Firefly - S01E01.nfo");
		Map<File, File> second = rename(StandardRenameAction.MOVE, Map.of("in/2.mkv", "TV/Firefly/Season 01/Firefly - S01E02.mkv"), "TV/Firefly/Season 01/Firefly - S01E02.nfo");

		assertEquals(List.of("TV/Firefly/Season 01/Firefly - S01E01.jpg", "TV/Firefly/Season 01/Firefly - S01E01.nfo"), revert(first));

		// it has been made by the first one, but nobody needs it without the second one
		assertEquals(List.of("TV/Firefly/Season 01/Firefly - S01E02.nfo", "TV/Firefly/poster.jpg", "TV/Firefly/tvshow.nfo"), revert(second));
		assertEquals(List.of("in/", "in/1.mkv", "in/2.mkv"), tree());
	}

	@Test
	public void renamedInPlace() throws Exception {
		Map<File, File> reverted = rename(StandardRenameAction.MOVE, Map.of("Movie/movie.mkv", "Movie/Avatar (2009).mkv"), "Movie/Avatar (2009).nfo", "Movie/poster.jpg");
		assertEquals(List.of("Movie/Avatar (2009).nfo", "Movie/poster.jpg"), revert(reverted));
		assertEquals(List.of("Movie/", "Movie/movie.mkv"), tree());
	}

	/**
	 * Only the last of two renames is undone, so everything that has been made for the first one is still needed
	 */
	@Test
	public void whatAnEarlierRenameHasMadeStays() throws Exception {
		String[] created = { "TV/Show/tvshow.nfo", "TV/Show/poster.jpg", "TV/Show/Show - S01E01.nfo" };
		Map<File, File> first = rename(StandardRenameAction.MOVE, Map.of("in/1.mkv", "TV/Show/Show - S01E01.mkv"), created);
		Map<File, File> second = renameAgain("TV/Show/Show - S01E01.mkv", "TV/Show/Season 01/Show - S01E01.mkv", "TV/Show/Season 01/Show - S01E01.jpg");
		assertEquals(List.of("TV/Show/Season 01/Show - S01E01.jpg"), names(CreatedFiles.find(HistorySpooler.getInstance().getCompleteHistory(), second)));
		assertEquals(List.of("TV/Show/Season 01/Show - S01E01.jpg"), revert(second));
		assertEquals(List.of("TV/", "TV/Show/", "TV/Show/Show - S01E01.mkv", "TV/Show/Show - S01E01.nfo", "TV/Show/poster.jpg", "TV/Show/tvshow.nfo", "in/"), tree());

		assertEquals(3, revert(first).size());
		assertEquals(List.of("in/", "in/1.mkv"), tree());

		// in the same folder
		rename(StandardRenameAction.MOVE, Map.of("in/movie.mkv", "lib/Avatar/Avatar.mkv"), "lib/Avatar/Avatar.nfo", "lib/Avatar/poster.jpg", "lib/Avatar/Avatar.eng.srt");
		assertEquals(List.of("lib/Avatar/Avatar (2009).nfo"), revert(renameAgain("lib/Avatar/Avatar.mkv", "lib/Avatar/Avatar (2009).mkv", "lib/Avatar/Avatar (2009).nfo")));
		assertEquals(List.of("in/", "in/1.mkv", "lib/", "lib/Avatar/", "lib/Avatar/Avatar.eng.srt", "lib/Avatar/Avatar.mkv", "lib/Avatar/Avatar.nfo", "lib/Avatar/poster.jpg"), tree());
	}

	private Map<File, File> renameAgain(String from, String to, String... created) throws Exception {
		File source = folder.resolve(from).toFile(), destination = folder.resolve(to).toFile();
		List<File> folders = CreatedFiles.getMissingFolders(destination);
		RenameService.appendHistory(StandardRenameAction.MOVE, null, source, RenameService.rename(StandardRenameAction.MOVE, source, destination), folders);
		for (String path : created) {
			write(path);
		}
		return Map.of(destination, source);
	}

	@Test
	public void bothRenamesAtOnce() throws Exception {
		rename(StandardRenameAction.MOVE, Map.of("in/1.mkv", "TV/Show/Show - S01E01.mkv"), "TV/Show/tvshow.nfo", "TV/Show/Show - S01E01.nfo");
		renameAgain("TV/Show/Show - S01E01.mkv", "TV/Show/Season 01/Show - S01E01.mkv", "TV/Show/Season 01/Show - S01E01.jpg");
		// a test run shows both steps
		assertEquals("[TEST Show - S01E01.mkv, TEST Show - S01E01.mkv, TEST tvshow.nfo, TEST Show - S01E01.nfo, TEST Show - S01E01.jpg]", run("-revert", folder.toString(), "--action", "test"));
		run("-revert", folder.toString());
		assertEquals(List.of("in/", "in/1.mkv"), tree());
	}

	/**
	 * A better version of the movie has the same name, so undoing the first rename must not take it away
	 */
	@Test
	public void filesThatHaveBeenReplacedSince() throws Exception {
		file("in/a.mkv");
		file("in/b.mkv");
		String operation = HistorySpooler.getInstance().startSession();
		run("-rename", folder.resolve("in/a.mkv").toString(), "--db", "file", "--format", "Movie", "--output", folder.resolve("lib").toString());
		HistorySpooler.getInstance().startSession();
		run("-rename", folder.resolve("in/b.mkv").toString(), "--db", "file", "--format", "Movie", "--output", folder.resolve("lib").toString(), "--conflict", "override", "--def", "trash=" + folder.resolve("old"));

		CmdlineOperations cli = new CmdlineOperations();
		assertEquals(List.of(), cli.revert(operation));
		assertEquals("another file has been renamed to this path since", cli.getReport().get(0).get("reason"));
		assertEquals("in/b.mkv", Files.readString(folder.resolve("lib/Movie.mkv")));

		// the last one cannot be put back, and then the first one must not take its place
		file("in/b.mkv");
		Files.writeString(folder.resolve("in/b.mkv"), "something else");
		assertEquals("[REVERT Movie.mkv, REVERT Movie.mkv]", run("-revert", folder.toString()));
		assertEquals(List.of("in/", "in/b.mkv", "lib/", "lib/Movie.mkv"), tree().stream().filter(it -> !it.startsWith("old")).toList());

		// and there is nothing left of the first one when the last one is back
		Files.delete(folder.resolve("in/b.mkv"));
		assertEquals("[REVERT Movie.mkv]", run("-revert", folder.toString()));
		assertEquals("in/b.mkv", Files.readString(folder.resolve("in/b.mkv")));
	}

	@Test
	public void theHistoryIsWrittenBeforeTheProcessEnds() throws Exception {
		file("Avatar (2009)/a-trailer.mkv");
		file("Avatar (2009)/a.mkv");
		Files.writeString(folder.resolve("Avatar (2009)/a.eng.sub"), "{1}{1}25\n{25}{50}Hello|there\n");
		run("-rename", folder.resolve("Avatar (2009)").toString(), "--file-filter", "!fn.contains('trailer')", "--db", "file", "--format", "Avatar/{fn}", "--output", folder.resolve("out").toString(), "--apply", "extras", "srt");
		String history = Files.readString(ApplicationFolder.AppData.resolve("history.xml").toPath());
		assertTrue(history.contains(folder.resolve("out/Avatar/a-trailer.mkv").toString()));
		assertTrue(history.contains(folder.resolve("out/Avatar/a.eng.srt").toString()));
	}

	@Test
	public void thousandsOfFilesInOneFolder() throws Exception {
		Map<File, File> reverted = new LinkedHashMap<File, File>();
		Sequence sequence = null;
		Files.createDirectories(folder.resolve("flat"));
		for (int i = 0; i < 1500; i++) {
			File to = Files.writeString(folder.resolve("flat/Show - " + i + ".mkv"), "").toFile(), from = folder.resolve("in/" + i + ".mkv").toFile();
			sequence = RenameService.appendHistory(StandardRenameAction.MOVE, sequence, from, to, List.of());
			reverted.put(to, from);
			write("flat/Show - " + i + ".nfo");
		}
		assertTimeout(Duration.ofSeconds(20), () -> assertEquals(1500, CreatedFiles.find(HistorySpooler.getInstance().getCompleteHistory(), reverted).size()));

		// one of them
		assertEquals(List.of("flat/Show - 7.nfo"), names(CreatedFiles.find(HistorySpooler.getInstance().getCompleteHistory(), Map.of(folder.resolve("flat/Show - 7.mkv").toFile(), folder.resolve("in/7.mkv").toFile()))));
	}

	@Test
	public void aFileOfAnotherVideoWithALongerName() throws Exception {
		file("out/Avatar Extended.mkv");
		Map<File, File> reverted = rename(StandardRenameAction.MOVE, Map.of("in/movie.mkv", "out/Avatar.mkv"), "out/Avatar Extended.eng.srt", "out/Avatar.eng.srt", "out/poster.jpg");
		assertEquals(List.of("out/Avatar.eng.srt"), revert(reverted));
	}

	@Test
	public void theLastVersionOfAFileCounts() throws Exception {
		Map<File, File> reverted = rename(StandardRenameAction.MOVE, Map.of("in/movie.mkv", "out/Avatar.mkv"), "out/Avatar.eng.srt");
		Path subtitle = folder.resolve("out/Avatar.eng.srt");
		CreatedFiles.write(subtitle.toFile(), () -> Files.writeString(subtitle, "converted, so that it is longer than before"));
		assertEquals(List.of("out/Avatar.eng.srt"), revert(reverted));
	}

	@Test
	public void filesOfVideosThatHaveNotBeenRenamedAreNotRemembered() throws Exception {
		file("library/Avatar.mkv");
		write("library/poster.jpg");
		assertTrue(HistorySpooler.getInstance().getCompleteHistory().sequences().stream().flatMap(s -> s.created().stream()).noneMatch(it -> it.path().toPath().startsWith(folder)));
	}

	@Test
	public void historyFile() throws Exception {
		rename(StandardRenameAction.MOVE, Map.of("in/movie.mkv", "out/Avatar/Avatar.mkv"), "out/Avatar/poster.jpg");
		History history = new History();
		HistorySpooler.getInstance().getSessionHistory().sequences().stream().filter(s -> s.elements().get(0).dir().toPath().startsWith(folder)).forEach(history::add);

		ByteArrayOutputStream out = new ByteArrayOutputStream();
		History.exportHistory(history, out);
		List<Created> created = History.importHistory(new ByteArrayInputStream(out.toByteArray())).sequences().get(0).created();
		assertEquals(history.sequences().get(0).created(), created);
		assertEquals(List.of("out", "out/Avatar", "out/Avatar/poster.jpg"), names(created.stream().map(Created::path).toList()));
		assertEquals(1, created.stream().filter(it -> !it.isFolder()).count());

		// the history of earlier versions has none
		String old = out.toString("UTF-8").replaceAll("<create [^>]*/>", "");
		assertEquals(List.of(), History.importHistory(new ByteArrayInputStream(old.getBytes("UTF-8"))).sequences().get(0).created());
	}

	@Test
	public void extrasComeBackTogetherWithTheMovie() throws Exception {
		file("Avatar.2009.1080p/movie-trailer.mkv");
		file("Avatar.2009.1080p/Featurettes/Making of.mkv");
		Map<File, File> reverted = rename(StandardRenameAction.MOVE, Map.of("Avatar.2009.1080p/movie.mkv", "out/Avatar/Avatar.mkv"));

		assertEquals(2, importExtras(reverted, StandardRenameAction.MOVE));
		assertEquals(List.of("Avatar.2009.1080p/", "out/", "out/Avatar/", "out/Avatar/Avatar-trailer.mkv", "out/Avatar/Avatar.mkv", "out/Avatar/Featurettes/", "out/Avatar/Featurettes/Making of.mkv"), tree());

		run("-revert", folder.toString());
		assertEquals(List.of("Avatar.2009.1080p/", "Avatar.2009.1080p/Featurettes/", "Avatar.2009.1080p/Featurettes/Making of.mkv", "Avatar.2009.1080p/movie-trailer.mkv", "Avatar.2009.1080p/movie.mkv"), tree());
	}

	private static int importExtras(Map<File, File> reverted, StandardRenameAction action) {
		Map<File, File> renameLog = new LinkedHashMap<File, File>();
		reverted.forEach((to, from) -> renameLog.put(from, to));
		return PostProcess.importExtras(renameLog, action).size();
	}

	@Test
	public void foldersThatDoNotBelongToTheMovie() throws Exception {
		// two movies in the same folder, which are not there anymore when the extras are looked for
		file("Avatar and Dune/Other/holiday.mp4");
		assertEquals(0, importExtras(rename(StandardRenameAction.MOVE, Map.of("Avatar and Dune/a.mkv", "out/Avatar (2009)/Avatar (2009).mkv", "Avatar and Dune/b.mkv", "out/Dune (2021)/Dune (2021).mkv")), StandardRenameAction.MOVE));

		// a single movie in a folder of anything
		file("Downloads/Other/tax-return.pdf");
		file("Downloads/Trailers/another movie.mkv");
		assertEquals(0, importExtras(rename(StandardRenameAction.MOVE, Map.of("Downloads/a.mkv", "out/Up (2009)/Up (2009).mkv")), StandardRenameAction.MOVE));

		// an episode in the folder of its series
		file("Firefly/Trailers/trailer.mkv");
		assertEquals(0, importExtras(rename(StandardRenameAction.MOVE, Map.of("Firefly/ep.mkv", "Firefly/Season 01/Firefly - S01E01.mkv")), StandardRenameAction.MOVE));

		// documents are no extras
		file("Heat (1995)/Other/tax-return.pdf");
		assertEquals(0, importExtras(rename(StandardRenameAction.MOVE, Map.of("Heat (1995)/a.mkv", "out/Heat (1995)/Heat (1995).mkv")), StandardRenameAction.MOVE));

		// copies, where everything is still there
		file("Alien.1979/a-trailer.mkv");
		file("Alien.1979/Extras/Making of.mkv");
		assertEquals(2, importExtras(rename(StandardRenameAction.COPY, Map.of("Alien.1979/a.mkv", "out/Alien (1979)/Alien (1979).mkv")), StandardRenameAction.COPY));
	}

	private String run(String... arguments) throws Exception {
		ArgumentBean args = new ArgumentBean(arguments);
		CmdlineOperations cli = new CmdlineOperations();
		new ArgumentProcessor().runCommand(cli, args);
		return cli.getReport().stream().map(it -> it.get("action") + " " + new File(String.valueOf(it.get("from"))).getName()).toList().toString();
	}

	@Test
	public void commandLine() throws Exception {
		file("in/movie.mkv");
		Files.writeString(folder.resolve("in/movie.eng.sub"), "{1}{1}25\n{25}{50}Hello|there\n");
		List<String> before = tree();

		List<String> rename = new ArrayList<String>(List.of("-rename", folder.resolve("in").toString(), "--db", "file", "--format", "new/{fn}", "--output", folder.resolve("out").toString(), "--apply", "srt"));
		run(rename.toArray(new String[0]));
		List<String> renamed = List.of("in/", "out/", "out/new/", "out/new/movie.eng.srt", "out/new/movie.eng.sub", "out/new/movie.mkv");
		assertEquals(renamed, tree());

		// nothing is touched
		assertEquals("[TEST movie.mkv, TEST movie.eng.sub, TEST movie.eng.srt]", run("-revert", "--action", "test"));
		assertEquals(renamed, tree());

		assertEquals("[REVERT movie.mkv, REVERT movie.eng.sub, REMOVE movie.eng.srt]", run("-revert"));
		assertEquals(before, tree());

		run(rename.toArray(new String[0]));
		run("-revert", "--def", "created=keep");
		assertEquals(List.of("in/", "in/movie.eng.sub", "in/movie.mkv", "out/", "out/new/", "out/new/movie.eng.srt"), tree());
	}

}

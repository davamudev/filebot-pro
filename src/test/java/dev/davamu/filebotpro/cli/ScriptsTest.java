package dev.davamu.filebotpro.cli;

import static java.nio.charset.StandardCharsets.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.*;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.davamu.filebotpro.WebServices;
import dev.davamu.filebotpro.media.XattrMetaInfo;
import dev.davamu.filebotpro.web.Episode;
import dev.davamu.filebotpro.web.EpisodeCache;
import dev.davamu.filebotpro.web.SeriesInfo;
import dev.davamu.filebotpro.web.SortOrder;

/**
 * Built-in scripts on small libraries, without looking up anything online
 */
public class ScriptsTest {

	@TempDir
	Path library;

	private static SeriesInfo series(int id, String name) {
		SeriesInfo series = new SeriesInfo(WebServices.TVmaze, SortOrder.Airdate, Locale.ENGLISH, id, SeriesInfo.TYPE_SERIES);
		series.setName(name);
		return series;
	}

	private static Episode episode(SeriesInfo series, int season, int episode, String title) {
		return new Episode(series.getName(), season, episode, title, null, null, null, 1000 * season + episode, series);
	}

	/**
	 * A video as it is left by an earlier rename, with its match stored on the file
	 */
	private File video(String path, Episode episode) throws Exception {
		Path file = library.resolve(path);
		Files.createDirectories(file.getParent());
		Files.writeString(file, "video");
		XattrMetaInfo.xattr.setMetaInfo(file.toFile(), episode, file.getFileName().toString());
		assumeTrue(XattrMetaInfo.xattr.getMetaInfo(file.toFile()) != null, "extended attributes are not supported here");
		return file.toFile();
	}

	private String run(String script, String... defines) throws Throwable {
		String[] arguments = new String[3 + (defines.length > 0 ? 1 + defines.length : 0)];
		arguments[0] = library.toString();
		arguments[1] = "-script";
		arguments[2] = script;
		if (defines.length > 0) {
			arguments[3] = "--def";
			System.arraycopy(defines, 0, arguments, 4, defines.length);
		}

		PrintStream console = System.out;
		ByteArrayOutputStream output = new ByteArrayOutputStream();
		System.setOut(new PrintStream(output, true, UTF_8));
		try {
			new ArgumentProcessor().runScript(new CmdlineOperations(), new ArgumentBean(arguments));
		} finally {
			System.setOut(console);
		}
		return output.toString(UTF_8);
	}

	@Test
	public void missListsTheEpisodesThatAreNotThere() throws Throwable {
		SeriesInfo firefly = series(180, "Firefly");
		List<Episode> episodes = List.of(episode(firefly, 1, 1, "The Train Job"), episode(firefly, 1, 2, "Bushwhacked"), episode(firefly, 1, 3, "Our Mrs. Reynolds"));
		EpisodeCache.put(WebServices.TVmaze, firefly, episodes);

		video("Firefly/Season 01/Firefly - S01E02.mkv", episodes.get(1));

		// without the log messages
		assertEquals(List.of("Firefly - 1x01 - The Train Job", "Firefly - 1x03 - Our Mrs. Reynolds"), run("fn:miss").lines().filter(line -> line.startsWith("Firefly")).toList());
	}

}

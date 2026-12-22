package dev.davamu.filebotpro.cli;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.*;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.davamu.filebotpro.StandardRenameAction;
import dev.davamu.filebotpro.format.ExpressionFileFormat;
import dev.davamu.filebotpro.media.LocalDatasource;
import dev.davamu.filebotpro.media.XattrMetaInfo;
import dev.davamu.filebotpro.web.Movie;
import groovy.json.JsonSlurper;

/**
 * The JSON document of -json says what happened to each file, also when nothing was renamed
 */
public class JsonReportTest {

	private static ArgumentBean rename() {
		ArgumentBean args = new ArgumentBean();
		args.rename = true;
		return args;
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> parse(String json) {
		return (Map<String, Object>) new JsonSlurper().parseText(json);
	}

	@Test
	@SuppressWarnings("unchecked")
	public void rename(@TempDir Path folder) throws Exception {
		File file = Files.createFile(folder.resolve("a.mkv")).toFile();
		File existing = Files.createFile(folder.resolve("b.mkv")).toFile();
		Files.createFile(folder.resolve("b-new.mkv"));

		CmdlineOperations cli = new CmdlineOperations();
		cli.rename(List.of(file, existing), LocalDatasource.FILE, null, null, Locale.ENGLISH, null, null, true, new ExpressionFileFormat("{fn}-new"), null, StandardRenameAction.TEST, ConflictAction.SKIP, null);

		Map<String, Object> json = parse(JsonReport.toJson(rename(), cli, null, 0, null));
		assertEquals("rename", json.get("command"));
		assertEquals(0, json.get("exitCode"));
		assertFalse(json.containsKey("error"));

		List<Map<String, Object>> files = (List<Map<String, Object>>) json.get("files");
		assertEquals(2, files.size());

		assertEquals(file.getPath(), files.get(0).get("from"));
		assertEquals(folder.resolve("a-new.mkv").toString(), files.get(0).get("to"));
		assertEquals("TEST", files.get(0).get("action"));
		assertEquals("processed", files.get(0).get("status"));

		// a file whose new name is taken is listed with the reason
		assertEquals("skipped", files.get(1).get("status"));
		assertEquals("destination already exists", files.get(1).get("reason"));

		// nothing has been renamed by the test action
		assertTrue(file.exists());
	}

	@Test
	@SuppressWarnings("unchecked")
	public void storedMatch(@TempDir Path folder) throws Exception {
		File file = Files.createFile(folder.resolve("a.mkv")).toFile();
		XattrMetaInfo xattr = XattrMetaInfo.xattr;
		xattr.setMetaInfo(file, new Movie("Inception", 2010), "a.mkv");
		assumeTrue(xattr.getMetaInfo(file) != null);

		CmdlineOperations cli = new CmdlineOperations();
		cli.rename(List.of(file), LocalDatasource.XATTR, null, null, Locale.ENGLISH, null, null, true, new ExpressionFileFormat("{n}"), null, StandardRenameAction.TEST, ConflictAction.SKIP, null);

		Map<String, Object> json = parse(JsonReport.toJson(rename(), cli, null, 0, null));
		Map<String, Object> match = (Map<String, Object>) ((List<Map<String, Object>>) json.get("files")).get(0).get("match");
		assertEquals("Movie", match.get("@type"));
		assertEquals("Inception", match.get("name"));
	}

	@Test
	public void missingFiles(@TempDir Path folder) throws Exception {
		ArgumentBean args = new ArgumentBean();
		args.arguments.add(folder.toString());
		args.arguments.add(folder.resolve("missing").toString());
		assertEquals(List.of(folder.resolve("missing").toFile()), args.getMissingFiles());
	}

	@Test
	public void error() {
		Map<String, Object> json = parse(JsonReport.toJson(rename(), new CmdlineOperations(), null, 3, "Failed to identify or process any files"));

		assertEquals(3, json.get("exitCode"));
		assertEquals("Failed to identify or process any files", json.get("error"));
		assertEquals(List.of(), json.get("files"));
	}

	@Test
	public void output() {
		ArgumentBean args = new ArgumentBean();
		args.find = true;

		Map<String, Object> json = parse(JsonReport.toJson(args, new CmdlineOperations(), List.of("a.mkv", "b.mkv"), 0, null));
		assertEquals("find", json.get("command"));
		assertEquals(List.of("a.mkv", "b.mkv"), json.get("output"));
		assertFalse(json.containsKey("files"));
	}

}

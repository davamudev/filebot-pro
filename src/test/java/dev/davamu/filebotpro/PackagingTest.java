package dev.davamu.filebotpro;

import static dev.davamu.filebotpro.util.JsonUtilities.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.NodeList;

import dev.davamu.filebotpro.cli.ConflictAction;

/**
 * Templates for other stores, which are only seen to be wrong after they have been published
 */
public class PackagingTest {

	private static final Path PACKAGING = Path.of("packaging");

	private static Element parse(Path file) throws Exception {
		return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file.toFile()).getDocumentElement();
	}

	/**
	 * The words of a line in the entrypoint of the Docker image, e.g. the values that FB_ACTION may have
	 */
	private static Set<String> entrypoint(String pattern) throws Exception {
		Matcher line = Pattern.compile(pattern).matcher(Files.readString(PACKAGING.resolve("docker/entrypoint.sh")));
		assertTrue(line.find(), pattern);
		return new HashSet<String>(Arrays.asList(line.group(1).trim().split("[ |]+")));
	}

	@Test
	public void unraid() throws Exception {
		Element template = parse(PACKAGING.resolve("unraid/templates/filebot-pro.xml"));
		assertEquals("Container", template.getTagName());
		assertEquals("2", template.getAttribute("version"));

		Set<String> variables = entrypoint("(?m)^VARIABLES='(.+)'");
		variables.addAll(List.of("PUID", "PGID", "UMASK"));

		List<String> folders = new ArrayList<String>();
		NodeList fields = template.getElementsByTagName("Config");
		for (int i = 0; i < fields.getLength(); i++) {
			Element field = (Element) fields.item(i);
			Set<String> attributes = new TreeSet<String>();
			NamedNodeMap map = field.getAttributes();
			for (int j = 0; j < map.getLength(); j++) {
				attributes.add(map.item(j).getNodeName());
			}
			String target = field.getAttribute("Target");
			assertEquals(new TreeSet<String>(List.of("Name", "Target", "Default", "Mode", "Description", "Type", "Display", "Required", "Mask")), attributes, target);
			assertEquals("", field.getTextContent(), target);

			if (field.getAttribute("Type").equals("Path")) {
				folders.add(target);
				assertTrue(field.getAttribute("Default").startsWith("/mnt/user/"), target);
				assertEquals("rw", field.getAttribute("Mode"), target);
			} else {
				assertEquals("Variable", field.getAttribute("Type"), target);
				assertTrue(variables.contains(target), target);
			}

			// lists begin with what the image does anyway
			List<String> values = List.of(field.getAttribute("Default").split("[|]"));
			if (target.equals("FB_ACTION")) {
				assertEquals("move", values.get(0));
				assertTrue(entrypoint("\t'' [|] (move [|].+)[)] ;;").containsAll(values), values.toString());
			} else if (target.equals("FB_CONFLICT")) {
				assertEquals("skip", values.get(0));
				values.forEach(it -> assertDoesNotThrow(() -> ConflictAction.forName(it)));
			}
		}
		assertEquals(List.of("/input", "/output", "/data"), folders);

		assertEquals("CommunityApplications", parse(PACKAGING.resolve("unraid/ca_profile.xml")).getTagName());
	}

	@Test
	public void microsoftStore() throws Exception {
		Properties build = new Properties();
		try (Reader in = Files.newBufferedReader(Path.of("gradle.properties"))) {
			build.load(in);
		}
		String window = build.getProperty("app.name") + ".exe", console = build.getProperty("app.id") + ".exe";

		// the programs that jpackage builds
		Element manifest = parse(PACKAGING.resolve("msix/AppxManifest.xml"));
		NodeList programs = manifest.getElementsByTagName("Application");
		assertEquals(window, ((Element) programs.item(0)).getAttribute("Executable"));
		assertEquals(console, ((Element) programs.item(1)).getAttribute("Executable"));
		assertEquals(console, ((Element) manifest.getElementsByTagName("uap5:ExecutionAlias").item(0)).getAttribute("Alias"));
		assertEquals(build.getProperty("app.name"), manifest.getElementsByTagName("DisplayName").item(0).getTextContent());
	}

	@Test
	public void scoop() throws Exception {
		String template = Files.readString(PACKAGING.resolve("scoop/filebot-pro.json"));
		Map<?, ?> manifest = asMap(readJson(template.replace("@{version}", "1.2.3").replace("@{sha256.x64}", "a".repeat(64)).replace("@{sha256.arm64}", "b".repeat(64))));
		assertEquals("1.2.3", manifest.get("version"));
		assertFalse(manifest.toString().contains("@{"), manifest.toString());

		// the same files as the ones of the next versions
		Map<?, ?> now = getMap(manifest, "architecture"), next = getMap(getMap(manifest, "autoupdate"), "architecture");
		assertEquals(now.keySet(), next.keySet());
		for (Object architecture : now.keySet()) {
			assertEquals(getString(getMap(now, String.valueOf(architecture)), "url"), getString(getMap(next, String.valueOf(architecture)), "url").replace("$version", "1.2.3"));
		}
	}

}

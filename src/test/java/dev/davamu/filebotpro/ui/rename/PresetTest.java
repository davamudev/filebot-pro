package dev.davamu.filebotpro.ui.rename;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import dev.davamu.filebotpro.Language;
import dev.davamu.filebotpro.cli.ConflictAction;
import dev.davamu.filebotpro.cli.PostProcess.Feature;
import dev.davamu.filebotpro.StandardRenameAction;

/**
 * The presets added for new users must work as they are: a known datasource, a format that compiles and no number key
 */
public class PresetTest {

	@Test
	public void storedPresets() {
		Map<String, Preset> presets = Preset.getStoredPresets();
		File folder = new File("/media/Library").getAbsoluteFile();
		presets.put("Test", new Preset("Test", null, null, null, null, null, null, null, StandardRenameAction.COPY).withOutputFolder(" " + folder + " "));
		try {
			assertEquals(folder, presets.get("Test").getOutputFolder());
			assertEquals(StandardRenameAction.COPY, presets.get("Test").getRenameAction());
		} finally {
			presets.remove("Test");
		}
		assertNull(new Preset("Test", null, null, null, null, null, null, null, null).withOutputFolder(" ").getOutputFolder());
	}

	@Test
	public void copies() {
		Preset preset = new Preset("Movies", new File("/media"), null, null, null, null, null, null, StandardRenameAction.COPY).withShortcut("1").withFileOrder("size").withOutputFolder("/library").withAutomation(ConflictAction.INDEX, Set.of(Feature.nfo), List.of(Language.getLanguage("es")));
		Preset copy = preset.duplicate(Set.of("Movies", "movies (2)"));
		assertEquals("Movies (3)", copy.getName());
		assertEquals("Movies (4)", copy.duplicate(Set.of("Movies", "Movies (2)", "Movies (3)")).getName());
		assertEquals(preset.getInputFolder(), copy.getInputFolder());
		assertEquals(StandardRenameAction.COPY, copy.getRenameAction());
		assertEquals("size", copy.getFileOrderValue());
		assertEquals("/library", copy.outputFolder);
		assertEquals(ConflictAction.INDEX, copy.getConflictAction());
		assertEquals(Set.of(Feature.nfo), copy.getPostProcessFeatures());
		assertEquals("es", copy.subtitles);

		// a number key only has one preset
		assertEquals(0, copy.getShortcut());

		String name = "x".repeat(Preset.MAX_NAME_LENGTH);
		assertEquals(name.length(), new Preset(name, null, null, null, null, null, null, null, null).duplicate(Set.of(name)).getName().length());
	}

	@Test
	public void names() {
		assertEquals("My Movies", PresetEditor.checkName(" My Movies ", Set.of("Movies")));
		for (String name : List.of("", " ", "movies", "x".repeat(81))) {
			assertThrows(IllegalArgumentException.class, () -> PresetEditor.checkName(name, Set.of("Movies")));
		}
	}

	@Test
	public void defaultPresets() {
		List<Preset> presets = Preset.getDefaultPresets();
		assertFalse(presets.isEmpty());

		// presets are stored by name
		assertEquals(presets.size(), presets.stream().map(Preset::getName).collect(Collectors.toSet()).size(), "names are unique");

		for (Preset preset : presets) {
			String name = preset.getName();

			assertNotNull(preset.getDatasource(), name + ": datasource");
			assertNotNull(preset.getFormat(), name + ": format");
			assertNotNull(preset.getRenameAction(), name + ": action");
			assertEquals(preset.sortOrder != null, preset.getSortOrder() != null, name + ": episode order");
			assertNotNull(preset.getAutoCompleteMatcher(), name + ": matcher");

			assertEquals(-1, preset.getShortcut(), name + ": no number key");
			assertNull(preset.getInputFolder(), name + ": uses the files in the list");
		}
	}

}

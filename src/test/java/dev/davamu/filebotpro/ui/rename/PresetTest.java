package dev.davamu.filebotpro.ui.rename;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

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

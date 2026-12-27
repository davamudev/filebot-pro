package dev.davamu.filebotpro.ui.prefs;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;

import javax.swing.JPanel;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dev.davamu.filebotpro.StoredServices;
import net.miginfocom.swing.MigLayout;

/**
 * Media servers and notification services in the preferences
 */
public class ServicesPageTest {

	@AfterEach
	public void reset() {
		StoredServices.save(Map.of());
	}

	private static ServicesPage page() {
		ServicesPage page = new ServicesPage();
		page.addTo(new JPanel(new MigLayout("wrap 3")));
		return page;
	}

	@Test
	public void nothingIsSetUpAtFirst() {
		ServicesPage page = page();
		assertEquals(Map.of(), page.getValues());
		assertNull(page.validate());
		assertFalse(page.isChanged());
	}

	@Test
	public void valuesAreThoseOfTheCommandLine() {
		ServicesPage page = page();
		page.setValue("plex", false, "http://192.168.1.2:32400/web");
		page.setValue("plex", true, "TOKEN");
		page.setValue("kodi", false, "htpc");
		page.setValue("kodi", true, "kodi:1234");
		page.setValue("ntfy", false, "https://ntfy.sh/topic");
		page.setValue("audioLanguage", false, "spa, eng");
		page.setValue("subtitleLanguage", false, "none");
		assertNull(page.validate());
		assertTrue(page.isChanged());
		page.save();

		Map<String, String> services = Map.of("plex", "http://192.168.1.2:32400:TOKEN", "kodi", "kodi:1234@htpc", "ntfy", "https://ntfy.sh/topic", "audioLanguage", "spa, eng", "subtitleLanguage", "none");
		assertEquals(services, StoredServices.load());

		// as they were typed
		page = page();
		assertEquals(services, page.getValues());
		assertFalse(page.isChanged());
	}

	@Test
	public void mistakesAreNotSaved() {
		for (String[] it : new String[][] { { "plex", "my server" }, { "ntfy", "topic" }, { "telegram", "123456" }, { "audioLanguage", "spa, klingonish" } }) {
			ServicesPage page = page();
			page.setValue(it[0], false, it[1]);
			assertNotNull(page.validate(), it[0]);
		}
	}

}

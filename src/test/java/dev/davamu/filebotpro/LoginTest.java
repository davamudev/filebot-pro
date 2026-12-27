package dev.davamu.filebotpro;

import static org.junit.jupiter.api.Assertions.*;

import java.util.prefs.Preferences;

import org.junit.jupiter.api.Test;

/**
 * Logins that are stored in the settings
 */
public class LoginTest {

	@Test
	public void passwordsOfAnotherComputer() {
		Preferences settings = Preferences.userNodeForPackage(WebServices.class);
		try {
			// as in a backup of another Windows user
			settings.put("test.login", "someone:dpapi:AQAAANCMnd8BFdERjHoAwE/Cl+sBAAAA");
			assertArrayEquals(new String[] { "someone", "" }, WebServices.getLogin("test.login"));

			settings.put("test.login", "someone:b64:c2VjcmV0");
			assertArrayEquals(new String[] { "someone", "secret" }, WebServices.getLogin("test.login"));

			settings.remove("test.login");
			assertArrayEquals(new String[] { "", "" }, WebServices.getLogin("test.login"));

			settings.put("trakt.session", "dpapi:AQAAANCMnd8BFdERjHoAwE/Cl+sBAAAA");
			assertNull(WebServices.getTraktUser());
			assertNull(WebServices.getTraktSession());
		} finally {
			settings.remove("test.login");
			settings.remove("trakt.session");
		}
	}

}

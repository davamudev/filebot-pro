package dev.davamu.filebotpro.cli;

import static dev.davamu.filebotpro.Logging.*;
import static dev.davamu.filebotpro.media.XattrMetaInfo.*;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.logging.Level;

import dev.davamu.filebotpro.WebServices;
import dev.davamu.filebotpro.web.TraktClient;
import dev.davamu.filebotpro.web.TraktClient.DeviceCode;
import dev.davamu.filebotpro.web.TraktClient.Token;
import dev.davamu.filebotpro.web.TraktClient.TraktException;

/**
 * Sign in to Trakt, and add renamed movies and episodes to the collection of the user (--apply trakt)
 */
public final class TraktSync {

	/**
	 * @param show
	 *            shows the code and the address where the user enters it
	 * @return the name of the user, or null if cancelled
	 */
	public static String signIn(Consumer<DeviceCode> show, BooleanSupplier cancelled) throws Exception {
		TraktClient trakt = WebServices.Trakt;

		DeviceCode code = trakt.requestDeviceCode();
		show.accept(code);

		Token token = trakt.awaitToken(code, cancelled);
		if (token == null) {
			return null;
		}

		String user;
		try {
			user = trakt.getUsername(token);
		} catch (Exception e) {
			// signed in all the same
			debug.log(Level.WARNING, e, e::toString);
			user = "";
		}

		WebServices.setTraktSession(token, user);
		return user == null ? "" : user;
	}

	public static void signOut() {
		Token token = WebServices.getTraktSession();
		if (token != null) {
			try {
				WebServices.Trakt.revoke(token);
			} catch (Exception e) {
				debug.log(Level.WARNING, e, e::toString);
			}
		}
		WebServices.setTraktSession(null, null);
	}

	/**
	 * @return the session, renewed if it is about to end, or null if nobody is signed in
	 */
	static Token getSession() throws Exception {
		Token token = WebServices.getTraktSession();
		if (token != null && token.isExpired()) {
			token = renew(token);
		}
		return token;
	}

	private static Token renew(Token token) throws Exception {
		try {
			Token renewed = WebServices.Trakt.refresh(token);
			WebServices.setTraktSession(renewed, WebServices.getTraktUser());
			return renewed;
		} catch (TraktException e) {
			// the token that renews a session works once: after a failure only signing in again helps
			if (e.getStatus() == 400 || e.getStatus() == 401) {
				WebServices.setTraktSession(null, null);
			}
			throw e;
		}
	}

	/**
	 * @return the number of files whose match has been sent
	 */
	public static int add(Collection<File> files) {
		List<Object> matches = new ArrayList<Object>();
		for (File file : files) {
			Object match = xattr.getMetaInfo(file);
			if (match != null) {
				matches.add(match);
			}
		}

		if (matches.isEmpty()) {
			return 0;
		}

		try {
			Token token = getSession();
			if (token == null) {
				log.warning("[trakt] Not signed in: sign in with filebot-pro -script fn:trakt, or in the preferences");
				return 0;
			}

			TraktClient.Result result;
			try {
				result = WebServices.Trakt.addToCollection(token, matches);
			} catch (TraktException e) {
				if (e.getStatus() != 401) {
					throw e;
				}
				// the session ended early
				result = WebServices.Trakt.addToCollection(renew(token), matches);
			}

			log.info(String.format("[trakt] Collection of %s: %s", WebServices.getTraktUser(), result.describe()));
			return matches.size();
		} catch (Exception e) {
			log.warning(String.format("[trakt] %s", e.getMessage()));
			debug.log(Level.WARNING, e, e::toString);
			return 0;
		}
	}

	private TraktSync() {
		throw new UnsupportedOperationException();
	}

}

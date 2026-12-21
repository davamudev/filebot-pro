#!/usr/bin/env filebot-pro -script
// FileBot Pro, licensed under the GPL-3.0, see README.md

/*
 * Sign in to Trakt, so that --apply trakt can add renamed movies and episodes to your collection. You get a code to
 * enter at trakt.tv; the session is kept and renewed until you sign out.
 *
 *   filebot-pro -script fn:trakt
 *   filebot-pro -script fn:trakt --def logout=y
 */

import dev.davamu.filebotpro.WebServices
import dev.davamu.filebotpro.cli.TraktSync


if (any{ logout.toString() ==~ /(?i)y|yes|true/ }{ false }) {
	TraktSync.signOut()
	log.info "Signed out of Trakt"
	return
}

if (WebServices.getTraktSession() != null) {
	log.info "Signed in to Trakt as ${WebServices.getTraktUser()} (sign out with --def logout=y)"
	return
}

def user = null
try {
	user = TraktSync.signIn({ code ->
		println "Go to $code.verificationUrl and enter the code: $code.userCode"
		println "Waiting for you to enter the code (${code.expiresIn.intdiv(60)} minutes) ..."
	}, { false })
} catch (e) {
	// e.g. no client id, a code that was denied or that has expired
	die "Trakt: $e.message"
}

log.info "Signed in to Trakt as $user"

package dev.stow.android.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SignInRulesTest {
    @Test fun googlesFirstPageIsKnownWhenItComesBack() {
        assertTrue(SignInRules.isFirstPage("https://accounts.google.com/v3/signin/identifier?continue=x&service=youtube"))
        assertFalse(SignInRules.isFirstPage(SignInRules.LOGIN_URL))
        assertFalse(SignInRules.isFirstPage("https://accounts.google.com/v3/signin/challenge/pwd?TL=x"))
        assertFalse(SignInRules.isFirstPage("https://m.youtube.com/signin?next=/signin/identifier"))
        assertFalse(SignInRules.isFirstPage(null))
    }

    @Test fun googleRefusingIsNoticed() {
        assertTrue(SignInRules.isBlocked("https://accounts.google.com/v3/signin/rejected?continue=x", "Sign in"))
        assertTrue(SignInRules.isBlocked("https://accounts.google.com/signin/rejected", null))
        assertTrue(SignInRules.isBlocked("https://accounts.google.com/x", "This browser or app may not be secure"))
        assertFalse(SignInRules.isBlocked("https://accounts.google.com/v3/signin/identifier?flow=rejected", "Sign in"))
    }

    @Test fun doneOnceYouTubeHasANewSession() {
        assertTrue(SignInRules.isDone("www.youtube.com", loading = false, fingerprint = "a", initialFingerprint = null))
        assertFalse(SignInRules.isDone("m.youtube.com", loading = true, fingerprint = "a", initialFingerprint = null))
        assertFalse(SignInRules.isDone("accounts.google.com", loading = false, fingerprint = "a", initialFingerprint = null))
        assertFalse(SignInRules.isDone("www.youtube.com", loading = false, fingerprint = null, initialFingerprint = null))
        assertFalse(SignInRules.isDone("www.youtube.com", loading = false, fingerprint = "a", initialFingerprint = "a"))
    }

    @Test fun aRefusedSessionDoesntCountAgainButANewOneDoes() {
        val sessions = SignInRules.Sessions()
        assertFalse("still loading", sessions.take("www.youtube.com", loading = true, fingerprint = "a"))
        assertTrue(sessions.take("www.youtube.com", loading = false, fingerprint = "a"))
        // YouTube refused it; whatever survived the wipe doesn't start another round.
        assertFalse(sessions.take("www.youtube.com", loading = false, fingerprint = "a"))
        assertFalse("back on Google's login", sessions.take("accounts.google.com", loading = false, fingerprint = null))
        // Signed in again: a new session.
        assertTrue(sessions.take("m.youtube.com", loading = false, fingerprint = "b"))
        assertEquals("b", sessions.taken)
    }

    @Test fun signedInGoesToAPageWithoutYouTubesScripts() {
        assertEquals("https://www.youtube.com/robots.txt", SignInRules.quietPage("https://www.youtube.com/", hasSession = true))
        assertEquals("https://m.youtube.com/robots.txt", SignInRules.quietPage("https://m.youtube.com/?app=m", hasSession = true))
        // Google's steps that set the session load as they are.
        assertEquals(null, SignInRules.quietPage("https://www.youtube.com/signin?action_handle_signin=true", hasSession = true))
        assertEquals(null, SignInRules.quietPage("https://accounts.youtube.com/accounts/SetSID", hasSession = true))
        assertEquals(null, SignInRules.quietPage("https://accounts.google.com/ServiceLogin", hasSession = true))
        // No session yet, or already there.
        assertEquals(null, SignInRules.quietPage("https://www.youtube.com/", hasSession = false))
        assertEquals(null, SignInRules.quietPage("https://www.youtube.com/robots.txt", hasSession = true))
    }

    @Test fun googlesLoginGoesOnThroughYouTubesSignInStep() {
        val login = java.net.URI(SignInRules.LOGIN_URL)
        assertEquals("accounts.google.com", login.host)
        val continueTo = login.rawQuery.split('&').first { it.startsWith("continue=") }.removePrefix("continue=")
        assertEquals("https://m.youtube.com/signin?action_handle_signin=true&app=m&next=https%3A%2F%2Fm.youtube.com%2F",
                     java.net.URLDecoder.decode(continueTo, "UTF-8"))
        assertTrue(SignInRules.PASSIVE_URL.startsWith(SignInRules.LOGIN_URL) && SignInRules.PASSIVE_URL.endsWith("&passive=true"))
    }

    @Test fun aYouTubePageSignedInToGoogleOnlyGoesThroughYouTubesSignIn() {
        fun needs(url: String, loading: Boolean = false, loginInfo: Boolean = false, google: Boolean = true) =
            SignInRules.needsYouTubeSignIn(url, loading, loginInfo, google)
        assertTrue(needs("https://m.youtube.com/"))
        assertTrue(needs("https://www.youtube.com/?app=desktop"))
        assertFalse("still loading", needs("https://m.youtube.com/", loading = true))
        assertFalse("YouTube signed in", needs("https://m.youtube.com/", loginInfo = true))
        assertFalse("Google not signed in yet", needs("https://m.youtube.com/", google = false))
        assertFalse("YouTube's sign-in step itself", needs("https://m.youtube.com/signin?action_handle_signin=true"))
        assertFalse(needs("https://accounts.google.com/ServiceLogin"))
        assertFalse(needs("https://accounts.youtube.com/accounts/SetSID"))
    }

    @Test fun googlesAndYouTubesSessionsAreToldApart() {
        val now = 1_800_000_000_000L
        val google = listOf(Cookie(".google.com", "SAPISID", "x"), Cookie(".youtube.com", "__Secure-3PAPISID", "y"))
        assertTrue(NetscapeCookies.hasGoogleSession(google, now))
        assertFalse(NetscapeCookies.hasLoginInfo(google, now))
        val youtube = google + Cookie(".youtube.com", "LOGIN_INFO", "z", expiry = now / 1000 + 60)
        assertTrue(NetscapeCookies.hasLoginInfo(youtube, now))
        assertFalse("expired", NetscapeCookies.hasLoginInfo(listOf(Cookie(".youtube.com", "LOGIN_INFO", "z", expiry = now / 1000 - 1)), now))
        assertFalse(NetscapeCookies.hasGoogleSession(listOf(Cookie(".youtube.com", "VISITOR_INFO1_LIVE", "v")), now))
    }
}

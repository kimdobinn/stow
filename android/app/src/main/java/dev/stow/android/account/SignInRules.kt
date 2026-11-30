package dev.stow.android.account

/** The web sign-in's rules (the Mac's, plus what Android's WebView needs), pure so they're tested. */
object SignInRules {
    /** The same page the Mac opens. */
    const val LOGIN_URL = "https://accounts.google.com/ServiceLogin?service=youtube&continue=https://www.youtube.com/"
    /** Where the exported cookies are read from: www before m, so www's copy wins. */
    val EXPORT_URLS = listOf("https://www.youtube.com", "https://m.youtube.com", "https://accounts.google.com", "https://www.google.com")
    const val HELP = "Export cookies.txt for youtube.com from a desktop browser, ideally from a private window you then close, " +
        "so YouTube doesn't rotate them. Stow keeps only the youtube.com and google.com cookies."

    /** WebView's own user agent without the tokens Google flags embedded browsers by ("; wv", "Version/4.0"): it reads as Chrome for Android. */
    fun userAgent(webViewDefault: String): String = webViewDefault.replace("; wv", "").replace(" Version/4.0", "")

    /** Google refuses to sign in inside this web view. */
    fun isBlocked(url: String?, title: String?): Boolean =
        url.orEmpty().substringBefore('?').contains("/signin/rejected") || title.orEmpty().contains("may not be secure", ignoreCase = true)

    /**
     * Where to go instead of a youtube.com page once the session is there: that host's robots.txt,
     * a page without scripts. YouTube's pages rotate the session's cookies as they run, which turns
     * the copy Stow keeps into a signed-out one (yt-dlp's advice: export from a page that never ran
     * YouTube's scripts). null: let the page load (Google's /signin steps, or no session yet).
     */
    fun quietPage(url: String?, hasSession: Boolean): String? {
        if (!hasSession || url == null) return null
        val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (host != "www.youtube.com" && host != "m.youtube.com") return null
        val path = uri.path.orEmpty()
        if (path == ROBOTS || path.startsWith("/signin")) return null
        return "https://$host$ROBOTS"
    }

    private const val ROBOTS = "/robots.txt"

    /** Signed in: on youtube.com, the page done loading, and a session that wasn't there when the screen opened. */
    fun isDone(host: String?, loading: Boolean, fingerprint: String?, initialFingerprint: String?): Boolean =
        host.orEmpty().lowercase().endsWith("youtube.com") && !loading && fingerprint != null && fingerprint != initialFingerprint

    /**
     * One sign-in screen's sessions: each new one is taken once. After YouTube refused one, the
     * web view starts again from Google's login; that session's fingerprint is remembered, so it
     * doesn't count again (if any of it survived the wipe), but a new sign-in does.
     */
    class Sessions {
        /** The last session taken (and, if the screen is still open, refused). */
        var taken: String? = null
            private set

        /** Whether this is a new session to export; it's remembered when it is. */
        fun take(host: String?, loading: Boolean, fingerprint: String?): Boolean {
            if (!isDone(host, loading, fingerprint, taken)) return false
            taken = fingerprint
            return true
        }
    }
}

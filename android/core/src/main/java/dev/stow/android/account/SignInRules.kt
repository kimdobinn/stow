package dev.stow.android.account

/** The web sign-in's rules (the Mac's, plus what Android's WebView needs), pure so they're tested. */
object SignInRules {
    /**
     * YouTube's own sign-in step: it takes Google's session and sets youtube.com's LOGIN_INFO, which
     * yt-dlp needs. YouTube's desktop page goes through it by itself (the Mac's sign-in lands there);
     * its mobile page doesn't, and only shows its own "Sign in" button, so the phones go there
     * straight after Google's login, as that button does. `next` is a youtube.com page, which
     * [quietPage] turns into robots.txt.
     */
    private const val YOUTUBE_SIGN_IN = "https://m.youtube.com/signin?action_handle_signin=true&app=m&next=https%3A%2F%2Fm.youtube.com%2F"
    private val CONTINUE = java.net.URLEncoder.encode(YOUTUBE_SIGN_IN, "UTF-8")
    /** Google's login, then YouTube's sign-in step. */
    val LOGIN_URL = "https://accounts.google.com/ServiceLogin?service=youtube&uilel=3&continue=$CONTINUE"
    /** The same without a login page: Google signs straight in with the session it already has. */
    val PASSIVE_URL = "$LOGIN_URL&passive=true"
    /** How many times one sign-in screen sends a signed-out youtube.com page through [PASSIVE_URL]. */
    const val PASSIVE_TRIES = 2
    /** Where the exported cookies are read from: www before m, so www's copy wins. */
    val EXPORT_URLS = listOf("https://www.youtube.com", "https://m.youtube.com", "https://accounts.google.com", "https://www.google.com")
    const val HELP = "Export cookies.txt for youtube.com from a desktop browser, ideally from a private window you then close, so YouTube doesn't rotate them. Stow keeps only the youtube.com and google.com cookies."

    /** Google's first page, where you type your address. */
    fun isFirstPage(url: String?): Boolean = url.orEmpty().substringBefore('?').let { it.contains("accounts.google.") && it.endsWith("/signin/identifier") }

    /** Google sent you back to its first page this many times: it won't let this web view in, though it doesn't say so. */
    const val RETURNS_TO_FIRST_PAGE = 2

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

    /**
     * Google is signed in but YouTube isn't (no LOGIN_INFO): a youtube.com page showing its own
     * "Sign in" button, where the sign-in screen used to stop. It goes through YouTube's sign-in
     * step ([PASSIVE_URL]) instead.
     */
    fun needsYouTubeSignIn(url: String?, loading: Boolean, hasLoginInfo: Boolean, hasGoogleSession: Boolean): Boolean {
        if (loading || hasLoginInfo || !hasGoogleSession || url == null) return false
        val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return false
        val host = uri.host?.lowercase() ?: return false
        return (host == "www.youtube.com" || host == "m.youtube.com") && !uri.path.orEmpty().startsWith("/signin")
    }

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

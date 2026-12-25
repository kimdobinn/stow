package dev.stow.android.standalone

import dev.stow.android.i18n.tr

/** What went wrong in a yt-dlp run, from its output (a port of the Mac's `YTDLP.classify`). */
object YouTubeFailure {
    enum class Kind {
        /** Cookies missing, invalid or rotated: YouTube wants a sign-in. */
        AUTH,
        /** The video, playlist or tab doesn't exist or can't be viewed. */
        UNAVAILABLE,
        NETWORK,
        OTHER,
    }

    /** yt-dlp's warning when the cookies' session is gone: the one sure sign. */
    private const val SIGNED_OUT = "cookies are no longer valid"
    /** yt-dlp's hint whenever YouTube wants a sign-in, for whatever reason. */
    private const val SIGN_IN_ASKED = "--cookies for the authentication"
    /**
     * YouTube asks a signed-in account to sign in too: to prove it's not a bot, to confirm an age,
     * for a private or members-only video. None of those means the sign-in is gone.
     */
    private val notTheCookies = listOf("not a bot", "confirm your age", "private video", "members", "join this channel")
    private val unavailable = listOf("does not exist", "http error 404", "video unavailable", "this video is private",
                                     "playlist type is unviewable", "this channel does not have")
    private val network = listOf("unable to download", "urlopen error", "failed to resolve", "nodename nor servname",
                                 "name or service not known", "temporary failure in name resolution",
                                 "network is unreachable", "connection reset", "connection refused", "timed out",
                                 "http error 429", "http error 5")

    /** Checked in this order: "Unable to download webpage: HTTP Error 404" is unavailable, not network. */
    fun classify(text: String?): Kind {
        val lowered = text.orEmpty().lowercase()
        return when {
            SIGNED_OUT in lowered || (SIGN_IN_ASKED in lowered && notTheCookies.none { it in lowered }) -> Kind.AUTH
            unavailable.any { it in lowered } -> Kind.UNAVAILABLE
            network.any { it in lowered } -> Kind.NETWORK
            else -> Kind.OTHER
        }
    }

    /** A successful run whose warnings blame the cookies. */
    fun cookiesRejected(stderr: String?): Boolean = classify(stderr) == Kind.AUTH

    /** YouTube asked to slow down (HTTP 429). */
    fun isSlowDown(text: String?): Boolean = "http error 429" in text.orEmpty().lowercase()
}

/**
 * A failed yt-dlp run: its (summarized) error output. `output` is all of it, warnings included,
 * which the kind is read from (the "cookies are no longer valid" warning isn't an error line).
 */
class ToolFailure(val stderr: String, output: String = stderr) :
    Exception(stderr.lineSequence().firstOrNull { it.isNotBlank() }?.removePrefix("ERROR: ") ?: "yt-dlp failed") {
    val kind: YouTubeFailure.Kind = YouTubeFailure.classify(output)
}

/** YouTube answered 429 or 5xx (or yt-dlp says it did): stop for now and back off. */
class SlowDown(message: String, val status: Int = 429) : Exception(message)

/** YouTube no longer accepts the saved sign-in. */
class SignedOutByYouTube : Exception(tr("YouTube signed you out."))

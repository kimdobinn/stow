package dev.stow.android.standalone

import dev.stow.android.account.NetscapeCookies
import dev.stow.android.i18n.tr
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/** Whether the signed-in account likes a video. */
enum class LikeStatus { LIKED, DISLIKED, NONE }

/**
 * The page settings YouTube's own pages last came with (its client version, which of the browser's
 * accounts is signed in). A request made for the account sends them along, as the web page would;
 * until a page has been read, [VideoLikes] falls back on plain ones.
 */
object YouTubeClient {
    @Volatile var config: JSONObject? = null
}

/**
 * The account's like on a video, read and set the way YouTube's watch page does it: InnerTube's
 * `next` says whether it's liked (and what to send to change it), `like/like` and
 * `like/removelike` change it. Signed-in requests, with the cookies and their SAPISIDHASH header.
 * This isn't a published API: YouTube can change it, and then likes stop working until it's
 * followed here (nothing else in the app depends on it).
 */
class VideoLikes(private val web: WebClient, private val clock: () -> Long = System::currentTimeMillis) {
    /** A video's like as the page gave it: the state, and the page's own parameters for changing it (null: none needed). */
    data class Page(val status: LikeStatus, val likeParams: String? = null, val removeParams: String? = null)

    /** Throws [SignedOutByYouTube] when the cookies no longer sign in, [SlowDown] on 429 or 5xx, IOException otherwise. */
    suspend fun read(videoId: String, cookieText: String): Page {
        val root = post(NEXT_URL, JSONObject().put("videoId", videoId), cookieText)
        return parse(root) ?: throw IOException("YouTube's answer had no like in it")
    }

    /** Likes the video, or takes the like back. `page`: what [read] gave, for its parameters. Throws as [read]. */
    suspend fun set(videoId: String, liked: Boolean, cookieText: String, page: Page? = null) {
        val body = JSONObject().put("target", JSONObject().put("videoId", videoId))
        (if (liked) page?.likeParams else page?.removeParams)?.let { body.put("params", it) }
        post(if (liked) LIKE_URL else REMOVE_URL, body, cookieText)
    }

    private suspend fun post(url: String, body: JSONObject, cookieText: String): JSONObject {
        val cookies = NetscapeCookies.parse(cookieText)
        val config = YouTubeClient.config ?: DEFAULT_CONFIG
        body.put("context", config.optJSONObject("INNERTUBE_CONTEXT") ?: DEFAULT_CONFIG.getJSONObject("INNERTUBE_CONTEXT"))
        val headers = HashMap(SubscriptionsImport.continuationHeaders(config, cookies, clock() / 1000))
        // Without the hash YouTube would answer as if signed out, and a like would silently do nothing.
        if ("Authorization" !in headers) throw SignedOutByYouTube()
        headers["Cookie"] = SubscriptionsImport.cookieHeader(cookies)
        val response = web.post(url, body.toString(), headers)
        if (response.status == 401 || response.status == 403) throw SignedOutByYouTube()
        if (response.isSlowDown) throw SlowDown(tr("YouTube answered %s", response.status), response.status)
        if (response.status !in 200..299) throw IOException(tr("YouTube answered %s", response.status))
        val root = runCatching { JSONObject(response.body) }.getOrElse { throw IOException("YouTube's answer wasn't JSON") }
        // The page's own way of saying the cookies didn't sign in.
        if (root.optJSONObject("responseContext")?.optJSONObject("mainAppWebResponseContext")?.optBoolean("loggedOut") == true) throw SignedOutByYouTube()
        return root
    }

    companion object {
        const val NEXT_URL = "https://www.youtube.com/youtubei/v1/next?prettyPrint=false"
        const val LIKE_URL = "https://www.youtube.com/youtubei/v1/like/like?prettyPrint=false"
        const val REMOVE_URL = "https://www.youtube.com/youtubei/v1/like/removelike?prettyPrint=false"
        private const val CLIENT_VERSION = "2.20261201.00.00"
        private val DEFAULT_CONFIG: JSONObject = JSONObject()
            .put("INNERTUBE_CONTEXT", JSONObject().put("client", JSONObject().put("clientName", "WEB").put("clientVersion", CLIENT_VERSION).put("hl", "en")))
            .put("INNERTUBE_CLIENT_VERSION", CLIENT_VERSION)
            .put("INNERTUBE_CONTEXT_CLIENT_NAME", 1)

        /**
         * The like in a `next` answer: the like button's `likeStatus` ("LIKE", "DISLIKE",
         * "INDIFFERENT") and the parameters its taps send. Null when there's no like button in it
         * (a video with likes turned off, or an answer of another shape).
         */
        fun parse(root: JSONObject): Page? {
            val status = when (find(root, "likeStatus") as? String) {
                "LIKE" -> LikeStatus.LIKED
                "DISLIKE" -> LikeStatus.DISLIKED
                "INDIFFERENT" -> LikeStatus.NONE
                else -> return null
            }
            return Page(status, find(root, "likeParams") as? String, find(root, "removeLikeParams") as? String)
        }

        /** The first value under `key`, anywhere in the answer (its place has moved between YouTube's layouts). */
        private fun find(node: Any?, key: String): Any? {
            when (node) {
                is JSONObject -> {
                    node.opt(key)?.takeIf { it is String }?.let { return it }
                    for (name in node.keys()) find(node.opt(name), key)?.let { return it }
                }
                is JSONArray -> for (i in 0 until node.length()) find(node.opt(i), key)?.let { return it }
            }
            return null
        }
    }
}

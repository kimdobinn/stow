package dev.stow.android.standalone

import dev.stow.android.account.NetscapeCookies
import dev.stow.android.data.Video
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Date

/**
 * YouTube's Home and Subscriptions, read the way the YouTube app gets them: one page request each
 * with the account's cookies (about a second), instead of a yt-dlp run. The first page of each is
 * what YouTube shows on opening it: about 100 videos for Subscriptions, 20 for Home. [more] asks
 * for the pages after it, as YouTube's web client does when its list's end comes on screen.
 */
class AccountFeedReader(private val web: WebClient, private val clock: () -> Long = System::currentTimeMillis) {
    data class Feeds(val recommended: List<Video>, val subscriptions: List<Video>, val avatars: Map<String, String>,
                     /** Where the next pages of each are; null when YouTube's pages gave none. */
                     val next: Next? = null)

    /** What asking for a feed's next page takes: the page's client settings, the cookies, and each feed's token. */
    class Next(val cookieText: String, val config: JSONObject, val home: String?, val subscriptions: String?)

    /** One more page: its videos, and the token for the one after (null at the end). */
    data class More(val videos: List<Video>, val avatars: Map<String, String>, val token: String?)

    /** Throws [SignedOutByYouTube] when the cookies no longer sign in, [SlowDown] on 429 or 5xx, IOException otherwise. */
    suspend fun read(cookieText: String): Feeds = coroutineScope {
        val header = SubscriptionsImport.cookieHeader(NetscapeCookies.parse(cookieText))
        val home = async { page(HOME_URL, header) }
        val subscriptions = async { page(SUBSCRIPTIONS_URL, header) }
        val (h, config) = home.await()
        val s = subscriptions.await().first
        val next = if (h.next != null || s.next != null) Next(cookieText, config, h.next, s.next) else null
        Feeds(h.videos, s.videos, h.avatars + s.avatars, next)
    }

    /**
     * The page after `token` of a feed [read] (or a previous [more]) gave. Throws [SignedOutByYouTube],
     * [SlowDown] on 429 or 5xx, IOException otherwise.
     */
    suspend fun more(next: Next, token: String): More {
        val cookies = NetscapeCookies.parse(next.cookieText)
        val body = JSONObject().put("context", next.config.optJSONObject("INNERTUBE_CONTEXT") ?: JSONObject()).put("continuation", token)
        val headers = HashMap(SubscriptionsImport.continuationHeaders(next.config, cookies, clock() / 1000))
        headers["Cookie"] = SubscriptionsImport.cookieHeader(cookies)
        val response = web.post(SubscriptionsImport.BROWSE_URL, body.toString(), headers)
        if (response.status == 401 || response.status == 403) throw SignedOutByYouTube()
        if (response.isSlowDown) throw SlowDown("YouTube answered ${response.status}", response.status)
        if (response.status !in 200..299) throw IOException("YouTube answered ${response.status}")
        val root = runCatching { JSONObject(response.body) }.getOrElse { throw IOException("YouTube's next page wasn't JSON") }
        val page = AccountFeedParser.parse(root, clock())
        return More(page.videos, page.avatars, page.next?.takeIf { it != token })
    }

    private suspend fun page(url: String, cookieHeader: String): Pair<AccountFeedParser.Page, JSONObject> {
        val response = web.get(url, mapOf("Cookie" to cookieHeader))
        if ("accounts.google.com" in response.finalUrl) throw SignedOutByYouTube()
        if (response.isSlowDown) throw SlowDown("YouTube answered ${response.status}", response.status)
        if (response.status != 200) throw IOException("YouTube answered ${response.status}")
        if (SIGNED_OUT in response.body) throw SignedOutByYouTube()
        val data = SubscriptionsImport.initialData(response.body) ?: throw IOException("YouTube's page had no videos")
        return AccountFeedParser.parse(JSONObject(data), clock()) to clientConfig(SubscriptionsImport.config(response.body))
    }

    /** The few settings of the page's `ytcfg` that a next-page request sends. */
    private fun clientConfig(config: JSONObject): JSONObject {
        val kept = JSONObject()
        for (key in CLIENT_KEYS) config.opt(key)?.let { kept.put(key, it) }
        return kept
    }

    companion object {
        const val HOME_URL = "https://www.youtube.com/"
        const val SUBSCRIPTIONS_URL = "https://www.youtube.com/feed/subscriptions"
        /** The page's config when the cookies didn't sign in. */
        const val SIGNED_OUT = "\"LOGGED_IN\":false"
        private val CLIENT_KEYS = listOf("INNERTUBE_CONTEXT", "SESSION_INDEX", "INNERTUBE_CONTEXT_CLIENT_NAME",
                                         "INNERTUBE_CLIENT_VERSION", "DELEGATED_SESSION_ID")
    }
}

/**
 * The videos on a YouTube page's `ytInitialData`, in its order: `lockupViewModel` (today's web
 * client) and `videoRenderer` (before it). No Shorts, ads, playlists, live or upcoming streams.
 * Dates are YouTube's "3 days ago", so approximate.
 */
object AccountFeedParser {
    /** `next`: the token of the list's last `continuationItemRenderer`, for the page after this one. */
    data class Page(val videos: List<Video>, val avatars: Map<String, String>, val next: String? = null)

    fun parse(root: JSONObject, now: Long): Page {
        val videos = LinkedHashMap<String, Video>()
        val avatars = HashMap<String, String>()
        var next: String? = null
        walk(root) { key, o ->
            if (key == "continuationItemRenderer") {
                o.path("continuationEndpoint", "continuationCommand")?.optString("token")?.takeIf { it.isNotEmpty() }?.let { next = it }
                return@walk
            }
            val parsed = when (key) {
                "lockupViewModel" -> lockup(o, now)
                "videoRenderer" -> renderer(o, now)
                else -> null
            } ?: return@walk
            val (video, avatar) = parsed
            if (video.isShort || video.id in videos) return@walk
            videos[video.id] = video
            if (avatar != null && video.channelId.isNotEmpty()) avatars.putIfAbsent(video.channelId, avatar)
        }
        return Page(videos.values.toList(), avatars, next)
    }

    private val FOUND = setOf("lockupViewModel", "videoRenderer", "continuationItemRenderer")
    /** Not the list: ads, and the page's header and side panels (whose own continuations come after the list's). */
    private val SKIPPED = setOf("adSlotRenderer", "header", "engagementPanels", "showEngagementPanelEndpoint")

    /** Every object under one of [FOUND]'s keys, in document order; doesn't look inside them. */
    private fun walk(value: Any?, found: (String, JSONObject) -> Unit) {
        when (value) {
            is JSONObject -> for (key in value.keys()) {
                val child = value.opt(key)
                if (key in SKIPPED) continue
                if (key in FOUND && child is JSONObject) found(key, child) else walk(child, found)
            }
            is JSONArray -> for (i in 0 until value.length()) walk(value.opt(i), found)
        }
    }

    private fun lockup(o: JSONObject, now: Long): Pair<Video, String?>? {
        if (o.optString("contentType") != "LOCKUP_CONTENT_TYPE_VIDEO") return null
        val id = o.optString("contentId").takeIf { it.length == 11 } ?: return null
        val meta = o.path("metadata", "lockupMetadataViewModel") ?: return null
        val parts = meta.path("metadata", "contentMetadataViewModel")?.optJSONArray("metadataRows").objects()
            .flatMap { it.optJSONArray("metadataParts").objects() }
        val texts = parts.map { it.optJSONObject("text")?.optString("content").orEmpty() }
        val badges = o.path("contentImage", "thumbnailViewModel")?.optJSONArray("overlays").objects()
            .flatMap { (it.optJSONObject("thumbnailBottomOverlayViewModel")?.optJSONArray("badges") ?: it.optJSONObject("thumbnailOverlayBadgeViewModel")?.optJSONArray("thumbnailBadges")).objects() }
            .mapNotNull { it.optJSONObject("thumbnailBadgeViewModel") }
        if (badges.any { it.optString("badgeStyle") == "THUMBNAIL_OVERLAY_BADGE_STYLE_LIVE" }) return null
        val durationText = badges.map { it.optString("text") }.firstOrNull { durationSeconds(it) != null }
        if (badges.any { it.optString("text").equals("upcoming", true) } ||
            texts.any { it.startsWith("Premieres", true) || it.startsWith("Scheduled", true) || it.endsWith("waiting", true) || it.endsWith("watching", true) }) return null
        val membersOnly = meta.path("metadata", "contentMetadataViewModel")?.optJSONArray("metadataRows").objects()
            .flatMap { it.optJSONArray("badges").objects() }
            .any { it.optJSONObject("badgeViewModel")?.optString("badgeStyle") == "BADGE_MEMBERS_ONLY" }
        // The last part is the age ("3 days ago", read aloud in full); the first, the channel.
        val age = parts.lastOrNull()?.let { it.optString("accessibilityLabel").ifEmpty { null } ?: it.optJSONObject("text")?.optString("content") }.orEmpty()
        val collaborator = meta.path("image", "avatarStackViewModel", "rendererContext", "commandContext", "onTap", "innertubeCommand",
                                     "showDialogCommand", "panelLoadingStrategy", "inlineContent", "dialogViewModel", "customContent",
                                     "listViewModel")?.optJSONArray("listItems").objects().firstOrNull()?.optJSONObject("listItemViewModel")
        val channelTitle = collaborator?.optJSONObject("title")?.optString("content")?.takeIf { it.isNotEmpty() } ?: texts.firstOrNull().orEmpty()
        val channelId = firstChannelId(meta).orEmpty()
        val avatar = (meta.path("image", "decoratedAvatarViewModel", "avatar", "avatarViewModel", "image")
            ?: meta.path("image", "avatarStackViewModel")?.optJSONArray("avatars").objects().firstOrNull()?.path("avatarViewModel", "image"))
            ?.let(::largest)
        val video = Video(
            id = id,
            channelId = channelId,
            channelTitle = channelTitle,
            title = meta.optJSONObject("title")?.optString("content")?.ifEmpty { null } ?: id,
            publishedAt = ageMs(age)?.let { Date(now - it) },
            thumbnailUrl = o.path("contentImage", "thumbnailViewModel", "image")?.let(::largest) ?: thumbnail(id),
            isMembersOnly = membersOnly,
            liveStatus = if (age.contains("streamed", true)) "was_live" else null,
            durationSeconds = durationText?.let(::durationSeconds),
        )
        return video to avatar
    }

    private fun renderer(o: JSONObject, now: Long): Pair<Video, String?>? {
        val id = o.optString("videoId").takeIf { it.length == 11 } ?: return null
        val overlays = o.optJSONArray("thumbnailOverlays").objects().mapNotNull { it.optJSONObject("thumbnailOverlayTimeStatusRenderer") }
        if (overlays.any { it.optString("style") == "LIVE" || it.optString("style") == "UPCOMING" } || o.has("upcomingEventData")) return null
        val badges = o.optJSONArray("badges").objects().mapNotNull { it.optJSONObject("metadataBadgeRenderer")?.optString("style") }
        if ("BADGE_STYLE_TYPE_LIVE_NOW" in badges) return null
        val owner = (o.optJSONObject("ownerText") ?: o.optJSONObject("shortBylineText") ?: o.optJSONObject("longBylineText"))?.optJSONArray("runs").objects().firstOrNull()
        val age = o.optJSONObject("publishedTimeText")?.let(::text).orEmpty()
        val video = Video(
            id = id,
            channelId = owner?.path("navigationEndpoint", "browseEndpoint")?.optString("browseId")?.takeIf { it.startsWith("UC") }.orEmpty(),
            channelTitle = owner?.optString("text").orEmpty(),
            title = o.optJSONObject("title")?.let(::text)?.ifEmpty { null } ?: id,
            publishedAt = ageMs(age)?.let { Date(now - it) },
            thumbnailUrl = o.optJSONObject("thumbnail")?.let(::largest) ?: thumbnail(id),
            isMembersOnly = "BADGE_STYLE_TYPE_MEMBERS_ONLY" in badges,
            liveStatus = if (age.contains("streamed", true)) "was_live" else null,
            durationSeconds = o.optJSONObject("lengthText")?.let(::text)?.let(::durationSeconds),
        )
        val avatar = o.path("channelThumbnailSupportedRenderers", "channelThumbnailWithLinkRenderer", "thumbnail")?.let(::largest)
        return video to avatar
    }

    /** "12:34" or "1:02:03" in seconds; null for anything else ("LIVE", "Members only"). */
    fun durationSeconds(text: String): Long? {
        val parts = text.trim().split(':')
        if (parts.size !in 2..3 || parts.any { it.isEmpty() || !it.all(Char::isDigit) }) return null
        return parts.fold(0L) { total, part -> total * 60 + part.toLong() }
    }

    /** "3 days ago", "Streamed 2 hours ago", "3d ago", "1mo ago": how long ago, in ms. */
    fun ageMs(text: String): Long? {
        val lowered = text.lowercase()
        val match = LONG_AGE.find(lowered) ?: SHORT_AGE.find(lowered) ?: return null
        val count = match.groupValues[1].toLongOrNull() ?: return null
        val unit = when (match.groupValues[2]) {
            "second", "s" -> 1_000L
            "minute", "min", "m" -> 60_000L
            "hour", "h" -> 3_600_000L
            "day", "d" -> 86_400_000L
            "week", "w" -> 7 * 86_400_000L
            "month", "mo" -> 30 * 86_400_000L
            "year", "y" -> 365 * 86_400_000L
            else -> return null
        }
        return count * unit
    }

    private val LONG_AGE = Regex("""(\d+)\s+(second|minute|hour|day|week|month|year)s?\s+ago""")
    private val SHORT_AGE = Regex("""(\d+)\s*(mo|min|s|m|h|d|w|y)\s+ago""")

    private fun thumbnail(id: String) = "https://i.ytimg.com/vi/$id/hqdefault.jpg"

    /** The first channel id a lockup's text links to (a collaboration lists every channel; the first is the uploader). */
    private fun firstChannelId(value: Any?): String? {
        when (value) {
            is JSONObject -> {
                value.optString("browseId").takeIf { it.startsWith("UC") }?.let { return it }
                for (key in value.keys()) firstChannelId(value.opt(key))?.let { return it }
            }
            is JSONArray -> for (i in 0 until value.length()) firstChannelId(value.opt(i))?.let { return it }
        }
        return null
    }

    /** The widest of an image's `sources` (view models) or `thumbnails` (renderers). */
    private fun largest(image: JSONObject): String? =
        (image.optJSONArray("sources") ?: image.optJSONArray("thumbnails")).objects()
            .maxByOrNull { it.optInt("width") }?.optString("url")?.takeIf { it.isNotEmpty() }
            ?.let { if (it.startsWith("//")) "https:$it" else it }

    private fun text(o: JSONObject): String =
        o.optString("simpleText").ifEmpty { o.optJSONArray("runs").objects().joinToString("") { it.optString("text") } }

    private fun JSONObject.path(vararg keys: String): JSONObject? = keys.fold(this as JSONObject?) { o, k -> o?.optJSONObject(k) }

    private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
}

/** A fresh first page of a feed, then the older entries a previous (longer) read had below it. */
object AccountFeedMerge {
    fun merge(fresh: List<Video>, older: List<Video>, limit: Int): List<Video> {
        val ids = fresh.mapTo(HashSet()) { it.id }
        return (fresh + older.filter { ids.add(it.id) }).take(limit)
    }
}

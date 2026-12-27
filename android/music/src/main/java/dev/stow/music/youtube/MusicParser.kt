package dev.stow.music.youtube

import dev.stow.music.library.RemoteList
import dev.stow.music.library.Song
import org.json.JSONArray
import org.json.JSONObject

/** The songs and playlists in an answer of YouTube's, in its order. `next`: the token of the page after it. */
data class MusicPage(val title: String?, val songs: List<Song>, val lists: List<RemoteList>, val next: String?)

/**
 * Reads the answers of YouTube's web client (search, playlists, a song's mix). It lists videos in one
 * of four shapes; which one depends on the page and changes over time, so all are read everywhere.
 * Live streams, Shorts and ads are left out.
 */
object MusicParser {
    fun parse(root: JSONObject): MusicPage {
        val songs = LinkedHashMap<String, Song>()
        val lists = LinkedHashMap<String, RemoteList>()
        var next: String? = null
        walk(root) { key, o ->
            when (key) {
                "videoRenderer", "playlistVideoRenderer", "playlistPanelVideoRenderer" -> renderer(o)?.let { songs.putIfAbsent(it.id, it) }
                "lockupViewModel" -> when (o.optString("contentType")) {
                    "LOCKUP_CONTENT_TYPE_VIDEO" -> videoLockup(o)?.let { songs.putIfAbsent(it.id, it) }
                    "LOCKUP_CONTENT_TYPE_PLAYLIST", "LOCKUP_CONTENT_TYPE_ALBUM" -> listLockup(o)?.let { lists.putIfAbsent(it.id, it) }
                }
                "continuationItemRenderer" -> token(o)?.let { next = it }
            }
        }
        return MusicPage(title(root), songs.values.toList(), lists.values.toList(), next)
    }

    private val FOUND = setOf("videoRenderer", "playlistVideoRenderer", "playlistPanelVideoRenderer", "lockupViewModel", "continuationItemRenderer")
    /** Not the list: ads, the watch page's suggestions beside a mix, the header and side panels. */
    private val SKIPPED = setOf("adSlotRenderer", "secondaryResults", "header", "engagementPanels", "showEngagementPanelEndpoint", "reelShelfRenderer", "playerOverlays")

    private fun walk(value: Any?, found: (String, JSONObject) -> Unit) {
        when (value) {
            is JSONObject -> for (key in value.keys()) {
                if (key in SKIPPED) continue
                val child = value.opt(key)
                if (key in FOUND && child is JSONObject) found(key, child) else walk(child, found)
            }
            is JSONArray -> for (i in 0 until value.length()) walk(value.opt(i), found)
        }
    }

    private fun title(root: JSONObject): String? =
        root.path("metadata", "playlistMetadataRenderer")?.optString("title")?.ifEmpty { null }
            ?: root.path("header", "pageHeaderRenderer")?.optString("pageTitle")?.ifEmpty { null }
            ?: root.path("header", "playlistHeaderRenderer", "title")?.let(::text)?.ifEmpty { null }

    private fun token(o: JSONObject): String? {
        val endpoint = o.optJSONObject("continuationEndpoint") ?: return null
        endpoint.optJSONObject("continuationCommand")?.optString("token")?.ifEmpty { null }?.let { return it }
        // A playlist's: a list of commands, one of which asks for the next page.
        return endpoint.path("commandExecutorCommand")?.optJSONArray("commands").objects()
            .firstNotNullOfOrNull { it.optJSONObject("continuationCommand")?.optString("token")?.ifEmpty { null } }
    }

    private fun renderer(o: JSONObject): Song? {
        val id = o.optString("videoId").takeIf { it.length == 11 } ?: return null
        // No length: live, upcoming, or a deleted video's place in a playlist.
        val duration = (o.optJSONObject("lengthText")?.let(::text)?.let(::durationMs)) ?: return null
        val title = o.optJSONObject("title")?.let(::text)?.ifEmpty { null } ?: return null
        val channel = (o.optJSONObject("ownerText") ?: o.optJSONObject("longBylineText") ?: o.optJSONObject("shortBylineText"))
            ?.optJSONArray("runs").objects().firstOrNull()?.optString("text").orEmpty()
        return song(id, title, channel, duration)
    }

    private fun videoLockup(o: JSONObject): Song? {
        val id = o.optString("contentId").takeIf { it.length == 11 } ?: return null
        val meta = o.path("metadata", "lockupMetadataViewModel") ?: return null
        val duration = o.path("contentImage", "thumbnailViewModel")?.optJSONArray("overlays").objects()
            .flatMap { it.optJSONObject("thumbnailBottomOverlayViewModel")?.optJSONArray("badges").objects() + it.optJSONObject("thumbnailOverlayBadgeViewModel")?.optJSONArray("thumbnailBadges").objects() }
            .firstNotNullOfOrNull { durationMs(it.optJSONObject("thumbnailBadgeViewModel")?.optString("text").orEmpty()) } ?: return null
        return song(id, meta.optJSONObject("title")?.optString("content")?.ifEmpty { null } ?: return null, parts(meta).firstOrNull().orEmpty(), duration)
    }

    private fun listLockup(o: JSONObject): RemoteList? {
        val id = o.optString("contentId").ifEmpty { null } ?: return null
        // A mix is endless and made for whoever asks: it's a radio, not a playlist to keep.
        if (id.startsWith("RD")) return null
        val meta = o.path("metadata", "lockupMetadataViewModel") ?: return null
        val image = o.path("contentImage", "collectionThumbnailViewModel", "primaryThumbnail", "thumbnailViewModel")
        val count = image?.optJSONArray("overlays").objects().flatMap { it.optJSONObject("thumbnailOverlayBadgeViewModel")?.optJSONArray("thumbnailBadges").objects() }
            .firstNotNullOfOrNull { it.optJSONObject("thumbnailBadgeViewModel")?.optString("text")?.ifEmpty { null } }.orEmpty()
        val art = image?.path("image")?.optJSONArray("sources").objects().maxByOrNull { it.optInt("width") }?.optString("url")?.ifEmpty { null }
        return RemoteList(id, meta.optJSONObject("title")?.optString("content").orEmpty(), parts(meta).firstOrNull().orEmpty(), count, art)
    }

    private fun song(id: String, title: String, channel: String, durationMs: Long): Song =
        SongTitle.parse(title, channel).let { Song(id, it.title, it.artist, durationMs) }

    private fun parts(meta: JSONObject): List<String> =
        meta.path("metadata", "contentMetadataViewModel")?.optJSONArray("metadataRows").objects()
            .flatMap { it.optJSONArray("metadataParts").objects() }
            .mapNotNull { it.optJSONObject("text")?.optString("content")?.ifEmpty { null } }

    /** "4:43", "1:02:03". */
    fun durationMs(text: String): Long? {
        val parts = text.trim().split(':')
        if (parts.size !in 2..3 || parts.any { it.isEmpty() || !it.all(Char::isDigit) }) return null
        return parts.fold(0L) { total, part -> total * 60 + part.toLong() } * 1000
    }

    private fun text(o: JSONObject): String =
        o.optString("simpleText").ifEmpty { o.optJSONArray("runs").objects().joinToString("") { it.optString("text") } }

    private fun JSONObject.path(vararg keys: String): JSONObject? = keys.fold(this as JSONObject?) { o, k -> o?.optJSONObject(k) }
    private fun JSONArray?.objects(): List<JSONObject> = this?.let { a -> (0 until a.length()).mapNotNull(a::optJSONObject) }.orEmpty()
}

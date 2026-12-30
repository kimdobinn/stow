package dev.stow.music.youtube

import dev.stow.android.account.NetscapeCookies
import dev.stow.android.i18n.Strings
import dev.stow.android.i18n.tr
import dev.stow.android.standalone.AccountRequests
import dev.stow.android.standalone.SignedOutByYouTube
import dev.stow.android.standalone.SlowDown
import dev.stow.android.standalone.WebClient
import dev.stow.music.library.RemoteList
import dev.stow.music.library.Song
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder

/**
 * Songs from plain YouTube, as its web page asks for them (InnerTube): search, playlists, and a song's
 * mix, which is what "more like this" is made of. Not YouTube Music's own service: in Korea that
 * answers only Premium accounts. Without the account, but for reading its playlists once.
 */
class YouTubeMusic(private val web: WebClient, private val clock: () -> Long = System::currentTimeMillis) {
    enum class Kind(val params: String) { SONGS("EgIQAQ=="), LISTS("EgIQAw=="), CHANNELS("EgIQAg==") }

    suspend fun search(query: String, kind: Kind): MusicPage =
        parse(post("search", JSONObject().put("query", query).put("params", kind.params)))

    suspend fun more(token: String, search: Boolean, cookies: String? = null): MusicPage =
        parse(post(if (search) "search" else "browse", JSONObject().put("continuation", token), cookies))

    /** Songs like `id`, starting with itself: YouTube's mix for it. */
    suspend fun radio(id: String): List<Song> =
        parse(post("next", JSONObject().put("videoId", id).put("playlistId", "RD$id"))).songs

    /** Whose channel a song is on, and its album. */
    suspend fun about(id: String): SongAbout = MusicParser.about(post("next", JSONObject().put("videoId", id)))

    /** An artist's albums and singles, newest first: their channel's Releases (a "- Topic" channel has them on its front page). */
    suspend fun releases(channel: String): List<RemoteList> =
        parse(post("browse", JSONObject().put("browseId", channel).put("params", RELEASES))).lists.filter { it.id.startsWith(ALBUM) }

    /** What people type after `text`. */
    suspend fun suggestions(text: String): List<String> {
        val answer = web.get("$SUGGEST_URL&hl=${language()}&q=${URLEncoder.encode(text, "UTF-8")}")
        if (answer.status != 200) return emptyList()
        val list = runCatching { JSONArray(answer.body).optJSONArray(1) }.getOrNull() ?: return emptyList()
        return (0 until list.length()).map { list.optString(it) }.filter { it.isNotEmpty() }.take(8)
    }

    /** A playlist's title and first page of songs. Throws when it's private or gone. */
    suspend fun list(id: String, cookies: String? = null): MusicPage {
        val page = parse(post("browse", JSONObject().put("browseId", "VL$id"), cookies))
        if (page.songs.isEmpty() && page.title == null) throw IOException(tr("YouTube didn't show that playlist. It may be private."))
        // An album is put together by its label.
        return if (id.startsWith(ALBUM)) page.copy(songs = page.songs.map { it.copy(official = true) }) else page
    }

    /** All of a playlist's songs, up to [MAX_SONGS]. */
    suspend fun wholeList(id: String, cookies: String? = null, onProgress: (Int) -> Unit = {}): MusicPage {
        val first = list(id, cookies)
        val songs = LinkedHashMap<String, Song>()
        first.songs.forEach { songs[it.id] = it }
        onProgress(songs.size)
        var next = first.next
        val used = HashSet<String>()
        while (next != null && used.add(next) && songs.size < MAX_SONGS) {
            kotlinx.coroutines.delay(PAUSE_MS)
            val page = more(next, search = false, cookies = cookies)
            // The page after the last one suggests other playlists instead.
            if (page.songs.isEmpty()) break
            page.songs.forEach { songs.putIfAbsent(it.id, it) }
            onProgress(songs.size)
            next = page.next
        }
        return first.copy(songs = songs.values.take(MAX_SONGS), next = null)
    }

    /** The account's own and saved playlists. Its liked songs come with them, under [LIKED]. */
    suspend fun accountLists(cookies: String): List<RemoteList> {
        val lists = LinkedHashMap<String, RemoteList>()
        var page = parse(post("browse", JSONObject().put("browseId", "FEplaylist_aggregation"), cookies))
        page.lists.forEach { lists[it.id] = it }
        var pages = 1
        while (page.next != null && pages++ < 20) {
            kotlinx.coroutines.delay(PAUSE_MS)
            page = more(page.next!!, search = false, cookies = cookies)
            if (page.lists.isEmpty()) break
            page.lists.forEach { lists.putIfAbsent(it.id, it) }
        }
        return lists.values.filterNot { it.id == WATCH_LATER }
    }

    private suspend fun post(endpoint: String, body: JSONObject, cookies: String? = null): JSONObject {
        body.put("context", JSONObject().put("client", JSONObject().put("clientName", "WEB").put("clientVersion", CLIENT_VERSION)
            .put("hl", language()).put("gl", "KR")))
        val headers = HashMap<String, String>()
        if (cookies == null) {
            headers["Content-Type"] = "application/json"
            headers["Origin"] = AccountRequests.ORIGIN
        } else {
            val jar = NetscapeCookies.parse(cookies)
            headers += AccountRequests.continuationHeaders(JSONObject().put("INNERTUBE_CLIENT_VERSION", CLIENT_VERSION), jar, clock() / 1000)
            // Without the hash YouTube answers as if signed out.
            if ("Authorization" !in headers) throw SignedOutByYouTube()
            headers["Cookie"] = AccountRequests.cookieHeader(jar)
        }
        val answer = web.post("https://www.youtube.com/youtubei/v1/$endpoint?prettyPrint=false", body.toString(), headers)
        if (cookies != null && (answer.status == 401 || answer.status == 403)) throw SignedOutByYouTube()
        if (answer.isSlowDown) throw SlowDown(tr("YouTube answered %s", answer.status), answer.status)
        if (answer.status == 404) throw IOException(tr("YouTube didn't show that playlist. It may be private."))
        if (answer.status !in 200..299) throw IOException(tr("YouTube answered %s", answer.status))
        val root = runCatching { JSONObject(answer.body) }.getOrElse { throw IOException("YouTube's answer wasn't JSON") }
        if (cookies != null && root.optJSONObject("responseContext")?.optJSONObject("mainAppWebResponseContext")?.optBoolean("loggedOut") == true) {
            throw SignedOutByYouTube()
        }
        return root
    }

    private fun parse(root: JSONObject) = MusicParser.parse(root)

    private fun language() = if (Strings.korean) "ko" else "en"

    companion object {
        private const val CLIENT_VERSION = "2.20261213.01.00"
        private const val SUGGEST_URL = "https://suggestqueries.google.com/complete/search?client=firefox&ds=yt&oe=utf-8"
        private const val ALBUM = "OLAK5uy_"
        /** A channel's Releases tab. */
        private const val RELEASES = "EghyZWxlYXNlc_IGBQoDsgEA"
        /** Between pages, so a long playlist doesn't come as a burst. */
        private const val PAUSE_MS = 300L
        const val MAX_SONGS = 2_000
        /** YouTube Music's liked songs, and every liked video. */
        const val LIKED_MUSIC = "LM"
        const val LIKED = "LL"
        const val WATCH_LATER = "WL"

        /** The video in a link of YouTube's or YouTube Music's; null when there's none. */
        fun videoId(text: String): String? =
            Regex("""(?:[?&]v=|youtu\.be/|/shorts/)([A-Za-z0-9_-]{11})(?![A-Za-z0-9_-])""").find(text)?.groupValues?.get(1)

        /** The playlist in a link of YouTube's or YouTube Music's (or a bare id); null when there's none to read. */
        fun listId(text: String): String? {
            val id = Regex("""[?&]list=([A-Za-z0-9_-]+)""").find(text)?.groupValues?.get(1)
                ?: text.trim().takeIf { Regex("""(PL|OLAK5uy_|UU|FL)[A-Za-z0-9_-]{10,}""").matches(it) } ?: return null
            return id.removePrefix("VL").takeUnless { it.startsWith("RD") }
        }
    }
}

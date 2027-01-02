package dev.stow.android.standalone

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder

/**
 * Many videos' titles in one language, without an account. YouTube's pages can't be asked for a
 * title apart from the page's own language, which has to stay English for [AccountFeedParser]. So
 * the videos go in one of YouTube's unnamed playlists (its `watch_videos` link, kept nowhere), and
 * that list is asked for in the language wanted: two small requests for up to [MAX] videos.
 */
class TitleLookup(private val web: WebClient) {
    /**
     * Titles by id. Null for a video YouTube has no more: one such id makes it refuse the whole
     * list, so the list is halved until it's found. Throws when YouTube can't be asked now.
     */
    suspend fun titles(ids: List<String>, hl: String): Map<String, String?> {
        require(ids.size <= MAX)
        if (ids.isEmpty()) return emptyMap()
        val answer = web.redirect(LIST_URL + ids.joinToString(","))
        if (answer.isSlowDown) throw SlowDown("YouTube answered ${answer.status}", answer.status)
        if (answer.status !in 200..399) throw IOException("YouTube answered ${answer.status}")
        // Anywhere else (Google's robot check) is a refusal, and says nothing about the videos.
        if ("youtube.com/watch" !in answer.finalUrl || "watch_videos" in answer.finalUrl) throw SlowDown("YouTube made no list")
        val list = LIST.find(answer.finalUrl)?.groupValues?.get(1)
        if (list == null) {
            if (ids.size == 1) return mapOf(ids[0] to null)
            val half = ids.size / 2
            return titles(ids.take(half), hl) + titles(ids.drop(half), hl)
        }
        val client = JSONObject().put("clientName", "WEB").put("clientVersion", CLIENT_VERSION).put("hl", hl).put("gl", "US")
        val body = JSONObject().put("context", JSONObject().put("client", client)).put("playlistId", list)
        val response = web.post(NEXT_URL, body.toString(), mapOf("Content-Type" to "application/json"))
        if (response.isSlowDown) throw SlowDown("YouTube answered ${response.status}", response.status)
        if (response.status != 200) throw IOException("YouTube answered ${response.status}")
        return parse(response.body).ifEmpty { throw IOException("YouTube's list had no titles") }
    }

    companion object {
        /** YouTube's own limit for an unnamed playlist. */
        const val MAX = 50
        const val LIST_URL = "https://www.youtube.com/watch_videos?video_ids="
        private const val CLIENT_VERSION = "2.20261201.00.00"
        val NEXT_URL = "https://www.youtube.com/youtubei/v1/next?prettyPrint=false&fields=" + URLEncoder.encode(
            "contents.twoColumnWatchNextResults.playlist.playlist.contents.playlistPanelVideoRenderer(videoId,title,unplayableText)", "UTF-8")
        private val LIST = Regex("""[?&]list=([\w-]+)""")

        fun parse(text: String): Map<String, String> {
            val rows = runCatching { JSONObject(text) }.getOrNull()
                ?.optJSONObject("contents")?.optJSONObject("twoColumnWatchNextResults")?.optJSONObject("playlist")
                ?.optJSONObject("playlist")?.optJSONArray("contents") ?: JSONArray()
            val result = LinkedHashMap<String, String>()
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i)?.optJSONObject("playlistPanelVideoRenderer") ?: continue
                val title = row.optJSONObject("title")?.let { t ->
                    t.optString("simpleText").ifEmpty {
                        t.optJSONArray("runs")?.let { runs -> (0 until runs.length()).joinToString("") { runs.optJSONObject(it)?.optString("text").orEmpty() } }
                    }
                }.orEmpty().trim()
                // "[Private video]": YouTube's words, not a title.
                val placeholder = row.has("unplayableText") && title.startsWith("[") && title.endsWith("]")
                if (title.isNotEmpty() && !placeholder) result[row.optString("videoId")] = title
            }
            return result
        }
    }
}

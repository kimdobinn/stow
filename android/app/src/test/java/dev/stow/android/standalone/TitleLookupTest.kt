package dev.stow.android.standalone

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class TitleLookupTest {
    /** YouTube's unnamed lists: none when one of the videos is gone. */
    private class Lists(val gone: Set<String> = emptySet(), val status: Int = 303, val to: String? = null) : WebClient {
        val lists = mutableListOf<List<String>>()
        val bodies = mutableListOf<JSONObject>()
        override suspend fun redirect(url: String): WebResponse {
            val ids = url.substringAfter("video_ids=").split(",")
            lists += ids
            return WebResponse(status, "", to ?: ("https://www.youtube.com/watch?v=${ids[0]}" + if (ids.any { it in gone }) "" else "&list=TLGG-${lists.size - 1}"))
        }
        override suspend fun get(url: String, headers: Map<String, String>): WebResponse = error("loaded $url")
        override suspend fun post(url: String, body: String, headers: Map<String, String>): WebResponse {
            val json = JSONObject(body).also { bodies += it }
            val ids = lists[json.getString("playlistId").substringAfter("TLGG-").toInt()]
            return WebResponse(200, answer(ids.map { """{"videoId":"$it","title":{"simpleText":"제목 $it"}}""" }), url)
        }
    }

    @Test fun twoRequestsForAList() = runBlocking {
        val web = Lists()
        assertEquals(mapOf("aaaaaaaaaa1" to "제목 aaaaaaaaaa1", "aaaaaaaaaa2" to "제목 aaaaaaaaaa2"), TitleLookup(web).titles(listOf("aaaaaaaaaa1", "aaaaaaaaaa2"), "zu"))
        assertEquals(1, web.lists.size)
        assertEquals("zu", web.bodies.single().getJSONObject("context").getJSONObject("client").getString("hl"))
    }

    @Test fun aVideoThatIsGoneDoesntTakeTheOthersWithIt() = runBlocking {
        val ids = (1..9).map { "aaaaaaaaaa$it" }
        val titles = TitleLookup(Lists(gone = setOf("aaaaaaaaaa4"))).titles(ids, "en")
        assertEquals(ids.toSet(), titles.keys)
        assertEquals(listOf("aaaaaaaaaa4"), titles.filterValues { it == null }.keys.toList())
    }

    @Test fun aRefusalIsntAVideoThatIsGone() {
        assertThrows(SlowDown::class.java) { runBlocking { TitleLookup(Lists(status = 429)).titles(listOf("aaaaaaaaaa1"), "en") } }
        assertThrows(IOException::class.java) { runBlocking { TitleLookup(Lists(status = 404)).titles(listOf("aaaaaaaaaa1"), "en") } }
        assertThrows(SlowDown::class.java) { runBlocking { TitleLookup(Lists(to = "https://www.google.com/sorry/index")).titles(listOf("aaaaaaaaaa1"), "en") } }
    }

    @Test fun leavesOutWhatIsntATitle() {
        val titles = TitleLookup.parse(answer(listOf(
            """{"videoId":"aaaaaaaaaa1","title":{"runs":[{"text":"Two "},{"text":"parts"}]}}""",
            """{"videoId":"aaaaaaaaaa2","title":{"simpleText":"[Private]"},"unplayableText":{"simpleText":"[Private]"}}""",
            """{"videoId":"aaaaaaaaaa3","title":{"simpleText":"[Live]"}}""",
            """{"videoId":"aaaaaaaaaa4"}""")))
        assertEquals(mapOf("aaaaaaaaaa1" to "Two parts", "aaaaaaaaaa3" to "[Live]"), titles)
        assertTrue(TitleLookup.parse("<html>").isEmpty())
    }

    private companion object {
        fun answer(rows: List<String>) = """{"contents":{"twoColumnWatchNextResults":{"playlist":{"playlist":{"contents":[""" +
            rows.joinToString(",") { """{"playlistPanelVideoRenderer":$it}""" } + "]}}}}}"
    }
}

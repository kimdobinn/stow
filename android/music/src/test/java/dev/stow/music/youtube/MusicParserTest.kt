package dev.stow.music.youtube

import dev.stow.android.standalone.WebClient
import dev.stow.android.standalone.WebResponse
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** The shapes YouTube lists videos in (as of December 2026), with made-up songs. */
class MusicParserTest {
    private fun runs(text: String) = """{"runs":[{"text":"$text"}]}"""
    private fun video(kind: String, id: String, title: String, channel: String, length: String?) =
        """{"$kind":{"videoId":"$id","title":${runs(title)},"longBylineText":${runs(channel)}${length?.let { ""","lengthText":{"simpleText":"$it"}""" }.orEmpty()}}}"""
    private fun lockup(id: String, title: String, channel: String, badge: String) = """{"lockupViewModel":{"contentId":"$id","contentType":"LOCKUP_CONTENT_TYPE_VIDEO",
        "contentImage":{"thumbnailViewModel":{"overlays":[{"thumbnailBottomOverlayViewModel":{"badges":[{"thumbnailBadgeViewModel":{"text":"$badge"}}]}}]}},
        "metadata":{"lockupMetadataViewModel":{"title":{"content":"$title"},"metadata":{"contentMetadataViewModel":{"metadataRows":[{"metadataParts":[{"text":{"content":"$channel"}}]}]}}}}}}"""
    private fun list(id: String, title: String) = """{"lockupViewModel":{"contentId":"$id","contentType":"LOCKUP_CONTENT_TYPE_PLAYLIST",
        "contentImage":{"collectionThumbnailViewModel":{"primaryThumbnail":{"thumbnailViewModel":{"image":{"sources":[{"url":"https://i.ytimg.com/s.jpg","width":100},{"url":"https://i.ytimg.com/l.jpg","width":300}]},
        "overlays":[{"thumbnailOverlayBadgeViewModel":{"thumbnailBadges":[{"thumbnailBadgeViewModel":{"text":"21 videos"}}]}}]}}}},
        "metadata":{"lockupMetadataViewModel":{"title":{"content":"$title"},"metadata":{"contentMetadataViewModel":{"metadataRows":[{"metadataParts":[{"text":{"content":"Someone"}}]}]}}}}}}"""
    private fun next(token: String) = """{"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"$token"}}}}"""
    private fun page(vararg items: String, title: String? = null) =
        """{"contents":[${items.joinToString(",")}]${title?.let { ""","metadata":{"playlistMetadataRenderer":{"title":"$it"}}""" }.orEmpty()}}"""

    @Test fun readsEveryShapeInOrder() {
        val page = MusicParser.parse(JSONObject(page(
            video("videoRenderer", "aaaaaaaaaa1", "Ann - One (Official Video)", "Ann", "3:05"),
            video("playlistVideoRenderer", "aaaaaaaaaa2", "Two", "Ben", "1:02:03"),
            video("playlistPanelVideoRenderer", "aaaaaaaaaa3", "Three", "Cat", "0:59"),
            lockup("aaaaaaaaaa4", "Dan 'Four' MV", "Label", "4:10"), list("PL123", "Mine"), next("token"), title = "A list")))
        assertEquals(listOf("One", "Two", "Three", "Four"), page.songs.map { it.title })
        assertEquals(listOf("Ann", "Ben", "Cat", "Dan"), page.songs.map { it.artist })
        assertEquals(listOf(185_000L, 3_723_000L, 59_000L, 250_000L), page.songs.map { it.durationMs })
        assertEquals("21 videos", page.lists.single().countText)
        assertEquals("https://i.ytimg.com/l.jpg", page.lists.single().artUrl)
        assertEquals("token", page.next)
        assertEquals("A list", page.title)
    }

    @Test fun leavesOutLiveVideosMixesAdsAndTheWatchPagesSuggestions() {
        val page = MusicParser.parse(JSONObject("""{"a":${video("videoRenderer", "aaaaaaaaaa1", "Live now", "Ann", null)},"b":${lockup("aaaaaaaaaa2", "Live", "Ann", "LIVE")},
            "c":${list("RDabc", "A mix")},"adSlotRenderer":${video("videoRenderer", "aaaaaaaaaa3", "Ad", "Shop", "0:30")},"secondaryResults":${video("videoRenderer", "aaaaaaaaaa4", "Other", "Eve", "3:00")}}"""))
        assertTrue(page.songs.isEmpty())
        assertTrue(page.lists.isEmpty())
        assertNull(page.next)
    }

    private class Answers(vararg val bodies: String, val status: Int = 200) : WebClient {
        val asked = ArrayList<Pair<String, Map<String, String>>>()
        override suspend fun get(url: String, headers: Map<String, String>) = post(url, "", headers)
        override suspend fun post(url: String, body: String, headers: Map<String, String>): WebResponse { asked += body to headers; return WebResponse(status, bodies[asked.size - 1], url) }
    }

    @Test fun aWholePlaylistIsReadToItsLastSong() = runBlocking {
        val web = Answers(page(video("playlistVideoRenderer", "aaaaaaaaaa1", "One", "Ann", "3:00"), next("t1"), title = "L"),
                          page(video("playlistVideoRenderer", "aaaaaaaaaa2", "Two", "Ann", "3:00"), video("playlistVideoRenderer", "aaaaaaaaaa1", "One", "Ann", "3:00"), next("t2")),
                          // Past the end YouTube suggests other playlists.
                          page(list("PL9", "Another"), next("t3")))
        val whole = YouTubeMusic(web).wholeList("PL1")
        assertEquals(listOf("One", "Two"), whole.songs.map { it.title })
        assertEquals("L", whole.title)
        assertEquals("VLPL1", JSONObject(web.asked[0].first).getString("browseId"))
        assertEquals(3, web.asked.size)
        assertTrue(web.asked.none { "Cookie" in it.second })
    }

    @Test fun theAccountsListsAreAskedForSignedInAndWatchLaterLeftOut() = runBlocking {
        val cookies = "# Netscape HTTP Cookie File\n.youtube.com\tTRUE\t/\tTRUE\t0\tSAPISID\tfake\n"
        val web = Answers(page(list("WL", "Watch later"), list("PLmine", "Mine")))
        assertEquals(listOf("PLmine"), YouTubeMusic(web) { 1_700_000_000_000 }.accountLists(cookies).map { it.id })
        assertTrue(web.asked[0].second.getValue("Authorization").startsWith("SAPISIDHASH 1700000000_"))
        assertTrue("SAPISID=fake" in web.asked[0].second.getValue("Cookie"))
        // Cookies that can't sign: refused before anything is sent.
        val none = Answers()
        try { YouTubeMusic(none).accountLists("# Netscape HTTP Cookie File\n"); fail() } catch (e: dev.stow.android.standalone.SignedOutByYouTube) {}
        assertTrue(none.asked.isEmpty())
    }

    @Test fun aPrivatePlaylistSaysSo() = runBlocking {
        try { YouTubeMusic(Answers("""{"alerts":[]}""")).list("PLx"); fail() } catch (e: java.io.IOException) { assertTrue("private" in e.message!!) }
    }

    @Test fun linksToPlaylists() {
        assertEquals("PLabc_1-2", YouTubeMusic.listId("https://music.youtube.com/playlist?list=PLabc_1-2&si=xyz"))
        assertEquals("OLAK5uy_abcdefghijk", YouTubeMusic.listId(" OLAK5uy_abcdefghijk "))
        assertNull(YouTubeMusic.listId("https://www.youtube.com/watch?v=abc&list=RDabc"))
        assertNull(YouTubeMusic.listId("hello"))
        assertEquals("aaaaaaaaaa1", YouTubeMusic.videoId("https://music.youtube.com/watch?v=aaaaaaaaaa1&si=x"))
        assertEquals("aaaaaaaaaa-", YouTubeMusic.videoId("Listen: https://youtu.be/aaaaaaaaaa-?si=x"))
        assertNull(YouTubeMusic.videoId("https://music.youtube.com/playlist?list=PLabc"))
    }
}

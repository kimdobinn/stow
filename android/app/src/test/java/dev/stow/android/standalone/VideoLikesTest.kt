package dev.stow.android.standalone

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** The account's like on a video: read from YouTube's `next`, set with `like/like` and `like/removelike`. Made-up answers. */
class VideoLikesTest {
    /** Records what was asked and answers each address with what the test set. */
    private class Web : WebClient {
        val asked = mutableListOf<Triple<String, JSONObject, Map<String, String>>>()
        val answers = HashMap<String, WebResponse>()
        override suspend fun get(url: String, headers: Map<String, String>) = error("likes only post")
        override suspend fun post(url: String, body: String, headers: Map<String, String>): WebResponse {
            asked += Triple(url, JSONObject(body), headers)
            return answers[url] ?: WebResponse(404, "", url)
        }
    }

    private val web = Web()
    private val likes = VideoLikes(web) { 1_700_000_000_000 }
    private val cookies = "# Netscape HTTP Cookie File\n.youtube.com\tTRUE\t/\tTRUE\t1900000000\tSAPISID\tsid-value\n" +
        ".youtube.com\tTRUE\t/\tTRUE\t1900000000\tSID\tsession\n"

    @After fun forgetThePage() { YouTubeClient.config = null }

    /** A `next` answer cut down to the like button, as the watch page lays it out. */
    private fun next(status: String, signedIn: Boolean = true): String {
        val tap = JSONObject().put("likeEndpoint", JSONObject().put("status", "LIKE").put("likeParams", "like-params"))
        val untap = JSONObject().put("likeEndpoint", JSONObject().put("status", "INDIFFERENT").put("removeLikeParams", "remove-params"))
        val button = JSONObject().put("likeButtonViewModel", JSONObject()
            .put("likeStatusEntity", JSONObject().put("key", "k").put("likeStatus", status))
            .put("toggleButtonViewModel", JSONObject().put("defaultButtonViewModel", tap).put("toggledButtonViewModel", untap)))
        return JSONObject()
            .put("responseContext", JSONObject().put("mainAppWebResponseContext", JSONObject().put("loggedOut", !signedIn)))
            .put("contents", JSONObject().put("results", org.json.JSONArray().put(JSONObject().put("segmentedLikeDislikeButtonViewModel", button))))
            .toString()
    }

    @Test fun theLikeButtonSaysWhetherItsLiked() {
        assertEquals(LikeStatus.LIKED, VideoLikes.parse(JSONObject(next("LIKE")))?.status)
        assertEquals(LikeStatus.DISLIKED, VideoLikes.parse(JSONObject(next("DISLIKE")))?.status)
        val none = VideoLikes.parse(JSONObject(next("INDIFFERENT")))
        assertEquals(VideoLikes.Page(LikeStatus.NONE, "like-params", "remove-params"), none)
    }

    @Test fun anAnswerWithoutALikeButtonSaysNothing() {
        assertNull(VideoLikes.parse(JSONObject("""{"contents":{"results":[]}}""")))
        assertNull(VideoLikes.parse(JSONObject("""{"likeStatus":"SOMETHING_NEW"}""")))
    }

    @Test fun readingAsksForTheVideoSignedIn() = runBlocking {
        web.answers[VideoLikes.NEXT_URL] = WebResponse(200, next("LIKE"), VideoLikes.NEXT_URL)
        assertEquals(LikeStatus.LIKED, likes.read("video0000001", cookies).status)
        val (url, body, headers) = web.asked.single()
        assertEquals(VideoLikes.NEXT_URL, url)
        assertEquals("video0000001", body.getString("videoId"))
        assertEquals("WEB", body.getJSONObject("context").getJSONObject("client").getString("clientName"))
        assertTrue(headers.getValue("Cookie").contains("SAPISID=sid-value"))
        assertEquals("SAPISIDHASH " + SubscriptionsImport.sapisidHash(1_700_000_000, "sid-value"), headers["Authorization"])
        assertEquals("https://www.youtube.com", headers["Origin"])
    }

    @Test fun aRequestSendsThePagesOwnSettingsOnceThereAreSome() = runBlocking {
        YouTubeClient.config = JSONObject()
            .put("INNERTUBE_CONTEXT", JSONObject().put("client", JSONObject().put("clientName", "WEB").put("clientVersion", "2.page")))
            .put("INNERTUBE_CLIENT_VERSION", "2.page").put("SESSION_INDEX", 2).put("DELEGATED_SESSION_ID", "brand-account")
        web.answers[VideoLikes.NEXT_URL] = WebResponse(200, next("INDIFFERENT"), VideoLikes.NEXT_URL)
        likes.read("video0000001", cookies)
        val (_, body, headers) = web.asked.single()
        assertEquals("2.page", body.getJSONObject("context").getJSONObject("client").getString("clientVersion"))
        assertEquals("2", headers["X-Goog-AuthUser"])
        assertEquals("brand-account", headers["X-Goog-PageId"])
    }

    @Test fun likingAndTakingItBackGoToTheirOwnAddressesWithThePagesParameters() = runBlocking {
        web.answers[VideoLikes.LIKE_URL] = WebResponse(200, "{}", VideoLikes.LIKE_URL)
        web.answers[VideoLikes.REMOVE_URL] = WebResponse(200, "{}", VideoLikes.REMOVE_URL)
        val page = VideoLikes.Page(LikeStatus.NONE, "like-params", "remove-params")
        likes.set("video0000001", true, cookies, page)
        likes.set("video0000001", false, cookies, page)
        likes.set("video0000001", true, cookies, null)
        assertEquals(listOf(VideoLikes.LIKE_URL, VideoLikes.REMOVE_URL, VideoLikes.LIKE_URL), web.asked.map { it.first })
        assertEquals("video0000001", web.asked[0].second.getJSONObject("target").getString("videoId"))
        assertEquals("like-params", web.asked[0].second.getString("params"))
        assertEquals("remove-params", web.asked[1].second.getString("params"))
        // Without a page to go by, the request does without.
        assertFalse(web.asked[2].second.has("params"))
        assertTrue(web.asked.all { "Authorization" in it.third })
    }

    @Test fun cookiesThatNoLongerSignInAreSaidSo() {
        web.answers[VideoLikes.LIKE_URL] = WebResponse(401, "", VideoLikes.LIKE_URL)
        assertThrows(SignedOutByYouTube::class.java) { runBlocking { likes.set("video0000001", true, cookies) } }
        // An answer that came back as for nobody: the like wouldn't have counted.
        web.answers[VideoLikes.NEXT_URL] = WebResponse(200, next("INDIFFERENT", signedIn = false), VideoLikes.NEXT_URL)
        assertThrows(SignedOutByYouTube::class.java) { runBlocking { likes.read("video0000001", cookies) } }
        // No cookie to sign the request with: nothing is sent at all.
        web.asked.clear()
        assertThrows(SignedOutByYouTube::class.java) { runBlocking { likes.set("video0000001", true, "# Netscape HTTP Cookie File\n") } }
        assertTrue(web.asked.isEmpty())
    }

    @Test fun otherFailuresAreFailures() {
        web.answers[VideoLikes.LIKE_URL] = WebResponse(429, "", VideoLikes.LIKE_URL)
        assertThrows(SlowDown::class.java) { runBlocking { likes.set("video0000001", true, cookies) } }
        web.answers[VideoLikes.LIKE_URL] = WebResponse(400, "{}", VideoLikes.LIKE_URL)
        assertThrows(IOException::class.java) { runBlocking { likes.set("video0000001", true, cookies) } }
        web.answers[VideoLikes.NEXT_URL] = WebResponse(200, "{}", VideoLikes.NEXT_URL)
        assertThrows(IOException::class.java) { runBlocking { likes.read("video0000001", cookies) } }
    }
}

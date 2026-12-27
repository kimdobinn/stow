package dev.stow.android.sync

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** YouTube's own answer to a stream lookup, read without yt-dlp. The answers here are made up. */
class DirectLookupTest {
    private val id = "abcdefghijk"
    private val expire = 1_800_000_000L
    private fun url(name: String) = "https://rr1.googlevideo.com/videoplayback?expire=$expire&itag=$name"

    private fun video(itag: String, label: String, height: Int, fps: Int = 30, codec: String = "avc1.640028") = JSONObject()
        .put("url", url(itag)).put("mimeType", "video/mp4; codecs=\"$codec\"").put("height", height).put("fps", fps).put("qualityLabel", label)

    private fun audio(itag: String, bitrate: Int) = JSONObject()
        .put("url", url(itag)).put("mimeType", "audio/mp4; codecs=\"mp4a.40.2\"").put("bitrate", bitrate)

    private fun answer(vararg formats: JSONObject) = JSONObject()
        .put("playabilityStatus", JSONObject().put("status", "OK"))
        .put("videoDetails", JSONObject().put("videoId", id))
        .put("streamingData", JSONObject().put("adaptiveFormats", JSONArray(formats.toList())))

    private val usual = arrayOf(video("137", "1080p", 1080), video("298", "720p60", 720, 60), video("136", "720p", 720),
                                audio("139", 50_000), audio("140", 130_000))

    @Test fun readsQualitiesSoundAndExpiry() {
        val info = DirectLookup.parse(answer(*usual), id)
        assertEquals(listOf(1080, 720), info.heights)
        assertEquals(StreamChoice(url("298"), url("140"), 720), info.choose(720))
        assertEquals(url("137"), info.defaultVideo)
        assertEquals(expire * 1000, info.expiresAt)
        assertEquals(0L, info.availableAt)
        assertEquals(DirectLookup.USER_AGENT, info.headers["User-Agent"])
        // The watch page looks these up itself once the video plays.
        assertNull(info.details)
    }

    @Test fun aWideFilmKeepsYouTubesNameForItsQuality() {
        assertEquals(listOf(1080), DirectLookup.parse(answer(video("137", "1080p", 800), audio("140", 1)), id).heights)
    }

    @Test fun theLoudnessIsReadWhenYouTubeSaysIt() {
        fun loudness(config: JSONObject) = DirectLookup.parse(answer(*usual).put("playerConfig", JSONObject().put("audioConfig", config)), id).loudnessDb
        assertEquals(3.01, loudness(JSONObject().put("loudnessDb", 3.01))!!, 0.0)
        assertNull(loudness(JSONObject()))
        assertNull(DirectLookup.parse(answer(*usual), id).loudnessDb)
    }

    @Test fun aDubbedVideoPlaysItsOriginalSound() {
        val dub = audio("140-1", 200_000).put("audioTrack", JSONObject().put("audioIsDefault", false))
        val original = audio("140-0", 130_000).put("audioTrack", JSONObject().put("audioIsDefault", true))
        assertEquals(url("140-0"), DirectLookup.parse(answer(video("137", "1080p", 1080), dub, original), id).audioUrl)
    }

    @Test fun aRefusalIsToldApart() {
        fun tooMany(status: String, reason: String) = assertThrows(DirectLookup.Refused::class.java) {
            DirectLookup.parse(JSONObject().put("playabilityStatus", JSONObject().put("status", status).put("reason", reason)), id)
        }.tooMany
        assertTrue(tooMany("LOGIN_REQUIRED", "Sign in to confirm you\u2019re not a bot"))
        assertFalse(tooMany("LOGIN_REQUIRED", "Sign in to confirm your age"))
        assertFalse(tooMany("UNPLAYABLE", "Video unavailable"))
    }

    @Test fun whatItCantPlayGoesToYtDlp() {
        fun fails(root: JSONObject) { assertThrows(IOException::class.java) { DirectLookup.parse(root, id) } }
        fails(answer(*usual).put("videoDetails", JSONObject().put("videoId", "another_one")))
        fails(answer(*usual).put("videoDetails", JSONObject().put("videoId", id).put("isLive", true)))
        fails(answer(video("137", "1080p", 1080)))
        fails(answer(audio("140", 1)))
        fails(answer(video("248", "1080p", 1080, codec = "vp09.00.40.08"), audio("140", 1)))
        // A link YouTube signs (its player's JavaScript works it out).
        fails(answer(video("137", "1080p", 1080).apply { remove("url"); put("signatureCipher", "s=x") }, audio("140", 1)))
        fails(JSONObject())
    }

    @Test fun linksHeldBackForAdsSayWhenTheyWork() {
        val now = 1_700_000_000_000L
        fun ad(renderer: JSONObject, kind: String = "AD_PLACEMENT_KIND_START") = JSONObject().put("adPlacementRenderer", JSONObject()
            .put("config", JSONObject().put("adPlacementConfig", JSONObject().put("kind", kind)))
            .put("renderer", JSONObject().put("instreamVideoAdRenderer", renderer)))
        val skippable = ad(JSONObject().put("skipOffsetMilliseconds", 5000).put("playerVars", "length_seconds=30"))
        val whole = ad(JSONObject().put("playerVars", "a=b&length_seconds=15&c=d"))
        val later = ad(JSONObject().put("playerVars", "length_seconds=15"), kind = "AD_PLACEMENT_KIND_MILLISECONDS")
        fun at(vararg ads: JSONObject) = DirectLookup.availableAt(JSONObject().put("adPlacements", JSONArray(ads.toList())), now)
        assertEquals(now + 6_000, at(skippable))
        assertEquals(now + 21_000, at(skippable, whole))
        assertEquals(0L, at(later))
    }

    /** The real thing, one request: `STOW_LIVE_VIDEO=<a public video's id> ./gradlew testDebugUnitTest --tests '*DirectLookupTest'`. */
    @Test fun readsARealAnswer() {
        val live = System.getenv("STOW_LIVE_VIDEO")
        org.junit.Assume.assumeTrue(live != null)
        val started = System.currentTimeMillis()
        val info = kotlinx.coroutines.runBlocking { DirectLookup.stream(live!!) }
        println("$live: ${info.heights} in ${System.currentTimeMillis() - started} ms")
        assertTrue(info.heights.isNotEmpty() && info.isFresh())
    }
}

package dev.stow.android.sync

import dev.stow.android.ui.qualityLabel
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** One lookup serves every quality; Auto picks one by the connection. */
class StreamInfoTest {
    private val expire = 1_800_000_000L
    private fun url(name: String) = "https://rr1.googlevideo.com/videoplayback?expire=$expire&itag=$name"

    private fun format(id: String, height: Int?, vcodec: String, acodec: String, protocol: String = "https", fps: Int = 30, ext: String = "mp4") =
        JSONObject().put("format_id", id).put("protocol", protocol).put("vcodec", vcodec).put("acodec", acodec).put("ext", ext)
            .put("fps", fps).apply { if (height != null) put("height", height) }
            .put("url", if (protocol.startsWith("m3u8")) "https://manifest.googlevideo.com/api/manifest/hls_playlist/expire/$expire/id/$id" else url(id))
            .apply { if (protocol.startsWith("m3u8")) put("manifest_url", "https://manifest.googlevideo.com/api/manifest/hls_variant/expire/$expire/master.m3u8") }

    private val json = JSONObject()
        .put("formats", JSONArray()
            .put(format("232", 720, "avc1.4d401f", "none", protocol = "m3u8_native"))
            .put(format("140", null, "none", "mp4a.40.2", ext = "m4a").put("abr", 129.5))
            .put(format("251", null, "none", "opus", ext = "webm").put("abr", 140.0))
            .put(format("18", 360, "avc1.42001E", "mp4a.40.2"))
            .put(format("135", 480, "avc1.4d401f", "none"))
            .put(format("136", 720, "avc1.4d401f", "none"))
            .put(format("247", 720, "vp09.00.31.08", "none", fps = 30, ext = "webm"))
            .put(format("298", 720, "avc1.4d4020", "none", fps = 60))
            .put(format("137", 1080, "avc1.640028", "none"))
            .put(format("313", 2160, "vp09.00.51.08", "none", ext = "webm")))
        .put("requested_formats", JSONArray().put(format("137", 1080, "avc1.640028", "none")).put(format("140", null, "none", "mp4a.40.2")))
        .put("http_headers", JSONObject().put("User-Agent", "test"))

    @Test fun linksHeldBackForAdsSayWhenTheyWork() {
        assertEquals(0L, StreamInfo.parse(json).availableAt)
        val held = JSONObject(json.toString())
        held.getJSONArray("requested_formats").getJSONObject(0).put("available_at", 1_800_000_005L)
        held.getJSONArray("formats").getJSONObject(1).put("available_at", 1_800_000_003L)
        assertEquals(1_800_000_005_000L, StreamInfo.parse(held).availableAt)
    }

    @Test fun autoPicksByTheConnection() {
        assertEquals(1080, autoHeight(metered = false, downstreamKbps = 0))
        assertEquals(720, autoHeight(metered = true, downstreamKbps = 20_000))
        assertEquals(480, autoHeight(metered = false, downstreamKbps = 1_500))
    }

    @Test fun qualitiesAreNamedLikeYouTubeNamesThem() {
        // A wide film's 1920×800 is "1080p".
        assertEquals(1080, StreamInfo.quality(JSONObject().put("height", 800).put("format_note", "1080p60")))
        assertEquals(720, StreamInfo.quality(JSONObject().put("height", 720)))
    }

    @Test fun aFixedQualityIsTheBestFileAtOrUnderIt() {
        val info = StreamInfo.parse(json)
        // 720p: the 60 fps H.264 over 30 fps, H.264 over VP9; with the AAC audio.
        assertEquals(StreamChoice(url("298"), url("140"), 720), info.choose(720))
        assertEquals(StreamChoice(url("137"), url("140"), 1080), info.choose(1080))
        // Nothing at 600p: the next lower.
        assertEquals(480, info.choose(600).height)
        assertEquals(listOf(2160, 1080, 720, 480), info.heights)
    }

    @Test fun linksExpireWhenYouTubeSays() {
        val info = StreamInfo.parse(json, now = 0)
        assertEquals(expire * 1000, info.expiresAt)
        assertTrue(info.isFresh(now = expire * 1000 - 10 * 60 * 1000))
        assertFalse(info.isFresh(now = expire * 1000 - 60 * 1000)) // within the last 5 minutes
        assertEquals(4 * 60 * 60 * 1000L, StreamInfo.expiry(listOf("https://example.com/video.mp4"), now = 0))
    }

    @Test fun listenOnlyPlaysJustTheBestAudio() {
        // The AAC audio the video plays with, on its own.
        assertEquals(StreamChoice(url("140"), null, null), StreamInfo.parse(json).listenChoice())
        // One file with both (no separate audio): Listen only isn't offered.
        val single = JSONObject().put("url", url("18")).put("formats", JSONArray().put(format("18", 360, "avc1.42001E", "mp4a.40.2")))
        assertEquals(null, StreamInfo.parse(single).listenChoice())
    }

    @Test fun theQualityLabelSaysWhatAutoIsPlaying() {
        assertEquals("Auto", qualityLabel(null, null))
        assertEquals("Auto (720p)", qualityLabel(null, 720))
        assertEquals("480p", qualityLabel(480, 720))
    }
}

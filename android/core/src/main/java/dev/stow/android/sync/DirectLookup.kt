package dev.stow.android.sync

import dev.stow.android.i18n.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder

/**
 * A stream lookup without yt-dlp: the one request its `ios_producer` client makes (H.264 and AAC up
 * to 1080p60, no JavaScript challenge), sent by the app itself. A yt-dlp run costs 2-3 s, nearly all
 * of it starting Python and reading pages this doesn't need; the request alone takes about 0.2 s.
 *
 * It answers for ordinary public videos only. Anything else (members-only, live, age-restricted, a
 * refusal, an answer that changed shape) throws, and [YtDlp.stream] goes on with yt-dlp as before.
 * It has no storyboards or chapters: the watch page looks its details up once the video plays.
 */
object DirectLookup {
    private const val URL_PLAYER = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false"
    private const val CLIENT_VERSION = "0.147.945"
    const val USER_AGENT = "com.google.ios.youtubeproducer/$CLIENT_VERSION (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"
    /** Slower than this and yt-dlp may as well start. */
    private const val TIMEOUT_MS = 4_000

    /** YouTube won't answer for this video this way ("Sign in to confirm you're not a bot", say). */
    class Refused(val status: String, message: String) : IOException(message) {
        /** "Sign in to confirm you're not a bot": too many requests (an age check wants a sign-in too, but isn't this). */
        val tooMany: Boolean get() = status == "LOGIN_REQUIRED" && "not a bot" in message.orEmpty()
    }

    suspend fun stream(videoId: String): StreamInfo = withContext(Dispatchers.IO) {
        val connection = URL(URL_PLAYER).openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        connection.useCaches = false
        connection.doOutput = true
        for ((name, value) in HEADERS) connection.setRequestProperty(name, value)
        // Not disconnected after a good answer: the connection is kept for the next lookup.
        connection.outputStream.use { it.write(body(videoId).toString().toByteArray()) }
        val status = connection.responseCode
        if (status != 200) {
            connection.disconnect()
            throw IOException(tr("YouTube answered %s", status))
        }
        val text = connection.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        parse(JSONObject(text), videoId)
    }

    private val HEADERS = mapOf(
        "Content-Type" to "application/json",
        "User-Agent" to USER_AGENT,
        "X-Youtube-Client-Name" to "92",
        "X-Youtube-Client-Version" to CLIENT_VERSION,
        "Origin" to "https://www.youtube.com",
    )

    internal fun body(videoId: String): JSONObject = JSONObject()
        .put("context", JSONObject().put("client", JSONObject()
            .put("clientName", "IOS_PRODUCER").put("clientVersion", CLIENT_VERSION)
            .put("deviceMake", "Apple").put("deviceModel", "iPhone16,2").put("userAgent", USER_AGENT)
            .put("osName", "iPhone").put("osVersion", "18.3.2.22D82")
            .put("hl", "en").put("timeZone", "UTC").put("utcOffsetMinutes", 0)))
        .put("videoId", videoId)
        .put("contentCheckOk", true)
        .put("racyCheckOk", true)
        .put("playbackContext", JSONObject().put("contentPlaybackContext", JSONObject().put("html5Preference", "HTML5_PREF_WANTS")))

    /** YouTube's player answer as a [StreamInfo]. Throws when it can't be played from it. */
    fun parse(root: JSONObject, videoId: String, now: Long = System.currentTimeMillis()): StreamInfo {
        val playability = root.optJSONObject("playabilityStatus")
        val status = playability?.optString("status").orEmpty()
        if (status != "OK") throw Refused(status, playability?.optString("reason").orEmpty().ifEmpty { "YouTube says ${status.ifEmpty { "nothing" }}" })
        val video = root.optJSONObject("videoDetails")
        // YouTube has answered with another video ("not available on this app").
        if (video?.optString("videoId") != videoId) throw IOException("an answer for another video")
        if (video.optBoolean("isLive") || video.optBoolean("isUpcoming") || video.optBoolean("isPostLiveDvr")) throw IOException("a live stream")
        val streaming = root.optJSONObject("streamingData") ?: throw IOException("no streams")
        // Only plain links; ones with a signature to work out are yt-dlp's.
        val formats = streaming.optJSONArray("adaptiveFormats").objects().filter { it.optString("url").startsWith("https://") }
        val videos = formats.filter { it.mime().startsWith("video/") && it.optInt("height") > 0 }
            .map { StreamFormat(quality(it), it.optInt("fps"), it.getString("url"), "avc1" in it.mime()) }
        val audios = formats.filter { it.mime().startsWith("audio/mp4") }
        // Dubbed videos have a track per language: the original is the default.
        val originals = audios.filter { it.optJSONObject("audioTrack")?.optBoolean("audioIsDefault") != false }.ifEmpty { audios }
        val audio = originals.filterNot { it.optBoolean("isDrc") }.ifEmpty { originals }.maxByOrNull { it.optLong("bitrate") }?.getString("url")
        // Everything a phone decodes in hardware is H.264: without it, yt-dlp's choice is better.
        val fallback = videos.filter { it.h264 && it.height <= 1080 }
            .maxWithOrNull(compareBy<StreamFormat> { it.height }.thenBy { it.fps }) ?: throw IOException("no H.264 streams")
        if (audio == null) throw IOException("no AAC sound")
        return StreamInfo(videos, audio, fallback.url, audio, mapOf("User-Agent" to USER_AGENT),
                          StreamInfo.expiry(videos.map { it.url } + audio, now), details = null, availableAt = availableAt(root, now),
                          loudnessDb = root.path("playerConfig", "audioConfig")?.optDouble("loudnessDb")?.takeIf { it.isFinite() })
    }

    /** "1080p60" → 1080: a wide film's 1920×800 is 1080p (as [StreamInfo.quality]). */
    private fun quality(format: JSONObject): Int =
        Regex("^(\\d{3,4})p").find(format.optString("qualityLabel"))?.groupValues?.get(1)?.toIntOrNull() ?: format.optInt("height")

    /**
     * When the links start working: YouTube holds them back for the ads before the video (each as
     * long as it is, or until it could be skipped). 0 without any. As yt-dlp's
     * `_get_available_at_timestamp`.
     */
    internal fun availableAt(root: JSONObject, now: Long): Long {
        val placed = root.optJSONArray("adPlacements").objects().mapNotNull { it.optJSONObject("adPlacementRenderer") }
            .filter { it.path("config", "adPlacementConfig")?.optString("kind") == "AD_PLACEMENT_KIND_START" }
            .mapNotNull { it.optJSONObject("renderer") }
        val slotted = root.optJSONArray("adSlots").objects().mapNotNull { it.optJSONObject("adSlotRenderer") }
            .filter { it.optJSONObject("adSlotMetadata")?.optString("triggerEvent") == "SLOT_TRIGGER_EVENT_BEFORE_CONTENT" }
            .mapNotNull { it.path("fulfillmentContent", "fulfilledLayout", "playerBytesAdLayoutRenderer", "renderingContent") }
            .flatMap { content ->
                listOf(content) + content.optJSONObject("playerBytesSequentialLayoutRenderer")?.optJSONArray("sequentialLayouts").objects()
                    .mapNotNull { it.path("playerBytesAdLayoutRenderer", "renderingContent") }
            }
        val seconds = (placed + slotted).mapNotNull { it.optJSONObject("instreamVideoAdRenderer") }.sumOf { ad ->
            if (ad.has("skipOffsetMilliseconds")) ad.optDouble("skipOffsetMilliseconds", 0.0) / 1000
            else Regex("(?:^|&)length_seconds=([^&]*)").find(ad.optString("playerVars"))
                ?.let { URLDecoder.decode(it.groupValues[1], "UTF-8").toDoubleOrNull() } ?: 0.0
        }
        return if (seconds > 0) now + 1_000 + (seconds * 1000).toLong() else 0
    }

    private fun JSONObject.mime() = optString("mimeType")
    private fun JSONObject.path(vararg keys: String): JSONObject? = keys.fold(this as JSONObject?) { o, key -> o?.optJSONObject(key) }
    private fun JSONArray?.objects(): List<JSONObject> = this?.let { a -> (0 until a.length()).mapNotNull(a::optJSONObject) }.orEmpty()
}

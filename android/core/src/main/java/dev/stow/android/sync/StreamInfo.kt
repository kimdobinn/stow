package dev.stow.android.sync

import org.json.JSONObject

/** One video-only stream YouTube offers, for playing at a chosen quality. */
data class StreamFormat(val height: Int, val fps: Int, val url: String, val h264: Boolean)

/**
 * Everything one lookup finds for streaming a video: the separate video files at each quality and
 * the audio, so changing quality needs no new lookup. Valid until [expiresAt] (YouTube's links stop
 * working after a few hours).
 *
 * (Not YouTube's adaptive HLS stream: the emulator's decoder drew it at a fraction of the frame,
 * and kept doing so for the next videos, which couldn't be ruled out on phones.)
 */
data class StreamInfo(
    val videos: List<StreamFormat>,
    val audioUrl: String?,
    /** What yt-dlp would play on its own (video + audio, or one file): the fallback. */
    val defaultVideo: String,
    val defaultAudio: String?,
    val headers: Map<String, String>,
    val expiresAt: Long,
    /** The description, chapters, storyboards and counts from the same answer (see [VideoDetails]). */
    val details: VideoDetails? = null,
    /**
     * When the links start working (epoch ms; 0: at once). YouTube holds them back for a few
     * seconds on videos with ads; asking before gets a 403.
     */
    val availableAt: Long = 0,
    /** How much louder than YouTube's level the sound is, in dB (below 0: quieter). Null when it wasn't said. */
    val loudnessDb: Double? = null,
) {
    /** The qualities a fixed choice can have, highest first (one per height). */
    val heights: List<Int> get() = videos.map { it.height }.distinct().sortedDescending()

    /** What to play at `height` (or the next lower quality the video has). */
    fun choose(height: Int): StreamChoice {
        val cap = height
        // The highest at or under the cap, preferring H.264 (decoded in hardware on every phone),
        // then the higher frame rate.
        val pick = videos.filter { it.height <= cap }
            .sortedWith(compareByDescending<StreamFormat> { it.height }.thenByDescending { it.h264 }.thenByDescending { it.fps })
            .firstOrNull()
        if (pick != null && audioUrl != null) return StreamChoice(pick.url, audioUrl, pick.height)
        return StreamChoice(defaultVideo, defaultAudio, null)
    }

    /**
     * Listen only: just the audio (the same file the video plays with), a small part of the
     * data. Null when the video has no separate audio (one file with both), so it can't.
     */
    fun listenChoice(): StreamChoice? = audioUrl?.let { StreamChoice(it, null, null) }

    fun isFresh(now: Long = System.currentTimeMillis()) = now < expiresAt - EXPIRY_MARGIN_MS

    companion object {
        private const val EXPIRY_MARGIN_MS = 5 * 60 * 1000L
        private const val DEFAULT_LIFETIME_MS = 4 * 60 * 60 * 1000L

        /** Reads yt-dlp's `-j` output (with a format chosen by `-f`, which gives the fallback). */
        fun parse(json: JSONObject, now: Long = System.currentTimeMillis()): StreamInfo {
            fun headers(o: JSONObject) = o.optJSONObject("http_headers")?.let { h ->
                h.keys().asSequence().associateWith { h.getString(it) }
            }.orEmpty()
            val formats = json.optJSONArray("formats")?.let { array -> (0 until array.length()).map { array.getJSONObject(it) } }.orEmpty()
            fun JSONObject.str(key: String) = optString(key).takeIf { has(key) && !isNull(key) && it.isNotEmpty() }
            val https = formats.filter { it.optString("protocol") == "https" && it.str("url") != null }
            val videos = https.filter { it.optString("vcodec", "none") != "none" && it.optString("acodec", "none") == "none" && it.optInt("height") > 0 }
                .map { StreamFormat(quality(it), it.optDouble("fps", 0.0).toInt(), it.getString("url"), it.optString("vcodec").startsWith("avc1")) }
            // The best AAC audio (every phone plays it), else any audio.
            val audios = https.filter { it.optString("vcodec", "none") == "none" && it.optString("acodec", "none") != "none" }
            val audio = (audios.filter { it.optString("ext") == "m4a" }.ifEmpty { audios }).maxByOrNull { it.optDouble("abr", 0.0) }
            val requested = json.optJSONArray("requested_formats")?.let { array -> (0 until array.length()).map { array.getJSONObject(it) } }
            val (defaultVideo, defaultAudio, defaultHeaders) = if (requested != null && requested.size >= 2) {
                val videoPart = requested.firstOrNull { it.optString("vcodec") != "none" } ?: requested[0]
                val audioPart = requested.firstOrNull { it.optString("vcodec") == "none" } ?: requested[1]
                Triple(videoPart.getString("url"), audioPart.getString("url"), headers(videoPart))
            } else Triple(json.getString("url"), null, headers(json))
            val all = listOf(defaultVideo) + videos.map { it.url }
            val availableAt = (formats + requested.orEmpty()).maxOfOrNull { it.optLong("available_at", 0) }?.times(1000) ?: 0
            return StreamInfo(videos, audio?.getString("url") ?: defaultAudio, defaultVideo, defaultAudio,
                              defaultHeaders, expiry(all, now), runCatching { VideoDetails.parse(json) }.getOrNull(), availableAt)
        }

        /**
         * The quality YouTube names a format by ("1080p60" → 1080): a wide film's 1920×800 is
         * 1080p, not "800p". The height when it doesn't say.
         */
        fun quality(format: JSONObject): Int =
            Regex("^(\\d{3,4})p").find(format.optString("format_note"))?.groupValues?.get(1)?.toIntOrNull() ?: format.optInt("height")

        /** The earliest `expire=` among the links, in milliseconds; 4 hours from now if none says. */
        fun expiry(urls: List<String>, now: Long): Long =
            urls.mapNotNull { url ->
                Regex("[?&/]expire[=/](\\d+)").find(url)?.groupValues?.get(1)?.toLongOrNull()?.times(1000)
            }.minOrNull() ?: (now + DEFAULT_LIFETIME_MS)
    }
}

/** What the player plays: one video file with its audio. `height` is null for yt-dlp's own pick (the fallback). */
data class StreamChoice(val videoUrl: String, val audioUrl: String?, val height: Int?)

/** Auto's quality for a connection (see PlayerConnection.autoHeight). `downstreamKbps` is Android's estimate, 0 when unknown. */
fun autoHeight(metered: Boolean, downstreamKbps: Int): Int = when {
    downstreamKbps in 1 until 3_000 -> 480
    metered -> 720
    else -> 1080
}

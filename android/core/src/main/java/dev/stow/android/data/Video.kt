package dev.stow.android.data

import java.util.Date

/** A YouTube video. */
data class Video(
    val id: String,
    val channelId: String,
    val channelTitle: String,
    val title: String,
    val publishedAt: Date?,
    val thumbnailUrl: String?,
    val isMembersOnly: Boolean,
    val liveStatus: String? = null,
    /** Known up front only for videos from YouTube's own feeds. */
    val durationSeconds: Long? = null,
) {
    val watchUrl: String get() = "https://www.youtube.com/watch?v=$id"
    /** A finished live stream ("Streamed"). */
    val isPastStream: Boolean get() = liveStatus == "wasLive" || liveStatus == "was_live"
    /** YouTube Shorts are never shown: anything this short counts as one. */
    val isShort: Boolean get() = durationSeconds != null && durationSeconds in 1..SHORTS_MAX_SECONDS

    companion object {
        const val SHORTS_MAX_SECONDS = 60L
    }
}

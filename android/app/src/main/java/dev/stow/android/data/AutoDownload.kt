package dev.stow.android.data

/** Settings › Downloads › "Delete watched downloads after". */
enum class WatchedCleanup(val label: String, val afterMs: Long?) {
    NEVER("Never", null),
    DAY("1 day", 24 * HOUR_MS),
    WEEK("1 week", 7 * 24 * HOUR_MS),
    MONTH("1 month", 30 * 24 * HOUR_MS),
}

private const val HOUR_MS = 60 * 60 * 1000L

/** "Download new videos automatically" (per channel) and the clean-up of watched downloads. */
object AutoDownload {
    /**
     * A channel's newest this many at most per check: a phone that was off for weeks doesn't fetch
     * a whole backlog at once.
     */
    const val PER_CHANNEL_PER_CHECK = 3

    /**
     * The videos to queue: from a channel set to download automatically, uploaded since that was
     * turned on, not a Short, not live or upcoming, and nothing the phone has done anything with
     * (downloaded, waiting, failed or deleted: those are left as they are). Newest first.
     *
     * @param channels channel id → when "Download new videos automatically" was turned on (epoch ms).
     * @param known videos the phone already has a download record of.
     */
    fun newVideos(videos: List<Video>, channels: Map<String, Long>, known: Set<String>,
                  perChannel: Int = PER_CHANNEL_PER_CHECK): List<Video> {
        if (channels.isEmpty()) return emptyList()
        val seen = HashSet<String>()
        val fresh = videos.filter { video ->
            val since = channels[video.channelId] ?: return@filter false
            val published = video.publishedAt?.time ?: return@filter false
            published >= since && !video.isShort && video.liveStatus !in NOT_YET_VIDEOS && video.id !in known && seen.add(video.id)
        }
        val counts = HashMap<String, Int>()
        return fresh.sortedByDescending { it.publishedAt?.time ?: 0 }.filter { video ->
            val count = (counts[video.channelId] ?: 0) + 1
            counts[video.channelId] = count
            count <= perChannel
        }
    }

    /**
     * Downloads to delete: watched, downloaded, and last played or downloaded longer ago than the
     * setting says. Their list entries stay, as with "Delete watched downloads". `keep` (the video
     * playing) is never deleted.
     */
    fun expiredWatched(items: Collection<VideoItem>, after: WatchedCleanup, now: Long = System.currentTimeMillis(),
                       keep: Set<String> = emptySet()): List<VideoItem> {
        val afterMs = after.afterMs ?: return emptyList()
        return items.filter { item ->
            val local = item.local ?: return@filter false
            // `updatedAt` moves with every saved position, so it's when you last watched it (or
            // when it finished downloading, if later).
            item.watched && item.state == DownloadState.DOWNLOADED && item.id !in keep && now - local.updatedAt >= afterMs
        }
    }

    /** yt-dlp's live states that aren't a finished video yet. */
    private val NOT_YET_VIDEOS = setOf("is_live", "is_upcoming", "post_live", "isLive", "upcoming")
}

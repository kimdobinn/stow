package dev.stow.android.data

/** Settings › Downloads › "Delete watched downloads after". */
enum class WatchedCleanup(val label: String, val afterMs: Long?) {
    NEVER("Never", null),
    DAY("1 day", 24 * HOUR_MS),
    WEEK("1 week", 7 * 24 * HOUR_MS),
    MONTH("1 month", 30 * 24 * HOUR_MS);

    companion object {
        /**
         * Downloads to delete: watched, downloaded, and last played or downloaded longer ago than the
         * setting says. Their list entries stay, as with "Delete watched downloads". `keep` (the video
         * playing) is never deleted.
         */
        fun expired(items: Collection<VideoItem>, after: WatchedCleanup, now: Long = System.currentTimeMillis(),
                    keep: Set<String> = emptySet()): List<VideoItem> {
            val afterMs = after.afterMs ?: return emptyList()
            return items.filter { item ->
                val local = item.local ?: return@filter false
                // `updatedAt` moves with every saved position, so it's when you last watched it (or
                // when it finished downloading, if later).
                item.watched && item.state == DownloadState.DOWNLOADED && item.id !in keep && now - local.updatedAt >= afterMs
            }
        }
    }
}

private const val HOUR_MS = 60 * 60 * 1000L

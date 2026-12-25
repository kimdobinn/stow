package dev.stow.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date

class WatchedCleanupTest {
    private val day = 24 * 60 * 60 * 1000L
    private val now = 1_800_000_000_000L

    private fun video(id: String) = Video(id, "UCa", "A", id, Date(now), null, false, durationSeconds = 600)

    private fun item(id: String, watched: Boolean, state: DownloadState = DownloadState.DOWNLOADED, updatedAt: Long) =
        VideoItem(video(id), LocalVideo(id, state, filePath = "/x/$id.mp4", updatedAt = updatedAt), watched)

    @Test fun cleanUpDeletesWatchedDownloadsOlderThanTheSetting() {
        val items = listOf(
            item("old-watched", true, updatedAt = now - 2 * day),
            item("new-watched", true, updatedAt = now - day / 2),
            item("old-unwatched", false, updatedAt = now - 30 * day),
            item("old-deleted", true, DownloadState.DELETED, updatedAt = now - 30 * day),
            item("playing", true, updatedAt = now - 30 * day),
        )
        assertEquals(listOf("old-watched"), WatchedCleanup.expired(items, WatchedCleanup.DAY, now, keep = setOf("playing")).map { it.id })
        assertTrue(WatchedCleanup.expired(items, WatchedCleanup.WEEK, now, keep = setOf("playing")).isEmpty())
        assertTrue(WatchedCleanup.expired(items, WatchedCleanup.NEVER, now).isEmpty())
        assertEquals(listOf("old-watched", "new-watched", "playing").sorted(),
                     WatchedCleanup.expired(items, WatchedCleanup.DAY, now + day).map { it.id }.sorted())
    }

    @Test fun cleanUpChoicesAreInOrder() {
        assertEquals(listOf("Never", "1 day", "1 week", "1 month"), WatchedCleanup.entries.map { it.label })
        assertEquals(7 * day, WatchedCleanup.WEEK.afterMs)
    }
}

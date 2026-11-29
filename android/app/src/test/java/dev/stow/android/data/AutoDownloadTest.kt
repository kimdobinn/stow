package dev.stow.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date

class AutoDownloadTest {
    private val day = 24 * 60 * 60 * 1000L
    private val now = 1_800_000_000_000L

    private fun video(id: String, channel: String = "UCa", publishedAt: Long? = now, live: String? = null, seconds: Long? = 600) =
        Video(id, channel, channel, id, publishedAt?.let(::Date), null, false, liveStatus = live, durationSeconds = seconds)

    @Test fun onlyNewVideosFromChannelsSetToDownload() {
        val on = mapOf("UCa" to now - day)
        val videos = listOf(
            video("new"),
            video("before", publishedAt = now - 2 * day),   // before it was turned on
            video("other", channel = "UCb"),                // a channel that isn't set
            video("undated", publishedAt = null),
        )
        assertEquals(listOf("new"), AutoDownload.newVideos(videos, on, emptySet()).map { it.id })
    }

    @Test fun neverShortsLiveOrUpcoming() {
        val on = mapOf("UCa" to 0L)
        val videos = listOf(video("short", seconds = 45), video("live", live = "is_live"), video("upcoming", live = "is_upcoming"),
                            video("processing", live = "post_live"), video("streamed", live = "wasLive"), video("ok"))
        assertEquals(listOf("streamed", "ok"), AutoDownload.newVideos(videos, on, emptySet()).map { it.id })
    }

    @Test fun anythingThePhoneAlreadyHasIsLeftAlone() {
        // Downloaded, waiting, failed or deleted (by you or the clean-up): not queued again.
        val videos = listOf(video("done"), video("deleted"), video("ok"), video("ok"))
        assertEquals(listOf("ok"), AutoDownload.newVideos(videos, mapOf("UCa" to 0L), setOf("done", "deleted")).map { it.id })
    }

    @Test fun atMostAFewPerChannelNewestFirst() {
        val videos = (1..5).map { video("a$it", publishedAt = now + it) } + video("b1", channel = "UCb")
        val queued = AutoDownload.newVideos(videos, mapOf("UCa" to 0L, "UCb" to 0L), emptySet()).map { it.id }
        assertEquals(listOf("a5", "a4", "a3", "b1"), queued)
    }

    @Test fun nothingWithoutChannels() {
        assertTrue(AutoDownload.newVideos(listOf(video("v")), emptyMap(), emptySet()).isEmpty())
    }

    private fun item(id: String, watched: Boolean, state: DownloadState = DownloadState.DOWNLOADED, updatedAt: Long) =
        VideoItem(video(id), null, LocalVideo(id, state, filePath = "/x/$id.mp4", updatedAt = updatedAt), watched)

    @Test fun cleanUpDeletesWatchedDownloadsOlderThanTheSetting() {
        val items = listOf(
            item("old-watched", true, updatedAt = now - 2 * day),
            item("new-watched", true, updatedAt = now - day / 2),
            item("old-unwatched", false, updatedAt = now - 30 * day),
            item("old-deleted", true, DownloadState.DELETED, updatedAt = now - 30 * day),
            item("playing", true, updatedAt = now - 30 * day),
        )
        assertEquals(listOf("old-watched"), AutoDownload.expiredWatched(items, WatchedCleanup.DAY, now, keep = setOf("playing")).map { it.id })
        assertTrue(AutoDownload.expiredWatched(items, WatchedCleanup.WEEK, now, keep = setOf("playing")).isEmpty())
        assertTrue(AutoDownload.expiredWatched(items, WatchedCleanup.NEVER, now).isEmpty())
        assertEquals(listOf("old-watched", "new-watched", "playing").sorted(),
                     AutoDownload.expiredWatched(items, WatchedCleanup.DAY, now + day).map { it.id }.sorted())
    }

    @Test fun cleanUpChoicesAreInOrder() {
        assertEquals(listOf("Never", "1 day", "1 week", "1 month"), WatchedCleanup.entries.map { it.label })
        assertEquals(7 * day, WatchedCleanup.WEEK.afterMs)
    }
}

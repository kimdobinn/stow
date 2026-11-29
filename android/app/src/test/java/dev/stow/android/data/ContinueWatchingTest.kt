package dev.stow.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ContinueWatchingTest {
    private fun video(id: String, seconds: Long? = 600, live: String? = null) =
        Video(id, "UCa", "A", id, null, null, false, liveStatus = live, durationSeconds = seconds)

    private fun streamed(id: String, positionMs: Long, durationMs: Long = 600_000, at: Long = 0, watched: Boolean = false,
                         seconds: Long? = 600, live: String? = null) =
        VideoItem(video(id, seconds, live), null, null, watched, saved = SavedPosition(positionMs, durationMs, at))

    private fun downloaded(id: String, positionMs: Long, durationMs: Long = 600_000, at: Long = 0) =
        VideoItem(video(id), null, LocalVideo(id, DownloadState.DOWNLOADED, positionMs = positionMs, durationMs = durationMs, updatedAt = at), false)

    @Test fun onlyVideosPartwayThrough() {
        val items = listOf(
            streamed("peek", 10_000),            // under 3 %
            streamed("start", 18_000),           // exactly 3 %
            streamed("middle", 300_000),
            streamed("almost", 569_000),         // just under 95 %
            streamed("end", 570_000),            // 95 %: finished
            streamed("none", 0),
        )
        assertEquals(setOf("start", "middle", "almost"), ContinueWatching.shelf(items).map { it.id }.toSet())
    }

    @Test fun mostRecentlyPlayedFirstAndAtMostTen() {
        val items = (1..14).map { streamed("v$it", 300_000, at = it.toLong()) }
        val shelf = ContinueWatching.shelf(items)
        assertEquals(ContinueWatching.LIMIT, shelf.size)
        assertEquals((14 downTo 5).map { "v$it" }, shelf.map { it.id })
    }

    @Test fun watchedAndLiveVideosStayOff() {
        val items = listOf(streamed("watched", 300_000, watched = true), streamed("live", 300_000, live = "is_live"), streamed("ok", 300_000))
        assertEquals(listOf("ok"), ContinueWatching.shelf(items).map { it.id })
    }

    @Test fun downloadsUseTheirOwnPlace() {
        val shelf = ContinueWatching.shelf(listOf(downloaded("d", 200_000, at = 5), streamed("s", 200_000, at = 3)))
        assertEquals(listOf("d", "s"), shelf.map { it.id })
        assertEquals(ContinueWatching.Place(200_000, 600_000, 5), ContinueWatching.place(downloaded("d", 200_000, at = 5)))
    }

    @Test fun anUnknownLengthComesFromTheVideo() {
        // A position saved before the player knew the length: the video's own length stands in.
        assertEquals(listOf("v"), ContinueWatching.shelf(listOf(streamed("v", 300_000, durationMs = 0))).map { it.id })
        assertNull(ContinueWatching.place(streamed("v", 300_000, durationMs = 0, seconds = null)))
    }

    @Test fun partway() {
        assertTrue(ContinueWatching.isPartway(50, 100))
        assertFalse(ContinueWatching.isPartway(50, 0))
        assertFalse(ContinueWatching.isPartway(96, 100))
    }

    @Test fun rememberedVideosSurviveARelaunchAndKeepTheLatest() {
        val folder = TemporaryFolder().apply { create() }
        try {
            val file = File(folder.root, "watching.json")
            val store = WatchingVideos(file)
            (1..WatchingVideos.LIMIT + 2).forEach { store.remember(video("v$it")) }
            store.forget("v5")
            val again = WatchingVideos(file).videos.value
            assertEquals(WatchingVideos.LIMIT - 1, again.size)
            assertFalse("v1" in again || "v2" in again || "v5" in again)
            assertEquals("v${WatchingVideos.LIMIT + 2}", again.keys.last())
        } finally {
            folder.delete()
        }
    }
}

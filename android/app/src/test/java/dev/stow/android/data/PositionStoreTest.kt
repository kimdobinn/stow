package dev.stow.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Picking up where you left off: streamed videos keep their place too. */
class PositionStoreTest {
    @get:Rule val folder = TemporaryFolder()

    private val video = Video(id = "abc", channelId = "c", channelTitle = "Channel", title = "A video", publishedAt = null, thumbnailUrl = null, isMembersOnly = false)

    @Test fun aPositionSurvivesTheAppClosing() {
        val file = folder.newFile("positions.json").also { it.delete() }
        PositionStore(file).save("abc", 61_000, 600_000)
        val reopened = PositionStore(file)
        assertEquals(61_000L, reopened["abc"]?.positionMs)
        assertEquals(600_000L, reopened["abc"]?.durationMs)
    }

    @Test fun anUnknownLengthKeepsTheOneKnownBefore() {
        val store = PositionStore(folder.newFile("p.json").also { it.delete() })
        store.save("abc", 10_000, 600_000)
        store.save("abc", 20_000, 0) // the next stream hasn't loaded its length yet
        assertEquals(600_000L, store["abc"]?.durationMs)
        store.remove("abc")
        assertNull(store["abc"])
    }

    @Test fun nearTheEndStartsOver() {
        assertEquals(61_000L, SavedPosition.resumeFrom(61_000, 600_000))
        assertEquals(0L, SavedPosition.resumeFrom(580_000, 600_000)) // the last 5 %
        assertEquals(30_000L, SavedPosition.resumeFrom(30_000, 0)) // length not known
        assertEquals(0L, SavedPosition.resumeFrom(0, 600_000))
    }

    @Test fun aStreamedVideoResumesAndShowsHowFarYouGot() {
        val item = VideoItem(video, null, null, false, saved = SavedPosition(150_000, 600_000))
        assertEquals(150_000L, item.resumeMs)
        assertEquals(0.25f, item.progress, 0.001f)
        // A download's own place wins.
        val downloaded = item.copy(local = LocalVideo("abc", DownloadState.DOWNLOADED, positionMs = 300_000, durationMs = 600_000))
        assertEquals(300_000L, downloaded.resumeMs)
        assertEquals(0.5f, downloaded.progress, 0.001f)
    }

    @Test fun onlyTheMostRecentAreKept() {
        val many = (0..PositionStore.LIMIT).associate { "v$it" to SavedPosition(1, 2, updatedAt = it.toLong()) }
        val kept = PositionStore.trim(many)
        assertEquals(PositionStore.LIMIT, kept.size)
        assertNull(kept["v0"]) // the oldest goes
    }
}

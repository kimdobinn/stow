package dev.stow.android.data

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoItemTest {
    @Test fun durationFallsBackToTheFeed() {
        val video = Video("aaaaaaaaaaa", "UCa", "A", "T", null, null, false, durationSeconds = 90)
        assertEquals(90_000L, VideoItem(video, null, false).durationMs)
        val local = LocalVideo("aaaaaaaaaaa", DownloadState.DOWNLOADED, durationMs = 91_500)
        assertEquals(91_500L, VideoItem(video, local, false).durationMs)
    }
}

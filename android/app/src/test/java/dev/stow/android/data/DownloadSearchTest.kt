package dev.stow.android.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Search within Downloads: every word, in the title or the channel, as you type. */
class DownloadSearchTest {
    private fun item(title: String, channel: String) = VideoItem(
        Video(id = "v", channelId = "UC1", channelTitle = channel, title = title, publishedAt = null, thumbnailUrl = null, isMembersOnly = false),
        null, null, false)

    @Test fun everyWordInTheTitleOrChannel() {
        val video = item("Lofi Beats to Study", "Chill Café")
        assertTrue(DownloadSearch.matches(video, "lofi"))
        assertTrue(DownloadSearch.matches(video, "STUDY beats"))
        assertTrue(DownloadSearch.matches(video, "lofi cafe"))
        assertTrue(DownloadSearch.matches(video, "  "))
        assertFalse(DownloadSearch.matches(video, "lofi jazz"))
    }

    @Test fun koreanMatchesWhileASyllableIsStillBeingTyped() {
        val video = item("안녕하세요 브이로그", "여행 채널")
        assertTrue(DownloadSearch.matches(video, "안녕"))
        assertTrue(DownloadSearch.matches(video, "안녀"))
        assertTrue(DownloadSearch.matches(video, "브이"))
        assertTrue(DownloadSearch.matches(video, "여행"))
        assertFalse(DownloadSearch.matches(video, "안녕히"))
    }
}

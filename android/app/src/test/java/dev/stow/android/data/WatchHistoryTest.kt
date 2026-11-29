package dev.stow.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate
import java.time.ZoneOffset

/** The You page's history: newest first, once each, kept across launches. */
class WatchHistoryTest {
    @get:Rule val folder = TemporaryFolder()

    private fun video(id: String) = Video(id = id, channelId = "UC1", channelTitle = "Channel", title = "Video $id",
                                          publishedAt = null, thumbnailUrl = null, isMembersOnly = false)

    @Test fun playingAgainMovesItToTheTop() {
        val history = WatchHistory(folder.newFile("history.json"))
        history.record(video("a"), at = 1)
        history.record(video("b"), at = 2)
        history.record(video("a"), at = 3)
        assertEquals(listOf("a", "b"), history.entries.value.map { it.video.id })
        assertEquals(3L, history.entries.value.first().watchedAt)
    }

    @Test fun keepsOnlyTheLatest() {
        val history = WatchHistory(folder.newFile("history.json"))
        repeat(WatchHistory.LIMIT + 5) { history.record(video("v$it"), at = it.toLong()) }
        assertEquals(WatchHistory.LIMIT, history.entries.value.size)
        assertEquals("v${WatchHistory.LIMIT + 4}", history.entries.value.first().video.id)
    }

    @Test fun removeClearAndARelaunch() {
        val file = folder.newFile("history.json")
        val history = WatchHistory(file)
        history.record(video("a"), at = 1)
        history.record(video("b"), at = 2)
        history.remove("a")
        val reopened = WatchHistory(file)
        assertEquals(listOf("b"), reopened.entries.value.map { it.video.id })
        assertEquals("Video b", reopened.entries.value.single().video.title)
        reopened.clear()
        assertTrue(WatchHistory(file).entries.value.isEmpty())
    }

    @Test fun daysAreNamedLikeYouTubes() {
        val today = LocalDate.of(2026, 11, 29) // a Sunday
        fun at(date: LocalDate) = date.atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        assertEquals("Today", WatchHistory.dayLabel(at(today), today, ZoneOffset.UTC))
        assertEquals("Yesterday", WatchHistory.dayLabel(at(today.minusDays(1)), today, ZoneOffset.UTC))
        assertEquals(java.time.DayOfWeek.TUESDAY.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault()),
                     WatchHistory.dayLabel(at(today.minusDays(5)), today, ZoneOffset.UTC))
        assertTrue(WatchHistory.dayLabel(at(today.minusDays(30)), today, ZoneOffset.UTC).contains("October"))
    }
}

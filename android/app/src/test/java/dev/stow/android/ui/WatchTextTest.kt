package dev.stow.android.ui

import dev.stow.android.data.Video
import dev.stow.android.sync.VideoDetails
import dev.stow.android.ui.DescriptionText.Part
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Date

/** The watch page's counts, its description's links and times, and the link it shares. */
class WatchTextTest {
    private val now = 1_800_000_000_000L
    private val year = 365L * 86_400_000
    private val video = Video("abcdefghijk", "UC1", "Channel", "Title", Date(now - 10 * 86_400_000L), null, false)
    private fun details(views: Long? = 1_234_567, likes: Long? = 45_000, at: Long? = now - 3 * year) =
        VideoDetails(video.id, "", views, likes, at, 0, emptyList(), null)

    @Test fun counts() {
        assertEquals("No views", WatchText.views(0))
        assertEquals("1 view", WatchText.views(1))
        assertEquals("950 views", WatchText.views(950))
        assertEquals("1.2M views", WatchText.views(1_234_567))
        assertEquals("1 like", WatchText.likes(1))
        assertEquals("45K likes", WatchText.likes(45_000))
        assertEquals("1,234,567", WatchText.exact(1_234_567))
    }

    @Test fun underTheTitle() {
        assertEquals("1.2M views · 45K likes · 3 years ago", WatchText.meta(video, details(), now))
        // Unknown counts are left out; without a date of its own, the list's.
        assertEquals("1 week ago", WatchText.meta(video, details(views = null, likes = null, at = null), now))
        assertEquals("the list's count until then", "11K views · 1 week ago", WatchText.meta(video.copy(viewCount = 11_000), null, now))
        assertEquals("No views · 3 years ago · Members only",
                     WatchText.meta(video.copy(isMembersOnly = true), details(views = 0, likes = 0), now))
        assertEquals("Streamed 3 years ago", WatchText.ago(video.copy(liveStatus = "wasLive"), details(), now))
    }

    @Test fun theDay() {
        // Noon UTC is the same day in every time zone the phone could be in, near enough.
        assertEquals("Mar 15, 2024", WatchText.day(VideoDetails.uploadDay("20240315")!!))
    }

    @Test fun times() {
        assertEquals(83_000L, DescriptionText.timeMs("1:23"))
        assertEquals(3_723_000L, DescriptionText.timeMs("1:02:03"))
        assertEquals(5_000L, DescriptionText.timeMs("00:05"))
        assertNull(DescriptionText.timeMs("1:75"))
        assertNull(DescriptionText.timeMs("1:60:00"))
        assertNull(DescriptionText.timeMs("abc"))
    }

    @Test fun descriptionParts() {
        val parts = DescriptionText.parts("0:00 Intro\n1:23 The fix (see https://example.com/a_(b).) www.stow.dev, done")
        assertEquals(listOf(
            Part.Time("0:00", 0),
            Part.Plain(" Intro\n"),
            Part.Time("1:23", 83_000),
            Part.Plain(" The fix (see "),
            Part.Link("https://example.com/a_(b)", "https://example.com/a_(b)"),
            Part.Plain(".) "),
            Part.Link("www.stow.dev", "https://www.stow.dev"),
            Part.Plain(", done"),
        ), parts)
    }

    @Test fun notEveryNumberIsATime() {
        // A clock time inside a link, a ratio, a version, a time past the end: all plain.
        assertEquals(listOf(Part.Link("https://x.com/t=1:23", "https://x.com/t=1:23")), DescriptionText.parts("https://x.com/t=1:23"))
        assertEquals(listOf(Part.Plain("ratio 16:9 or v1.2:30")), DescriptionText.parts("ratio 16:9 or v1.2:30"))
        assertEquals(listOf(Part.Plain("at 12:34:56:78")), DescriptionText.parts("at 12:34:56:78"))
        assertEquals(listOf(Part.Plain("see 9:59 later")), DescriptionText.parts("see 9:59 later", durationMs = 60_000))
        assertEquals(listOf(Part.Plain("see "), Part.Time("0:59", 59_000), Part.Plain(" later")),
                     DescriptionText.parts("see 0:59 later", durationMs = 60_000))
        assertEquals(emptyList<Part>(), DescriptionText.parts(""))
    }

    @Test fun shareLink() {
        assertEquals("https://www.youtube.com/watch?v=abcdefghijk", ShareLink.url("abcdefghijk"))
        assertEquals("https://www.youtube.com/watch?v=abcdefghijk&t=83s", ShareLink.url("abcdefghijk", 83_900))
        assertEquals("https://www.youtube.com/watch?v=abcdefghijk", ShareLink.url("abcdefghijk", 400))
        assertNull(sharePosition(null))
        assertNull(sharePosition(999))
        assertEquals(1_000L, sharePosition(1_000))
    }
}

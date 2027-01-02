package dev.stow.android.data

import dev.stow.android.data.VideoTitles.Known
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class VideoTitlesTest {
    @get:Rule val folder = TemporaryFolder()
    private val now = 1_800_000_000_000L
    private fun video(title: String, id: String = "video000001", members: Boolean = false) = Video(id, "c", "C", title, null, null, members)

    @Test fun untilOneIsPickedItGoesByTheAppsLanguage() {
        assertEquals(TitleLanguage.ORIGINAL, TitleLanguage.of(null, korean = true))
        assertEquals(TitleLanguage.ENGLISH, TitleLanguage.of(null, korean = false))
        assertEquals(TitleLanguage.ENGLISH, TitleLanguage.of("ENGLISH", korean = true))
        assertEquals(TitleLanguage.ORIGINAL, TitleLanguage.of("ORIGINAL", korean = false))
    }

    @Test fun showsTheLanguagePicked() {
        val known = mapOf(TitleLanguage.ORIGINAL to mapOf("video000001" to Known("아침 밥", listOf("Breakfast"), now)),
                          TitleLanguage.ENGLISH to mapOf("video000001" to Known("Breakfast", listOf("아침 밥"), now)))
        for (listed in listOf("Breakfast", "아침 밥")) {
            assertEquals("아침 밥", VideoTitles.shown(video(listed), known, TitleLanguage.ORIGINAL))
            assertEquals("Breakfast", VideoTitles.shown(video(listed), known, TitleLanguage.ENGLISH))
        }
        // Not known yet, or gone from YouTube: as listed.
        assertEquals("Lunch", VideoTitles.shown(video("Lunch", "video000002"), known, TitleLanguage.ORIGINAL))
        val gone = mapOf(TitleLanguage.ORIGINAL to mapOf("video000001" to Known(null, listOf("Breakfast"), now)))
        assertEquals("Breakfast", VideoTitles.shown(video("Breakfast"), gone, TitleLanguage.ORIGINAL))
        // Renamed in English since: the list has the newer one.
        assertEquals("Breakfast!", VideoTitles.shown(video("Breakfast!"), known, TitleLanguage.ENGLISH))
    }

    @Test fun asksOncePerVideo() {
        fun needs(title: String, known: Known?, language: TitleLanguage = TitleLanguage.ORIGINAL, later: Long = 0) =
            VideoTitles.needs(video(title), known, language, now + later)
        assertTrue(needs("Breakfast", null))
        assertFalse("an English title is one already", needs("Breakfast, “again” 🍳 #2", null, TitleLanguage.ENGLISH))
        assertTrue(needs("아침 밥", null, TitleLanguage.ENGLISH))
        val known = Known("아침 밥", listOf("Breakfast"), now)
        assertFalse(needs("Breakfast", known, later = 2 * VideoTitles.RENAMED_AFTER_MS))
        assertFalse("another list has the original", needs("아침 밥", known, later = 2 * VideoTitles.RENAMED_AFTER_MS))
        assertFalse(needs("Breakfast!", known, later = 1_000))
        assertTrue("renamed", needs("Breakfast!", known, later = 2 * VideoTitles.RENAMED_AFTER_MS))
        val gone = Known(null, listOf("Breakfast"), now)
        assertFalse(needs("Breakfast", gone, later = VideoTitles.RENAMED_AFTER_MS * 2))
        assertTrue(needs("Breakfast", gone, later = VideoTitles.GONE_AGAIN_MS + 1))
        assertFalse(VideoTitles.needs(video("Breakfast", members = true), null, TitleLanguage.ORIGINAL, now))
    }

    @Test fun aFailureIsTriedAgainSoonARefusalIsnt() {
        assertEquals(listOf(10_000L, 20_000L, 40_000L), (1..3).map { VideoTitles.afterFailure(false, it) })
        assertEquals(900_000L, VideoTitles.afterFailure(false, 50))
        assertEquals(900_000L, VideoTitles.afterFailure(true, 1))
    }

    @Test fun looksUpInBatchesAndKeepsThem() = runBlocking {
        val file = File(folder.root, "titles.json")
        val asked = mutableListOf<Pair<Int, String>>()
        val titles = VideoTitles(file, { ids, hl -> asked += ids.size to hl; ids.associateWith { "제목 $it" } }, { now })
        val videos = (1..60).map { video("Title $it", "video%06d".format(it)) }
        val job = launch { titles.keepUp(MutableStateFlow(VideoTitles.Wanted(videos, TitleLanguage.ORIGINAL))) }
        titles.known.first { it[TitleLanguage.ORIGINAL]?.size == 60 }
        job.cancelAndJoin()
        assertEquals(listOf(50 to "zu", 10 to "zu"), asked)
        val again = VideoTitles(file, { _, _ -> error("asked again") }, { now })
        assertEquals(titles.known.value[TitleLanguage.ORIGINAL], again.known.value[TitleLanguage.ORIGINAL])
        assertEquals("제목 video000007", VideoTitles.shown(videos[6], again.known.value, TitleLanguage.ORIGINAL))
        assertTrue(videos.none { VideoTitles.needs(it, again.known.value[TitleLanguage.ORIGINAL]?.get(it.id), TitleLanguage.ORIGINAL, now) })
    }

    @Test fun aNewLanguageIsAskedForWithoutAnythingElseChanging() = runBlocking {
        val asked = mutableListOf<String>()
        val titles = VideoTitles(File(folder.root, "titles.json"), { ids, hl -> asked += hl; ids.associateWith { if (hl == "en") "Breakfast" else "아침 밥" } }, { now })
        val wanted = MutableStateFlow(VideoTitles.Wanted(listOf(video("아침 밥")), TitleLanguage.ORIGINAL))
        val job = launch { titles.keepUp(wanted) }
        titles.known.first { TitleLanguage.ORIGINAL in it }
        wanted.value = VideoTitles.Wanted(listOf(video("아침 밥")), TitleLanguage.ENGLISH)
        titles.known.first { TitleLanguage.ENGLISH in it }
        job.cancelAndJoin()
        assertEquals(listOf("zu", "en"), asked)
    }
}

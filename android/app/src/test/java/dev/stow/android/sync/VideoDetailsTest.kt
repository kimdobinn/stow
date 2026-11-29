package dev.stow.android.sync

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Chapters, storyboards and the watch page's details, from yt-dlp's answer. */
class VideoDetailsTest {
    private fun chapter(start: Double, end: Double?, title: String?) = JSONObject().put("start_time", start)
        .apply { if (end != null) put("end_time", end); if (title != null) put("title", title) }

    private val storyboards = JSONArray()
        .put(JSONObject().put("format_id", "sb1").put("format_note", "storyboard").put("width", 160).put("height", 90)
            .put("rows", 5).put("columns", 5).put("fps", 0.507)
            .put("fragments", JSONArray().put(JSONObject().put("url", "https://i.ytimg.com/sb/abc/L2/M0.jpg").put("duration", 49.3))))
        .put(JSONObject().put("format_id", "sb0").put("format_note", "storyboard").put("width", 320).put("height", 180)
            .put("rows", 3).put("columns", 3).put("fps", 0.5070422535211268)
            .put("fragments", JSONArray()
                .put(JSONObject().put("url", "https://i.ytimg.com/sb/abc/L3/M0.jpg?sigh=a").put("duration", 17.75))
                .put(JSONObject().put("url", "https://i.ytimg.com/sb/abc/L3/M1.jpg?sigh=a").put("duration", 17.75))))
        .put(JSONObject().put("format_id", "18").put("format_note", "360p").put("width", 640).put("height", 360))

    private val json = JSONObject()
        .put("id", "abcdefghijk")
        .put("duration", 213)
        .put("description", "  Hello\nChapters below  ")
        .put("view_count", 1_234_567)
        .put("like_count", 45_000)
        .put("upload_date", "20240315")
        .put("chapters", JSONArray().put(chapter(60.0, 120.0, "Middle")).put(chapter(0.0, 60.0, "Intro")).put(chapter(120.0, null, "")))
        .put("formats", storyboards)

    @Test fun readsTheDetails() {
        val details = VideoDetails.parse(json)!!
        assertEquals("abcdefghijk", details.id)
        assertEquals("Hello\nChapters below", details.description)
        assertEquals(1_234_567L, details.viewCount)
        assertEquals(45_000L, details.likeCount)
        assertEquals(213_000L, details.durationMs)
        assertEquals(VideoDetails.uploadDay("20240315"), details.uploadedAt)
    }

    @Test fun missingCountsAreUnknown() {
        val details = VideoDetails.parse(JSONObject().put("id", "x").put("view_count", JSONObject.NULL))!!
        assertNull(details.viewCount)
        assertNull(details.likeCount)
        assertNull(details.uploadedAt)
        assertTrue(details.chapters.isEmpty())
        assertNull(details.storyboard)
        assertNull(VideoDetails.parse(JSONObject()))
    }

    @Test fun theTimestampBeatsTheUploadDay() {
        val details = VideoDetails.parse(JSONObject(json.toString()).put("timestamp", 1_700_000_000))!!
        assertEquals(1_700_000_000_000L, details.uploadedAt)
    }

    @Test fun uploadDayIsNoonUtc() {
        assertEquals(java.time.Instant.parse("2024-03-15T12:00:00Z").toEpochMilli(), VideoDetails.uploadDay("20240315"))
        assertNull(VideoDetails.uploadDay("2024-03-15"))
        assertNull(VideoDetails.uploadDay(null))
        assertNull(VideoDetails.uploadDay("20241345"))
    }

    @Test fun chaptersAreInOrderAndRunToTheNext() {
        val chapters = VideoDetails.parse(json)!!.chapters
        assertEquals(listOf("Intro", "Middle", "Chapter 3"), chapters.map { it.title })
        assertEquals(listOf(0L, 60_000L, 120_000L), chapters.map { it.startMs })
        // The last has no end: it runs to the end of the video.
        assertEquals(213_000L, chapters.last().endMs)
    }

    @Test fun findsThePlayingChapter() {
        val chapters = listOf(Chapter(0, 60_000, "A"), Chapter(60_000, 120_000, "B"), Chapter(120_000, 200_000, "C"))
        assertEquals(0, Chapters.indexAt(chapters, 0))
        assertEquals(0, Chapters.indexAt(chapters, 59_999))
        assertEquals(1, Chapters.indexAt(chapters, 60_000))
        assertEquals(2, Chapters.indexAt(chapters, 500_000))
        assertNull(Chapters.indexAt(emptyList(), 10))
        assertEquals("B", Chapters.at(chapters, 90_000)?.title)
        // Before a first chapter that starts late: that first chapter.
        assertEquals(0, Chapters.indexAt(listOf(Chapter(5_000, 10_000, "Late")), 0))
    }

    @Test fun seekBarPieces() {
        val chapters = listOf(Chapter(1_000, 50_000, "A"), Chapter(50_000, 150_000, "B"), Chapter(150_000, 200_000, "C"))
        assertEquals(listOf(0f to 0.25f, 0.25f to 0.75f, 0.75f to 1f), Chapters.segments(chapters, 200_000))
        // One piece without chapters (or with only one), or before the length is known.
        assertEquals(listOf(0f to 1f), Chapters.segments(emptyList(), 200_000))
        assertEquals(listOf(0f to 1f), Chapters.segments(chapters.take(1), 200_000))
        assertEquals(listOf(0f to 1f), Chapters.segments(chapters, 0))
        // Chapters past the end (a wrong length) leave no empty pieces.
        assertEquals(listOf(0f to 0.5f, 0.5f to 1f), Chapters.segments(chapters, 100_000))
    }

    @Test fun picksTheSharpestStoryboard() {
        val board = VideoDetails.parse(json)!!.storyboard!!
        assertEquals(320, board.frameWidth)
        assertEquals(180, board.frameHeight)
        assertEquals(9, board.framesPerSheet)
        assertEquals(2, board.sheets.size)
        assertEquals(1972.2, board.intervalMs, 0.1)
    }

    @Test fun findsTheFrameForATime() {
        val board = Storyboard.parse(json)!!
        assertEquals(Storyboard.Frame(0, 0, 0), board.frame(0))
        // Frame 4: the middle of the first sheet.
        assertEquals(Storyboard.Frame(0, 320, 180), board.frame((4 * board.intervalMs + 100).toLong()))
        // Frame 10: the second sheet's second cell.
        assertEquals(Storyboard.Frame(1, 320, 0), board.frame((10 * board.intervalMs + 100).toLong()))
        // Past the last sheet: its last frame; before the start: the first.
        assertEquals(1, board.frame(10_000_000)?.sheet)
        assertEquals(Storyboard.Frame(0, 0, 0), board.frame(-5_000))
    }

    @Test fun noStoryboardIsNull() {
        assertNull(Storyboard.parse(JSONObject().put("duration", 10).put("formats", JSONArray().put(JSONObject().put("format_note", "360p")))))
        assertNull(Storyboard.parse(JSONObject().put("formats", storyboards)))
    }

    @Test fun keptCopyReadsBackTheSame() {
        val details = VideoDetails.parse(json)!!
        assertEquals(details, VideoDetails.fromJson(JSONObject(details.toJson().toString())))
        val bare = VideoDetails("x", "", null, null, null, 0, emptyList(), null)
        assertEquals(bare, VideoDetails.fromJson(JSONObject(bare.toJson().toString())))
    }

    @Test fun theStreamLookupCarriesTheDetails() {
        val stream = JSONObject(json.toString()).put("url", "https://rr1.googlevideo.com/videoplayback?expire=1800000000")
        val info = StreamInfo.parse(stream)
        assertNotNull(info.details)
        assertEquals(3, info.details!!.chapters.size)
        assertNotNull(info.details!!.storyboard)
    }
}

package dev.stow.android.ui

import dev.stow.android.data.VideoSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Video size: how many go side by side, and about how many a screen shows (what the preview draws). */
class FeedPreviewRulesTest {
    @Test fun aPhoneHeldUprightShowsOneTwoOrAList() {
        assertEquals(1, VideoSize.LARGE.columns(412))
        assertEquals(2, VideoSize.MEDIUM.columns(412))
        assertEquals(1, VideoSize.SMALL.columns(412))
        // A narrow phone too.
        assertEquals(1, VideoSize.LARGE.columns(320))
        assertEquals(2, VideoSize.MEDIUM.columns(320))
        assertEquals(1, VideoSize.SMALL.columns(320))
    }

    @Test fun mediumAlwaysHasMoreAcrossThanLarge() {
        for (width in listOf(320, 360, 412, 600, 720, 915, 1100, 1480, 2000)) {
            assertTrue("at $width", VideoSize.MEDIUM.columns(width) > VideoSize.LARGE.columns(width))
            assertTrue("at $width", VideoSize.MEDIUM.columns(width) <= 6)
        }
    }

    @Test fun aTabletShowsMoreAcross() {
        assertEquals(4, VideoSize.LARGE.columns(1480))
        assertEquals(6, VideoSize.MEDIUM.columns(1480))
        assertEquals(3, VideoSize.SMALL.columns(1480))
        assertEquals(2, VideoSize.LARGE.columns(924))
        assertEquals(3, VideoSize.MEDIUM.columns(924))
        assertEquals(2, VideoSize.SMALL.columns(924))
    }

    @Test fun smallerSizesShowMoreOnAPhone() {
        val large = FeedPreviewRules.visible(VideoSize.LARGE, 412, 915)
        val medium = FeedPreviewRules.visible(VideoSize.MEDIUM, 412, 915)
        val small = FeedPreviewRules.visible(VideoSize.SMALL, 412, 915)
        assertTrue("large $large", large in 2f..3f)
        assertTrue("medium $medium", medium in 7f..9f)
        assertTrue("small $small", small in 6.5f..8f)
        assertTrue(medium > large && small > large)
    }

    @Test fun aLargeCardIsItsPictureAndItsText() {
        val item = FeedPreviewRules.item(VideoSize.LARGE, 412)
        assertEquals(380f, item.thumbWidth, 0.01f)
        assertEquals(213.75f, item.thumbHeight, 0.01f)
        assertEquals(8 + 213.75f + FeedPreviewRules.LARGE_TEXT_DP, item.height, 0.01f)
    }

    @Test fun aSmallRowsPictureStopsGrowingOnAWideScreen() {
        assertEquals(164.8f, FeedPreviewRules.item(VideoSize.SMALL, 412).thumbWidth, 0.01f)
        // One column 1000 dp wide would be a 400 dp picture: capped as the row's is.
        assertEquals(260f, FeedPreviewRules.item(VideoSize.SMALL, 2400).thumbWidth, 0.01f)
    }

    @Test fun thePreviewFitsItsBoxAndIsFilledPastItsEnd() {
        // A phone held upright: as tall as allowed. A tablet on its side: as wide as allowed.
        assertEquals(290f / 915, FeedPreviewRules.scale(412, 915), 0.0001f)
        assertEquals(170f / 1480, FeedPreviewRules.scale(1480, 900), 0.0001f)
        for (size in VideoSize.entries) {
            val rows = FeedPreviewRules.rows(size, 412, 915)
            assertTrue("$size", rows * FeedPreviewRules.item(size, 412).height >= 915 - FeedPreviewRules.TOP_DP)
        }
    }

    @Test fun theSummarySaysAboutHowMany() {
        assertEquals("2 to 3 videos a screen", FeedPreviewRules.summary(VideoSize.LARGE, 412, 915))
        assertTrue(FeedPreviewRules.summary(VideoSize.MEDIUM, 412, 915).endsWith("videos a screen"))
        // A screen too short for one still says one.
        assertEquals("About 1 video a screen", FeedPreviewRules.summary(VideoSize.LARGE, 412, 136))
    }
}

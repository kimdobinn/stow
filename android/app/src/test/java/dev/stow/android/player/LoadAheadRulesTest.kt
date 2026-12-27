package dev.stow.android.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Loading the start of videos before a tap: on which networks, and how much. */
class LoadAheadRulesTest {
    @Test fun wifiAlwaysLoads() {
        for (onMobile in listOf(false, true)) for (dataSaver in listOf(false, true))
            assertTrue(LoadAheadRules.loads(connected = true, metered = false, dataSaver = dataSaver, onMobile = onMobile))
    }

    @Test fun mobileDataLoadsOnlyWhenTurnedOnAndNeverWithDataSaver() {
        assertFalse(LoadAheadRules.loads(connected = true, metered = true, dataSaver = false, onMobile = false))
        assertTrue(LoadAheadRules.loads(connected = true, metered = true, dataSaver = false, onMobile = true))
        assertFalse(LoadAheadRules.loads(connected = true, metered = true, dataSaver = true, onMobile = true))
    }

    @Test fun nothingLoadsWithoutAConnection() {
        assertFalse(LoadAheadRules.loads(connected = false, metered = false, dataSaver = false, onMobile = true))
    }

    @Test fun aLowerQualityLoadsLess() {
        val sizes = listOf(1080, 720, 480, 360).map(LoadAheadRules::videoBytes)
        assertEquals(sizes.sortedDescending(), sizes)
        // yt-dlp's own pick can be as big as 1080p.
        assertEquals(LoadAheadRules.videoBytes(1080), LoadAheadRules.videoBytes(null))
    }

    @Test fun theSecondHelpingIsMoreAndStillOneRequest() {
        for (height in listOf(null, 1080, 720, 480, 360)) {
            assertTrue(LoadAheadRules.moreVideoBytes(height) > LoadAheadRules.videoBytes(height))
            // Bigger ones YouTube slows down (see Parts).
            assertTrue(LoadAheadRules.moreVideoBytes(height) <= Parts.BYTES)
        }
        assertTrue(LoadAheadRules.MORE_AUDIO_BYTES > LoadAheadRules.AUDIO_BYTES)
    }

    @Test fun settingsSaysWhatAVideoCosts() {
        // Auto is 720p on mobile data.
        assertEquals(1, LoadAheadRules.megabytes(null))
        assertEquals(1, LoadAheadRules.megabytes(720))
        assertEquals(1, LoadAheadRules.megabytes(360))
        assertEquals(2, LoadAheadRules.megabytes(1080))
    }
}

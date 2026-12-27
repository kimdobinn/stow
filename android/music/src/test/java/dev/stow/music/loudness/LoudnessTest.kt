package dev.stow.music.loudness

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

class LoudnessTest {
    private fun LoudnessMeter.tone(rate: Int, seconds: Int, db: Double, left: Double = 1.0, right: Double = 1.0) = apply {
        val level = 10.0.pow(db / 20)
        for (i in 0 until rate * seconds) { val x = level * sin(2 * PI * 997 * i / rate); add(0, x * left); add(1, x * right) }
    }

    /** The standard's own check: a full 997 Hz tone in one channel is -3.01 LUFS, in both 0. */
    @Test fun aToneMeasuresAsTheStandardSays() {
        for (rate in listOf(44_100, 48_000)) {
            assertEquals(-3.01, LoudnessMeter(rate, 2).tone(rate, 5, 0.0, right = 0.0).loudness()!!, 0.05)
            assertEquals(-23.0, LoudnessMeter(rate, 2).tone(rate, 5, -23.0).loudness()!!, 0.05)
        }
    }

    @Test fun quietPassagesDontCount() {
        assertEquals(-14.0, LoudnessMeter(44_100, 2).tone(44_100, 20, -50.0).tone(44_100, 20, -14.0).loudness()!!, 0.2)
        assertNull(LoudnessMeter(44_100, 2).tone(44_100, 3, -200.0).loudness())
    }

    @Test fun loudSongsAreTurnedDownAndQuietOnesLeft() {
        assertEquals(0.5f, Loudness.volumeFor(6.02f), 0.001f)
        assertEquals(1f, Loudness.volumeFor(0f), 0f)
        assertEquals(1f, Loudness.volumeFor(-8f), 0f)
    }
}

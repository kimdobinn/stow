package dev.stow.music.karaoke

import dev.stow.music.lyrics.LyricLine
import dev.stow.music.lyrics.Lyrics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ShortBuffer
import kotlin.math.abs

private fun Cuts.at(ms: Int) = pair(ms).let { covers(it, ms) }

class VoiceMixTest {
    private class Flat(override val frames: Int, private val value: Float) : Sound {
        override fun read(at: Int, left: FloatArray, right: FloatArray) { for (i in left.indices) { val v = if (at + i in 0 until frames) value else 0f; left[i] = v; right[i] = v } }
    }

    /** The song is 10000 all through, its karaoke version 2000. */
    private val version = Flat(44_100 * 60, 2000 / 32768f)

    private fun VoiceMix.hear(frame: Int, count: Int, stage: Stage?, voice: Float = 0f, channels: Int = 2): List<Int> {
        val out = ShortArray(count * channels)
        if (passes(frame, count, stage)) return List(count) { 10_000 }
        mix(ShortBuffer.wrap(ShortArray(count * channels) { 10_000 }), ShortBuffer.wrap(out), channels, frame, stage, voice)
        return out.filterIndexed { i, _ -> i % channels == 0 }.map { it.toInt() }
    }

    @Test fun `the whole song without its voice, and with some of it`() {
        assertEquals(setOf(2000), VoiceMix().hear(5_000, 1000, Stage(version, 44_100, null)).toSet())
        assertTrue(VoiceMix().hear(5_000, 1000, Stage(version, 44_100, null), voice = 0.25f).all { abs(it - 4000) <= 1 })
        assertEquals(setOf(2000), VoiceMix().hear(5_000, 1000, Stage(version, 44_100, null), channels = 1).toSet())
    }

    @Test fun `turned on and off while it plays, without a jump`() {
        val mix = VoiceMix(); val stage = Stage(version, 44_100, null)
        val heard = mix.hear(100_000, 1024, null) + mix.hear(101_024, 8192, stage) + mix.hear(109_216, 8192, null) + mix.hear(117_408, 1024, null)
        assertEquals(10_000, heard.first()); assertEquals(2000, heard[9000]); assertEquals(10_000, heard.last())
        assertTrue(heard.zipWithNext().all { (a, b) -> abs(a - b) < 20 })
        assertTrue("the song itself again", mix.passes(118_432, 1024, null))
    }

    @Test fun `only the chosen parts change, and a seek into one is right at once`() {
        val cuts = Cuts(intArrayOf(44_100, 88_200, 200_000, 210_000))
        val stage = Stage(version, 44_100, cuts); val mix = VoiceMix()
        val heard = mix.hear(0, 230_000, stage)
        for ((at, value) in listOf(0 to 10_000, 44_099 to 10_000, 50_000 to 2000, 88_199 to 2000, 95_000 to 10_000, 199_999 to 10_000, 205_000 to 2000, 220_000 to 10_000)) assertEquals("$at", value, heard[at])
        assertEquals(2000, mix.hear(60_000, 10, stage).first())
        assertEquals(10_000, mix.hear(10_000, 10, stage).first())
    }

    @Test fun `past what's made so far it's the song`() {
        val heard = VoiceMix().hear(0, 30_000, Stage(Flat(10_000, 0.1f), 44_100, null))
        assertEquals(10_000, heard.last()); assertEquals(10_000, heard[20_000])
    }

    private val lyrics = Lyrics(listOf(LyricLine(1000, "a"), LyricLine(3000, "b"), LyricLine(5000, ""), LyricLine(9000, "c"), LyricLine(11_000, "d")), fits = true)

    @Test fun `picked lines last until the next one`() {
        // One sample a millisecond.
        val cuts = Cuts.of(Choice(lines = setOf(3000, 11_000)), lyrics, 1000)!!
        assertEquals(listOf(false, false, true, true, false, false, true, true), listOf(1000, 2849, 2850, 4849, 4850, 9500, 10_850, 500_000).map(cuts::at))
        val together = Cuts.of(Choice(lines = setOf(1000, 3000)), lyrics, 1000)!!
        assertTrue((850..4849).all(together::at))
        val moved = Cuts.of(Choice(lines = setOf(3000)), lyrics.copy(shiftMs = 500), 1000)!!
        assertTrue(moved.at(2350)); assertFalse(moved.at(4400))
    }

    @Test fun `everything, nothing, and parts marked by hand`() {
        assertNull(Cuts.of(Choice(), lyrics, 1000))
        assertNull(Cuts.of(Choice(), null, 1000))
        assertFalse(Cuts.of(Choice(lines = emptySet()), lyrics, 1000)!!.at(3500))
        // The lines' times say nothing about a song they don't fit.
        assertNull(Cuts.of(Choice(lines = setOf(3000)), lyrics.copy(fits = false), 1000))
        val parts = Cuts.of(Choice(parts = listOf(4000L..5000L, 1000L..2000L, 1500L..2500L)), null, 1000)!!
        assertEquals(listOf(false, true, true, false, true, false), listOf(999, 1000, 2400, 2500, 4500, 5000).map(parts::at))
    }
}

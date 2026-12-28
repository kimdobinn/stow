package dev.stow.music.karaoke

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class SeparatorTest {
    /** Two tones that differ between the channels, low enough for every model to see. */
    private class Tones(override val frames: Int) : Sound {
        fun left(i: Int) = if (i in 0 until frames) (0.4 * sin(2 * PI * 440 * i / 44100)).toFloat() else 0f
        fun right(i: Int) = if (i in 0 until frames) (0.3 * sin(2 * PI * 1234 * i / 44100 + 1)).toFloat() else 0f
        override fun read(at: Int, left: FloatArray, right: FloatArray) {
            for (i in left.indices) { left[i] = left(at + i); right[i] = right(at + i) }
        }
    }

    /** A model that answers with what it was given. */
    private class Same(size: Int) : Net {
        override val input: FloatBuffer = Separator.buffer(size)
        override val output: FloatBuffer = Separator.buffer(size)
        var runs = 0
        override fun run() { runs++; for (i in 0 until input.capacity()) output.put(i, input.get(i)) }
        override fun close() {}
    }

    private fun check(points: Int, bins: Int, frames: Int) {
        val separator = Separator(points, bins, 1f)
        val song = Tones(frames)
        val net = Same(separator.size)
        var at = 0; var worst = 0f
        separator.separate(song, net) { left, right, count ->
            for (i in 0 until count) {
                // The song's hard start and end have rumble, which is left out on purpose.
                if (at + i in 4000 until frames - 4000) {
                    worst = maxOf(worst, abs(left[i] - song.left(at + i)), abs(right[i] - song.right(at + i)))
                }
            }
            at += count
            true
        }
        assertEquals("every sample once", frames, at)
        assertEquals(separator.pieces(frames), net.runs)
        assertTrue("off by $worst ($points points, $frames frames)", worst < 0.002f)
    }

    @Test fun `a model that changes nothing gives the song back, over the joins too`() {
        for (frames in listOf(10_000, 254_976, 254_977, 700_000)) check(6144, 2048, frames)
        check(5120, 2048, 600_000)
        check(6144, 3072, 600_000)
    }

    @Test fun `stops when told to`() {
        val separator = Separator(6144, 2048, 1f)
        val net = Same(separator.size)
        separator.separate(Tones(2_000_000), net) { _, _, _ -> false }
        assertEquals(1, net.runs)
    }
}

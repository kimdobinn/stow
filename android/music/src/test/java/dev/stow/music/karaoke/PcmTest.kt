package dev.stow.music.karaoke

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class PcmTest {
    private fun file() = File.createTempFile("pcm", null).apply { deleteOnExit() }

    @Test fun `what's written is read back, with silence around it`() {
        val file = file()
        PcmWriter(file).use { it.write(floatArrayOf(0.5f, -0.25f, 2f), floatArrayOf(-0.5f, 0f, -2f), 3) }
        val sound = PcmFile(file)
        assertEquals(3, sound.frames)
        val left = FloatArray(5); val right = FloatArray(5)
        sound.read(-1, left, right)
        assertEquals(listOf(0f, 0.5f, -0.25f, 32767 / 32768f, 0f), left.toList())
        assertEquals(listOf(0f, -0.5f, 0f, -1f, 0f), right.toList())
    }

    @Test fun `48 kHz sound keeps its pitch and length at 44,1`() {
        val from = file(); val to = file()
        val n = 48_000
        PcmWriter(from).use { w -> w.write(FloatArray(n) { (0.5 * sin(2 * PI * 1000 * it / 48000)).toFloat() }, FloatArray(n) { (0.5 * sin(2 * PI * 9000 * it / 48000)).toFloat() }, n) }
        Resampler.convert(PcmFile(from), 48_000, to, 44_100)
        val sound = PcmFile(to)
        assertEquals(44_100, sound.frames)
        var worst = 0.0
        for (i in 200 until 43_900) {
            worst = maxOf(worst, abs(sound.left(i) - 0.5 * sin(2 * PI * 1000 * i / 44100)), abs(sound.right(i) - 0.5 * sin(2 * PI * 9000 * i / 44100)))
        }
        assertTrue("off by $worst", worst < 0.003)
    }
}

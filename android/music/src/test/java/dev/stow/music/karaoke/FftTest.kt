package dev.stow.music.karaoke

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class FftTest {
    @Test fun `gives what the sum itself gives`() {
        for (n in listOf(2, 3, 4, 5, 8, 12, 20, 30, 45, 96, 160)) {
            val random = Random(n)
            val re = FloatArray(n) { random.nextFloat() - 0.5f }; val im = FloatArray(n) { random.nextFloat() - 0.5f }
            val a = re.copyOf(); val b = im.copyOf()
            Fft(n).transform(a, b)
            for (k in 0 until n) {
                var r = 0.0; var i = 0.0
                for (t in 0 until n) {
                    val w = -2 * PI * k * t / n
                    r += re[t] * cos(w) - im[t] * sin(w); i += re[t] * sin(w) + im[t] * cos(w)
                }
                assertEquals("$n points, $k", r, a[k].toDouble(), 1e-4)
                assertEquals("$n points, $k", i, b[k].toDouble(), 1e-4)
            }
        }
    }

    @Test fun `there and back is the same`() {
        for (n in listOf(5120, 6144)) {
            val random = Random(1)
            val re = FloatArray(n) { random.nextFloat() - 0.5f }; val im = FloatArray(n) { random.nextFloat() - 0.5f }
            val a = re.copyOf(); val b = im.copyOf()
            val fft = Fft(n)
            fft.transform(a, b); fft.transform(a, b, inverse = true)
            for (i in 0 until n) { assertEquals(re[i], a[i], 1e-5f); assertEquals(im[i], b[i], 1e-5f) }
        }
    }
}

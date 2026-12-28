package dev.stow.music.karaoke

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * A complex Fourier transform of `n` points, for any `n` made of 2s, 3s and 5s: the vocal removers
 * work on 6144 and 5120, which the usual powers-of-two ones can't do. Stockham's way: no reordering.
 * Not for two threads at once.
 */
class Fft(val n: Int) {
    private class Stage(val radix: Int, val m: Int, val stride: Int, val cos: FloatArray, val sin: FloatArray)

    private val stages: List<Stage>
    private var workRe = FloatArray(n)
    private var workIm = FloatArray(n)

    init {
        val radices = ArrayList<Int>()
        var left = n
        for (r in intArrayOf(5, 3, 4, 2)) while (left % r == 0) { radices += r; left /= r }
        require(left == 1 && n > 1) { "$n points" }
        var size = n
        var stride = 1
        stages = radices.map { r ->
            val m = size / r
            // For each p < m: the turns of the 2nd to the last of the r values.
            val c = FloatArray(m * r); val s = FloatArray(m * r)
            for (p in 0 until m) for (k in 0 until r) {
                val angle = -2 * PI * p * k / size
                c[p * r + k] = cos(angle).toFloat(); s[p * r + k] = sin(angle).toFloat()
            }
            Stage(r, m, stride, c, s).also { size = m; stride *= r }
        }
    }

    /** In place. The way back (`inverse`) is divided by n, so there and back gives the same. */
    fun transform(re: FloatArray, im: FloatArray, inverse: Boolean = false) {
        // Swapping the two parts, before and after, turns one direction into the other.
        var ar = if (inverse) im else re
        var ai = if (inverse) re else im
        val firstRe = ar; val firstIm = ai
        var br = workRe; var bi = workIm
        for (stage in stages) {
            when (stage.radix) {
                4 -> four(stage, ar, ai, br, bi)
                2 -> two(stage, ar, ai, br, bi)
                else -> odd(stage, ar, ai, br, bi)
            }
            val r = ar; val i = ai
            ar = br; ai = bi; br = r; bi = i
        }
        if (ar !== firstRe) { ar.copyInto(firstRe, 0, 0, n); ai.copyInto(firstIm, 0, 0, n) }
        if (inverse) {
            val scale = 1f / n
            for (i in 0 until n) { re[i] *= scale; im[i] *= scale }
        }
    }

    private fun two(t: Stage, ar: FloatArray, ai: FloatArray, br: FloatArray, bi: FloatArray) {
        val s = t.stride; val half = t.m * s
        for (p in 0 until t.m) {
            val c = t.cos[p * 2 + 1]; val d = t.sin[p * 2 + 1]
            val from = p * s; val to = 2 * p * s
            for (q in 0 until s) {
                val xr = ar[from + q]; val xi = ai[from + q]
                val yr = ar[from + half + q]; val yi = ai[from + half + q]
                br[to + q] = xr + yr; bi[to + q] = xi + yi
                val er = xr - yr; val ei = xi - yi
                br[to + s + q] = er * c - ei * d; bi[to + s + q] = er * d + ei * c
            }
        }
    }

    private fun four(t: Stage, ar: FloatArray, ai: FloatArray, br: FloatArray, bi: FloatArray) {
        val s = t.stride; val part = t.m * s
        for (p in 0 until t.m) {
            val c1 = t.cos[p * 4 + 1]; val d1 = t.sin[p * 4 + 1]
            val c2 = t.cos[p * 4 + 2]; val d2 = t.sin[p * 4 + 2]
            val c3 = t.cos[p * 4 + 3]; val d3 = t.sin[p * 4 + 3]
            val from = p * s; val to = 4 * p * s
            for (q in 0 until s) {
                val i0 = from + q; val i1 = i0 + part; val i2 = i1 + part; val i3 = i2 + part
                val sumR = ar[i0] + ar[i2]; val sumI = ai[i0] + ai[i2]
                val difR = ar[i0] - ar[i2]; val difI = ai[i0] - ai[i2]
                val sum2R = ar[i1] + ar[i3]; val sum2I = ai[i1] + ai[i3]
                // The other difference, turned a quarter: times -i.
                val turnR = ai[i1] - ai[i3]; val turnI = ar[i3] - ar[i1]
                val o = to + q
                br[o] = sumR + sum2R; bi[o] = sumI + sum2I
                val aR = difR + turnR; val aI = difI + turnI
                br[o + s] = aR * c1 - aI * d1; bi[o + s] = aR * d1 + aI * c1
                val bR = sumR - sum2R; val bI = sumI - sum2I
                br[o + 2 * s] = bR * c2 - bI * d2; bi[o + 2 * s] = bR * d2 + bI * c2
                val cR = difR - turnR; val cI = difI - turnI
                br[o + 3 * s] = cR * c3 - cI * d3; bi[o + 3 * s] = cR * d3 + cI * c3
            }
        }
    }

    /** 3 and 5, as the sum itself: it's one stage of several. */
    private fun odd(t: Stage, ar: FloatArray, ai: FloatArray, br: FloatArray, bi: FloatArray) {
        val r = t.radix; val s = t.stride; val part = t.m * s
        val cos = FloatArray(r) { cos(-2 * PI * it / r).toFloat() }
        val sin = FloatArray(r) { sin(-2 * PI * it / r).toFloat() }
        for (p in 0 until t.m) for (k in 0 until r) {
            val c = t.cos[p * r + k]; val d = t.sin[p * r + k]
            val to = (r * p + k) * s
            for (q in 0 until s) {
                var sumR = 0f; var sumI = 0f
                for (j in 0 until r) {
                    val at = p * s + q + j * part; val turn = j * k % r
                    sumR += ar[at] * cos[turn] - ai[at] * sin[turn]
                    sumI += ar[at] * sin[turn] + ai[at] * cos[turn]
                }
                br[to + q] = sumR * c - sumI * d; bi[to + q] = sumR * d + sumI * c
            }
        }
    }
}

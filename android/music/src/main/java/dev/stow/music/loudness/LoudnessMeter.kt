package dev.stow.music.loudness

import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.tan

/**
 * How loud a song is as a listener hears it, in LUFS (ITU-R BS.1770, what YouTube and Spotify go by):
 * the sound filtered to the ear's taste, in blocks of 0.4 s, quiet passages left out.
 */
class LoudnessMeter(private val sampleRate: Int, private val channels: Int) {
    /** One filter's memory for one channel. */
    private class Biquad(private val b0: Double, private val b1: Double, private val b2: Double, private val a1: Double, private val a2: Double) {
        private var x1 = 0.0; private var x2 = 0.0; private var y1 = 0.0; private var y2 = 0.0
        fun next(x: Double): Double {
            val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = x; y2 = y1; y1 = y
            return y
        }
    }

    /** The head's shape lifts the highs. */
    private fun shelf(): Biquad {
        val k = tan(PI * 1681.974450955533 / sampleRate)
        val q = 0.7071752369554196
        val vh = 10.0.pow(3.999843853973347 / 20)
        val vb = vh.pow(0.4996667741545416)
        val a0 = 1 + k / q + k * k
        return Biquad((vh + vb * k / q + k * k) / a0, 2 * (k * k - vh) / a0, (vh - vb * k / q + k * k) / a0, 2 * (k * k - 1) / a0, (1 - k / q + k * k) / a0)
    }

    /** Deep bass counts for less. */
    private fun highPass(): Biquad {
        val k = tan(PI * 38.13547087602444 / sampleRate)
        val q = 0.5003270373238773
        val a0 = 1 + k / q + k * k
        return Biquad(1.0, -2.0, 1.0, 2 * (k * k - 1) / a0, (1 - k / q + k * k) / a0)
    }

    private val shelves = List(channels) { shelf() }
    private val passes = List(channels) { highPass() }
    /** A block is four of these; the next one starts a quarter later. */
    private val quarter = sampleRate / 10
    private val last = DoubleArray(4)
    private var quarters = 0
    private var sum = 0.0
    private var frames = 0
    private val blocks = ArrayList<Double>()

    val seconds: Int get() = quarters / 10

    /** One moment's sample of each channel, -1 to 1, in turn. */
    fun add(channel: Int, sample: Double) {
        val y = passes[channel].next(shelves[channel].next(sample))
        sum += y * y
        if (channel < channels - 1 || ++frames < quarter) return
        last[quarters++ % 4] = sum / quarter
        sum = 0.0
        frames = 0
        if (quarters >= 4) blocks += last.sum() / 4
    }

    /** Null when there was only silence. */
    fun loudness(): Double? {
        val heard = blocks.filter { lufs(it) > -70 }
        if (heard.isEmpty()) return null
        val gate = lufs(heard.average()) - 10
        return lufs(heard.filter { lufs(it) > gate }.average())
    }

    private fun lufs(power: Double) = -0.691 + 10 * log10(power)
}

package dev.stow.music.karaoke

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.cos

/** The song's sound as it's read and written: 44.1 kHz, two channels. */
interface Sound {
    val frames: Int
    /** Fills `left` and `right` from `at`; what's before the start or after the end is silence. */
    fun read(at: Int, left: FloatArray, right: FloatArray)
}

/** Runs a model: reads [input], fills [output]. */
interface Net : AutoCloseable {
    val input: FloatBuffer
    val output: FloatBuffer
    fun run()
}

/**
 * Takes the voice out of a song, a piece of about six seconds at a time (pure, so it's tested).
 *
 * A piece becomes a picture of its frequencies over time (256 steps of 1024 samples), the model
 * answers with the same kind of picture of only the music, and that becomes sound
 * again. A piece's edges come out badly, as the model can't hear what's before and after: they're
 * thrown away, and the rest fades into the next piece's over [FADE] samples.
 */
class Separator(private val points: Int = Remover.POINTS, private val bins: Int = Remover.BINS, private val gain: Float = Remover.GAIN) {
    private val edge = points / 2
    /** What's kept of a piece. */
    private val kept = PIECE - 2 * edge
    private val step = kept - FADE
    private val fft = Fft(points)
    private val window = FloatArray(points) { (0.5 - 0.5 * cos(2 * PI * it / points)).toFloat() }
    /** What the windows laid over each other add up to. */
    private val weight = FloatArray(PIECE + points).also { sum ->
        for (t in 0 until TIMES) for (i in 0 until points) sum[t * HOP + i] += window[i] * window[i]
    }
    val size = CHANNELS * bins * TIMES

    fun pieces(frames: Int): Int = if (frames <= kept) 1 else 1 + (frames - kept + step - 1) / step

    /**
     * `write` gets the song without its voice from start to end, in parts that follow each other; `false`
     * from it stops. The arrays are used again for the next part.
     */
    fun separate(sound: Sound, net: Net, write: (left: FloatArray, right: FloatArray, count: Int) -> Boolean) {
        val frames = sound.frames
        val left = FloatArray(PIECE); val right = FloatArray(PIECE)
        val fadeL = FloatArray(FADE); val fadeR = FloatArray(FADE)
        val outL = FloatArray(PIECE + points); val outR = FloatArray(PIECE + points)
        val count = pieces(frames)
        for (piece in 0 until count) {
            val from = piece * step
            sound.read(from - edge, left, right)
            toPicture(left, right, net.input)
            net.run()
            toSound(net.output, outL, outR)
            // Past the padding (half a transform) and the edge: the part that's kept.
            val start = points / 2 + edge
            for (i in 0 until kept) {
                outL[i] = outL[start + i] * gain; outR[i] = outR[start + i] * gain
            }
            if (piece > 0) for (i in 0 until FADE) {
                val share = (i + 0.5f) / FADE
                outL[i] = fadeL[i] * (1 - share) + outL[i] * share
                outR[i] = fadeR[i] * (1 - share) + outR[i] * share
            }
            val last = piece == count - 1
            if (!last) { outL.copyInto(fadeL, 0, step, step + FADE); outR.copyInto(fadeR, 0, step, step + FADE) }
            if (!write(outL, outR, if (last) minOf(kept, frames - from) else step)) return
        }
    }

    private val re = FloatArray(points)
    private val im = FloatArray(points)

    /** Both channels in one transform: the left as the real part, the right as the imaginary one. */
    private fun toPicture(left: FloatArray, right: FloatArray, to: FloatBuffer) {
        val plane = bins * TIMES
        for (t in 0 until TIMES) {
            for (i in 0 until points) {
                // Half a transform before the piece and after it, mirrored.
                var at = t * HOP + i - points / 2
                if (at < 0) at = -at else if (at >= PIECE) at = 2 * (PIECE - 1) - at
                re[i] = left[at] * window[i]; im[i] = right[at] * window[i]
            }
            fft.transform(re, im)
            for (k in 0 until bins) {
                val at = k * TIMES + t
                // The lowest three are left out, as UVR does: they're rumble, and upset the model.
                if (k < 3) { to.put(at, 0f); to.put(plane + at, 0f); to.put(2 * plane + at, 0f); to.put(3 * plane + at, 0f); continue }
                val r = re[k]; val i = im[k]; val r2 = re[points - k]; val i2 = im[points - k]
                to.put(at, (r + r2) / 2); to.put(plane + at, (i - i2) / 2)
                to.put(2 * plane + at, (i + i2) / 2); to.put(3 * plane + at, (r2 - r) / 2)
            }
        }
    }

    private fun toSound(from: FloatBuffer, outL: FloatArray, outR: FloatArray) {
        val plane = bins * TIMES
        outL.fill(0f); outR.fill(0f)
        for (t in 0 until TIMES) {
            re.fill(0f); im.fill(0f)
            for (k in 0 until bins) {
                val at = k * TIMES + t
                val lr = from.get(at); val li = if (k == 0) 0f else from.get(plane + at)
                val rr = from.get(2 * plane + at); val ri = if (k == 0) 0f else from.get(3 * plane + at)
                re[k] = lr - ri; im[k] = li + rr
                if (k > 0) { re[points - k] = lr + ri; im[points - k] = rr - li }
            }
            fft.transform(re, im, inverse = true)
            val at = t * HOP
            for (i in 0 until points) { outL[at + i] += re[i] * window[i]; outR[at + i] += im[i] * window[i] }
        }
        for (i in outL.indices) { val w = maxOf(weight[i], 1e-8f); outL[i] /= w; outR[i] /= w }
    }

    companion object {
        const val RATE = 44_100
        const val CHANNELS = 4
        const val TIMES = 256
        private const val HOP = 1024
        /** A piece, in samples: 5.9 s. */
        const val PIECE = HOP * (TIMES - 1)
        const val FADE = 12_288

        fun buffer(size: Int): FloatBuffer = ByteBuffer.allocateDirect(size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    }
}

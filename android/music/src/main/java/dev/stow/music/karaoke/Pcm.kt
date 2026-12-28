package dev.stow.music.karaoke

import java.io.BufferedOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ShortBuffer
import java.nio.channels.FileChannel
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/** Plain 16-bit stereo sound in a file: 10 MB a minute, but any moment of it is there at once. */
class PcmFile(file: File) : Sound {
    private val samples: ShortBuffer = RandomAccessFile(file, "r").use {
        it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
    }
    override val frames = samples.capacity() / 2

    override fun read(at: Int, left: FloatArray, right: FloatArray) {
        for (i in left.indices) {
            val frame = at + i
            if (frame in 0 until frames) {
                left[i] = samples.get(frame * 2) / 32768f; right[i] = samples.get(frame * 2 + 1) / 32768f
            } else { left[i] = 0f; right[i] = 0f }
        }
    }

    fun left(frame: Int) = if (frame in 0 until frames) samples.get(frame * 2) / 32768f else 0f
    fun right(frame: Int) = if (frame in 0 until frames) samples.get(frame * 2 + 1) / 32768f else 0f
}

class PcmWriter(file: File) : AutoCloseable {
    private val output = BufferedOutputStream(file.outputStream(), 1 shl 16)
    private var bytes = ByteBuffer.allocate(0)

    fun write(left: FloatArray, right: FloatArray, count: Int) {
        if (bytes.capacity() < count * 4) bytes = ByteBuffer.allocate(count * 4).order(ByteOrder.LITTLE_ENDIAN)
        bytes.clear()
        for (i in 0 until count) { bytes.putShort(short(left[i])); bytes.putShort(short(right[i])) }
        output.write(bytes.array(), 0, count * 4)
    }

    /** What's written can be read from the file now. */
    fun flush() = output.flush()
    override fun close() = output.close()
    private fun short(v: Float) = (v * 32768f).coerceIn(-32768f, 32767f).toInt().toShort()
}

/** From one sample rate to another: the model works at 44.1 kHz, and some songs have 48. */
object Resampler {
    private const val REACH = 24

    fun convert(from: PcmFile, rate: Int, to: File, toRate: Int) {
        val ratio = rate / toRate.toDouble()
        // Going down, what the lower rate can't hold is filtered out.
        val cut = minOf(1.0, 1 / ratio) * 0.97
        val reach = ceil(REACH / cut).toInt()
        val frames = (from.frames * toRate.toLong() / rate).toInt()
        val left = FloatArray(4096); val right = FloatArray(4096)
        PcmWriter(to).use { writer ->
            var at = 0
            while (at < frames) {
                val count = minOf(4096, frames - at)
                for (i in 0 until count) {
                    val place = (at + i) * ratio
                    val middle = floor(place).toInt()
                    var l = 0.0; var r = 0.0
                    for (k in middle - reach + 1..middle + reach) {
                        val x = place - k
                        val share = if (abs(x) < 1e-9) cut else sin(PI * cut * x) / (PI * x)
                        val w = share * (0.5 + 0.5 * cos(PI * x / (reach + 1)))
                        l += from.left(k) * w; r += from.right(k) * w
                    }
                    left[i] = l.toFloat(); right[i] = r.toFloat()
                }
                writer.write(left, right, count)
                at += count
            }
        }
    }
}

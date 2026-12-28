package dev.stow.music.karaoke

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.inspector.MediaExtractorCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.math.sqrt

/** Songs between their files (AAC) and plain sound ([PcmFile]). */
@OptIn(UnstableApi::class)
object SongSound {
    /**
     * The sound of `file`, without its first `skip` samples; returns its sample rate. Read with the
     * player's own parts and placed by the same times, so a sample here is the same one there
     * ([KaraokeRenderer]): Android's own reader may leave out the silence the encoder put in front.
     */
    suspend fun decode(context: Context, file: File, to: File, skip: Int = 0): Int = withContext(Dispatchers.IO) {
        val extractor = MediaExtractorCompat(context)
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(Uri.fromFile(file), 0)
            val track = (0 until extractor.trackCount).firstOrNull { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/") }
                ?: throw IOException("There's no sound in this file")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            format.removeKey(MediaFormat.KEY_ENCODER_DELAY)
            format.removeKey(MediaFormat.KEY_ENCODER_PADDING)
            format.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            val decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!).also { codec = it }
            decoder.configure(format, null, null, 0)
            decoder.start()
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val info = MediaCodec.BufferInfo()
            var fed = false
            /** The next sample to write, counted from the song's start. */
            var next = skip
            var left = FloatArray(0); var right = FloatArray(0)
            PcmWriter(to).use { writer ->
                while (true) {
                    coroutineContext.ensureActive()
                    // As much in as it takes, and a wait only when there's nothing to do.
                    while (!fed) {
                        val slot = decoder.dequeueInputBuffer(0)
                        if (slot < 0) break
                        val size = extractor.readSampleData(decoder.getInputBuffer(slot)!!, 0)
                        if (size < 0) { decoder.queueInputBuffer(slot, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true }
                        else { decoder.queueInputBuffer(slot, 0, size, extractor.sampleTime, 0); extractor.advance() }
                    }
                    val slot = decoder.dequeueOutputBuffer(info, 5_000)
                    if (slot == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        rate = decoder.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = decoder.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    } else if (slot >= 0) {
                        val bytes = decoder.getOutputBuffer(slot)!!
                        bytes.position(info.offset).limit(info.offset + info.size)
                        val samples = bytes.slice().order(ByteOrder.nativeOrder()).asShortBuffer()
                        val frames = samples.remaining() / channels
                        if (frames > 0) {
                            var at = VoiceMix.frame(info.presentationTimeUs, rate)
                            // A sample more or less is only the time's rounding.
                            if (at - next in -1..1) at = next
                            // Silence for what's missing; what's before the start is left out.
                            val gap = maxOf(0, at - next); val from = maxOf(0, next - at)
                            val count = gap + maxOf(0, frames - from)
                            if (left.size < count) { left = FloatArray(count); right = FloatArray(count) }
                            left.fill(0f, 0, gap); right.fill(0f, 0, gap)
                            for (i in from until frames) {
                                left[gap + i - from] = samples.get(i * channels) / 32768f
                                right[gap + i - from] = samples.get(i * channels + if (channels > 1) 1 else 0) / 32768f
                            }
                            writer.write(left, right, count)
                            next += count
                        }
                        decoder.releaseOutputBuffer(slot, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
            }
            if (to.length() == 0L) throw IOException("There's no sound in this file")
            rate
        } finally {
            runCatching { codec?.stop() }
            codec?.release()
            extractor.release()
        }
    }

    /** To a file of about 2 MB a minute. */
    suspend fun encode(from: PcmFile, rate: Int, to: File, report: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 2)
        format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        format.setInteger(MediaFormat.KEY_BIT_RATE, 256_000)
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        var muxer: MediaMuxer? = null
        try {
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
            val out = MediaMuxer(to.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).also { muxer = it }
            val info = MediaCodec.BufferInfo()
            var track = -1
            // Some silence after the end: encoders may drop their last moments.
            val total = from.frames + 4096
            var at = 0
            var fed = false
            while (true) {
                coroutineContext.ensureActive()
                while (!fed) {
                    val slot = encoder.dequeueInputBuffer(0)
                    if (slot < 0) break
                    val samples = encoder.getInputBuffer(slot)!!.order(ByteOrder.nativeOrder()).asShortBuffer()
                    val count = minOf(samples.remaining() / 2, total - at)
                    for (i in 0 until count) { samples.put((from.left(at + i) * 32768f).toInt().toShort()); samples.put((from.right(at + i) * 32768f).toInt().toShort()) }
                    fed = at + count >= total
                    encoder.queueInputBuffer(slot, 0, count * 4, at * 1_000_000L / rate, if (fed) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                    at += count
                    report(at.toFloat() / total)
                }
                val slot = encoder.dequeueOutputBuffer(info, 5_000)
                if (slot == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { track = out.addTrack(encoder.outputFormat); out.start() }
                else if (slot >= 0) {
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) out.writeSampleData(track, encoder.getOutputBuffer(slot)!!, info)
                    encoder.releaseOutputBuffer(slot, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
            out.stop()
        } finally {
            runCatching { encoder.stop() }
            encoder.release()
            runCatching { muxer?.release() }
        }
    }

    private const val WINDOW = 16_384
    private const val FURTHEST = 6_000

    /**
     * How many samples later than in `right` everything is in `coded`: encoders put some silence in
     * front, and how much depends on the phone. Found by laying the loudest moment over the other.
     * Null when they aren't the same sound.
     */
    fun lag(right: Sound, coded: Sound): Int? {
        fun mono(sound: Sound, at: Int, size: Int): FloatArray {
            val l = FloatArray(size); val r = FloatArray(size)
            sound.read(at, l, r)
            for (i in l.indices) l[i] += r[i]
            return l
        }
        fun power(a: FloatArray, from: Int = 0) = (from until from + minOf(WINDOW, a.size - from)).sumOf { a[it].toDouble() * a[it] }
        val places = (1..8).map { ((right.frames - WINDOW).toLong() * it / 9).toInt().coerceAtLeast(0) }
        val at = places.maxBy { power(mono(right, it, WINDOW)) }
        val a = mono(right, at, WINDOW)
        val mine = power(a)
        // Silence all through: it fits anywhere.
        if (mine < WINDOW * 1e-8) return 0
        val b = mono(coded, at, WINDOW + FURTHEST)
        var best = 0; var most = 0.0
        for (lag in 0 until FURTHEST) {
            var sum = 0.0
            for (i in 0 until WINDOW) sum += a[i] * b[lag + i]
            if (sum > most) { most = sum; best = lag }
        }
        return best.takeIf { most / sqrt(mine * maxOf(power(b, best), 1e-12)) > 0.9 }
    }
}

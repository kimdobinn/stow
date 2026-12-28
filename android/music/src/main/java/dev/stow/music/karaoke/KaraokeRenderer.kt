package dev.stow.music.karaoke

import android.content.Context
import android.media.AudioFormat
import android.media.MediaFormat
import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.MediaSource
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Plays songs as usual, and mixes the karaoke version in where one is wanted ([VoiceMix]). It's done
 * here, between the decoder and the speaker, as this is where each sample's exact place in its song
 * is known: the two have to lie on each other to the sample, or they'd sound hollow together.
 */
@OptIn(UnstableApi::class)
class KaraokeRenderer(context: Context, selector: MediaCodecSelector, fallback: Boolean, handler: Handler?, listener: AudioRendererEventListener?,
                      sink: AudioSink, private val karaoke: Karaoke) : MediaCodecAudioRenderer(context, selector, fallback, handler, listener, sink) {
    /** Which song each stream is, by where the stream begins on the player's clock. */
    private val songs = LinkedHashMap<Long, String>()
    private val mix = VoiceMix()
    private var rate = 0
    private var channels = 0
    private var readable = false
    /** The decoder's part now being played: the player may take it in several goes, and it's mixed once. */
    private var part = -1
    private var partUs = 0L
    private var mixed: ByteBuffer? = null
    /** Used in turns: the player may still hold the last one. */
    private val buffers = Array<ByteBuffer>(2) { ByteBuffer.allocateDirect(0) }
    private var turn = 0

    override fun onStreamChanged(formats: Array<Format>, startPositionUs: Long, offsetUs: Long, mediaPeriodId: MediaSource.MediaPeriodId) {
        super.onStreamChanged(formats, startPositionUs, offsetUs, mediaPeriodId)
        val timeline = timeline
        val at = timeline.getIndexOfPeriod(mediaPeriodId.periodUid)
        songs.remove(offsetUs)
        if (at >= 0) songs[offsetUs] = timeline.getWindow(timeline.getPeriod(at, Timeline.Period()).windowIndex, Timeline.Window()).mediaItem.mediaId
        while (songs.size > 4) songs.remove(songs.keys.first())
    }

    override fun onOutputFormatChanged(format: Format, mediaFormat: MediaFormat?) {
        super.onOutputFormatChanged(format, mediaFormat)
        rate = mediaFormat?.getInteger(MediaFormat.KEY_SAMPLE_RATE) ?: 0
        channels = mediaFormat?.getInteger(MediaFormat.KEY_CHANNEL_COUNT) ?: 0
        readable = rate > 0 && channels > 0 && mediaFormat?.getInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT) == AudioFormat.ENCODING_PCM_16BIT
    }

    override fun onPositionReset(positionUs: Long, joining: Boolean, sampleStreamIsResetToKeyFrame: Boolean) {
        part = -1
        super.onPositionReset(positionUs, joining, sampleStreamIsResetToKeyFrame)
    }

    override fun onDisabled() {
        part = -1
        super.onDisabled()
    }

    override fun processOutputBuffer(positionUs: Long, elapsedRealtimeUs: Long, codec: MediaCodecAdapter?, buffer: ByteBuffer?, bufferIndex: Int, bufferFlags: Int, sampleCount: Int,
                                     bufferPresentationTimeUs: Long, isDecodeOnlyBuffer: Boolean, isLastBuffer: Boolean, format: Format): Boolean {
        if (codec == null || buffer == null || isDecodeOnlyBuffer || !readable)
            return super.processOutputBuffer(positionUs, elapsedRealtimeUs, codec, buffer, bufferIndex, bufferFlags, sampleCount, bufferPresentationTimeUs, isDecodeOnlyBuffer, isLastBuffer, format)
        if (part != bufferIndex || partUs != bufferPresentationTimeUs) {
            part = bufferIndex
            partUs = bufferPresentationTimeUs
            mixed = mixed(buffer, bufferPresentationTimeUs - outputStreamOffsetUs)
        }
        val done = super.processOutputBuffer(positionUs, elapsedRealtimeUs, codec, mixed ?: buffer, bufferIndex, bufferFlags, sampleCount, bufferPresentationTimeUs, false, isLastBuffer, format)
        if (done) part = -1
        return done
    }

    /** Null when the song goes on as it is. */
    private fun mixed(song: ByteBuffer, us: Long): ByteBuffer? {
        val stage = songs[outputStreamOffsetUs]?.let(karaoke::stage)?.takeIf { it.rate == rate }
        val frame = VoiceMix.frame(us, rate)
        if (mix.passes(frame, song.remaining() / 2 / channels, stage)) return null
        turn = 1 - turn
        if (buffers[turn].capacity() < song.remaining()) buffers[turn] = ByteBuffer.allocateDirect(song.remaining()).order(ByteOrder.nativeOrder())
        val out = buffers[turn]
        out.clear().limit(song.remaining())
        mix.mix(song.duplicate().order(ByteOrder.nativeOrder()).asShortBuffer(), out.asShortBuffer(), channels, frame, stage, karaoke.voice)
        return out
    }
}

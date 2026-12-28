package dev.stow.music.loudness

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import dev.stow.music.library.MusicPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.pow

/**
 * How much louder than YouTube's own level (-14 LUFS) each song is, to turn it down by that. YouTube
 * says so along with the song's link; a song without it is measured as it plays, for the next time.
 * As on YouTube, quiet songs aren't turned up: that would distort their loud moments.
 */
class Loudness(context: Context, private val prefs: MusicPrefs) {
    private val store = context.getSharedPreferences("loudness", Context.MODE_PRIVATE)
    private val _reports = MutableStateFlow(0)
    /** Counts what YouTube said: it may be about the song about to play. */
    val reports: StateFlow<Int> = _reports.asStateFlow()

    fun reported(id: String, db: Double) {
        store.edit().putFloat(id, db.toFloat()).remove(MEASURED + id).apply()
        _reports.value++
    }

    /** Not used until the song starts again: its volume doesn't change under the listener. */
    fun measured(id: String, lufs: Double) = store.edit().putFloat(MEASURED + id, (lufs - TARGET).toFloat()).apply()

    fun isReported(id: String) = store.contains(id)

    fun volume(id: String?): Float {
        if (id == null || !prefs.evenLoudness.value) return 1f
        return volumeFor(if (store.contains(id)) store.getFloat(id, 0f) else if (store.contains(MEASURED + id)) store.getFloat(MEASURED + id, 0f) else ASSUMED)
    }

    companion object {
        const val TARGET = -14.0
        private const val MEASURED = "measured:"
        /** Most songs are mastered about this much louder: one not measured yet doesn't stand out. */
        private const val ASSUMED = 3f
        fun volumeFor(db: Float): Float = 10f.pow(-db / 20).coerceIn(0.1f, 1f)
    }
}

/** Listens in on the player's sound (on its thread) and measures songs whose loudness isn't known. */
@OptIn(UnstableApi::class)
class LoudnessTap(private val loudness: Loudness, /** What's heard isn't the song itself (karaoke). */ private val altered: () -> Boolean) : TeeAudioProcessor.AudioBufferSink {
    /** The song playing. The sound here is up to a second ahead of it, which changes nothing that matters. */
    @Volatile var song: String? = null
    private var measuring: String? = null
    private var meter: LoudnessMeter? = null
    private var rate = 0
    private var channels = 0
    private var readable = false
    private var saved = 0

    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
        // Also after a seek: the measuring goes on.
        if (sampleRateHz != rate || channelCount != channels) measuring = null
        rate = sampleRateHz
        channels = channelCount
        readable = encoding == C.ENCODING_PCM_16BIT && channelCount in 1..2 && sampleRateHz > 0
    }

    override fun handleBuffer(buffer: ByteBuffer) {
        val id = song
        if (!readable || id == null) return
        if (altered()) { measuring = null; return }
        if (id != measuring) {
            measuring = id
            saved = 0
            meter = if (loudness.isReported(id)) null else LoudnessMeter(rate, channels)
        }
        val meter = meter ?: return
        val samples = buffer.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        while (samples.remaining() >= channels) for (channel in 0 until channels) meter.add(channel, samples.get() / 32768.0)
        // Good enough from here on, and better the more of it was heard.
        if (meter.seconds >= saved + STEP_SECONDS) {
            saved = meter.seconds
            meter.loudness()?.let { loudness.measured(id, it) }
        }
    }

    private companion object { const val STEP_SECONDS = 30 }
}

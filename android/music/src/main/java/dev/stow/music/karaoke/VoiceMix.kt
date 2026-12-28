package dev.stow.music.karaoke

import dev.stow.music.lyrics.Lyrics
import java.nio.ShortBuffer
import kotlin.math.roundToLong

/** Where in a song its voice is taken out: from–until pairs of samples, in order and apart. Null is the whole song. */
class Cuts(private val edges: IntArray) {
    /** The pair `frame` is in or before. */
    fun pair(frame: Int, from: Int = 0): Int { var i = from; while (i * 2 < edges.size && edges[i * 2 + 1] <= frame) i++; return i }
    fun covers(pair: Int, frame: Int) = pair * 2 < edges.size && edges[pair * 2] <= frame

    companion object {
        /** The voice changes a little before a line's time: singers breathe in, and the times are rarely exact. */
        const val EARLY_MS = 150L

        /** For the listener's `choice`: by lines when the lyrics follow the song, else by the parts marked by hand. */
        fun of(choice: Choice, lyrics: Lyrics?, rate: Int): Cuts? {
            val spans = if (lyrics?.follows == true) lines(choice.lines ?: return null, lyrics) else choice.parts ?: return null
            val joined = ArrayList<LongRange>()
            for (span in spans.sortedBy { it.first }) {
                val last = joined.lastOrNull()
                if (last != null && span.first <= last.last) joined[joined.lastIndex] = last.first..maxOf(last.last, span.last) else joined += span
            }
            fun frame(ms: Long) = (ms * rate / 1000).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            return Cuts(joined.flatMap { listOf(frame(it.first), frame(it.last)) }.toIntArray())
        }

        /** Each line lasts until the next one (or the empty one that says it's over). */
        private fun lines(picked: Set<Long>, lyrics: Lyrics): List<LongRange> = lyrics.lines.indices.filter { lyrics.lines[it].ms in picked }.map { i ->
            val from = (lyrics.position(i)!! - EARLY_MS).coerceAtLeast(0)
            val next = (i + 1..lyrics.lines.lastIndex).firstOrNull { lyrics.lines[it].ms != lyrics.lines[i].ms }
            from..(next?.let { (lyrics.position(it)!! - EARLY_MS).coerceAtLeast(from) } ?: (Int.MAX_VALUE / 1000L))
        }
    }
}

/** A song's sound without its voice, ready to be mixed in while the song plays. */
class Stage(val sound: Sound, val rate: Int, val cuts: Cuts?)

/**
 * Lays a song's karaoke version over the song as it plays: where the voice is out, the version is
 * heard, with as much of the song in it as the listener wants of the voice; everywhere else the song
 * itself, untouched. It glides from one to the other, so there's no click. For one thread.
 */
class VoiceMix {
    /** How much of the song is in what's heard: 1 is the song itself. */
    private var level = 1f
    private var next = -1
    /** Turned off, its sound is still needed to glide away from. */
    private var last: Stage? = null
    private var left = FloatArray(0)
    private var right = FloatArray(0)

    /** Whether these samples can be played as they are: there's nothing to mix in. */
    fun passes(frame: Int, count: Int, stage: Stage?): Boolean = (stage == null && level == 1f).also { if (it) { next = frame + count; last = null } }

    /** The song from `frame` on, `from` (`channels` samples a frame), into `to`. */
    fun mix(from: ShortBuffer, to: ShortBuffer, channels: Int, frame: Int, stage: Stage?, voice: Float) {
        val count = from.remaining() / channels
        if (left.size != count) { left = FloatArray(count); right = FloatArray(count) }
        val length = stage?.sound?.frames ?: 0
        // Somewhere else in the song, or another one: there's nothing to glide from.
        val jumped = frame - next !in -2..2
        val sound = (stage ?: last.takeUnless { jumped })?.sound
        if (sound != null) sound.read(frame, left, right) else { left.fill(0f); right.fill(0f) }
        fun goal(at: Int, pair: Int) = if (at < length && (stage?.cuts == null || stage.cuts.covers(pair, at))) voice else 1f
        var pair = stage?.cuts?.pair(frame) ?: 0
        if (jumped) level = goal(frame, pair)
        val step = 1f / ((stage?.rate ?: 44_100) * GLIDE_SECONDS)
        for (i in 0 until count) {
            pair = stage?.cuts?.pair(frame + i, pair) ?: 0
            val goal = goal(frame + i, pair)
            level = if (level < goal) minOf(goal, level + step) else maxOf(goal, level - step)
            for (channel in 0 until channels) {
                val song = from.get()
                if (level == 1f || channel > 1) { to.put(song); continue }
                val without = if (channels == 1) (left[i] + right[i]) / 2 else if (channel == 0) left[i] else right[i]
                to.put((song * level + without * 32768f * (1 - level)).coerceIn(-32768f, 32767f).toInt().toShort())
            }
        }
        next = frame + count
        if (stage != null) last = stage
    }

    companion object {
        private const val GLIDE_SECONDS = 0.08f
        /** The sample at a time in the song. */
        fun frame(us: Long, rate: Int): Int = (us * rate / 1e6).roundToLong().toInt()
    }
}

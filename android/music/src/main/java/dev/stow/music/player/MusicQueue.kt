package dev.stow.music.player

import kotlin.random.Random

/**
 * The play order: `ids` as it plays (each song once), and the order it had before it was shuffled, to
 * go back to. Shuffling moves the songs themselves, so the list on screen is the order they play in.
 */
data class MusicQueue(val ids: List<String> = emptyList(), val original: List<String> = ids, val shuffled: Boolean = false) {
    /** `current` keeps playing, first; everything else after it, at random. */
    fun shuffle(current: String?, random: Random = Random): MusicQueue {
        val rest = (ids - setOfNotNull(current)).shuffled(random)
        return copy(ids = listOfNotNull(current?.takeIf { it in ids }) + rest, original = if (shuffled) original else ids, shuffled = true)
    }

    fun unshuffle(): MusicQueue = copy(ids = original.filter { it in ids } + ids.filter { it !in original }, shuffled = false).let { it.copy(original = it.ids) }

    /** Straight after `current`, in their order; ones already in the queue move there. */
    fun playNext(current: String?, new: List<String>): MusicQueue {
        val add = new.distinct() - setOfNotNull(current)
        fun put(list: List<String>): List<String> = (list - add.toSet()).let { rest -> val at = rest.indexOf(current) + 1; rest.take(at) + add + rest.drop(at) }
        return copy(ids = put(ids), original = put(original))
    }

    /** At the end; ones already in the queue stay where they are. */
    fun append(new: List<String>): MusicQueue {
        val add = new.distinct().filter { it !in ids }
        return copy(ids = ids + add, original = original + add)
    }

    fun only(keep: (String) -> Boolean) = copy(ids = ids.filter(keep), original = original.filter(keep))

    fun remove(id: String) = copy(ids = ids - id, original = original - id)

    fun move(from: Int, to: Int): MusicQueue {
        if (from !in ids.indices || to !in ids.indices) return this
        val moved = ids.toMutableList().apply { add(to, removeAt(from)) }
        return copy(ids = moved, original = if (shuffled) original else moved)
    }

    companion object {
        fun of(ids: List<String>) = MusicQueue(ids.distinct())

        /**
         * What to do to the player's list (`have`) to make it `want` without touching the song playing
         * (`current`, in both): the songs to put before and after it.
         */
        fun around(want: List<String>, current: String): Pair<List<String>, List<String>> =
            want.indexOf(current).let { at -> want.take(at.coerceAtLeast(0)) to want.drop(at + 1) }
    }
}

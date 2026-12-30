package dev.stow.music.library

import dev.stow.music.youtube.Artists
import kotlin.math.exp
import kotlin.random.Random

/**
 * Quick picks, as YouTube Music has them, from what's played on this phone: YouTube's mixes for a few
 * of your songs, taken in turns, with some of your own among them. Pure, so it's tested.
 */
object QuickPicks {
    const val COUNT = 24
    const val SEEDS = 5
    private const val DAY_MS = 86_400_000.0
    /** Longer is a compilation or a concert, shorter a jingle. */
    val LENGTH_MS = 60_000L..12 * 60_000L

    /** How much a song says about what you like now: plays and a like, fading over about a month; skips count against it. */
    fun weight(state: LibraryState, id: String, now: Long): Double {
        val stat = state.stats[id] ?: PlayStat()
        val age = if (stat.lastPlayed > 0) (now - stat.lastPlayed).coerceAtLeast(0) / DAY_MS else 60.0
        val liked = if (id in state.liked) 2.0 else 0.0
        val saved = if (state.lists.any { id in it.songIds } || id in state.downloads) 0.7 else 0.0
        return (stat.plays * exp(-age / 30) + liked + saved - stat.skips * 0.7).coerceAtLeast(0.0)
    }

    /** The songs to ask YouTube for mixes of: likelier the more you like them, and not two of one artist. */
    fun seeds(state: LibraryState, now: Long, random: Random, count: Int = SEEDS): List<Song> {
        val pool = state.songs.values.mapNotNull { song -> weight(state, song.id, now).takeIf { it > 0 }?.let { song to it } }
            .sortedByDescending { it.second }.take(40).toMutableList()
        val picked = ArrayList<Song>()
        while (picked.size < count && pool.isNotEmpty()) {
            var at = random.nextDouble() * pool.sumOf { it.second }
            val chosen = pool.firstOrNull { at -= it.second; at <= 0 } ?: pool.last()
            picked += chosen.first
            pool.removeAll { it.first.id == chosen.first.id || same(it.first.artist, chosen.first.artist) }
        }
        return picked
    }

    fun mix(state: LibraryState, mixes: List<List<Song>>, now: Long, random: Random, count: Int = COUNT): List<Song> {
        val picked = LinkedHashMap<String, Song>()
        val perArtist = HashMap<String, Int>()
        fun take(song: Song, most: Int): Boolean {
            val artist = key(song.artist)
            if (song.id in picked || song.durationMs !in LENGTH_MS || (perArtist[artist] ?: 0) >= most) return false
            val stat = state.stats[song.id]
            if (stat != null && stat.skips > stat.plays + 1) return false
            // The same song from another channel.
            if (picked.values.any { oneSong(it, song) }) return false
            picked[song.id] = song
            perArtist[artist] = (perArtist[artist] ?: 0) + 1
            return true
        }
        val own = state.songs.values.filter { weight(state, it.id, now) > 1.5 }.shuffled(random).iterator()
        // The first few of a mix are nearest to its song; a little further in, it's more of a find.
        val turns = mixes.map { mix -> (mix.take(12).shuffled(random) + mix.drop(12)).iterator() }.filter { it.hasNext() }.toMutableList()
        while (picked.size < count && turns.isNotEmpty()) {
            if (picked.size % 5 == 4 && own.hasNext()) take(own.next(), 2)
            for (turn in turns.toList()) {
                while (turn.hasNext()) if (take(turn.next(), 2)) break
                if (!turn.hasNext()) turns.remove(turn)
                if (picked.size >= count) break
            }
        }
        return picked.values.toList()
    }

    /**
     * `picks` with songs of your favorite artists among them: two of every five, the artists in turns. `theirs`: songs of each.
     */
    fun favor(state: LibraryState, picks: List<Song>, theirs: List<List<Song>>, random: Random, count: Int = COUNT): List<Song> {
        val mixed = LinkedHashMap<String, Song>()
        fun take(song: Song): Boolean {
            val stat = state.stats[song.id]
            if (song.id in mixed || song.durationMs !in LENGTH_MS || (stat != null && stat.skips > stat.plays + 1)) return false
            if (mixed.values.any { oneSong(it, song) }) return false
            mixed[song.id] = song
            return true
        }
        val turns = ArrayDeque(theirs.shuffled(random).map { it.shuffled(random).iterator() to intArrayOf(0) })
        fun takeTheirs(): Boolean {
            while (turns.isNotEmpty()) {
                val (songs, taken) = turns.removeFirst()
                while (songs.hasNext()) if (take(songs.next())) {
                    if (++taken[0] < MOST_OF_ONE) turns.addLast(songs to taken)
                    return true
                }
            }
            return false
        }
        val rest = picks.iterator()
        while (mixed.size < count) {
            if (mixed.size % 5 % 2 == 1 && takeTheirs()) continue
            if (rest.hasNext()) take(rest.next()) else if (!takeTheirs()) break
        }
        return mixed.values.toList()
    }
    /** Of one favorite artist: with a single one, picks are still not all theirs. */
    private const val MOST_OF_ONE = 6

    /** "Supernatural" by "NewJeans" and by "NewJeans (뉴진스)" are one: its video and its sound. */
    private fun oneSong(a: Song, b: Song) = key(a.title) == key(b.title) && (same(a.artist, b.artist) || Artists.credits(a.artist, b.artist))
    private fun key(text: String) = text.lowercase().filter { it.isLetterOrDigit() }
    private fun same(a: String, b: String): Boolean = key(a).let { x -> val y = key(b); x.isNotEmpty() && x == y }
}

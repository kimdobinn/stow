package dev.stow.music.karaoke

import dev.stow.music.ui.joined
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class KaraokeTest {
    private class Samples(private val all: FloatArray) : Sound {
        override val frames = all.size
        override fun read(at: Int, left: FloatArray, right: FloatArray) { for (i in left.indices) { left[i] = all.getOrElse(at + i) { 0f }; right[i] = left[i] / 2 } }
    }

    @Test fun `finds how late the saved sound is`() {
        val random = Random(3)
        val noise = FloatArray(200_000) { (random.nextFloat() - 0.5f) * (if (it in 90_000..140_000) 0.8f else 0.1f) }
        for (late in listOf(0, 1, 1024, 2112, 5000)) assertEquals(late, SongSound.lag(Samples(noise), Samples(FloatArray(late) + noise.map { it * 0.98f + (random.nextFloat() - 0.5f) * 0.05f })))
        assertNull("another sound", SongSound.lag(Samples(noise), Samples(FloatArray(200_000) { random.nextFloat() - 0.5f })))
        assertEquals("silence", 0, SongSound.lag(Samples(FloatArray(50_000)), Samples(FloatArray(52_000))))
        assertEquals("shorter than what's compared", 700, SongSound.lag(Samples(noise.copyOf(9_000)), Samples(FloatArray(700) + noise.copyOf(9_000))))
    }

    @Test fun `what's kept is read back`() {
        val songs = mapOf("a" to Kept(1024, Choice(setOf(1000, 2500))), "b" to Kept(null, Choice(parts = listOf(1L..2L, 5L..9L))), "c" to Kept(0), "d" to Kept(5, Choice(lines = emptySet())))
        assertEquals(songs, Kept.decode(Kept.encode(songs)))
    }

    @Test fun `singing can begin once the rest is made in time`() {
        assertFalse("too little yet", Karaoke.isAhead(5.0, 200.0, 20.0))
        assertTrue("four times as fast as it plays", Karaoke.isAhead(12.0, 200.0, 47.0))
        assertFalse("slower than it plays", Karaoke.isAhead(12.0, 200.0, 250.0))
        assertTrue("slower, but nearly there", Karaoke.isAhead(120.0, 200.0, 107.0))
    }

    @Test fun `parts that touch become one`() = assertEquals(listOf(1L..9L, 20L..30L), joined(listOf(20L..30L, 5L..9L, 1L..6L)))
}

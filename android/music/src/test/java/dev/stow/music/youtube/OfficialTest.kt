package dev.stow.music.youtube

import dev.stow.music.library.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Titles as YouTube has them, with made-up songs and channels. */
class OfficialTest {
    private fun yes(title: String, channel: String, mark: Mark? = null) = assertEquals("$title | $channel", true, Official.of(title, channel, mark))
    private fun no(title: String, channel: String, mark: Mark? = null) = assertEquals("$title | $channel", false, Official.of(title, channel, mark))
    private fun unsure(title: String, channel: String, mark: Mark? = null) = assertNull("$title | $channel", Official.of(title, channel, mark))

    @Test fun theArtistsOwnAndTheirLabels() {
        yes("Ann 'One' MV", "Ann", Mark.ARTIST)
        yes("One (Remix)", "Ann", Mark.ARTIST)
        yes("One", "Ann - Topic")
        yes("One", "앤 - 주제")
        yes("Ann - One", "AnnVEVO")
        yes("[MV] ANN(앤) _ One(하나)", "1theK (원더케이)", Mark.VERIFIED)
        yes("ANN (앤) 'One' Official MV", "HYBE LABELS")
        yes("Ann - One (Official Video)", "Ann")
        yes("Cover Me", "Ann - Topic")
        yes("Ann - Cover Girl (Official Video)", "Ann", Mark.ARTIST)
        yes("Undercover", "Ann", Mark.ARTIST)
    }

    @Test fun othersVersions() {
        no("Ann - One (Cover by Ben)", "Ben", Mark.ARTIST)
        no("One cover | Ben", "Ben")
        no("Ann ❤ One ❤ Cover en español", "Eva", Mark.ARTIST)
        no("One [Cover] by Ben", "Ben")
        no("앤 - 하나 커버", "Ben")
        no("One (Karaoke Version)", "Sing It - Topic")
        no("Ann - One (Ben Remix)", "Ben")
        no("Ann - One (sped up + reverb)", "nights")
        no("Ann - One [1 Hour]", "Loops", Mark.VERIFIED)
        no("Ann 'One' Lyrics (앤 One 가사) (Color Coded Lyrics)", "Colors", Mark.VERIFIED)
        no("Ann - One (Official Audio) Lyrics", "Words", Mark.VERIFIED)
    }

    @Test fun notTheSong() {
        no("Ann 'One' MV Teaser", "Ann", Mark.ARTIST)
        no("One (Preview)", "Ann", Mark.ARTIST)
        no("앤 : 'One' DANCE PRACTICE", "Ann", Mark.ARTIST)
        no("Ann(앤) - One @인기가요 inkigayo 20260115", "A Station")
        no("Ann 'One' MV 리액션", "Ben", Mark.VERIFIED)
        no("[예고] 앤의 귀환", "A Station")
        no("Ann in the Kitchen (With Ben) Ep.14", "Ann", Mark.ARTIST)
    }

    @Test fun whatCantBeTold() {
        unsure("Ann - One", "Music Lover", Mark.VERIFIED)
        unsure("One", "K Sounds")
        assertNull(Official.of("Summer of Ann", "Ann", Mark.ARTIST, 86_000))
        assertNull(Official.of("A Christmas with Ann", "Ann", Mark.ARTIST, 27 * 60_000))
        assertEquals(true, Official.of("One", "Ann", Mark.ARTIST, 180_000))
        assertEquals(listOf(true, true, false), listOf("One (Instrumental)", "One (Inst.)", "Instant Love").map(Official::isInstrumental))
        // Anyone can write it.
        unsure("Ann - One (Official Video)", "Fan of Ann")
    }

    @Test fun recommendationsLeaveVersionsOutUnlessOneIsWhatsLiked() {
        fun song(id: Int, official: Boolean?) = Song("$id", "T$id", "A", 180_000, official)
        val songs = (1..6).map { song(it, null) } + song(7, false)
        assertEquals(6, Official.only(songs).size)
        assertEquals(6, Official.only(songs, song(9, null)).size)
        assertEquals(7, Official.only(songs, song(9, false)).size)
        assertEquals(7, Official.only(songs, Song("9", "One (Nightcore)", "A")).size)
        // Hardly anything would be left.
        assertEquals(5, Official.only((1..5).map { song(it, it == 1) }).size)
    }
}

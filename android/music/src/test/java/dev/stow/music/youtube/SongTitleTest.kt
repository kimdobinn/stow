package dev.stow.music.youtube

import org.junit.Assert.assertEquals
import org.junit.Test

/** Titles as they're written on YouTube (seen in its charts and searches, December 2026). */
class SongTitleTest {
    private fun check(title: String, channel: String, song: String, artist: String) =
        assertEquals(SongTitle.Parts(song, artist), SongTitle.parse(title, channel))

    @Test fun artistAndSongAroundADash() {
        check("아이유(IU) - 밤편지 [가사/Lyrics]", "웅키", "밤편지", "아이유(IU)")
        check("[MV] IU(아이유) _ Through the Night(밤편지)", "1theK (원더케이)", "Through the Night(밤편지)", "IU(아이유)")
        check("Wham! - Last Christmas (Official Video)", "WHAM!", "Last Christmas", "Wham!")
        check("ATEEZ(에이티즈) - 'BAD' Official MV", "KQ ENTERTAINMENT 및 ATEEZ", "BAD", "ATEEZ(에이티즈)")
        check("BIGBANG - ‘기립 (GiiiRIP)’ FILM", "BIGBANG", "기립 (GiiiRIP)", "BIGBANG")
        check("태연 (TAEYEON) - 그대라는 시 | 가사 | 호텔델루나 OST (Hotel DelLuna OST)", "Hello, My Music Player", "그대라는 시", "태연 (TAEYEON)")
        check("SIENNA SPIRO - The End Of The World (From “Avengers: Doomsday”)", "SIENNA SPIRO 및 Marvel Entertainment", "The End Of The World (From “Avengers: Doomsday”)", "SIENNA SPIRO")
    }

    @Test fun songInQuotesAfterTheArtist() {
        check("ILLIT (아일릿) '체포하겠어 (You’re Under Arrest)’ Official MV", "HYBE LABELS 및 ILLIT", "체포하겠어 (You’re Under Arrest)", "ILLIT (아일릿)")
        check("NMIXX(엔믹스) “Heavy Serenade” M/V", "JYP Entertainment 및 NMIXX", "Heavy Serenade", "NMIXX(엔믹스)")
        check("aespa 에스파 'LEMONADE' MV", "SMTOWN 및 aespa", "LEMONADE", "aespa 에스파")
    }

    @Test fun theChannelIsTheArtistWhenTheTitleSaysNothing() {
        check("Inside Out", "RESCENE", "Inside Out", "RESCENE")
        check("꿈꾸던 어른이 되었나요?", "머무르 MEOMURU", "꿈꾸던 어른이 되었나요?", "머무르 MEOMURU")
        check("Supernatural", "NewJeans - Topic", "Supernatural", "NewJeans")
        check("My sea (아이와 나의 바다)", "이지금 [IU Official]", "My sea (아이와 나의 바다)", "IU")
        check("Shoes", "아이유 - 주제", "Shoes", "아이유")
    }

    @Test fun whatsInBracketsBeforeTheTitleGoes() {
        check("[KPOP IN PUBLIC | ONE TAKE] NewJeans (뉴진스) 'Ditto' Dance Cover", "W.O.W", "Ditto", "NewJeans (뉴진스)")
        check("[KPOP IN PUBLIC SPAIN][ONE TAKE] NewJeans (뉴진스) 'New Jeans'// Dance Cover by W.O.W", "W.O.W", "New Jeans", "NewJeans (뉴진스)")
        check("[피크닉라이브소풍] 아이유 - 밤편지 (IU - Through the Night) l S2 EP.104", "ALL THE K-POP", "밤편지 (IU - Through the Night) l S2 EP.104", "아이유")
        check("Slow Song (Someone - Remix)", "Someone", "Slow Song (Someone - Remix)", "Someone")
        // Nothing but brackets: that's the title.
        check("[Intro]", "Band", "[Intro]", "Band")
    }

    @Test fun theOtherWayRoundOnTheArtistsOwnChannel() = check("좋은 날 - 아이유", "아이유 - 공식", "좋은 날", "아이유")

    @Test fun aLiveVersionStaysOne() = check("Adele - Hello (Live at the NRJ Awards)", "AdeleVEVO", "Hello (Live at the NRJ Awards)", "Adele")
}

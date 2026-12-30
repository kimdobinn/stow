package dev.stow.music.youtube

import dev.stow.music.library.Song

/** The mark YouTube puts by a channel's name: the note of an artist's own channel, or the tick of a known one (labels have it, lyrics channels too). */
enum class Mark { ARTIST, VERIFIED }

/**
 * Whether a video is the song as its artist or label put it out (true), someone else's version of it, or
 * not a song at all: a cover, a remix, sped up, only the lyrics, a fan's video, a teaser (false). Null
 * when neither can be told: mixes list videos without their channel's mark.
 */
object Official {
    private val USUAL_MS = 100_000L..12 * 60_000L
    private fun any(words: String) = Regex(words, RegexOption.IGNORE_CASE)

    /** Someone else singing or playing it. Kept narrow: "Cover Me" is a song. */
    private val COPY = any("""\bcovered\s+by\b|(?<=\S\s|[(\[])covers?\b(?!\s+(?:me|you|up|girl|it|my|your|the)\b)|커버|\bkaraoke\b|노래방|originally performed|in the style of|made famous by|\btribute to\b""")
    /** About a song, or a stage: not the recording. */
    private val NOT_THE_SONG = any("""\bteaser\b|티저|\btrailer\b|예고|[(\[]\s*preview\s*[)\]]|\bhighlight medley\b|하이라이트 메들리|\breaction\b|리액션|\binterview\b|인터뷰|behind the scenes?|\bbehind\s*(?:film|cut)|비하인드|making (?:of|film)|메이킹|\bdance practice\b|안무\s*(?:영상|연습)|choreography|\bfan\s?cam\b|\bfull\s?cam\b|\bstage\s?cam\b|직캠|풀캠|\btutorial\b|\bhow to (?:play|sing|dance)\b|레슨|\bvlog\b|브이로그|\bep\.\s*\d""")
    private val STAGE = any("""인기가요|\binkigayo\b|뮤직뱅크|뮤뱅|\bmusic bank\b|엠카|\bm\s?countdown\b|음악중심|\bmusic core\b|쇼챔피언|\bshow champion\b|더\s?쇼|불후의 명곡|유희열의 스케치북""")
    /** Changed at home, unless the artist's own channel has it. */
    private val CHANGED = any("""\bremix\b|리믹스|\bnightcore\b|\bsped\s?up\b|\bspeed\s?up\b|\bslowed\b|\breverb\b|\b8d\b|\bbass\s?boost|\bmash\s?up\b|매쉬업|매시업|\bai\s+(?:cover|ver)|\bloop(?:ed)?\b|\b\d+\s*hours?\b|\d+시간|\binstrumental\b|\binst\b|\bpiano (?:ver|cover)|\bedit audio\b|\bplaylist\b|플레이리스트|노래\s?모음""")
    private val WORDS = any("""\blyrics?\b|가사|해석|발음""")
    private val RELEASE = any("""\bofficial\s*(?:hd\s*|4k\s*)?(?:music\s*|lyrics?\s*)?(?:video|audio|mv|m\s*/\s*v|visuali[sz]er)\b|(?<![\p{L}\p{N}])m\s*/?\s*v(?![\p{L}\p{N}])|뮤직비디오""")
    /** Channels of labels and distributors, for where YouTube doesn't show the mark. */
    private val LABELS = listOf("HYBE LABELS", "SMTOWN", "JYP Entertainment", "YG ENTERTAINMENT", "1theK", "Stone Music Entertainment", "STARSHIP", "Genie Music", "KOZ ENTERTAINMENT",
        "United CUBE", "CUBE", "RBW", "FNC", "WAKEONE", "AOMG", "H1GHR MUSIC", "THEBLACKLABEL", "Warner Music", "Universal Music", "Sony Music", "Danal Entertainment", "MUSIC&NEW", "Mirrorball Music", "Dreamus")

    fun of(title: String, channel: String, mark: Mark? = null, durationMs: Long = 0): Boolean? {
        if (COPY.containsMatchIn(title) || NOT_THE_SONG.containsMatchIn(title)) return false
        // An artist's channel has announcements and shows too; a song that short or long is known by its album.
        if (mark == Mark.ARTIST && durationMs > 0 && durationMs !in USUAL_MS && !RELEASE.containsMatchIn(title)) return null
        if (mark == Mark.ARTIST || SongTitle.isTopic(channel) || channel.endsWith("VEVO")) return true
        if (STAGE.containsMatchIn(title) || CHANGED.containsMatchIn(title)) return false
        val release = RELEASE.containsMatchIn(title)
        val label = LABELS.any { channel.startsWith(it, ignoreCase = true) }
        // A label's own lyric video is a release; "(Official Audio) lyrics" on a lyrics channel isn't.
        if (WORDS.containsMatchIn(title) && !label) return false
        if (release && (label || mark == Mark.VERIFIED)) return true
        // "Ann - One (Official Video)" on Ann's channel.
        val by = key(SongTitle.artistOf(channel))
        if (release && by.isNotEmpty() && Regex("""^(.{1,60}?)\s*(?:\s[-–—_:]\s|['‘"“])""").find(title)?.let { key(it.groupValues[1]) } == by) return true
        return null
    }

    fun isInstrumental(title: String) = INSTRUMENTAL.containsMatchIn(title)
    private val INSTRUMENTAL = any("""\binstrumental\b|[(\[]\s*inst\b|\binst\.""")

    /** `song` is itself someone's version. Songs kept from before this was told apart only have their title. */
    fun isVersion(song: Song): Boolean = song.official == false || song.official == null && of(song.title, song.artist) == false

    /** Without others' versions, for what the app picks by itself. All of it when it's a version that songs are wanted like, or when hardly any would be left. */
    fun only(songs: List<Song>, like: Song? = null): List<Song> {
        if (like != null && isVersion(like)) return songs
        return songs.filter { it.official != false }.takeIf { it.size >= minOf(5, songs.size) } ?: songs
    }

    private fun key(text: String) = text.lowercase().filter { it.isLetterOrDigit() }
}

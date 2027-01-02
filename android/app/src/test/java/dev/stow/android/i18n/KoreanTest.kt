package dev.stow.android.i18n

import dev.stow.android.data.AppTheme
import dev.stow.android.data.DownloadQuality
import dev.stow.android.data.DownloadSort
import dev.stow.android.data.SearchFilters
import dev.stow.android.data.StreamQuality
import dev.stow.android.data.VideoSize
import dev.stow.android.data.WatchFilter
import dev.stow.android.data.WatchedCleanup
import dev.stow.android.ui.Format
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Date
import java.util.Locale

/** The app in Korean: the language picked, what's said in it, and that no text was left without Korean. */
class KoreanTest {
    @After fun backToEnglish() = Strings.use(AppLanguage.ENGLISH)

    @Test fun theLanguageIsThePhonesUnlessOneIsPicked() {
        assertTrue(AppLanguage.SYSTEM.isKorean(Locale.KOREA))
        assertTrue(AppLanguage.SYSTEM.isKorean(Locale.forLanguageTag("ko")))
        assertFalse(AppLanguage.SYSTEM.isKorean(Locale.US))
        assertFalse(AppLanguage.SYSTEM.isKorean(Locale.JAPAN))
        assertFalse(AppLanguage.ENGLISH.isKorean(Locale.KOREA))
        assertTrue(AppLanguage.KOREAN.isKorean(Locale.US))
    }

    @Test fun textIsEnglishUntilKoreanIsPicked() {
        Strings.use(AppLanguage.ENGLISH)
        assertEquals("Subscriptions", tr("Subscriptions"))
        assertEquals("Saved to Music", tr("Saved to %s", "Music"))
        Strings.use(AppLanguage.KOREAN)
        assertEquals("구독", tr("Subscriptions"))
        assertEquals("Music에 저장했습니다", tr("Saved to %s", "Music"))
        Strings.use(AppLanguage.SYSTEM, Locale.US)
        assertEquals("Subscriptions", tr("Subscriptions"))
        Strings.use(AppLanguage.SYSTEM, Locale.KOREA)
        assertEquals("구독", tr("Subscriptions"))
    }

    @Test fun textWithoutKoreanStaysAsItIs() {
        Strings.use(AppLanguage.KOREAN)
        // A video's title, a channel's name: nothing of the app's.
        assertEquals("Never Gonna Give You Up", tr("Never Gonna Give You Up"))
        assertEquals("Stow 0.9.16", tr("Stow 0.9.16"))
    }

    @Test fun valuesCanChangePlaces() {
        assertEquals("3 MB of 120 MB", tr("%s of %s", "3 MB", "120 MB"))
        Strings.use(AppLanguage.KOREAN)
        assertEquals("120 MB 중 3 MB", tr("%s of %s", "3 MB", "120 MB"))
        // A percent sign survives the values going in.
        assertEquals("다운로드 중 · 40%", tr("Downloading · %s%%", 40))
    }

    @Test fun countsAndTimesReadAsKorean() {
        assertEquals("1 video", Format.count(1, "video"))
        assertEquals("3 videos", Format.count(3, "video"))
        val now = 1_700_000_000_000L
        assertEquals("3 days ago", Format.ago(Date(now - 3 * 86_400_000L), now))
        assertEquals("1 h 5 min", Format.minutes(3_900))
        assertEquals("1.2M", Format.shortCount(1_200_000))
        Strings.use(AppLanguage.KOREAN)
        assertEquals("동영상 1개", Format.count(1, "video"))
        assertEquals("채널 12개", Format.count(12, "channel"))
        assertEquals("3일 전", Format.ago(Date(now - 3 * 86_400_000L), now))
        assertEquals("5분 전", Format.ago(Date(now - 5 * 60_000L), now))
        assertEquals("2개월 전", Format.ago(Date(now - 62 * 86_400_000L), now))
        assertEquals("방금 전", Format.ago(Date(now - 5_000L), now))
        assertEquals("1시간 5분", Format.minutes(3_900))
        assertEquals("1분 미만", Format.minutes(30))
    }

    @Test fun bigNumbersAreCountedInManAndEok() {
        Strings.use(AppLanguage.KOREAN)
        assertEquals("950", Format.shortCount(950))
        assertEquals("1.2천", Format.shortCount(1_200))
        assertEquals("3.4만", Format.shortCount(34_000))
        assertEquals("120만", Format.shortCount(1_200_000))
        assertEquals("1.5억", Format.shortCount(150_000_000))
        assertEquals("91억", Format.shortCount(9_100_000_000))
    }

    @Test fun everyOptionsNameHasKorean() {
        val names = AppTheme.entries.map { it.label } +
            VideoSize.entries.flatMap { listOf(it.label, it.detail) } +
            dev.stow.android.data.TitleLanguage.entries.flatMap { listOf(it.label, it.detail) } +
            StreamQuality.entries.flatMap { listOf(it.label, it.detail) } +
            DownloadQuality.entries.flatMap { listOf(it.label, it.detail) } +
            WatchedCleanup.entries.map { it.label } + DownloadSort.entries.map { it.label } + WatchFilter.entries.map { it.label } +
            SearchFilters.UploadDate.entries.map { it.label } + SearchFilters.Length.entries.map { it.label } + SearchFilters.Sort.entries.map { it.label } +
            AppLanguage.SYSTEM.label
        // A resolution is the same in any language.
        val missing = names.filterNot { it in Korean.text || Regex("""\d+p""").matches(it) }
        assertEquals(emptyList<String>(), missing)
    }

    @Test fun theKoreanTakesTheSameValues() {
        val placeholder = Regex("""%(\d+\$)?[sd]""")
        for ((english, korean) in Korean.text) {
            assertEquals("values in “$english”", placeholder.findAll(english).count(), placeholder.findAll(korean).count())
            assertEquals("a percent sign in “$english”", english.contains("%%"), korean.contains("%%"))
        }
        for ((noun, korean) in Korean.counted) assertEquals("the number in “$noun”", 1, Regex("%d").findAll(korean).count())
    }

    /**
     * Reads the app's sources: every text passed to tr(…) has Korean, and no text that looks like
     * the app's own (words starting with a capital, in the screens' files) is written without it.
     * A text that is rightly the same in both languages goes in [SAME].
     */
    @Test fun noTextIsLeftWithoutKorean() {
        val roots = listOf(File("src/main/java/dev/stow/android"), File("../core/src/main/java/dev/stow/android"))
        assertTrue("run from the app module", roots.all { it.isDirectory })
        val asked = Regex("""\btr\("((?:[^"\\]|\\.)*)"""")
        val literal = Regex(""""((?:[^"\\]|\\.)*)"""")
        val missing = sortedSetOf<String>()
        roots.asSequence().flatMap { it.walkTopDown() }.filter { it.extension == "kt" && it.parentFile.name != "i18n" }.forEach { file ->
            val screens = file.parentFile.name == "ui" || file.name == "MainActivity.kt"
            file.readLines().forEachIndexed { index, raw ->
                val line = raw.substringBefore(" // ").trim()
                if (line.startsWith("//") || line.startsWith("*") || line.startsWith("/*") || line.startsWith("import ")) return@forEachIndexed
                asked.findAll(line).map { it.groupValues[1] }.filterNot { it in Korean.text }.forEach { missing += "${file.name}:${index + 1}: tr(\"$it\")" }
                if (!screens || "Log." in line) return@forEachIndexed
                literal.findAll(line).forEach { match ->
                    val text = match.groupValues[1]
                    val before = line.substring(0, match.range.first)
                    // A whole text, or a piece joined to something else (" followed"): both are written for people.
                    val piece = (text.startsWith(" ") || text.endsWith(" ")) && Regex("[a-z]{3,}").containsMatchIn(text)
                    // Straight into Text(…): on screen whatever it starts with ("…more").
                    val shown = before.endsWith("Text(") && Regex("[a-z]{3,}").containsMatchIn(text) && "$" !in text
                    val looksWritten = piece || shown || Regex("""^[A-Z][a-z]+( .*)?$""").matches(text) || (Regex("""^[A-Z“]""").containsMatchIn(text) && " " in text)
                    if (!looksWritten || before.endsWith("tr(") || text in Korean.text || text in SAME || SAME.any { it.endsWith("*") && text.startsWith(it.dropLast(1)) }) return@forEach
                    missing += "${file.name}:${index + 1}: \"$text\""
                }
            }
        }
        assertEquals("texts without Korean (add them to Korean.kt, or to SAME in this test)", "", missing.joinToString("\n"))
    }

    private companion object {
        /** Texts that are the same in Korean, and things in the screens' files that aren't text. `*`: anything after. */
        val SAME = setOf("Stow", "Stow *", "Language · 언어", "ERROR: ")
    }
}

package dev.stow.music

import dev.stow.android.i18n.Korean
import dev.stow.music.ui.Shelf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Every text of Stow Music's has Korean (they're with Stow's, in :core's Korean.kt). */
class MusicKoreanTest {
    @Test fun noTextIsLeftWithoutKorean() {
        val root = File("src/main/java/dev/stow/music")
        assertTrue("run from the music module", root.isDirectory)
        val asked = Regex("""\btr\("((?:[^"\\]|\\.)*)"""")
        val shown = Regex("""\bText\("((?:[^"\\]|\\.)*)"""")
        val missing = sortedSetOf<String>()
        root.walkTopDown().filter { it.extension == "kt" }.forEach { file ->
            val source = file.readText()
            (asked.findAll(source) + shown.findAll(source).filter { "$" !in it.groupValues[1] }).map { it.groupValues[1] }.filterNot { it in Korean.text }.forEach { missing += "${file.name}: $it" }
        }
        Shelf.entries.map { it.title }.plus(listOf("Home", "Search", "Library")).filterNot { it in Korean.text }.forEach { missing += it }
        assertEquals("", missing.joinToString("\n"))
        assertTrue("song" in Korean.counted)
    }
}

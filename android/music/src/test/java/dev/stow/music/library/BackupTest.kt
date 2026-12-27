package dev.stow.music.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BackupTest {
    private fun song(id: String) = Song(id, "Title $id", "Artist $id", 180_000)
    private fun state(vararg ids: String) = LibraryState(songs = ids.associateWith(::song))
    private val old = state("a", "b", "c").copy(
        liked = listOf("a", "b"), lists = listOf(SongList("l1", "Old name", listOf("a", "b"), 1), SongList("l2", "Other", listOf("c"), 2, "PL2")), recent = listOf("b", "a"),
        stats = mapOf("a" to PlayStat(5, 1, 10), "b" to PlayStat(1, 0, 30)), downloads = mapOf("a" to Download(DownloadState.DONE, 9, 7), "b" to Download(DownloadState.FAILED)))

    @Test fun aNewPhoneGetsItAll() {
        val back = Backup.merge(LibraryState(), Backup.decode(Backup.encode(old.copy(queue = SavedQueue(listOf("a"), emptyList(), 0, 0, false, ""))))!!)
        assertEquals(old.copy(downloads = mapOf("a" to Download(DownloadState.QUEUED, at = 7))), back)
    }

    @Test fun whatsHereStays() {
        val now = state("a", "d").copy(liked = listOf("d"), lists = listOf(SongList("l1", "New name", listOf("d", "a"), 1), SongList("l3", "Imported", listOf("d"), 3, "PL2")),
            recent = listOf("d"), stats = mapOf("a" to PlayStat(2, 3, 20), "d" to PlayStat(1, 0, 25)), downloads = mapOf("a" to Download(DownloadState.DONE, 1, 1)))
        val both = Backup.merge(now, old)
        assertEquals(listOf("d", "a", "b"), both.liked)
        assertEquals(listOf("New name" to listOf("d", "a", "b"), "Imported" to listOf("d", "c")), both.lists.map { it.name to it.songIds })
        assertEquals(listOf("b", "d", "a"), both.recent)
        assertEquals(PlayStat(5, 3, 20), both.stats["a"])
        assertEquals(now.downloads, both.downloads)
        assertEquals(both, Backup.merge(both, old))
    }

    @Test fun anotherFileIsRefused() {
        assertNull(Backup.decode("not json"))
        assertNull(Backup.decode("""{"songs":[]}"""))
    }
}

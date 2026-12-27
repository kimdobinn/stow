package dev.stow.android.player

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A file read in several requests is the same file, and no request is one YouTube slows down. */
class PartsTest {
    /** A server with one file; `ranges` false: it ignores ranges and never says a size. */
    private class Server(val file: ByteArray, val ranges: Boolean = true) : Parts.Requests {
        val asked = mutableListOf<Pair<Long, Long>>()
        private var at = 0
        private var end = 0
        var open = false

        override fun open(position: Long, length: Long): Long {
            assertTrue("the last request wasn't closed", !open)
            open = true
            asked += position to length
            at = minOf(position, file.size.toLong()).toInt()
            end = if (length == Parts.UNKNOWN) file.size else minOf(position + length, file.size.toLong()).toInt()
            return if (length == Parts.UNKNOWN) (end - at).toLong() else length
        }
        override fun contentRange() = if (ranges) "bytes $at-${end - 1}/${file.size}" else null
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (at == end) return Parts.END
            // As a network does: less than asked for.
            val n = minOf(length, end - at, 48_611)
            file.copyInto(buffer, offset, at, at + n)
            at += n
            return n
        }
        override fun close() { open = false }
    }

    private fun bytes(size: Int) = ByteArray(size) { (it * 31 + it / 7919).toByte() }

    private fun Parts.readAll(): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(65_536)
        while (true) {
            val n = read(buffer, 0, buffer.size)
            if (n == Parts.END) return out.toByteArray()
            out.write(buffer, 0, n)
        }
    }

    @Test fun aLongFileComesWholeInParts() {
        val server = Server(bytes(12_345_678))
        val parts = Parts(server)
        assertEquals(12_345_678L, parts.open(0, Parts.UNKNOWN))
        assertArrayEquals(server.file, parts.readAll())
        assertEquals(listOf(0L to 5_000_000L, 5_000_000L to 5_000_000L, 10_000_000L to 2_345_678L), server.asked)
    }

    @Test fun itGoesOnFromWhatWasLoadedAhead() {
        val server = Server(bytes(7_000_000))
        val parts = Parts(server)
        assertEquals(5_500_000L, parts.open(1_500_000, Parts.UNKNOWN))
        assertArrayEquals(server.file.copyOfRange(1_500_000, 7_000_000), parts.readAll())
    }

    @Test fun onlyWhatWasAskedForComes() {
        val server = Server(bytes(9_000_000))
        val parts = Parts(server)
        assertEquals(6_000_000L, parts.open(1_000_000, 6_000_000))
        assertArrayEquals(server.file.copyOfRange(1_000_000, 7_000_000), parts.readAll())
        assertEquals(6_000_000L, server.asked.sumOf { it.second })
    }

    @Test fun filesThatEndWithAPartOrInsideOneAskNothingMore() {
        for (size in listOf(0, 1, 4_999_999, 5_000_000, 10_000_000)) {
            val server = Server(bytes(size))
            val parts = Parts(server)
            assertEquals(size.toLong(), parts.open(0, Parts.UNKNOWN))
            assertArrayEquals(server.file, parts.readAll())
            assertEquals(maxOf(1, (size + 4_999_999) / 5_000_000), server.asked.size)
        }
    }

    @Test fun aServerWithoutPartsIsAskedForTheWholeFile() {
        val server = Server(bytes(6_000_000), ranges = false)
        val parts = Parts(server)
        assertEquals(6_000_000L, parts.open(0, Parts.UNKNOWN))
        assertArrayEquals(server.file, parts.readAll())
    }

    @Test fun theSizeIsReadFromTheHeader() {
        assertEquals(1234L, Parts.total("bytes 0-99/1234"))
        assertEquals(1234L, Parts.total("bytes */1234"))
        assertNull(Parts.total("bytes 0-99/*"))
        assertNull(Parts.total(null))
    }
}

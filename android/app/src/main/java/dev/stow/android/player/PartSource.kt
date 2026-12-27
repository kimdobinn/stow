package dev.stow.android.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener

/**
 * Reads a file in requests of [BYTES], one after the other, as if it were one (pure, so it's tested).
 *
 * YouTube sends a request for much more than 10 MB (so also one for "the rest of the file", the
 * player's usual one) at just twice the video's bitrate, and smaller ones as fast as the connection
 * goes: measured 2026-12-27, 4 against 84 Mbit/s for the same 720p file. yt-dlp asks for 10 MB at a
 * time for the same reason. Half that leaves room, and less is lost when you skip ahead.
 */
class Parts(private val requests: Requests) {
    interface Requests {
        /** Asks for `length` bytes from `position` ([UNKNOWN]: all the rest); how many will come. */
        fun open(position: Long, length: Long): Long
        /** The answer's Content-Range header. */
        fun contentRange(): String?
        fun read(buffer: ByteArray, offset: Int, length: Int): Int
        fun close()
    }

    /** Where the next request starts. */
    private var position = 0L
    /** Bytes still to come, all requests together. */
    private var left = 0L
    /** Bytes still to come from the request that's open; [UNKNOWN] when it's for all of them. */
    private var partLeft = 0L

    /** How many bytes will come; [UNKNOWN] when the server doesn't say. */
    fun open(from: Long, length: Long): Long {
        position = from
        val size = if (length == UNKNOWN) BYTES else minOf(BYTES, length)
        requests.open(from, size)
        val total = total(requests.contentRange())
        if (total == null) {
            // Not a server that sends parts: the whole of it, as asked.
            requests.close()
            partLeft = UNKNOWN
            left = requests.open(from, length)
            return left
        }
        val rest = (total - from).coerceAtLeast(0)
        left = if (length == UNKNOWN) rest else minOf(length, rest)
        partLeft = minOf(size, left)
        return left
    }

    fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (partLeft == UNKNOWN) return requests.read(buffer, offset, length)
        if (left == 0L) return END
        if (partLeft == 0L) {
            requests.close()
            val size = minOf(BYTES, left)
            requests.open(position, size)
            partLeft = size
        }
        val read = requests.read(buffer, offset, minOf(length.toLong(), partLeft).toInt())
        if (read == END) return END
        position += read
        left -= read
        partLeft -= read
        return read
    }

    companion object {
        const val BYTES = 5_000_000L
        /** Media3's C.LENGTH_UNSET and C.RESULT_END_OF_INPUT. */
        const val UNKNOWN = -1L
        const val END = -1

        /** The file's size, from "bytes 0-99/1234"; null when it isn't said. */
        fun total(contentRange: String?): Long? = contentRange?.substringAfterLast('/', "")?.trim()?.toLongOrNull()
    }
}

/** The player's connection to a YouTube file, in [Parts]. */
@OptIn(UnstableApi::class)
class PartSource(private val http: DataSource) : DataSource {
    private var spec: DataSpec? = null
    private val parts = Parts(object : Parts.Requests {
        override fun open(position: Long, length: Long) =
            http.open(checkNotNull(spec).buildUpon().setPosition(position).setLength(length).build())
        override fun contentRange() =
            http.responseHeaders.entries.firstOrNull { it.key.equals("Content-Range", ignoreCase = true) }?.value?.firstOrNull()
        override fun read(buffer: ByteArray, offset: Int, length: Int) = http.read(buffer, offset, length)
        override fun close() = http.close()
    })

    override fun open(dataSpec: DataSpec): Long {
        spec = dataSpec
        return parts.open(dataSpec.position, dataSpec.length)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = parts.read(buffer, offset, length)
    override fun close() = http.close()
    override fun getUri(): Uri? = http.uri
    override fun getResponseHeaders(): Map<String, List<String>> = http.responseHeaders
    override fun addTransferListener(transferListener: TransferListener) = http.addTransferListener(transferListener)

    class Factory(private val http: DataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource = PartSource(http.createDataSource())
    }
}

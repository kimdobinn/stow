package dev.stow.music.player

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import dev.stow.music.downloads.SongFiles
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.IOException

/**
 * Plays "stowmusic://song/<id>": the downloaded file when there is one, else YouTube's, kept on the
 * phone as it plays (so a song played again uses no data). Its link is only looked up when bytes are
 * missing, which lets the whole queue go to the player at once: the next song is looked up and
 * loaded while this one plays.
 */
@OptIn(UnstableApi::class)
class SongSource private constructor(private val files: SongFiles, private val streamed: DataSource) : DataSource {
    private val file = FileDataSource()
    private var open: DataSource? = null

    override fun open(spec: DataSpec): Long {
        val id = spec.uri.lastPathSegment ?: throw IOException("not a song")
        val downloaded = files.song(id)
        val source = if (downloaded.exists()) file else streamed
        open = source
        return source.open(if (source === file) spec.buildUpon().setUri(Uri.fromFile(downloaded)).build() else spec.buildUpon().setKey(id).build())
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = open?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT
    override fun getUri(): Uri? = open?.uri
    override fun getResponseHeaders(): Map<String, List<String>> = open?.responseHeaders.orEmpty()
    override fun close() { open?.close(); open = null }
    override fun addTransferListener(listener: TransferListener) { file.addTransferListener(listener); streamed.addTransferListener(listener) }

    class Factory(context: Context, private val files: SongFiles, private val lookups: SongLookups) : DataSource.Factory {
        private val streamed = CacheDataSource.Factory()
            .setCache(cache(context))
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .setUpstreamDataSourceFactory(ResolvingDataSource.Factory(DefaultHttpDataSource.Factory().setConnectTimeoutMs(15_000).setReadTimeoutMs(15_000)) { spec ->
                val id = spec.key ?: throw IOException("not a song")
                val link = try {
                    // On the player's loading thread; it's interrupted when the song isn't wanted any more.
                    runBlocking { lookups.link(id) }
                } catch (e: IOException) {
                    throw e
                } catch (e: InterruptedException) {
                    throw java.io.InterruptedIOException()
                } catch (e: Exception) {
                    throw IOException(e.message ?: "the song couldn't be looked up", e)
                }
                spec.buildUpon().setUri(link.url).setHttpRequestHeaders(link.headers).build()
            })

        override fun createDataSource(): DataSource = SongSource(files, streamed.createDataSource())
    }

    companion object {
        const val MAX_CACHE_BYTES = 512L * 1024 * 1024
        fun uri(id: String): Uri = Uri.parse("stowmusic://song/$id")

        /** A streamed song kept whole. */
        fun isWhole(context: Context, id: String): Boolean {
            val length = ContentMetadata.getContentLength(cache(context).getContentMetadata(id))
            return length > 0 && cache(context).isCached(id, 0, length)
        }

        /** That song as a file; false when some of it is missing. */
        fun copyWhole(context: Context, id: String, to: File): Boolean {
            if (!isWhole(context, id)) return false
            // No upstream: only what's here.
            val source = CacheDataSource.Factory().setCache(cache(context)).setCacheWriteDataSinkFactory(null).createDataSource()
            return try {
                DataSourceInputStream(source, DataSpec.Builder().setUri(uri(id)).setKey(id).build()).use { input -> to.outputStream().use { input.copyTo(it) } }
                true
            } catch (e: IOException) {
                to.delete()
                false
            }
        }

        @Volatile private var cache: SimpleCache? = null

        /** One for the process: a folder can't have two. */
        fun cache(context: Context): SimpleCache = cache ?: synchronized(this) {
            cache ?: SimpleCache(File(context.cacheDir, "songs"), LeastRecentlyUsedCacheEvictor(MAX_CACHE_BYTES), StandaloneDatabaseProvider(context.applicationContext)).also { cache = it }
        }
    }
}

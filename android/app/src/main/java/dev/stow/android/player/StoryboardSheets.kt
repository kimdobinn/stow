package dev.stow.android.player

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import dev.stow.android.sync.Storyboard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * One video's storyboard sheets, fetched as the seek bar (or a chapter) first needs them and kept
 * in memory for that video: a drag across the bar loads each sheet once, and only the latest
 * [MAX_SHEETS] stay. Main thread only; the page redraws as sheets arrive.
 */
class StoryboardSheets(val storyboard: Storyboard, private val scope: CoroutineScope) {
    private val sheets = mutableStateMapOf<Int, ImageBitmap>()
    private val recent = ArrayDeque<Int>()
    private val fetching = HashSet<Int>()
    private val failed = HashSet<Int>()

    /** The frame at `timeMs` (its sheet and where in it), once the sheet is here; otherwise starts fetching it. */
    fun frame(timeMs: Long): Pair<ImageBitmap, Storyboard.Frame>? {
        val frame = storyboard.frame(timeMs) ?: return null
        val sheet = sheets[frame.sheet]
        if (sheet == null) { fetch(frame.sheet); return null }
        recent.remove(frame.sheet); recent.addLast(frame.sheet)
        return sheet to frame
    }

    private fun fetch(index: Int) {
        if (index in failed || !fetching.add(index)) return
        val url = storyboard.sheets.getOrNull(index) ?: return
        scope.launch {
            val image = withContext(Dispatchers.IO) { download(url) }
            fetching.remove(index)
            if (image == null) { failed += index; return@launch }
            sheets[index] = image
            recent.remove(index); recent.addLast(index)
            while (recent.size > MAX_SHEETS) sheets.remove(recent.removeFirst())
        }
    }

    private fun download(url: String): ImageBitmap? = runCatching {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000
        try {
            if (connection.responseCode != 200) return null
            // Half the memory of the default, and the frames are small and soft anyway.
            val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
            connection.inputStream.use { BitmapFactory.decodeStream(it, null, options) }?.asImageBitmap()
        } finally {
            connection.disconnect()
        }
    }.getOrNull()

    companion object {
        /** About 1 MB each (a 3×3 sheet of 320×180 frames). */
        const val MAX_SHEETS = 16
    }
}

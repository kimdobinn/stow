package dev.stow.android.player

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import dev.stow.android.data.Repository
import dev.stow.android.data.VideoItem
import dev.stow.android.sync.StreamChoice
import dev.stow.android.sync.autoHeight
import dev.stow.android.sync.StreamInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * The app's one connection to PlaybackService, shared by the player screen and the mini-player.
 * Saves where you are in each video and marks it watched at 90%, wherever it's playing from.
 */
class PlayerConnection(private val context: Context, private val repository: Repository) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val _controller = MutableStateFlow<MediaController?>(null)
    val controller: StateFlow<MediaController?> = _controller.asStateFlow()

    /** The video playing (or paused), null when nothing is loaded. */
    private val _current = MutableStateFlow<String?>(null)
    val current: StateFlow<String?> = _current.asStateFlow()

    /** Video ids in play order. */
    private val _queue = MutableStateFlow<List<String>>(emptyList())
    val queue: StateFlow<List<String>> = _queue.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val markedWatched = mutableSetOf<String>()

    /** The video whose stream is being looked up (a few seconds), if any. */
    private val _resolving = MutableStateFlow<String?>(null)
    val resolving: StateFlow<String?> = _resolving.asStateFlow()

    /** Why the last stream couldn't start; cleared by the next play. */
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()
    private var lastTick = 0L

    init {
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({
            val controller = runCatching { future.get() }.getOrNull() ?: return@addListener
            controller.addListener(object : Player.Listener {
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    savePosition()
                    _current.value = mediaItem?.mediaId
                }

                override fun onRenderedFirstFrame() {
                    if (_streamInfo.value != null) android.util.Log.i("StowStream", "first frame ${System.currentTimeMillis() - streamStarted} ms after the tap")
                }

                override fun onPlayerError(error: PlaybackException) {
                    if (_streamInfo.value != null) streamFailed()
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    _isPlaying.value = isPlaying
                    if (!isPlaying) savePosition()
                }
            })
            _current.value = controller.currentMediaItem?.mediaId
            _queue.value = (0 until controller.mediaItemCount).map { controller.getMediaItemAt(it).mediaId }
            _isPlaying.value = controller.isPlaying
            _controller.value = controller
        }, ContextCompat.getMainExecutor(context))

        scope.launch {
            while (true) {
                delay(2_000)
                track()
            }
        }
    }

    /**
     * Plays `items` (the downloaded ones) from `start`, resuming where you left off. A video
     * that isn't downloaded streams on its own.
     */
    fun play(items: List<VideoItem>, start: VideoItem) {
        val controller = _controller.value ?: return
        _error.value = null
        if (!start.isPlayable) return stream(start)
        _resolving.value = null
        _streamInfo.value = null
        // The list may not hold the tapped video (one only in YouTube's feeds): it plays first then.
        val listed = items.filter { it.isPlayable }
        val playable = if (listed.any { it.id == start.id }) listed else listOf(start) + listed
        val index = playable.indexOfFirst { it.id == start.id }
        if (_current.value == start.id && _queue.value == playable.map { it.id }) {
            controller.play()
            return
        }
        savePosition()
        controller.setMediaItems(playable.map(::mediaItem), index, playable[index].resumeMs)
        controller.prepare()
        controller.play()
        _queue.value = playable.map { it.id }
        _current.value = start.id
    }

    /** Stream lookups, kept and shared with looking ahead (see [StreamLookups]). */
    val lookups = StreamLookups(context, repository, scope)

    /**
     * The quality the streamed video plays at: a height, or null for Auto. Starts at the
     * setting's choice; the player's menu changes it for this video.
     */
    private val _streamHeight = MutableStateFlow<Int?>(null)
    val streamHeight: StateFlow<Int?> = _streamHeight.asStateFlow()

    /** The quality the streamed video is playing at (what Auto picked, say); null when unknown. */
    private val _playingHeight = MutableStateFlow<Int?>(null)
    val playingHeight: StateFlow<Int?> = _playingHeight.asStateFlow()

    /** What the streamed video offers (for the quality menu); null for downloads. */
    private val _streamInfo = MutableStateFlow<StreamInfo?>(null)
    val streamInfo: StateFlow<StreamInfo?> = _streamInfo.asStateFlow()

    /** The video already recovered once from a failed stream (so a broken one doesn't loop). */
    private var recovered: String? = null
    private var streamStarted = 0L

    /** Looks the stream up with yt-dlp (or takes the lookup made ahead), then plays it straight from YouTube. */
    private fun stream(item: VideoItem, from: Long? = null) {
        val controller = _controller.value ?: return
        if (from == null && _current.value == item.id && controller.currentMediaItem?.mediaId == item.id) {
            controller.play()
            return
        }
        if (from == null) savePosition()
        controller.stop()
        controller.clearMediaItems()
        _current.value = item.id
        _queue.value = listOf(item.id)
        _streamInfo.value = null
        if (from == null) {
            recovered = null
            _streamHeight.value = repository.prefs.streamQuality.value.height
        }
        _resolving.value = item.id
        streamStarted = System.currentTimeMillis()
        scope.launch {
            try {
                val info = lookups.get(item)
                if (_resolving.value != item.id) return@launch
                _streamInfo.value = info
                // Where you left off, from what's saved now (the tapped item may be older).
                val start = from ?: (repository.item(item.id) ?: item).resumeMs
                controller.setMediaItem(media(item, info, info.choose(_streamHeight.value ?: autoHeight())), start)
                controller.prepare()
                controller.play()
            } catch (e: Exception) {
                if (_resolving.value == item.id) _error.value = "Couldn't stream this video. ${e.message.orEmpty()}".trim()
            } finally {
                if (_resolving.value == item.id) _resolving.value = null
            }
        }
    }

    /** Plays the streamed video at `height` (null: Auto) from where it is, without a new lookup. */
    fun setQuality(height: Int?) {
        val controller = _controller.value ?: return
        val id = _current.value ?: return
        val info = _streamInfo.value ?: return
        val item = repository.item(id) ?: return
        _streamHeight.value = height
        if (!info.isFresh()) return stream(item, from = controller.currentPosition)
        val position = controller.currentPosition
        val playing = controller.playWhenReady
        controller.setMediaItem(media(item, info, info.choose(height ?: autoHeight())), position)
        controller.prepare()
        controller.playWhenReady = playing
    }

    /** A stream that stopped working (its links expired early): it's looked up again where it stopped. Once per video. */
    private fun streamFailed() {
        val controller = _controller.value ?: return
        val id = controller.currentMediaItem?.mediaId ?: return
        if (_streamInfo.value == null || recovered == id) return
        recovered = id
        val item = repository.item(id) ?: return
        lookups.forget(id)
        stream(item, from = controller.currentPosition)
    }

    /**
     * Auto's quality, picked by the connection when the video starts: 1080p on Wi-Fi (or any
     * unmetered network), 720p on mobile data, 480p when the connection is slow.
     */
    fun autoHeight(): Int {
        val connectivity = context.getSystemService(android.net.ConnectivityManager::class.java)
        val capabilities = connectivity?.getNetworkCapabilities(connectivity.activeNetwork) ?: return 720
        return autoHeight(
            metered = !capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
            downstreamKbps = capabilities.linkDownstreamBandwidthKbps,
        )
    }

    private fun media(item: VideoItem, info: StreamInfo, choice: StreamChoice): MediaItem {
        _playingHeight.value = choice.height
        return MediaItem.Builder()
            .setMediaId(item.id)
            .setUri(choice.videoUrl)
            .setMediaMetadata(metadata(item))
            .setRequestMetadata(MediaItem.RequestMetadata.Builder()
                .setExtras(StreamSourceFactory.extras(choice.audioUrl, info.headers)).build())
            .build()
    }

    fun togglePlay() {
        val controller = _controller.value ?: return
        if (controller.isPlaying) controller.pause() else {
            if (controller.playbackState == Player.STATE_ENDED) controller.seekTo(0)
            controller.play()
        }
    }

    fun setSpeed(speed: Float) {
        _controller.value?.playbackParameters = PlaybackParameters(speed)
    }

    /** Stops playback and closes the mini-player. */
    fun stop() {
        savePosition()
        _resolving.value = null
        _streamInfo.value = null
        _error.value = null
        _controller.value?.run {
            stop()
            clearMediaItems()
        }
        _current.value = null
        _queue.value = emptyList()
    }

    private fun mediaItem(item: VideoItem): MediaItem = MediaItem.Builder()
        .setMediaId(item.id)
        .setUri(Uri.fromFile(File(item.local?.filePath ?: "")))
        .setMediaMetadata(metadata(item))
        .build()

    private fun metadata(item: VideoItem) = MediaMetadata.Builder()
        .setTitle(item.video.title)
        .setArtist(item.video.channelTitle)
        .setArtworkUri(item.video.thumbnailUrl?.let(Uri::parse))
        .build()

    private fun savePosition() {
        val controller = _controller.value ?: return
        val id = controller.currentMediaItem?.mediaId ?: return
        // Not while it's still loading: the position reads 0 then, and would lose your place.
        if (controller.duration <= 0) return
        repository.savePosition(id, controller.currentPosition, controller.duration)
    }

    /** Wall-clock time actually spent watching, per channel, for the weekly report. */
    private fun countWatchTime(controller: MediaController, id: String) {
        val now = System.currentTimeMillis()
        val elapsed = if (lastTick == 0L) 0L else (now - lastTick).coerceAtMost(5_000)
        lastTick = now
        if (!controller.isPlaying || elapsed <= 0) return
        repository.item(id)?.video?.channelId?.takeIf { it.isNotEmpty() }?.let { repository.stats.addSeconds(it, elapsed / 1000) }
    }

    private fun track() {
        val controller = _controller.value ?: return
        val id = controller.currentMediaItem?.mediaId ?: return
        countWatchTime(controller, id)
        val duration = controller.duration
        if (duration <= 0) return
        if (controller.isPlaying) savePosition()
        val ended = controller.playbackState == Player.STATE_ENDED
        if (id !in markedWatched && (controller.currentPosition >= duration * 0.9 || ended)) {
            markedWatched += id
            if (repository.item(id)?.watched == false) repository.setWatched(id, true)
        }
    }
}

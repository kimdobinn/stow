package dev.stow.android.player

import dev.stow.android.i18n.tr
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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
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

    /** The play order (see [PlayQueue]): what played, the video playing, your queue, the rest of the list. */
    private val order = MutableStateFlow(PlayQueue())

    /** Video ids in play order. */
    val queue: StateFlow<List<String>> = order.map { it.ids }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** The videos you queued yourself ("Play next", "Add to queue"): Up next shows them first. */
    val queued: StateFlow<Set<String>> = order.map { it.queued }.stateIn(scope, SharingStarted.Eagerly, emptySet())

    /** The videos last given to [play], for any the repository doesn't know (it's asked first: it has the latest state). */
    private val known = HashMap<String, VideoItem>()
    private fun itemOf(id: String): VideoItem? = repository.item(id) ?: known[id]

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

    /**
     * The video whose first frame is on screen (null until it comes): until then a streamed
     * video's thumbnail stands in for the black of the empty player.
     */
    private val _firstFrame = MutableStateFlow<String?>(null)
    val firstFrame: StateFlow<String?> = _firstFrame.asStateFlow()

    init {
        // Each video that starts playing goes to the top of your history.
        scope.launch { current.collect { id -> id?.let(::itemOf)?.let { repository.recordHistory(it.video) } } }

        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({
            val controller = runCatching { future.get() }.getOrNull() ?: return@addListener
            controller.addListener(object : Player.Listener {
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    // No savePosition() here: the player is already on the new video, so it would
                    // save that one at 0 (with its length, when it was buffered ahead) and lose its
                    // place. The one before was saved by the regular tick, at most 2 s ago.
                    val id = mediaItem?.mediaId
                    _current.value = id
                    // A new list (set by this connection) is set up where it's set; this is the
                    // player moving on by itself (autoplay, Next, the lock screen).
                    if (id == null || reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) return
                    becomeCurrent(id)
                    if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK) {
                        // Pick up where you left off in this one too.
                        val resume = itemOf(id)?.resumeMs ?: 0
                        if (resume > 0 && controller.currentPosition < 1_000) controller.seekTo(resume)
                    }
                    syncPlaylist()
                    lookAheadSoon()
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    // The player's list ran out but yours goes on (with a video still to look
                    // up): autoplay goes on to it.
                    if (playbackState != Player.STATE_ENDED || !repository.prefs.autoplay.value || _resolving.value != null) return
                    if (controller.currentMediaItem?.mediaId == _current.value && hasNext()) next()
                }

                override fun onRenderedFirstFrame() {
                    _firstFrame.value = controller.currentMediaItem?.mediaId
                    if (_streamInfo.value != null) android.util.Log.i("StowStream", "first frame ${System.currentTimeMillis() - streamStarted} ms after the tap")
                }

                override fun onPlayerError(error: PlaybackException) {
                    if (_streamInfo.value != null) streamFailed()
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    _isPlaying.value = isPlaying
                    if (!isPlaying) savePosition()
                    if (isPlaying) lookAheadSoon()
                    // Playing but no first-frame call (one rendered before this connection, say):
                    // the picture is there, so the stand-in goes.
                    if (isPlaying) scope.launch {
                        delay(FIRST_FRAME_FALLBACK_MS)
                        val id = controller.currentMediaItem?.mediaId
                        if (controller.isPlaying && _firstFrame.value != id) _firstFrame.value = id
                    }
                }
            })
            _current.value = controller.currentMediaItem?.mediaId
            order.value = PlayQueue((0 until controller.mediaItemCount).map { controller.getMediaItemAt(it).mediaId }.distinct())
            _isPlaying.value = controller.isPlaying
            if (controller.playbackState == Player.STATE_READY) _firstFrame.value = controller.currentMediaItem?.mediaId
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
     * Plays `start` within `items` (the list it was tapped in: the rest becomes Up next), resuming
     * where you left off. Downloaded and streamed videos can mix: a streamed one is looked up when
     * it comes up. Videos you queued that haven't played yet stay queued, after `start`.
     */
    fun play(items: List<VideoItem>, start: VideoItem) {
        val controller = _controller.value ?: return
        _error.value = null
        items.forEach { known[it.id] = it }
        known[start.id] = start
        val before = order.value
        val after = before.startWith(_current.value, items.map { it.id }, start.id)
        if (_current.value == start.id && after == before && controller.currentMediaItem?.mediaId == start.id) {
            controller.play()
            return
        }
        order.value = after
        startAt(start.id)
    }

    /**
     * "Play next": `item` plays straight after the video playing. With nothing playing it starts
     * now (in the mini player). Returns false when it started.
     */
    fun playNext(item: VideoItem): Boolean = enqueue(item) { playNext(_current.value, item.id) }

    /** "Add to queue": `item` goes at the end of your queue. With nothing playing it starts now; false then. */
    fun addToQueue(item: VideoItem): Boolean = enqueue(item) { addToQueue(_current.value, item.id) }

    private fun enqueue(item: VideoItem, change: PlayQueue.() -> PlayQueue): Boolean {
        known[item.id] = item
        if (_current.value == null) {
            play(listOf(item), item)
            return false
        }
        order.value = order.value.change()
        syncPlaylist()
        lookAheadSoon()
        return true
    }

    /** Takes a video out of Up next (the one playing stays). */
    fun removeFromQueue(id: String) {
        if (id == _current.value) return
        order.value = order.value.remove(id)
        syncPlaylist()
    }

    fun hasNext(): Boolean = order.value.ids.let { ids -> ids.indexOf(_current.value).let { it >= 0 && it < ids.lastIndex } }
    fun hasPrevious(): Boolean = order.value.ids.indexOf(_current.value) > 0

    /** The next video in the play order: at once when the player already has it, else after its lookup. */
    fun next() = step(1)

    /** The video before, in the play order. */
    fun previous() = step(-1)

    private fun step(by: Int) {
        val controller = _controller.value ?: return
        val ids = order.value.ids
        val target = ids.getOrNull(ids.indexOf(_current.value).takeIf { it >= 0 }?.plus(by) ?: return) ?: return
        val neighbour = controller.currentMediaItemIndex + by
        _error.value = null
        if (_resolving.value == null && controller.currentMediaItem?.mediaId == _current.value &&
            neighbour in 0 until controller.mediaItemCount && controller.getMediaItemAt(neighbour).mediaId == target) {
            if (by > 0) controller.seekToNextMediaItem() else controller.seekToPreviousMediaItem()
            controller.play()
        } else startAt(target)
    }

    /** After a stream couldn't start: the video playing, looked up again. */
    fun retry() {
        _current.value?.let { startAt(it) }
    }

    /** Whether a video plays without waiting: downloaded, or streamed and looked up. */
    private fun isReady(id: String): Boolean {
        val item = itemOf(id) ?: return false
        return item.isPlayable || lookups.cached(id) != null
    }

    /**
     * Starts `id` (in the play order) from `from` (null: where you left off): at once when it's
     * ready, else once its stream is looked up (or the lookup made ahead comes in).
     */
    private fun startAt(id: String, from: Long? = null) {
        val controller = _controller.value ?: return
        val item = itemOf(id) ?: return
        ahead.stop()
        if (from == null) savePosition()
        if (from == null) recovered = null
        becomeCurrent(id)
        if (isReady(id)) {
            _resolving.value = null
            load(id, from ?: item.resumeMs)
            return
        }
        controller.stop()
        controller.clearMediaItems()
        // Clearing the list tells the listener there's no video; this one is still the one playing.
        _current.value = id
        _firstFrame.value = null
        _streamInfo.value = null
        _resolving.value = id
        streamStarted = System.currentTimeMillis()
        scope.launch {
            try {
                val info = lookups.get(item)
                if (_resolving.value != id) return@launch
                // Links YouTube holds back (videos with ads, the usual clients): wait them out rather
                // than have the player fail on 403s and look the video up again.
                val wait = info.availableAt - System.currentTimeMillis()
                if (wait > 0) {
                    android.util.Log.i("StowStream", "$id: links usable in $wait ms")
                    kotlinx.coroutines.delay(wait + 250)
                    if (_resolving.value != id) return@launch
                }
                _streamInfo.value = info
                info.details?.let(details::put)
                // Where you left off, from what's saved now (the tapped item may be older).
                load(id, from ?: (itemOf(id) ?: item).resumeMs)
            } catch (e: Exception) {
                if (_resolving.value == id) _error.value = tr("Couldn't stream this video. %s", e.message.orEmpty()).trim()
            } finally {
                if (_resolving.value == id) _resolving.value = null
            }
        }
    }

    /**
     * Gives the player `id` with the ready videos around it (see [PlayQueue.readyRun]) and starts
     * it at `startMs`. `play` false keeps it paused if it was (changing quality while paused).
     */
    private fun load(id: String, startMs: Long, play: Boolean = true) {
        val controller = _controller.value ?: return
        val ids = order.value.ids
        val index = ids.indexOf(id)
        val run = PlayQueue.readyRun(ids, index) { it == id || isReady(it) }
        val media = run.mapNotNull { i -> mediaFor(ids[i]) }
        val at = media.indexOfFirst { it.mediaId == id }
        if (at < 0) return
        val playing = controller.playWhenReady
        if (controller.currentMediaItem?.mediaId != id) _firstFrame.value = null
        controller.setMediaItems(media, at, startMs)
        controller.prepare()
        controller.playWhenReady = play || playing
        _current.value = id
    }

    /**
     * Keeps the player's list in step with the play order while a video plays: the ready videos
     * before and after it, changed only where they differ (what's playing or buffered stays).
     */
    private fun syncPlaylist() {
        val controller = _controller.value ?: return
        val id = _current.value ?: return
        if (_resolving.value != null || controller.currentMediaItem?.mediaId != id) return
        val ids = order.value.ids
        val index = ids.indexOf(id)
        if (index < 0) return
        val run = PlayQueue.readyRun(ids, index) { it == id || isReady(it) }
        val here = controller.currentMediaItemIndex
        val have = (0 until controller.mediaItemCount).map { controller.getMediaItemAt(it).mediaId }
        // After the one playing.
        val (keepAfter, addAfter) = PlayQueue.edit(have.drop(here + 1), ids.subList(index + 1, run.last + 1))
        if (here + 1 + keepAfter < have.size) controller.removeMediaItems(here + 1 + keepAfter, have.size)
        if (addAfter.isNotEmpty()) controller.addMediaItems(here + 1 + keepAfter, addAfter.mapNotNull(::mediaFor))
        // Before it, compared from the one playing backwards.
        val (keepBefore, addBefore) = PlayQueue.edit(have.take(here).reversed(), ids.subList(run.first, index).reversed())
        val removeBefore = here - keepBefore
        if (removeBefore > 0) controller.removeMediaItems(0, removeBefore)
        if (addBefore.isNotEmpty()) controller.addMediaItems(0, addBefore.reversed().mapNotNull(::mediaFor))
    }

    /**
     * While a video plays, the next streamed one in the play order is looked up (through the same
     * cache and per-minute limit as looking ahead on screen), so autoplay and Next start it at
     * once. Not while the one playing is still being looked up.
     */
    private fun lookAhead() {
        if (_resolving.value != null || _controller.value?.isPlaying != true) return
        val ids = order.value.ids
        val next = PlayQueue.nextToLookUp(ids, ids.indexOf(_current.value),
                                          downloaded = { itemOf(it)?.isPlayable == true },
                                          lookedUp = { lookups.cached(it) != null }) ?: return
        itemOf(next)?.let(lookups::prefetch)
    }

    private var lookAheadJob: kotlinx.coroutines.Job? = null

    /** [lookAhead] a moment from now: a video that just started has the phone to itself first. */
    private fun lookAheadSoon() {
        lookAheadJob?.cancel()
        lookAheadJob = scope.launch {
            delay(LOOK_AHEAD_DELAY_MS)
            lookAhead()
        }
    }

    /** The player's item for `id`: its file, or its looked-up stream (null when it isn't ready). */
    private fun mediaFor(id: String): MediaItem? {
        val item = itemOf(id) ?: return null
        if (item.isPlayable) return mediaItem(item)
        val info = lookups.cached(id) ?: _streamInfo.value?.takeIf { id == _current.value && it.isFresh() } ?: return null
        // The video playing keeps the choices made for it; the rest start with the settings'.
        val mine = id == choicesFor
        val listen = mine && _listenOnly.value
        val height = if (mine) _streamHeight.value else repository.prefs.streamQuality.value.height
        val choice = (if (listen) info.listenChoice() else null) ?: info.choose(height ?: autoHeight())
        heights[id] = choice.height
        if (mine) _playingHeight.value = choice.height
        return media(item, info, choice)
    }

    /** The quality each streamed video given to the player plays at. */
    private val heights = HashMap<String, Int?>()

    /** The video whose quality and Listen only choices are held (they're per video). */
    private var choicesFor: String? = null

    /** `id` is (or is about to be) the video playing: its stream details and per-video choices. */
    private fun becomeCurrent(id: String) {
        val item = itemOf(id)
        if (choicesFor != id) {
            choicesFor = id
            _streamHeight.value = repository.prefs.streamQuality.value.height
            _listenOnly.value = false
        }
        _streamInfo.value = if (item == null || item.isPlayable) null else lookups.cached(id)
        _playingHeight.value = heights[id]
        _current.value = id
        _streamInfo.value?.let { info ->
            streamStarted = System.currentTimeMillis()
            info.details?.takeIf { details.cached(id) == null }?.let(details::put)
        }
    }

    /** Stream lookups, kept and shared with looking ahead (see [StreamLookups]). */
    val lookups = StreamLookups(context, repository, scope).also { lookups ->
        // A queued video looked up ahead joins the player's list, so it starts at once.
        lookups.onFound = { id -> if (id in order.value.ids && id != _current.value) syncPlaylist() }
    }

    /** The first seconds of the videos on screen, loaded before a tap (see [LoadAhead]). */
    private val ahead = LoadAhead(
        context, scope, onMobile = { repository.prefs.loadAheadOnMobile.value },
        playerWaits = { _resolving.value != null || (_streamInfo.value != null && _controller.value?.playbackState == Player.STATE_BUFFERING) },
        choose = { it.choose(repository.prefs.streamQuality.value.height ?: autoHeight()) },
    ).also { ahead -> lookups.onAhead = { id, info -> if (id != _current.value) ahead.want(id, info, fromStart = (itemOf(id)?.resumeMs ?: 0) == 0L) } }

    /** The watch page's details (description, chapters, storyboards), see [VideoDetailsStore]. */
    val details = VideoDetailsStore(context, repository, scope, lookups)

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

    /** Plays the streamed video at `height` (null: Auto) from where it is, without a new lookup. Brings the picture back. */
    fun setQuality(height: Int?) {
        _streamHeight.value = height
        _listenOnly.value = false
        reload()
    }

    /**
     * Listen only (streamed videos): just the sound, from the same place; much less data. For
     * this video only, like its quality.
     */
    private val _listenOnly = MutableStateFlow(false)
    val listenOnly: StateFlow<Boolean> = _listenOnly.asStateFlow()

    fun setListenOnly(on: Boolean) {
        if (_streamInfo.value?.listenChoice() == null || on == _listenOnly.value) return
        _listenOnly.value = on
        reload()
    }

    /** The streamed video again with its choices, from where it is (looked up again if its links are about to expire). */
    private fun reload() {
        val controller = _controller.value ?: return
        val id = _current.value ?: return
        val info = _streamInfo.value ?: return
        val position = controller.currentPosition
        if (!info.isFresh()) return startAt(id, from = position)
        // The thumbnail stands in until the new picture comes (or stays, listening).
        _firstFrame.value = null
        load(id, position, play = false)
    }

    /** A stream that stopped working (its links expired early): it's looked up again where it stopped. Once per video. */
    private fun streamFailed() {
        val controller = _controller.value ?: return
        val id = controller.currentMediaItem?.mediaId ?: return
        if (_streamInfo.value == null || recovered == id) return
        recovered = id
        lookups.forget(id)
        startAt(id, from = controller.currentPosition)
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

    /** Jumps within the video playing (a chapter, a time in the description). */
    fun seekTo(positionMs: Long) {
        val controller = _controller.value ?: return
        controller.seekTo(positionMs.coerceAtLeast(0))
    }

    /** Where `id` is playing, when it's the video loaded (for sharing from the current time); null otherwise. */
    fun positionOf(id: String): Long? {
        val controller = _controller.value ?: return null
        if (controller.currentMediaItem?.mediaId != id || controller.duration <= 0) return null
        return controller.currentPosition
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
        order.value = PlayQueue()
        known.clear()
        heights.clear()
        choicesFor = null
    }

    private companion object {
        /** How long playing goes on before the picture counts as there without a first-frame call. */
        const val FIRST_FRAME_FALLBACK_MS = 700L
        /** How long a video plays before the next one in the play order is looked up. */
        const val LOOK_AHEAD_DELAY_MS = 3_000L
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

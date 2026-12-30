package dev.stow.music.player

import android.content.ComponentName
import android.content.Context
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import dev.stow.android.i18n.tr
import dev.stow.android.sync.YtDlp
import dev.stow.music.downloads.SongFiles
import dev.stow.music.library.Library
import dev.stow.music.library.LibraryEdits
import dev.stow.music.library.MusicPrefs
import dev.stow.music.library.SavedQueue
import dev.stow.music.library.Song
import dev.stow.music.ui.Routes
import dev.stow.music.youtube.YouTubeMusic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch

/**
 * The app's side of the player: the queue (see [MusicQueue]) and what's done with it, on the main
 * thread. The sound itself is in [MusicService], which goes on when the screens are gone.
 */
class MusicPlayer(
    private val context: Context, private val library: Library, private val prefs: MusicPrefs, private val files: SongFiles,
    private val lookups: SongLookups, private val youTube: YouTubeMusic, private val scope: CoroutineScope,
) {
    private var controller: MediaController? = null
    private var connecting: Job? = null
    /** Asked for before the player was connected. */
    private val waiting = ArrayList<(MediaController) -> Unit>()

    private val _queue = MutableStateFlow(MusicQueue())
    val queue: StateFlow<MusicQueue> = _queue.asStateFlow()
    private val _current = MutableStateFlow<String?>(null)
    val current: StateFlow<String?> = _current.asStateFlow()
    private val _playing = MutableStateFlow(false)
    /** Playing, or about to (loading): what the play button shows. */
    val playing: StateFlow<Boolean> = _playing.asStateFlow()
    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()
    private val _source = MutableStateFlow("")
    /** What the queue was started from ("Liked songs", a playlist's name). */
    val source: StateFlow<String> = _source.asStateFlow()
    private val _from = MutableStateFlow<String?>(null)
    /** The screen that is, as a route. */
    val from: StateFlow<String?> = _from.asStateFlow()
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private val tracker = PlayTracker(System::currentTimeMillis)
    private val failed = HashSet<String>()
    private var failuresInARow = 0
    private var filling: Job? = null

    val positionMs: Long get() = controller?.currentPosition ?: library.now.queue?.positionMs ?: 0
    val durationMs: Long get() = controller?.duration?.takeIf { it > 0 } ?: _current.value?.let { library.now.songs[it]?.durationMs } ?: 0

    init {
        // As it was left, without starting the player for it.
        library.now.queue?.let {
            _queue.value = MusicQueue(it.ids, it.original.ifEmpty { it.ids }, it.shuffled)
            _current.value = it.ids[it.index]
            _source.value = it.source
            _from.value = it.from
        }
    }

    fun connect() {
        if (controller != null || connecting?.isActive == true) return
        connecting = scope.launch {
            val connected = try {
                MediaController.Builder(context, SessionToken(context, ComponentName(context, MusicService::class.java))).buildAsync().await()
            } catch (e: Exception) {
                Log.e(TAG, "Couldn't connect to the player", e)
                waiting.clear()
                return@launch
            }
            controller = connected
            connected.addListener(listener)
            connected.repeatMode = prefs.repeat.value
            // The app was closed: put its queue back, paused.
            if (connected.mediaItemCount == 0) library.now.queue?.let { saved ->
                connected.setMediaItems(items(saved.ids), saved.index, saved.positionMs)
            }
            val asked = waiting.toList()
            waiting.clear()
            asked.forEach { it(connected) }
        }
    }

    private fun with(action: (MediaController) -> Unit) {
        controller?.let { return action(it) }
        waiting += action
        connect()
    }

    // Playing

    /** Plays `songs` from `start` (or at random), in place of the queue. */
    fun play(songs: List<Song>, start: Song? = null, source: String = "", shuffle: Boolean = false, from: String? = null) {
        if (songs.isEmpty()) return
        library.edit { LibraryEdits.know(it, songs) }
        val first = start ?: if (shuffle) songs.random() else songs.first()
        val queue = MusicQueue.of(songs.map { it.id }).let { if (shuffle) it.shuffle(first.id) else it }
        failed.clear()
        failuresInARow = 0
        leaving(chosen = true)
        _queue.value = queue
        _current.value = first.id
        _source.value = source
        _from.value = from
        _playing.value = true
        with { player ->
            player.setMediaItems(items(queue.ids), queue.ids.indexOf(first.id), 0)
            player.prepare()
            player.play()
            save()
            fill()
        }
    }

    /** `song`, then songs like it: YouTube's mix. */
    fun radio(song: Song) {
        play(listOf(song), source = tr("%s radio", song.title), from = Routes.similar(song))
        fill(now = true)
    }

    fun toggle() = with { player ->
        if (player.isPlaying || (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING)) player.pause()
        else {
            if (player.playbackState == Player.STATE_ENDED) player.seekTo(0, 0)
            if (player.playbackState == Player.STATE_IDLE) player.prepare()
            player.play()
        }
    }

    fun next() = with { if (it.hasNextMediaItem()) { it.seekToNextMediaItem(); go(it) } }
    /** To the song's start, or from there to the one before. */
    fun previous() = with { it.seekToPrevious(); go(it) }
    fun seekTo(ms: Long) = with { it.seekTo(ms) }
    fun jumpTo(id: String) = with { player ->
        val at = _queue.value.ids.indexOf(id)
        if (at >= 0) { player.seekTo(at, 0); go(player) }
    }
    /** Plays `song` now if it isn't on already; the queue goes on after it. */
    fun bring(song: Song) {
        if (_current.value == song.id) return
        if (_current.value == null) return play(listOf(song))
        playNext(listOf(song))
        jumpTo(song.id)
    }
    private fun go(player: Player) { if (player.playbackState == Player.STATE_IDLE) player.prepare(); player.play() }

    fun cycleRepeat() = with { player ->
        val next = when (player.repeatMode) { Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL; Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE; else -> Player.REPEAT_MODE_OFF }
        player.repeatMode = next
        prefs.repeat.value = next
    }

    // The queue

    fun toggleShuffle() = change { if (it.shuffled) it.unshuffle() else it.shuffle(_current.value) }
    fun move(from: Int, to: Int) = change { it.move(from, to) }

    fun playNext(songs: List<Song>) = add(songs) { it.playNext(_current.value, songs.map(Song::id)) }
    fun append(songs: List<Song>) = add(songs) { it.append(songs.map(Song::id)) }

    private fun add(songs: List<Song>, edit: (MusicQueue) -> MusicQueue) {
        if (_current.value == null) return play(songs)
        library.edit { LibraryEdits.know(it, songs) }
        change(edit)
    }

    fun remove(id: String) {
        if (id != _current.value) return change { it.remove(id) }
        with { player ->
            if (_queue.value.ids.size <= 1) return@with clear()
            val at = player.currentMediaItemIndex
            _queue.value = _queue.value.remove(id)
            player.removeMediaItem(at)
            save()
        }
    }

    fun clear() = with { player ->
        player.stop()
        player.clearMediaItems()
        _queue.value = MusicQueue()
        _current.value = null
        library.edit { it.copy(queue = null) }
    }

    private var offline = false
    /** The queue without the songs that aren't on the phone, and whole. */
    private var aside: Pair<MusicQueue, MusicQueue>? = null

    /**
     * The offline mode adds nothing from YouTube. `trim`: what's in the queue from there goes too,
     * except the song playing, and comes back with the online mode if the queue wasn't changed since.
     */
    fun setOffline(on: Boolean, trim: Boolean) {
        offline = on
        if (on) filling?.cancel()
        if (on && trim) change { whole ->
            whole.only { it == _current.value || library.now.isDownloaded(it) }.also { if (it.ids != whole.ids) aside = it to whole }
        } else if (!on && aside != null) change { now ->
            val (left, whole) = aside ?: return@change now
            aside = null
            if (now == left && _current.value in whole.ids) whole else now
        }
    }

    /** Changes the queue around the song playing, which goes on untouched. */
    private fun change(edit: (MusicQueue) -> MusicQueue) = with { player ->
        val current = _current.value ?: return@with
        val queue = edit(_queue.value)
        if (queue.ids == _queue.value.ids) { _queue.value = queue; return@with }
        val (before, after) = MusicQueue.around(queue.ids, current)
        val at = player.currentMediaItemIndex
        val have = (at + 1 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }
        // The songs right after this one that stay (one may be loaded already) aren't touched either.
        val same = have.zip(after).takeWhile { (a, b) -> a == b }.size
        if (same < have.size || same < after.size) player.replaceMediaItems(at + 1 + same, player.mediaItemCount, items(after.drop(same)))
        if ((0 until at).map { player.getMediaItemAt(it).mediaId } != before) player.replaceMediaItems(0, at, items(before))
        _queue.value = queue
        save()
    }

    /** With the queue nearly over, songs like its last one go on it. */
    private fun fill(now: Boolean = false) {
        if (offline || !now && (!prefs.autoplay.value || prefs.repeat.value != Player.REPEAT_MODE_OFF)) return
        val queue = _queue.value
        val at = queue.ids.indexOf(_current.value)
        if (at < 0 || queue.ids.size - at > 2 || filling?.isActive == true) return
        val last = queue.ids.last()
        filling = scope.launch {
            val songs = try { youTube.radio(last) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                Log.w(TAG, "No songs like $last: ${e.message}")
                return@launch
            }
            // Another queue was started meanwhile.
            if (offline || _queue.value.ids.lastOrNull() != last) return@launch
            val new = (if (prefs.officialOnly.value) dev.stow.music.youtube.Official.only(songs, library.now.songs[last]) else songs).filter { it.durationMs in dev.stow.music.library.QuickPicks.LENGTH_MS && it.id !in _queue.value.ids }
            if (new.isEmpty()) return@launch
            library.edit { LibraryEdits.know(it, new) }
            change { it.append(new.map(Song::id)) }
        }
    }

    private fun items(ids: List<String>): List<MediaItem> = library.now.songs(ids).map { MusicService.item(it, files) }

    private fun save() {
        val queue = _queue.value
        val at = queue.ids.indexOf(_current.value)
        if (at < 0) return
        val saved = SavedQueue(queue.ids, queue.original, at, controller?.currentPosition ?: 0, queue.shuffled, _source.value, _from.value)
        library.edit { it.copy(queue = saved) }
    }

    private fun leaving(chosen: Boolean) {
        val id = _current.value ?: return
        if (tracker.leave(chosen) == PlayTracker.Verdict.SKIPPED) library.skipped(id)
    }

    private var ticking: Job? = null
    private val listener = object : Player.Listener {
        override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED && item?.mediaId == _current.value) {
                tracker.start(item?.mediaId, controller?.isPlaying == true)
                return
            }
            if (item?.mediaId != _current.value) leaving(chosen = reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK)
            _current.value = item?.mediaId
            tracker.start(item?.mediaId, controller?.isPlaying == true)
            save()
            fill()
        }

        override fun onEvents(player: Player, events: Player.Events) {
            if (events.containsAny(Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_PLAYER_ERROR)) {
                _playing.value = player.playWhenReady && player.playbackState in setOf(Player.STATE_READY, Player.STATE_BUFFERING)
                _loading.value = player.playWhenReady && player.playbackState == Player.STATE_BUFFERING
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            tracker.playing(isPlaying)
            ticking?.cancel()
            if (isPlaying) {
                failuresInARow = 0
                ticking = scope.launch {
                    while (true) {
                        delay(5_000)
                        if (tracker.countsNow(durationMs)) _current.value?.let(library.now.songs::get)?.let(library::played)
                        save()
                    }
                }
            } else save()
        }

        override fun onPlayerError(error: PlaybackException) {
            val player = controller ?: return
            val id = _current.value ?: return
            Log.w(TAG, "$id didn't play: ${error.errorCodeName} ${error.cause?.message}")
            val offline = error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED || error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
                generateSequence<Throwable>(error) { it.cause }.any { it is Offline || it is java.net.UnknownHostException }
            // "Confirm you're not a bot": asking for this one again, or for the next, would only make it last.
            val refused = !offline && YtDlp.holdsOff
            if (offline || refused) {
                // On to the next one that's on the phone.
                val here = _queue.value.ids.let { it.drop(it.indexOf(id) + 1) }.firstOrNull { files.song(it).exists() || SongSource.isWhole(context, it) }
                _messages.tryEmit(when {
                    refused -> tr("YouTube is limiting requests from this connection for a few minutes. Downloaded songs still play.")
                    here != null -> tr("No connection: playing your downloaded songs")
                    else -> tr("No connection. Downloaded songs still play.")
                })
                if (here != null) jumpTo(here)
                return
            }
            // Its link stopped working: once more, looked up another way.
            if (failed.add(id)) {
                lookups.forget(id)
                player.prepare()
                return
            }
            _messages.tryEmit(tr("Couldn't play %s", library.now.songs[id]?.title.orEmpty()))
            if (player.hasNextMediaItem() && ++failuresInARow < 3) {
                player.seekToNextMediaItem()
                player.prepare()
            }
        }
    }

    private companion object { const val TAG = "StowMusic" }
}

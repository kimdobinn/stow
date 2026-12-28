package dev.stow.music.player

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import dev.stow.android.i18n.tr
import dev.stow.music.MainActivity
import dev.stow.music.MusicApp
import dev.stow.music.downloads.SongFiles
import dev.stow.music.karaoke.KaraokeRenderer
import dev.stow.music.library.Song
import dev.stow.music.loudness.LoudnessTap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch

/** Plays in the background, with the system's controls in the shade, on the lock screen and on headphones. */
@OptIn(UnstableApi::class)
class MusicService : MediaSessionService() {
    private var session: MediaSession? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreate() {
        super.onCreate()
        val app = application as MusicApp
        val tap = LoudnessTap(app.loudness) { app.karaoke.on.value }
        val player = ExoPlayer.Builder(this, object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink =
                DefaultAudioSink.Builder(context).setAudioProcessors(arrayOf(TeeAudioProcessor(tap)))
                    .setEnableFloatOutput(enableFloatOutput).setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParams).build()

            override fun buildAudioRenderers(context: Context, extensionRendererMode: Int, selector: MediaCodecSelector, enableDecoderFallback: Boolean, sink: AudioSink,
                                             handler: Handler, listener: AudioRendererEventListener, out: ArrayList<Renderer>) {
                out += KaraokeRenderer(context, selector, enableDecoderFallback, handler, listener, sink, app.karaoke)
            }
        })
            .setMediaSourceFactory(DefaultMediaSourceFactory(SongSource.Factory(this, app.files, app.lookups))
                .setLoadErrorHandlingPolicy(NoRetryOffline()))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setHandleAudioBecomingNoisy(true)
            // The next song loads with the screen off.
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        fun level() {
            tap.song = player.currentMediaItem?.mediaId
            player.volume = app.loudness.volume(tap.song)
        }
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(item: MediaItem?, reason: Int) = level()
        })
        scope.launch { merge(app.loudness.reports, app.prefs.evenLoudness.state).collect { level() } }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val session = MediaSession.Builder(this, player).setSessionActivity(open)
            .setBitmapLoader(SquareArt(DataSourceBitmapLoader.Builder(this).build()))
            .setCallback(Callback(app)).build()
        this.session = session
        // The queue's rules (counting plays, going on with similar songs) live with the app's player.
        app.player.connect()
        scope.launch {
            combine(app.player.current, app.library.state) { id, library -> id != null && id in library.liked }.distinctUntilChanged()
                .collect { session.setMediaButtonPreferences(listOf(likeButton(it))) }
        }
    }

    private fun likeButton(liked: Boolean) = CommandButton.Builder(if (liked) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED)
        .setDisplayName(tr("Like")).setSessionCommand(LIKE).build()

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    /** Swiping the app away stops it unless something is playing. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }

    private class Callback(private val app: MusicApp) : MediaSession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
            MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(LIKE).build()).build()

        override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo, command: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
            if (command == LIKE) session.player.currentMediaItem?.mediaId?.let(app.library.now.songs::get)?.let(app.library::toggleLike)
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        /** What comes from outside this process has only a song's id. */
        override fun onAddMediaItems(session: MediaSession, controller: MediaSession.ControllerInfo, items: List<MediaItem>): ListenableFuture<List<MediaItem>> =
            Futures.immediateFuture(items.map { it.buildUpon().setUri(SongSource.uri(it.mediaId)).build() })

        /** Headphones' play button, or the shade's, with the app closed: the queue as it was left. */
        override fun onPlaybackResumption(session: MediaSession, controller: MediaSession.ControllerInfo, isForPlayback: Boolean): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val queue = app.library.now.queue ?: return Futures.immediateFailedFuture(UnsupportedOperationException("nothing played yet"))
            return Futures.immediateFuture(MediaSession.MediaItemsWithStartPosition(
                app.library.now.songs(queue.ids).map { item(it, app.files) }, queue.index, queue.positionMs))
        }
    }

    companion object {
        private val LIKE = SessionCommand("dev.stow.music.LIKE", Bundle.EMPTY)

        fun item(song: Song, files: SongFiles): MediaItem = MediaItem.Builder()
            .setMediaId(song.id)
            .setUri(SongSource.uri(song.id))
            .setMediaMetadata(MediaMetadata.Builder().setTitle(song.title).setArtist(song.artist)
                .setArtworkUri(files.art(song.id).takeIf { it.exists() }?.let(Uri::fromFile) ?: Uri.parse(song.fallbackArt))
                .setIsPlayable(true).setIsBrowsable(false).setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC).build())
            .build()
    }
}

/** Without a connection, trying again right away only keeps the listener waiting. */
@OptIn(UnstableApi::class)
private class NoRetryOffline : DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long =
        if (generateSequence<Throwable>(info.exception) { it.cause }.any { it is Offline }) C.TIME_UNSET else super.getRetryDelayMsFor(info)
}

/** YouTube's 16:9 pictures cut to the square the system's controls expect. */
@OptIn(UnstableApi::class)
private class SquareArt(private val loader: BitmapLoader) : BitmapLoader {
    override fun supportsMimeType(mimeType: String) = loader.supportsMimeType(mimeType)
    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> = square(loader.decodeBitmap(data))
    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> = square(loader.loadBitmap(uri))
    private fun square(bitmap: ListenableFuture<Bitmap>): ListenableFuture<Bitmap> = Futures.transform(bitmap, {
        val side = minOf(it.width, it.height)
        Bitmap.createBitmap(it, (it.width - side) / 2, (it.height - side) / 2, side, side)
    }, MoreExecutors.directExecutor())
}

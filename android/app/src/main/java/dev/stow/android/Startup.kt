package dev.stow.android

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The first screen gets the phone to itself. Launch work that keeps the CPU busy (unpacking and
 * updating yt-dlp, its Python runs for the channel checks, a sync with the Mac, downloads queued
 * by themselves) waits until Home has drawn and settled. Started all at once, it starved the main
 * thread while Compose built Home: the main thread waited for a CPU two to three times as long as
 * it ran, past the 8 s Android gives a JobService's onStartJob (which runs on the main thread),
 * and Android showed "Stow isn't responding".
 */
object Startup {
    private val firstFrame = CompletableDeferred<Unit>()

    /** MainActivity's first frame is on screen. */
    fun onFirstFrame() {
        firstFrame.complete(Unit)
    }

    /**
     * Returns once the first screen has settled: [SETTLE_MS] after its first frame, or after
     * [NO_SCREEN_MS] when the app was started without one (a background job or a push).
     */
    suspend fun settled() {
        if (done) return
        withTimeoutOrNull(NO_SCREEN_MS) { firstFrame.await() }
        delay(SETTLE_MS)
        // Started in the background: a screen opened later still gets its own head start.
        if (firstFrame.isCompleted) done = true
    }

    @Volatile private var done = false

    /** How long Home gets after its first frame: its thumbnails load and its first scroll is smooth. */
    const val SETTLE_MS = 2_500L
    /** Started for a job or a push: no screen comes, so there's nothing to wait for for long. */
    const val NO_SCREEN_MS = 4_000L
}

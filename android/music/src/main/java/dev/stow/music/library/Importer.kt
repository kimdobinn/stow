package dev.stow.music.library

import android.util.Log
import dev.stow.android.account.NetscapeCookies
import dev.stow.android.i18n.tr
import dev.stow.android.standalone.SignedOutByYouTube
import dev.stow.music.youtube.YouTubeMusic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Brings playlists over from YouTube, once: YouTube Music's playlists are YouTube's own. The sign-in is
 * used for that and forgotten: it's only ever in memory, and nothing is changed in the account.
 */
class Importer(private val library: Library, private val youTube: YouTubeMusic, private val scope: CoroutineScope) {
    sealed interface State {
        data object Idle : State
        data class Choosing(val lists: List<RemoteList>, val picked: Set<String>) : State
        /** `done` of `total` lists; `songs` read of the one called `name`. */
        data class Importing(val name: String, val done: Int, val total: Int, val songs: Int) : State
        data class Done(val lists: Int, val songs: Int, val failed: List<String>) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()
    private var cookies: String? = null
    private var job: Job? = null

    /** The sign-in screens' answer: the account's playlists are read right away, which also checks it. Null when it worked. */
    suspend fun signIn(text: String, fromFile: Boolean): String? {
        if (!NetscapeCookies.isSignedIn(NetscapeCookies.parse(text), System.currentTimeMillis())) {
            return if (fromFile) tr("There's no YouTube sign-in in that file.") else tr("YouTube didn't sign you in. Try again.")
        }
        val lists = try {
            youTube.accountLists(text)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SignedOutByYouTube) {
            return tr("YouTube didn't accept the sign-in. Try again.")
        } catch (e: Exception) {
            Log.w("StowMusic", "The account's playlists didn't load", e)
            return e.message ?: tr("Something went wrong.")
        }
        cookies = text
        // The two lists of likes are always there, and named by what they are.
        val all = listOf(RemoteList(YouTubeMusic.LIKED_MUSIC, tr("Liked music"), "YouTube Music", "", null),
                         RemoteList(YouTubeMusic.LIKED, tr("Liked videos"), "YouTube", "", null)) +
            lists.filterNot { it.id == YouTubeMusic.LIKED || it.id == YouTubeMusic.LIKED_MUSIC }
        _state.value = State.Choosing(all, all.map { it.id }.toSet() - YouTubeMusic.LIKED)
        return null
    }

    fun pick(id: String, on: Boolean) = choosing { it.copy(picked = if (on) it.picked + id else it.picked - id) }
    fun pickAll(on: Boolean) = choosing { it.copy(picked = if (on) it.lists.map(RemoteList::id).toSet() else emptySet()) }
    private fun choosing(change: (State.Choosing) -> State.Choosing) { (_state.value as? State.Choosing)?.let { _state.value = change(it) } }

    fun start() {
        val choice = _state.value as? State.Choosing ?: return
        run(choice.lists.filter { it.id in choice.picked }, cookies)
    }

    /** A link to a playlist anyone can open. */
    fun link(id: String) = run(listOf(RemoteList(id, "", "", "", null)), null)

    private fun run(lists: List<RemoteList>, cookies: String?) {
        if (lists.isEmpty() || job?.isActive == true) return
        job = scope.launch {
            var songs = 0
            var imported = 0
            val failed = ArrayList<String>()
            lists.forEachIndexed { i, list ->
                _state.value = State.Importing(list.title, i, lists.size, 0)
                try {
                    val page = youTube.wholeList(list.id, cookies) { _state.value = State.Importing(list.title, i, lists.size, it) }
                    if (list.id == YouTubeMusic.LIKED_MUSIC || list.id == YouTubeMusic.LIKED) library.likeAll(page.songs)
                    else library.import(list.title.ifEmpty { page.title ?: tr("Playlist") }, list.id, page.songs)
                    songs += page.songs.size
                    imported++
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("StowMusic", "A playlist didn't import: ${e.message}")
                    failed += list.title.ifEmpty { e.message.orEmpty() }
                }
            }
            this@Importer.cookies = null
            _state.value = State.Done(imported, songs, failed)
        }
    }

    /** Leaving the screen: the sign-in goes. What's being imported goes on. */
    fun leave() {
        if (job?.isActive == true) return
        cookies = null
        _state.value = State.Idle
    }

    fun cancel() {
        job?.cancel()
        job = null
        leave()
    }
}

package dev.stow.android.standalone

import dev.stow.android.data.Video
import dev.stow.android.data.YouTubeFeeds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Home and Subscriptions past their first pages, like YouTube's endless lists: as a list's end
 * comes on screen, [loadMore] asks for the next page YouTube has and adds it below. Only for this
 * run of the app. Each new read of the first pages ([start]) brings new tokens and keeps what's
 * been added; [clear] (signed out, another mode) drops it all.
 */
class FeedPages(private val reader: AccountFeedReader) {
    enum class Feed { HOME, SUBSCRIPTIONS }

    data class State(
        /** The videos past the first pages, in YouTube's order. */
        val more: YouTubeFeeds = YouTubeFeeds(),
        /** The feeds with a next page to ask for. */
        val hasMore: Set<Feed> = emptySet(),
        val loading: Set<Feed> = emptySet(),
        /** The feeds whose last ask failed; [loadMore] tries again when asked. */
        val failed: Set<Feed> = emptySet(),
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    private var next: AccountFeedReader.Next? = null
    private val tokens = HashMap<Feed, String>()
    /** Bumped by [clear], so an ask under way when it happens adds nothing. */
    private var era = 0

    /** The first pages were just read: their tokens come next. Without any (the read failed), the old ones stay. */
    @Synchronized fun start(next: AccountFeedReader.Next?) {
        next ?: return
        this.next = next
        tokens.clear()
        next.home?.let { tokens[Feed.HOME] = it }
        next.subscriptions?.let { tokens[Feed.SUBSCRIPTIONS] = it }
        _state.update { it.copy(hasMore = hasMore(it.more), failed = emptySet()) }
    }

    @Synchronized fun clear() {
        era++
        next = null
        tokens.clear()
        _state.value = State()
    }

    /**
     * Adds the feed's next page, skipping videos already in `shown` and members-only ones (the
     * account's level may not reach them). Pages with nothing new are passed over, a few at most.
     * Whether anything was added.
     */
    suspend fun loadMore(feed: Feed, shown: Set<String>): Boolean {
        val (asking, first, askedIn) = synchronized(this) {
            val s = _state.value
            if (feed in s.loading) return false
            val asking = next ?: return false
            val token = tokens[feed] ?: return false
            _state.value = s.copy(loading = s.loading + feed, failed = s.failed - feed)
            Triple(asking, token, era)
        }
        var token: String? = first
        var added = 0
        try {
            var pages = 0
            while (token != null && added == 0 && pages < PAGES_PER_ASK) {
                val page = reader.more(asking, token)
                pages++
                token = page.token
                synchronized(this) {
                    if (askedIn != era) return false
                    // A new read's tokens, if one came in meanwhile, take over from this chain's.
                    if (next === asking) {
                        if (token != null) tokens[feed] = token!! else tokens.remove(feed)
                    }
                    val have = _state.value.more
                    val list = if (feed == Feed.HOME) have.recommended else have.subscriptions
                    val seen = HashSet(shown).apply { list.mapTo(this) { it.id } }
                    val fresh = page.videos.filter { !it.isMembersOnly && seen.add(it.id) }
                    added += fresh.size
                    val longer = (list + fresh).take(LIMIT)
                    if (longer.size >= LIMIT) tokens.remove(feed)
                    val more = if (feed == Feed.HOME) have.copy(recommended = longer) else have.copy(subscriptions = longer)
                    _state.update { it.copy(more = more.copy(channelAvatars = page.avatars + have.channelAvatars), hasMore = hasMore(more)) }
                }
            }
            Logs.i("Read more of YouTube's ${feed.name.lowercase()}: $added videos in $pages pages${if (token == null) ", the end" else ""}")
            return added > 0
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logs.w("Couldn't read more of YouTube's ${feed.name.lowercase()}: ${e.message}")
            synchronized(this) { if (askedIn == era) _state.update { it.copy(failed = it.failed + feed) } }
            return false
        } finally {
            synchronized(this) { _state.update { it.copy(loading = it.loading - feed) } }
        }
    }

    private fun hasMore(more: YouTubeFeeds): Set<Feed> = tokens.keys.filterTo(HashSet()) { feed ->
        (if (feed == Feed.HOME) more.recommended else more.subscriptions).size < LIMIT
    }

    companion object {
        /** Like scrolling far down YouTube's Home: plenty, without growing without end. */
        const val LIMIT = 1000
        const val PAGES_PER_ASK = 3

        /** A feed's first pages with the pages after them below, each video once. */
        fun joined(first: YouTubeFeeds, more: YouTubeFeeds): YouTubeFeeds {
            if (more.isEmpty) return first
            fun join(a: List<Video>, b: List<Video>): List<Video> {
                if (b.isEmpty()) return a
                val ids = a.mapTo(HashSet()) { it.id }
                return a + b.filter { ids.add(it.id) }
            }
            return YouTubeFeeds(join(first.recommended, more.recommended), join(first.subscriptions, more.subscriptions),
                                more.channelAvatars + first.channelAvatars)
        }
    }
}

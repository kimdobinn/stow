package dev.stow.android.standalone

import dev.stow.android.i18n.tr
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
 * run of the app. The first pages are read again every minute or few ([start]): a list already
 * scrolled past its first page carries on from where it got to. [clear] (signed out) drops it all.
 */
class FeedPages(private val reader: AccountFeedReader) {
    enum class Feed(val title: String) { HOME(tr("Home")), SUBSCRIPTIONS(tr("Subscriptions")) }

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
    /** Each feed's next page to ask for. */
    private val next = HashMap<Feed, AccountFeedReader.Next>()
    /** The last first page's `next` given to [start], so being told of the same one again changes nothing. */
    private val started = HashMap<Feed, AccountFeedReader.Next>()
    /** Bumped by [clear], so an ask under way when it happens adds nothing. */
    private var era = 0

    /**
     * A feed's first page was just read, and `next` comes after it (null: the read gave none, what
     * was there stays). Once pages have been added below, the list keeps its own place: starting
     * over from the second page each minute would read the same pages again and never get further.
     */
    @Synchronized fun start(feed: Feed, next: AccountFeedReader.Next?) {
        if (next == null || started[feed] === next) return
        started[feed] = next
        val s = _state.value
        val added = if (feed == Feed.HOME) s.more.recommended else s.more.subscriptions
        if (added.isNotEmpty() && feed !in s.failed) return
        this.next[feed] = next
        _state.update { it.copy(hasMore = hasMore(it.more), failed = it.failed - feed) }
    }

    @Synchronized fun clear() {
        era++
        next.clear()
        started.clear()
        _state.value = State()
    }

    /**
     * Adds the feed's next page, skipping videos already in `shown` and members-only ones (the
     * account's level may not reach them). Pages with nothing new are passed over, a few at most.
     * Whether anything was added.
     */
    suspend fun loadMore(feed: Feed, shown: Set<String>): Boolean {
        val (first, askedIn) = synchronized(this) {
            val s = _state.value
            if (feed in s.loading) return false
            val first = next[feed] ?: return false
            _state.value = s.copy(loading = s.loading + feed, failed = s.failed - feed)
            first to era
        }
        var asking: AccountFeedReader.Next? = first
        var added = 0
        try {
            var pages = 0
            while (asking != null && added == 0 && pages < PAGES_PER_ASK) {
                val asked: AccountFeedReader.Next = asking
                val page = reader.more(asked)
                pages++
                asking = page.next
                synchronized(this) {
                    if (askedIn != era) return false
                    // This list's own place, whatever a new read of the first page brought meanwhile.
                    val after = page.next
                    if (after != null) next[feed] = after else next.remove(feed)
                    val have = _state.value.more
                    val list = if (feed == Feed.HOME) have.recommended else have.subscriptions
                    val seen = HashSet(shown).apply { list.mapTo(this) { it.id } }
                    val fresh = page.videos.filter { !it.isMembersOnly && seen.add(it.id) }
                    added += fresh.size
                    val longer = (list + fresh).take(LIMIT)
                    if (longer.size >= LIMIT) next.remove(feed)
                    val more = if (feed == Feed.HOME) have.copy(recommended = longer) else have.copy(subscriptions = longer)
                    _state.update { it.copy(more = more.copy(channelAvatars = page.avatars + have.channelAvatars), hasMore = hasMore(more)) }
                }
            }
            Logs.i("Read more of YouTube's ${feed.name.lowercase()}: $added videos in $pages pages${if (asking == null) ", the end" else ""}")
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

    private fun hasMore(more: YouTubeFeeds): Set<Feed> = next.keys.filterTo(HashSet()) { feed ->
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

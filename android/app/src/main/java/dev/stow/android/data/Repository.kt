package dev.stow.android.data

import dev.stow.android.i18n.tr
import android.content.Context
import android.util.Log
import dev.stow.android.sync.Downloads
import dev.stow.android.sync.YtDlp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import java.io.File
import dev.stow.android.BuildConfig
import dev.stow.android.account.AccountNotification
import dev.stow.android.account.CookieVault
import dev.stow.android.standalone.AccountFeedReader
import dev.stow.android.standalone.FeedPages
import dev.stow.android.standalone.MacHandover
import dev.stow.android.standalone.AccountState
import kotlinx.coroutines.sync.Mutex
import dev.stow.android.standalone.ChannelInfo
import dev.stow.android.standalone.CheckWorker
import dev.stow.android.standalone.Standalone
import dev.stow.android.standalone.StandaloneStore
import dev.stow.android.standalone.YouTubeWeb
import dev.stow.android.standalone.YtDlpTool
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.transform

/** The app's state: the channels and videos (read from YouTube by [standalone]) and what this phone downloaded. */
class Repository(private val context: Context) {
    val prefs = Prefs(context)
    val local = LocalStore(context)
    /** Where you left off in streamed videos. */
    val positions = PositionStore(File(context.filesDir, "positions.json"))
    val playlistStore = PlaylistStore(context)
    val stats = WatchStats(context)
    /** The videos of streamed positions, so Continue watching has them after a relaunch. */
    private val watching = WatchingVideos(File(context.filesDir, "watching.json"))
    /** Every video played here, newest first (the You page's History). */
    val watchHistory = WatchHistory(File(context.filesDir, "history.json"))

    /** Videos' titles in the language picked in Settings; the lists bring whichever YouTube gave them. */
    private val titles = VideoTitles(File(context.filesDir, "titles.json"), dev.stow.android.standalone.TitleLookup(YouTubeWeb())::titles)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Debug builds: `files/demo` shows sample channels instead of YouTube's (downloads stay real). */
    val demo = BuildConfig.DEBUG && File(context.filesDir, "demo").exists()

    /** The YouTube cookies the phone signs in with (encrypted; the only copy). */
    val vault = CookieVault(context)

    /** Follows the channels and reads YouTube (idle in demo mode). */
    val standalone = Standalone(
        StandaloneStore(File(context.filesDir, if (demo) "standalone-demo.json" else "standalone.json")), vault, YouTubeWeb(), YtDlpTool(context, prefs),
        object : Standalone.Host {
            override fun watchedHere() = prefs.watchedHere.value
            override fun addWatchedHere(ids: Collection<String>) = prefs.addWatchedHere(ids)
            override fun downloadedIds() = local.videos.value.filterValues { it.state == DownloadState.DOWNLOADED }.keys
            override fun onSignedOutByYouTube() {
                prefs.setExpiredBannerDismissed(false)
                AccountNotification.show(context)
            }
            override fun clearWebData() = dev.stow.android.ui.SignInWeb.clearAll()
        },
        scope,
    )

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    /** Short confirmations from the Repository itself ("Following … too"), shown as snackbars. */
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private val _channels = MutableStateFlow<List<Channel>>(emptyList())
    /** The followed channels, in your order. */
    val channels: StateFlow<List<Channel>> = _channels.asStateFlow()
    val playlists: StateFlow<List<Playlist>> get() = playlistStore.playlists
    /** YouTube's first pages of Home and Subscriptions. */
    private val _youtubeFeeds = MutableStateFlow(YouTubeFeeds())
    /** Their next pages, read here as the lists' ends come on screen. */
    private val feedPages = FeedPages(AccountFeedReader(YouTubeWeb()))
    val feedPagesState: StateFlow<FeedPages.State> get() = feedPages.state
    /** YouTube's own Home and Subscriptions, with the pages after the first ones below them. */
    val youtubeFeeds: StateFlow<YouTubeFeeds> = combine(_youtubeFeeds, feedPages.state) { first, pages -> FeedPages.joined(first, pages.more) }
        .stateIn(scope, SharingStarted.Eagerly, YouTubeFeeds())

    /** Your channel groups. */
    val groups: StateFlow<List<ChannelGroup>> = standalone.groups

    /** Videos found by searching YouTube on the phone, newest search last (this run of the app only). */
    private val searched = MutableStateFlow<Map<String, Video>>(emptyMap())
    private val youtubeVideos = combine(youtubeFeeds, searched, watching.videos, watchHistory.entries) { feeds, searched, watching, history ->
        // Videos you're partway through, or played before, that nothing else lists any more count as
        // found by a search (so the history can play them).
        val earlier = LinkedHashMap<String, Video>()
        for (entry in history.asReversed()) earlier[entry.video.id] = entry.video
        Pair(feeds, earlier + watching + searched)
    }

    /** [items] with the titles their lists brought. */
    private val listed: StateFlow<Map<String, VideoItem>> = combine(_channels, combine(local.videos, positions.positions, ::Pair), prefs.watchedHere, youtubeVideos) { channels, (local, saved), watchedHere, (feeds, searched) ->
        val result = LinkedHashMap<String, VideoItem>()
        for (video in feeds.recommended + feeds.subscriptions) {
            if (video.id in result) continue
            result[video.id] = VideoItem(video, local[video.id], video.id in watchedHere, onlyInYouTubeFeeds = true)
        }
        for (video in searched.values) {
            if (video.id in result) continue
            result[video.id] = VideoItem(video, local[video.id], video.id in watchedHere, onlyInYouTubeFeeds = true, fromSearch = true)
        }
        // YouTube's feeds know the length of videos the channels' own (RSS) don't, and are read more often.
        fun Video.withFeed(): Video = result[id]?.video?.let {
            copy(durationSeconds = durationSeconds ?: it.durationSeconds, viewCount = Video.newerViews(viewCount, it.viewCount))
        } ?: this
        for (channel in channels) {
            for (recent in channel.recent) {
                result[recent.video.id] = VideoItem(recent.video.withFeed(), local[recent.video.id], recent.watched || recent.video.id in watchedHere)
            }
        }
        // Downloads nothing else mentions stay listed; so do older ones that don't know what they
        // are yet, until they're looked up.
        for (download in local.values) {
            if (download.state == DownloadState.DELETED || download.id in result) continue
            val video = download.video ?: DownloadBackfill.placeholder(download.id)
            result[download.id] = VideoItem(video, download, download.id in watchedHere, onlyInYouTubeFeeds = true, fromSearch = true)
        }
        result.values.removeAll { it.video.isShort && it.local?.state != DownloadState.DOWNLOADED }
        if (saved.isNotEmpty()) for (entry in result.entries) {
            if (entry.value.local == null) saved[entry.key]?.let { entry.setValue(entry.value.copy(saved = it)) }
        }
        result
    }.stateIn(scope, SharingStarted.Eagerly, emptyMap())

    /**
     * Every known video (recent on a channel, in YouTube's feeds or found by a search), by id. No Shorts.
     */
    val items: StateFlow<Map<String, VideoItem>> = combine(listed, titles.known, prefs.titleLanguage) { items, known, language ->
        items.mapValues { (_, item) ->
            val title = VideoTitles.shown(item.video, known, language)
            if (title == item.video.title) item else item.copy(video = item.video.copy(title = title))
        }
    }.stateIn(scope, SharingStarted.Eagerly, emptyMap())

    /** The You page's History: what you played, newest first, as the items they are now (downloaded, how far). */
    val history: StateFlow<List<Pair<VideoItem, Long>>> = combine(watchHistory.entries, items) { entries, items ->
        entries.mapNotNull { entry -> items[entry.video.id]?.let { it to entry.watchedAt } }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** A video started playing: to the top of the history. */
    fun recordHistory(video: Video) {
        // Paused and played again, or the app coming back to it: still the same watch.
        if (watchHistory.entries.value.firstOrNull()?.video?.id == video.id) return
        watchHistory.record(video)
    }

    fun removeFromHistory(id: String) = watchHistory.remove(id)

    fun clearHistory() = watchHistory.clear()

    /** Home's Continue watching shelf: videos you're partway through, the most recently played first. */
    val continueWatching: StateFlow<List<VideoItem>> =
        items.map { ContinueWatching.shelf(it.values) }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    /**
     * [items] for the screens: the latest at most every [SCREEN_UPDATE_MS]. Each change rebuilds
     * the lists on the main thread; at launch (the stores, the channels, the feeds and the older
     * downloads' backfill each change it) and while a download counts up, that was a full rebuild
     * many times a second.
     */
    val screenItems: StateFlow<Map<String, VideoItem>> = items
        // A StateFlow keeps only the latest for a busy collector: the pause skips what came in between.
        .transform { emit(it); delay(SCREEN_UPDATE_MS) }
        .stateIn(scope, SharingStarted.Eagerly, items.value)

    init {
        scope.launch {
            // What's most likely on screen first: YouTube's feeds, then what was searched for, then the rest.
            titles.keepUp(combine(listed, prefs.titleLanguage) { items, language ->
                val feeds = youtubeFeeds.value
                val first = (feeds.recommended + feeds.subscriptions).map { it.id } + searched.value.keys.reversed()
                VideoTitles.Wanted((first.mapNotNull(items::get) + items.values).map { it.video }.distinctBy { it.id }, language)
            })
        }
        // Downloads made before 0.9.0 don't carry their video: take it from whatever lists it.
        scope.launch { items.collect { all -> backfillDownloads(all.values.map { it.video }) } }
    }

    private fun backfillDownloads(known: Iterable<Video>) {
        local.fillVideos(DownloadBackfill.fill(local.videos.value, known))
    }

    private var recovering: Job? = null

    /**
     * Downloads that nothing describes (made before 0.9.0) are looked up on YouTube, one at a time, until one fails to be reached. Until then they show as
     * "Downloaded video".
     */
    private fun recoverOrphanDownloads() {
        if (recovering?.isActive == true) return
        recovering = scope.launch(Dispatchers.IO) {
            // Each look-up is a yt-dlp run: not while the first screen is being drawn.
            dev.stow.android.Startup.settled()
            val listed = (standalone.channels.value.flatMap { c -> c.recent.map { it.video.id } } +
                          standalone.youtubeFeeds.value.let { f -> (f.recommended + f.subscriptions).map { it.id } }).toSet()
            for (id in DownloadBackfill.orphans(local.videos.value, listed)) {
                val video = try {
                    YouTubeListing.video(YtDlp.videoInfo(context, id))
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val message = e.message.orEmpty()
                    Log.w(TAG, "Couldn't look up download $id: ${message.lineSequence().firstOrNull()}")
                    // Offline: try the rest next time. Gone from YouTube: it keeps its plain title.
                    if (dev.stow.android.standalone.YouTubeFailure.classify(message) == dev.stow.android.standalone.YouTubeFailure.Kind.NETWORK) return@launch
                    null
                } ?: continue
                local.fillVideos(mapOf(id to video))
                Log.i(TAG, "Download $id is ${video.title}")
            }
        }
    }

    fun start() {
        if (demo) {
            standalone.adoptMac(DemoData.channels, emptyList())
            scope.launch { standalone.channels.collect { _channels.value = it } }
            _youtubeFeeds.value = DemoData.youtubeFeeds
            // One real download, to have something in Downloads.
            DemoData.download.let { if (local[it.id] == null) queue(it.id, System.currentTimeMillis(), it) }
            return
        }
        resetForDebug()
        standalone.load()
        scope.launch { standalone.channels.collect { _channels.value = it } }
        scope.launch { standalone.youtubeFeeds.collect { _youtubeFeeds.value = it } }
        scope.launch {
            standalone.feedsNext.collect { next -> if (next.isEmpty()) feedPages.clear() else next.forEach { (feed, after) -> feedPages.start(feed, after) } }
        }
        CheckWorker.schedule(context)
        applyDebugFiles()
        recoverOrphanDownloads()
    }

    // The Mac's channels, once (phones paired before 0.9.16)

    private val handoverLock = Mutex()

    /** A phone that was paired takes over what the Mac kept for it, then forgets the pairing. Does nothing on any other. */
    suspend fun takeOverFromMac() {
        if (demo || prefs.pairedProject == null || !handoverLock.tryLock()) return
        try {
            MacHandover(MacHandover.Firebase(), object : MacHandover.Target {
                override suspend fun adopt(copy: MacHandover.Copy) {
                    backfillDownloads(copy.videos)
                    standalone.adoptMac(copy.channels, copy.groups)
                    prefs.addWatchedHere(copy.watched)
                    standalone.flush()
                }

                override fun forgetPairing() {
                    prefs.clearPairing()
                    // The Mac's YouTube sign-in stays there: this phone needs its own.
                    if (standalone.account.value.state == AccountState.SIGNED_OUT) prefs.setSignInPrompt(true)
                }
            }).run()
        } finally {
            handoverLock.unlock()
        }
    }

    /** Debug builds: `files/standalone-reset` deletes standalone.json and the YouTube sign-in. */
    private fun resetForDebug() {
        if (!BuildConfig.DEBUG) return
        val dir = context.filesDir
        File(dir, "standalone-reset").takeIf { it.exists() }?.let {
            it.delete()
            File(dir, "standalone.json").delete()
            runCatching { vault.save(null) }
            File(dir, "youtube").deleteRecursively()
            Log.i(TAG, "Debug: standalone.json and the YouTube sign-in deleted")
        }
    }

    /** Debug builds: `files/debug-cookies.txt` (imported unverified, then deleted) and `files/standalone-channels`. */
    private fun applyDebugFiles() {
        if (!BuildConfig.DEBUG) return
        val cookies = File(context.filesDir, "debug-cookies.txt").takeIf { it.exists() }?.let { file ->
            runCatching { file.readText() }.getOrNull().also { file.delete() }
        }
        val channels = File(context.filesDir, "standalone-channels").takeIf { it.exists() }?.let { file ->
            runCatching { file.readLines() }.getOrNull().orEmpty().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
                .also { file.delete() }
        }
        if (cookies == null && channels == null) return
        scope.launch {
            cookies?.let { Log.i(TAG, "Debug cookies: ${standalone.signIn(it, Standalone.SOURCE_FILE, verify = false)}") }
            for (reference in channels.orEmpty()) {
                runCatching { standalone.addChannel(reference) }
                    .onSuccess { Log.i(TAG, "Debug: following ${it.title}") }
                    .onFailure { Log.w(TAG, "Debug: couldn't follow $reference: ${it.message}") }
            }
        }
    }

    // Likes

    private val _likes = MutableStateFlow<Map<String, dev.stow.android.standalone.LikeStatus>>(emptyMap())
    /** What's known of the account's likes: asked of YouTube once per video while the app runs, then kept as you change them. */
    val likes: StateFlow<Map<String, dev.stow.android.standalone.LikeStatus>> = _likes.asStateFlow()
    private val likePages = java.util.concurrent.ConcurrentHashMap<String, dev.stow.android.standalone.VideoLikes.Page>()
    private val likesAsked = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val likesChanging = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** Finds out whether the account likes the video (the watch page asks as it opens). Nothing happens when signed out. */
    fun loadLike(videoId: String) {
        if (demo || !likesAsked.add(videoId)) return
        scope.launch {
            val page = try {
                standalone.like(videoId)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (page == null) {
                // Asked again the next time the video is opened.
                likesAsked.remove(videoId)
            } else {
                likePages[videoId] = page
                // A like you changed meanwhile is newer than this answer.
                if (videoId !in likesChanging) _likes.value = _likes.value + (videoId to page.status)
            }
        }
    }

    /** Likes the video on YouTube, or takes the like back. It shows at once, and goes back if YouTube didn't take it. */
    fun setLiked(videoId: String, liked: Boolean) {
        if (!likesChanging.add(videoId)) return
        val before = _likes.value[videoId]
        _likes.value = _likes.value + (videoId to if (liked) dev.stow.android.standalone.LikeStatus.LIKED else dev.stow.android.standalone.LikeStatus.NONE)
        scope.launch {
            try {
                // Demo mode has no account: the button works, nothing is sent.
                if (!demo) standalone.setLiked(videoId, liked, likePages[videoId])
                _messages.tryEmit(if (liked) tr("Added to Liked videos") else tr("Removed from Liked videos"))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _likes.value = if (before != null) _likes.value + (videoId to before) else _likes.value - videoId
                _messages.tryEmit(if (e is dev.stow.android.standalone.SignedOutByYouTube) tr("YouTube signed you out.") else tr("Couldn't change the like. Try again."))
            } finally {
                likesChanging.remove(videoId)
            }
        }
    }

    // Channels

    /** Follows a channel from its page or a video's menu. */
    fun follow(id: String, title: String, avatarUrl: String? = null, handle: String? = null) {
        if (id.isEmpty()) return
        if (standalone.follow(ChannelInfo(id, title, handle, avatarUrl))) _messages.tryEmit(tr("Following %s", title))
    }

    fun unfollow(id: String) {
        standalone.unfollow(id)?.let { _messages.tryEmit(tr("Removed %s", it)) }
    }

    fun item(id: String): VideoItem? = items.value[id]
    fun channel(id: String): Channel? = _channels.value.firstOrNull { it.id == id }

    /**
     * YouTube's Home or Subscriptions, read again: as the app opens and on a timer while it's open.
     * Not within `freshMs` of its last read.
     */
    suspend fun refreshFeed(feed: FeedPages.Feed, freshMs: Long) {
        if (!demo) standalone.refreshFeed(feed, freshMs)
    }

    /** YouTube's next page of Home or Subscriptions, below what's shown: as the list's end comes on screen. */
    fun loadMoreFeed(feed: FeedPages.Feed) {
        val shown = youtubeFeeds.value.let { if (feed == FeedPages.Feed.HOME) it.recommended else it.subscriptions }.mapTo(HashSet()) { it.id }
        scope.launch { feedPages.loadMore(feed, shown) }
    }

    /**
     * Searches all of YouTube, with YouTube's own `filters`; the results join [items] (so they play
     * and download like any video). Returns their ids.
     */
    suspend fun searchYouTube(query: String, filters: SearchFilters = SearchFilters()): List<String> {
        val url = filters.takeUnless { it.isDefault }?.resultsUrl(query)
        val videos = YouTubeListing.parse(YtDlp.search(context, query, SEARCH_RESULTS, url))
        prefs.addRecentSearch(query)
        addFound(videos)
        return videos.map { it.id }
    }

    /** Videos from searches and channel pages, for [items]. */
    private fun addFound(videos: List<Video>) {
        searched.value = LinkedHashMap(searched.value).apply {
            videos.forEach { remove(it.id); put(it.id, it) }
            // Keep the latest few lists' videos, not every one since the app started.
            while (size > SEARCH_KEEP) remove(keys.first())
        }
    }

    private val _channelPages = MutableStateFlow<Map<String, ChannelPage>>(emptyMap())
    /** Channel pages loaded on the phone (this run of the app), by channel id. */
    val channelPages: StateFlow<Map<String, ChannelPage>> = _channelPages.asStateFlow()

    /**
     * Loads a channel's latest uploads and past streams from YouTube; they join [items] like
     * search results. Skipped when loaded in the last half hour.
     */
    suspend fun loadChannelPage(channelId: String) {
        val known = _channelPages.value[channelId]
        if (known != null && System.currentTimeMillis() - known.loadedAt < CHANNEL_PAGE_FRESH_MS) return
        val (uploadsJson, streamsJson) = kotlinx.coroutines.coroutineScope {
            val uploads = async {
                try {
                    YtDlp.channelTab(context, channelId, "videos", CHANNEL_PAGE_VIDEOS)
                } catch (e: Exception) {
                    // Someone who never uploaded (most people in the comments): an empty channel, as on YouTube.
                    if (YouTubeListing.hasNoVideosTab(e.message)) null else throw e
                }
            }
            val streams = async { runCatching { YtDlp.channelTab(context, channelId, "streams", CHANNEL_PAGE_STREAMS) }.getOrNull() }
            uploads.await() to streams.await()
        }
        val uploads = uploadsJson?.let(YouTubeListing::parse).orEmpty()
        val streams = streamsJson?.let(YouTubeListing::parse).orEmpty().filter { it.isPastStream }
        addFound(uploads + streams)
        val about = uploadsJson ?: streamsJson
        val page = ChannelPage(about?.let(YouTubeListing::channelTitle).orEmpty(), about?.let(YouTubeListing::channelAvatar),
                               uploads.map { it.id }, streams.map { it.id }, System.currentTimeMillis(), about?.let(YouTubeListing::channelHandle))
        _channelPages.value = _channelPages.value + (channelId to page)
    }

    /** The video to download: what's loaded, or the download's own copy. */
    fun findVideo(id: String): Video? = items.value[id]?.video ?: local[id]?.video

    private fun queue(id: String, sentAt: Long, video: Video? = null) {
        local.update(id) {
            // A video streamed before keeps its place once downloaded.
            val streamed = if (it == null) positions[id] else null
            LocalVideo(id = id, state = DownloadState.QUEUED, sentAt = sentAt, positionMs = it?.positionMs ?: streamed?.positionMs ?: 0,
                       durationMs = it?.durationMs ?: streamed?.durationMs ?: 0, video = video ?: it?.video ?: items.value[id]?.video)
        }
        positions.remove(id)
        Downloads.enqueue(context, id, prefs.wifiOnly.value)
    }

    // Actions

    /** Downloads any video, or tries a failed one again. */
    fun download(item: VideoItem) {
        if (item.isPlayable || item.isDownloading) return
        queue(item.id, System.currentTimeMillis(), item.video)
    }

    fun setWatched(id: String, watched: Boolean) {
        val item = item(id)
        if (watched && item?.watched == false) item.video.channelId.takeIf { it.isNotEmpty() }?.let(stats::addFinished)
        // The one place watched state lives; it also goes to YouTube's history when synced.
        prefs.setWatchedHere(id, watched)
        standalone.onWatched(id, watched)
    }

    /** Remembers where you are in a video, downloaded or streamed, to pick up from there next time. */
    fun savePosition(id: String, positionMs: Long, durationMs: Long) {
        if (local[id] == null) {
            positions.save(id, positionMs, durationMs)
            // Its video too, while it's partway: searches and channel pages aren't kept past this run.
            val saved = positions[id] ?: return
            val video = items.value[id]?.video
            if (video != null && ContinueWatching.isPartway(saved.positionMs, saved.durationMs.takeIf { it > 0 } ?: ((video.durationSeconds ?: 0) * 1000))) {
                watching.remember(video)
            } else {
                watching.forget(id)
            }
            return
        }
        local.update(id) { it?.copy(positionMs = positionMs, durationMs = if (durationMs > 0) durationMs else it.durationMs) }
    }

    /** "Remove from Continue watching": forgets where you left off (it starts from the beginning next time). */
    fun removeFromContinueWatching(id: String) {
        positions.remove(id)
        watching.forget(id)
        if ((local[id]?.positionMs ?: 0) > 0) local.update(id) { it?.copy(positionMs = 0) }
    }

    fun retry(id: String) {
        queue(id, local[id]?.sentAt ?: 0)
    }

    fun deleteDownload(id: String) {
        Downloads.cancel(context, id)
        local[id]?.filePath?.let { File(it).delete() }
        YtDlp.deleteFiles(context, id)
        local.update(id) { it?.copy(state = DownloadState.DELETED, filePath = null, sizeBytes = 0, progress = 0, error = null) }
    }

    /** Videos downloaded, downloading or waiting to download. */
    fun downloadIds(): List<String> = items.value.values
        .filter { it.state == DownloadState.QUEUED || it.state == DownloadState.DOWNLOADING || it.state == DownloadState.DOWNLOADED }
        .map { it.id }

    /** Deletes every download, stops the ones under way, and clears out anything left in the folder. */
    fun deleteAllDownloads() {
        downloadIds().forEach(::deleteDownload)
        YtDlp.downloadDir(context).listFiles()?.forEach { it.deleteRecursively() }
    }

    /** The YouTube cookies (members-only videos) as a temporary cookies.txt; the caller deletes it. */
    fun cookiesFile(): File? = standalone.cookies()?.let { YtDlpTool.writeCookies(context, it) }

    // Comments

    private val commentsDir get() = File(context.filesDir, "comments")

    /**
     * The video's top comments: the saved copy unless `fresh` (downloaded videos keep theirs, to
     * read offline), else fetched with yt-dlp and saved.
     */
    suspend fun comments(video: Video, fresh: Boolean = false): CommentsPage = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val file = File(commentsDir, "${video.id}.json")
        if (!fresh) runCatching { Comments.parse(file.readText()) }.getOrNull()?.let { return@withContext it }
        val cookies = if (video.isMembersOnly) cookiesFile() else null
        try {
            val json = YtDlp.comments(context, video.id, cookies)
            commentsDir.mkdirs()
            file.writeText(json)
            pruneComments()
            Comments.parse(json)
        } finally {
            cookies?.delete()
        }
    }

    /** Saved comments of videos that aren't downloaded go after a week. */
    private fun pruneComments() {
        val keep = downloadIds().toSet()
        val cutoff = System.currentTimeMillis() - 7 * 24 * 60 * 60 * 1000L
        commentsDir.listFiles()?.filter { it.nameWithoutExtension !in keep && it.lastModified() < cutoff }?.forEach { it.delete() }
    }

    // Pull to refresh

    enum class RefreshResult { DONE, YOUTUBE_FAILED, SLOWED_DOWN }

    /** Pull to refresh: YouTube's Home and Subscriptions, then every channel. */
    suspend fun refresh(): RefreshResult {
        if (demo) {
            delay(800)
            return RefreshResult.DONE
        }
        return when (standalone.refresh()) {
            Standalone.Outcome.DONE, Standalone.Outcome.NOT_DUE -> RefreshResult.DONE
            Standalone.Outcome.NETWORK -> RefreshResult.YOUTUBE_FAILED
            Standalone.Outcome.SLOWED_DOWN -> RefreshResult.SLOWED_DOWN
        }
    }

    // Channel groups

    /** A channel put in a group that isn't followed gets followed. */
    private fun editGroups(change: (List<ChannelGroup>) -> List<ChannelGroup>) {
        standalone.editGroupsLocally(change).forEach { _messages.tryEmit(tr("Following %s too", it.title)) }
    }

    fun createGroup(name: String, with: GroupChannel? = null): ChannelGroup {
        val group = ChannelGroup(java.util.UUID.randomUUID().toString(), name.trim(), listOfNotNull(with))
        editGroups { it + group }
        return group
    }

    fun renameGroup(id: String, name: String) = editGroups { groups -> groups.map { if (it.id == id) it.copy(name = name.trim()) else it } }

    fun deleteGroup(id: String) = editGroups { groups -> groups.filterNot { it.id == id } }

    fun setInGroup(groupId: String, channel: GroupChannel, included: Boolean) = editGroups { groups ->
        groups.map { group ->
            if (group.id != groupId) group
            else group.copy(channels = group.channels.filterNot { it.id == channel.id } + listOfNotNull(channel.takeIf { included }))
        }
    }

    fun moveGroup(id: String, by: Int) = editGroups { groups ->
        val from = groups.indexOfFirst { it.id == id }
        val to = from + by
        if (from < 0 || to !in groups.indices) groups
        else groups.toMutableList().apply { add(to, removeAt(from)) }
    }

    // Playlists

    /** Adding a video that isn't downloaded yet downloads it. */
    fun addToPlaylist(playlistId: String, item: VideoItem) {
        playlistStore.add(playlistId, item.id)
        download(item)
    }

    fun createPlaylist(name: String, with: VideoItem? = null): Playlist {
        val playlist = playlistStore.create(name, with?.id)
        with?.let(::download)
        return playlist
    }

    /** Re-queues waiting downloads under the new network rule. */
    fun setWifiOnly(on: Boolean) {
        prefs.setWifiOnly(on)
        local.videos.value.values.filter { it.state == DownloadState.QUEUED }.forEach {
            Downloads.enqueue(context, it.id, on, replace = true)
        }
    }

    // Watched downloads

    /**
     * Settings › "Delete watched downloads after": deletes the watched downloads older than that
     * (their list entries stay). With the app's regular background work. `playing` is kept.
     */
    fun cleanUpWatchedDownloads(playing: String? = null): Int {
        val expired = WatchedCleanup.expired(items.value.values, prefs.watchedCleanup.value, keep = setOfNotNull(playing))
        expired.forEach { deleteDownload(it.id) }
        if (expired.isNotEmpty()) Log.i(TAG, "Deleted ${expired.size} watched downloads by themselves")
        return expired.size
    }

    fun storageUsedBytes(): Long = YtDlp.downloadDir(context).walkTopDown().filter { it.isFile }.sumOf { it.length() }

    companion object {
        const val TAG = "Stow"
        /**
         * While the app is open, Subscriptions is read again this often, so a new video shows within
         * about a minute, and Home (whose order changes with every read) more calmly.
         */
        const val SUBSCRIPTIONS_EVERY_MS = 60_000L
        const val HOME_EVERY_MS = 5 * 60_000L
        /** A read this recent is current enough (reopening the app at once doesn't read again). */
        const val FEED_FRESH_MS = 30_000L
        const val SEARCH_RESULTS = 40
        const val SEARCH_KEEP = 400
        const val CHANNEL_PAGE_VIDEOS = 30
        const val CHANNEL_PAGE_STREAMS = 15
        const val CHANNEL_PAGE_FRESH_MS = 30 * 60 * 1000L
        /** How often the screens get [items] at most. */
        const val SCREEN_UPDATE_MS = 120L
    }
}

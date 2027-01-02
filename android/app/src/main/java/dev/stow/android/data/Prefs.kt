package dev.stow.android.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Settings, in app-private preferences. */
class Prefs(context: Context) : dev.stow.android.update.UpdateMemory, dev.stow.android.sync.YtDlpMemory {
    private val prefs: SharedPreferences = context.getSharedPreferences("stow", Context.MODE_PRIVATE)

    init {
        // Settings of what went in 0.9.16: the link to the Mac, its alarm, automatic downloads. The
        // pairing itself stays until the Mac's channels are taken over (standalone/MacHandover).
        val gone = GONE.filter(prefs::contains)
        if (gone.isNotEmpty()) prefs.edit().apply { gone.forEach(::remove) }.apply()
    }

    private val _wifiOnly = MutableStateFlow(prefs.getBoolean(KEY_WIFI_ONLY, true))
    /** Download only on Wi-Fi (default) or also on mobile data. */
    val wifiOnly: StateFlow<Boolean> = _wifiOnly.asStateFlow()

    fun setWifiOnly(on: Boolean) {
        prefs.edit().putBoolean(KEY_WIFI_ONLY, on).apply()
        _wifiOnly.value = on
    }

    private val _downloadSort = MutableStateFlow(
        runCatching { DownloadSort.valueOf(prefs.getString(KEY_SORT, null) ?: "") }.getOrDefault(DownloadSort.RECENTLY_DOWNLOADED))
    val downloadSort: StateFlow<DownloadSort> = _downloadSort.asStateFlow()
    fun setDownloadSort(sort: DownloadSort) {
        prefs.edit().putString(KEY_SORT, sort.name).apply()
        _downloadSort.value = sort
    }

    private val _groupByChannel = MutableStateFlow(prefs.getBoolean(KEY_GROUP, false))
    val groupByChannel: StateFlow<Boolean> = _groupByChannel.asStateFlow()
    fun setGroupByChannel(on: Boolean) {
        prefs.edit().putBoolean(KEY_GROUP, on).apply()
        _groupByChannel.value = on
    }

        private fun flag(key: String, default: Boolean) = MutableStateFlow(prefs.getBoolean(key, default))
    private fun set(flow: MutableStateFlow<Boolean>, key: String, on: Boolean) {
        prefs.edit().putBoolean(key, on).apply()
        flow.value = on
    }

    private val _downloadQuality = MutableStateFlow(
        runCatching { DownloadQuality.valueOf(prefs.getString(KEY_QUALITY, null) ?: "") }.getOrDefault(DownloadQuality.P1080))
    /** The highest resolution a download takes (it takes less when the video has nothing that high). */
    val downloadQuality: StateFlow<DownloadQuality> = _downloadQuality.asStateFlow()
    fun setDownloadQuality(quality: DownloadQuality) {
        prefs.edit().putString(KEY_QUALITY, quality.name).apply()
        _downloadQuality.value = quality
    }

    /** yt-dlp's format order for downloads. */
    val downloadFormatSort: String get() = downloadQuality.value.formatSort

    private val _streamQuality = MutableStateFlow(
        runCatching { StreamQuality.valueOf(prefs.getString(KEY_STREAM_QUALITY, null) ?: "") }.getOrDefault(StreamQuality.AUTO))
    /** The quality streamed videos start at (the player's menu changes it for one video). */
    val streamQuality: StateFlow<StreamQuality> = _streamQuality.asStateFlow()
    fun setStreamQuality(quality: StreamQuality) {
        prefs.edit().putString(KEY_STREAM_QUALITY, quality.name).apply()
        _streamQuality.value = quality
    }

    private val _language = MutableStateFlow(
        runCatching { dev.stow.android.i18n.AppLanguage.valueOf(prefs.getString(KEY_LANGUAGE, null) ?: "") }.getOrDefault(dev.stow.android.i18n.AppLanguage.SYSTEM))
    /** The language the app writes in: the phone's unless one is picked. Applied as it's set. */
    val language: StateFlow<dev.stow.android.i18n.AppLanguage> = _language.asStateFlow()
    fun setLanguage(language: dev.stow.android.i18n.AppLanguage) {
        prefs.edit().putString(KEY_LANGUAGE, language.name).apply()
        _language.value = language
        dev.stow.android.i18n.Strings.use(language)
        _titleLanguage.value = storedTitleLanguage()
    }

    private fun storedTitleLanguage(): TitleLanguage =
        TitleLanguage.of(prefs.getString(KEY_TITLE_LANGUAGE, null), _language.value.isKorean(java.util.Locale.getDefault()))

    private val _titleLanguage = MutableStateFlow(storedTitleLanguage())
    /** Which of a video's titles shows. Until one is picked it goes by the app's language. */
    val titleLanguage: StateFlow<TitleLanguage> = _titleLanguage.asStateFlow()
    fun setTitleLanguage(titles: TitleLanguage) {
        prefs.edit().putString(KEY_TITLE_LANGUAGE, titles.name).apply()
        _titleLanguage.value = titles
    }

    private val _videoSize = MutableStateFlow(
        runCatching { VideoSize.valueOf(prefs.getString(KEY_VIDEO_SIZE, null) ?: "") }.getOrDefault(VideoSize.LARGE))
    /** How big videos are drawn in Home, Subscriptions and search results. */
    val videoSize: StateFlow<VideoSize> = _videoSize.asStateFlow()
    fun setVideoSize(size: VideoSize) {
        prefs.edit().putString(KEY_VIDEO_SIZE, size.name).apply()
        _videoSize.value = size
    }

    /** Load the start of the videos on screen before they're tapped on mobile data too (Wi-Fi always does). Uses more data. */
    private val _loadAheadOnMobile = flag(KEY_LOAD_AHEAD_MOBILE, false)
    val loadAheadOnMobile: StateFlow<Boolean> = _loadAheadOnMobile.asStateFlow()
    fun setLoadAheadOnMobile(on: Boolean) = set(_loadAheadOnMobile, KEY_LOAD_AHEAD_MOBILE, on)

    /** Play the next video when one ends (off: stop with a "done" screen). PlaybackService reads it too. */
    private val _autoplay = flag(KEY_AUTOPLAY, false)
    val autoplay: StateFlow<Boolean> = _autoplay.asStateFlow()
    fun setAutoplay(on: Boolean) = set(_autoplay, KEY_AUTOPLAY, on)

    /** Titles only: no thumbnails anywhere. */
    private val _calm = flag(KEY_CALM, false)
    val calm: StateFlow<Boolean> = _calm.asStateFlow()
    fun setCalm(on: Boolean) = set(_calm, KEY_CALM, on)

    /** The app in black and white (not the video itself). */
    private val _grayscale = flag(KEY_GRAYSCALE, false)
    val grayscale: StateFlow<Boolean> = _grayscale.asStateFlow()
    fun setGrayscale(on: Boolean) = set(_grayscale, KEY_GRAYSCALE, on)

    private val _theme = MutableStateFlow(
        runCatching { AppTheme.valueOf(prefs.getString(KEY_THEME, null) ?: "") }.getOrDefault(AppTheme.SYSTEM))
    /** How the app looks: following the phone, light, dark or warm paper. */
    val theme: StateFlow<AppTheme> = _theme.asStateFlow()
    fun setTheme(theme: AppTheme) {
        prefs.edit().putString(KEY_THEME, theme.name).apply()
        _theme.value = theme
    }

    private val _recentSearches = MutableStateFlow(
        prefs.getString(KEY_RECENT_SEARCHES, null)?.split("\n")?.filter { it.isNotBlank() }.orEmpty())
    /** What you searched YouTube for, latest first. */
    val recentSearches: StateFlow<List<String>> = _recentSearches.asStateFlow()
    fun addRecentSearch(query: String) {
        val q = query.trim().replace("\n", " ")
        if (q.isEmpty()) return
        saveRecentSearches((listOf(q) + _recentSearches.value.filterNot { it.equals(q, ignoreCase = true) }).take(20))
    }
    fun removeRecentSearch(query: String) = saveRecentSearches(_recentSearches.value - query)
    private fun saveRecentSearches(list: List<String>) {
        prefs.edit().putString(KEY_RECENT_SEARCHES, list.joinToString("\n")).apply()
        _recentSearches.value = list
    }

    /** Videos watched. */
    private val _watchedHere = MutableStateFlow(prefs.getStringSet(KEY_WATCHED_HERE, emptySet()).orEmpty().toSet())
    val watchedHere: StateFlow<Set<String>> = _watchedHere.asStateFlow()
    @Synchronized
    fun setWatchedHere(id: String, watched: Boolean) {
        val updated = if (watched) _watchedHere.value + id else _watchedHere.value - id
        prefs.edit().putStringSet(KEY_WATCHED_HERE, updated).apply()
        _watchedHere.value = updated
    }

    /** Several at once (YouTube's history, the Mac's watched videos when taking over from it). */
    @Synchronized
    fun addWatchedHere(ids: Collection<String>) {
        if (ids.all { it in _watchedHere.value }) return
        val updated = _watchedHere.value + ids
        prefs.edit().putStringSet(KEY_WATCHED_HERE, updated).apply()
        _watchedHere.value = updated
    }

    private val _signInPrompt = flag(KEY_SIGN_IN_PROMPT, false)
    /** Home's "Sign in to YouTube on this phone" card, after taking over from the Mac. */
    val signInPrompt: StateFlow<Boolean> = _signInPrompt.asStateFlow()
    fun setSignInPrompt(on: Boolean) = set(_signInPrompt, KEY_SIGN_IN_PROMPT, on)

    private val _expiredBannerDismissed = flag(KEY_EXPIRED_DISMISSED, false)
    /** Home's "YouTube signed you out" banner was closed (until the next time it happens). */
    val expiredBannerDismissed: StateFlow<Boolean> = _expiredBannerDismissed.asStateFlow()
    fun setExpiredBannerDismissed(on: Boolean) = set(_expiredBannerDismissed, KEY_EXPIRED_DISMISSED, on)

    /** The Firebase project of the Mac this phone was paired with, until its channels are taken over. */
    val pairedProject: String? get() = prefs.getString(KEY_PROJECT, null)

    fun clearPairing() {
        prefs.edit().remove(KEY_PROJECT).remove("pairingKey").apply()
    }

    override var lastYtDlpUpdate: Long
        get() = prefs.getLong(KEY_YTDLP_UPDATE, 0)
        set(value) { prefs.edit().putLong(KEY_YTDLP_UPDATE, value).apply() }

    /** When the app last asked GitHub for a newer release (see update/Updater). */
    override var lastUpdateCheck: Long
        get() = prefs.getLong(KEY_UPDATE_CHECK, 0)
        set(value) { prefs.edit().putLong(KEY_UPDATE_CHECK, value).apply() }

    /** The newer release that check found (JSON, see update/Release), kept so the dot shows offline too. */
    override var availableUpdate: String?
        get() = prefs.getString(KEY_UPDATE_AVAILABLE, null)
        set(value) { prefs.edit().putString(KEY_UPDATE_AVAILABLE, value).apply() }

    private val _dismissedUpdate = MutableStateFlow(prefs.getString(KEY_UPDATE_DISMISSED, null))
    /** The version whose banner on Home was closed (the dot on the settings button stays). */
    val dismissedUpdate: StateFlow<String?> = _dismissedUpdate.asStateFlow()
    fun dismissUpdate(version: String) {
        prefs.edit().putString(KEY_UPDATE_DISMISSED, version).apply()
        _dismissedUpdate.value = version
    }

    private val _watchedCleanup = MutableStateFlow(
        runCatching { WatchedCleanup.valueOf(prefs.getString(KEY_WATCHED_CLEANUP, null) ?: "") }.getOrDefault(WatchedCleanup.NEVER))
    /** How long watched downloads stay before they're deleted by themselves. */
    val watchedCleanup: StateFlow<WatchedCleanup> = _watchedCleanup.asStateFlow()
    fun setWatchedCleanup(cleanup: WatchedCleanup) {
        prefs.edit().putString(KEY_WATCHED_CLEANUP, cleanup.name).apply()
        _watchedCleanup.value = cleanup
    }

    companion object {
        const val KEY_WATCHED_CLEANUP = "watchedCleanup"
        const val KEY_UPDATE_CHECK = "lastUpdateCheck"
        const val KEY_UPDATE_AVAILABLE = "availableUpdate"
        const val KEY_UPDATE_DISMISSED = "dismissedUpdate"
        const val KEY_WIFI_ONLY = "wifiOnly"
        const val KEY_PROJECT = "pairedProject"
        const val KEY_YTDLP_UPDATE = "lastYtDlpUpdate"
        const val KEY_SORT = "downloadSort"
        const val KEY_AUTOPLAY = "autoplay"
        const val KEY_CALM = "calm"
        const val KEY_GRAYSCALE = "grayscale"
        const val KEY_WATCHED_HERE = "watchedHere"
        const val KEY_GROUP = "groupByChannel"
        const val KEY_THEME = "theme"
        const val KEY_QUALITY = "downloadQuality"
        const val KEY_STREAM_QUALITY = "streamQuality"
        const val KEY_VIDEO_SIZE = "videoSize"
        const val KEY_LOAD_AHEAD_MOBILE = "loadAheadOnMobile"
        const val KEY_LANGUAGE = "language"
        const val KEY_TITLE_LANGUAGE = "titleLanguage"
        const val KEY_RECENT_SEARCHES = "recentSearches"
        const val KEY_SIGN_IN_PROMPT = "signInPrompt"
        const val KEY_EXPIRED_DISMISSED = "expiredBannerDismissed"
        private val GONE = listOf("appMode", "autoDownloadChannels", "alarmHosts", "alarmPort", "alarmMac", "alarmAt", "alarmEndedSentAt")
    }
}

/** The app's look. Paper is a light theme in warm off-white with a terracotta accent. */
/** The highest resolution downloads take. */
enum class DownloadQuality(val height: Int?, val label: String, val detail: String) {
    BEST(null, "Best available", "Up to 4K or more; the largest files"),
    P1440(1440, "1440p", "Sharper than 1080p on a big screen; about twice the size"),
    P1080(1080, "1080p", "Full HD"),
    P720(720, "720p", "About half the size of 1080p"),
    P480(480, "480p", "Smallest; fine for talks and podcasts");

    /**
     * yt-dlp's `-S`: the highest resolution up to the cap, then the highest frame rate, then H.264
     * and AAC, which every phone decodes in hardware. YouTube has no H.264 above 1080p, so higher
     * downloads are VP9 or AV1. (No frame-rate setting: YouTube offers 60 fps videos at 30 fps
     * only at 480p and below.)
     */
    val formatSort: String get() = "${height?.let { "res:$it" } ?: "res"},fps,vcodec:h264,acodec:m4a"
}

/**
 * How big videos are drawn in Home, Subscriptions and search results: the smaller, the more fit on
 * one screen. Large is YouTube's card; Medium a smaller card, side by side; Small a list row.
 */
enum class VideoSize(val label: String, val detail: String) {
    LARGE("Large", "The biggest pictures, as on YouTube"),
    MEDIUM("Medium", "Smaller, side by side"),
    SMALL("Small", "A list with small pictures");

    /** How many go side by side on a screen `widthDp` wide: more on a tablet or a phone on its side. */
    fun columns(widthDp: Int): Int = when (this) {
        LARGE -> (widthDp / 360).coerceIn(1, 4)
        MEDIUM -> maxOf(LARGE.columns(widthDp) + 1, widthDp / 240).coerceAtMost(6)
        SMALL -> (widthDp / 400).coerceIn(1, 3)
    }
}

/** The quality a streamed video plays at. Auto picks by the connection when it starts (PlayerConnection.autoHeight). */
enum class StreamQuality(val height: Int?, val label: String, val detail: String) {
    AUTO(null, "Auto", "1080p on Wi-Fi, 720p on mobile data, less when the connection is slow"),
    P1080(1080, "1080p", "Full HD"),
    P720(720, "720p", "Uses about half the data of 1080p"),
    P480(480, "480p", "Saves data"),
    P360(360, "360p", "Uses the least data");
}

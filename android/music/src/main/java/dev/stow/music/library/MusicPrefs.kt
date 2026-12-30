package dev.stow.music.library

import android.content.Context
import android.content.SharedPreferences
import dev.stow.android.data.AppTheme
import dev.stow.android.i18n.AppLanguage
import dev.stow.android.sync.YtDlpMemory
import dev.stow.android.update.UpdateMemory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Settings, in app-private preferences. */
class MusicPrefs(context: Context) : UpdateMemory, YtDlpMemory {
    private val prefs: SharedPreferences = context.getSharedPreferences("music", Context.MODE_PRIVATE)

    /** One setting: kept, and watched by the screens. */
    inner class Setting<T>(private val key: String, private val read: (String?) -> T, private val write: (T) -> String?) {
        private val flow = MutableStateFlow(read(prefs.getString(key, null)))
        val state: StateFlow<T> = flow.asStateFlow()
        var value: T
            get() = flow.value
            set(new) {
                prefs.edit().putString(key, write(new)).apply()
                flow.value = new
            }
    }

    private fun flag(key: String, default: Boolean) = Setting(key, { it?.toBoolean() ?: default }, Boolean::toString)

    val theme = Setting("theme", { name -> AppTheme.entries.firstOrNull { it.name == name } ?: AppTheme.SYSTEM }, { it.name })
    val language = Setting("language", { name -> AppLanguage.entries.firstOrNull { it.name == name } ?: AppLanguage.SYSTEM }, { it.name })
    /** Downloads wait for Wi-Fi. */
    val wifiOnly = flag("wifiOnly", true)
    /** When the queue runs out, songs like its last one go on. */
    val autoplay = flag("autoplay", true)
    /** What the app picks by itself leaves out covers, remixes and the like. */
    val officialOnly = flag("officialOnly", true)
    /** Songs play about equally loud. */
    val evenLoudness = flag("evenLoudness", true)
    /** How much of the voice is left in karaoke, 0 to 1. */
    val karaokeVoice = Setting("karaokeVoice", { it?.toFloatOrNull()?.coerceIn(0f, 1f) ?: 0f }, Float::toString)
    /** The offline mode, as it was last picked. */
    val offline = flag("offline", false)
    /** The offline mode's tab (the songs, to begin with), and how its songs are sorted. */
    val offlineTab = Setting("offlineTab", { it?.toIntOrNull() ?: 2 }, Int::toString)
    val offlineOrder = Setting("offlineOrder", dev.stow.music.offline.Order::of, dev.stow.music.offline.Order::toString)
    /** The version whose banner on Home was closed. */
    val dismissedUpdate = Setting("dismissedUpdate", { it }, { it })
    /** 0 off, 1 the whole queue, 2 one song. */
    val repeat = Setting("repeat", { it?.toIntOrNull() ?: 0 }, Int::toString)

    override var lastYtDlpUpdate: Long
        get() = prefs.getLong("lastYtDlpUpdate", 0)
        set(value) { prefs.edit().putLong("lastYtDlpUpdate", value).apply() }
    override var lastUpdateCheck: Long
        get() = prefs.getLong("lastUpdateCheck", 0)
        set(value) { prefs.edit().putLong("lastUpdateCheck", value).apply() }
    override var availableUpdate: String?
        get() = prefs.getString("availableUpdate", null)
        set(value) { prefs.edit().putString("availableUpdate", value).apply() }
}

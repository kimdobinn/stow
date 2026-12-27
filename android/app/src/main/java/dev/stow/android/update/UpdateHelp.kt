package dev.stow.android.update

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import dev.stow.android.i18n.tr

/**
 * What to change on this phone when Android won't install an update. Samsung's Auto Blocker (on by
 * default on many Galaxys since One UI 6) stops every app and update from outside the Play Store
 * and Galaxy Store, and greys out "Allow from this source".
 */
enum class UpdateHelp {
    GALAXY, OTHER;

    val title: String
        get() = when (this) {
            GALAXY -> tr("Galaxy: if it doesn't install")
            OTHER -> tr("If it doesn't install")
        }

    val why: String
        get() = when (this) {
            GALAXY -> tr("Samsung's Auto Blocker stops updates that don't come from an app store. Turn it off while you update.")
            OTHER -> tr("Android has to allow installs from Stow.")
        }

    val steps: List<String>
        get() = when (this) {
            GALAXY -> listOf(
                tr("In Settings › Security and privacy › Auto Blocker, turn it off."),
                tr("Come back to Stow and update again."),
                tr("On Android's screen, tap Update."),
                tr("When it's done, turn Auto Blocker back on."),
            )
            OTHER -> listOf(
                tr("In Settings, turn on “Allow from this source” for Stow."),
                tr("Come back to Stow and update again."),
                tr("On Android's screen, tap Update."),
            )
        }

    /** Names the page it opens: next to "Allow from this source" there's another "Open settings". */
    val settingsLabel: String
        get() = when (this) {
            GALAXY -> tr("Open security settings")
            OTHER -> tr("Open settings")
        }

    /** Opens the settings page the first step starts from. */
    fun openSettings(context: Context, updater: Updater) {
        val page = when (this) {
            // Auto Blocker has no public link of its own; this is the page it's on.
            GALAXY -> Intent(Settings.ACTION_SECURITY_SETTINGS)
            OTHER -> updater.allowInstallsIntent()
        }
        runCatching { context.startActivity(page) }.onFailure { runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS)) } }
    }

    companion object {
        /** Auto Blocker came with One UI 6, which is Android 14. */
        fun of(manufacturer: String, sdk: Int): UpdateHelp =
            if (manufacturer.equals("samsung", ignoreCase = true) && sdk >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) GALAXY else OTHER

        val here: UpdateHelp get() = of(Build.MANUFACTURER, Build.VERSION.SDK_INT)
    }
}

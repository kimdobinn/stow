package dev.stow.android.update

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

/**
 * Installing an update by opening its APK, as a browser or Files does: the phone's own install
 * screen takes it from there. It says nothing back, so [Updater] looks whether Stow is still running
 * when that screen has closed.
 *
 * Galaxys need it: they refuse an app that came from outside the stores and installs itself with an
 * install session ("Self update is blocked by unknown source package"), though they take the same
 * APK from their own install screen (reported for several apps, 2026).
 */
object SystemInstall {
    /** Where the session isn't even tried. */
    fun isNeeded(manufacturer: String): Boolean = manufacturer.equals("samsung", ignoreCase = true)

    /** The session's answer was that an app may not install itself: it isn't your Cancel. */
    fun selfUpdateRefused(message: String?): Boolean = message.orEmpty().contains("self update is blocked", ignoreCase = true)

    fun intent(context: Context, apk: File): Intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(FileProvider.getUriForFile(context, "${context.packageName}.updates", apk), "application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

/** Hands out the downloaded APK (cache/updates), and only to the install screen it's opened with. */
class UpdateFiles : FileProvider()

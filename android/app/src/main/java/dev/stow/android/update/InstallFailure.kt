package dev.stow.android.update

import android.content.pm.PackageInstaller
import dev.stow.android.i18n.tr

/**
 * Why Android's installer didn't install an update, in words. [refused]: Android (or the phone's
 * maker) stopped it, which a setting can change, so the dialog adds how ([UpdateHelp]).
 */
data class InstallFailure(val message: String, val refused: Boolean) {
    companion object {
        const val SIGNATURE_MISMATCH = "This update isn't signed with the same key as the installed app, so Android won't install it over it."

        fun of(status: Int, detail: String?): InstallFailure {
            val said = detail.orEmpty()
            return when {
                status == PackageInstaller.STATUS_FAILURE_CONFLICT && (said.contains("signature", ignoreCase = true) || said.contains("UPDATE_INCOMPATIBLE")) ->
                    InstallFailure(tr(SIGNATURE_MISMATCH), refused = false)
                said.contains("DOWNGRADE") -> InstallFailure(tr("The download is an older version than the one installed."), refused = false)
                status == PackageInstaller.STATUS_FAILURE_STORAGE -> InstallFailure(tr("Not enough free space to install the update."), refused = false)
                status == PackageInstaller.STATUS_FAILURE_BLOCKED -> InstallFailure(tr("Android blocked the update."), refused = true)
                // Cancel on Android's screen, but also a phone that stops the install by itself: both
                // say only "aborted", so it's said rather than going back as if nothing had happened.
                status == PackageInstaller.STATUS_FAILURE_ABORTED -> InstallFailure(tr("The update was cancelled or blocked, so it isn't installed."), refused = true)
                else -> InstallFailure(tr("Android couldn't install the update") + (if (said.isNotBlank()) ": $said" else "."), refused = true)
            }
        }
    }
}

package dev.stow.android.update

/** Which app updates itself, and from where: Stow and Stow Music each have a GitHub repository for their releases. */
class UpdateSource(
    /** "Stow": in the texts, and the APK's name (spaces as dashes): Stow-1.2.0.apk. */
    val appName: String,
    /** GitHub's latest release of it. */
    val feedUrl: String,
    /** The notification's small icon. */
    val icon: Int,
) {
    val fileName: String get() = appName.replace(' ', '-')
}

/** What the update check keeps between launches (the app's settings). */
interface UpdateMemory {
    /** When GitHub was last asked. */
    var lastUpdateCheck: Long
    /** The newer release it found (see [Release.toJson]). */
    var availableUpdate: String?
}

/** The Application of an app that updates itself: how the update's service and receiver reach it. */
interface UpdatingApp {
    val updater: Updater
}

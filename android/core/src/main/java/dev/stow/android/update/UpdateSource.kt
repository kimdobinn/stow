package dev.stow.android.update

/**
 * Which app updates itself, and from where: Stow and Stow Music are both released on the same GitHub
 * repository, told apart by their tags.
 */
class UpdateSource(
    /** "Stow": in the texts, and the APK's name (spaces as dashes): Stow-1.2.0.apk. */
    val appName: String,
    /** "v" for v1.2.0. */
    val tagPrefix: String,
    /** GitHub's latest release, or its list of them. */
    val feedUrl: String,
    /** The notification's small icon. */
    val icon: Int,
    /** Releases marked as pre-releases count (every app's but Stow for Android, which GitHub's "latest" is). */
    val preReleases: Boolean = false,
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

package dev.stow.android.data

/** The colours the app is drawn in. */
enum class AppTheme(val label: String) {
    SYSTEM("Automatic"), LIGHT("Light"), DARK("Dark"), PAPER("Paper");

    fun isDark(systemDark: Boolean) = when (this) {
        SYSTEM -> systemDark
        DARK -> true
        LIGHT, PAPER -> false
    }
}

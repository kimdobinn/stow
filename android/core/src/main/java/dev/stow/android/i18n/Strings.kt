package dev.stow.android.i18n

import androidx.compose.runtime.mutableStateOf
import java.util.Locale

/** The language the app writes in: the phone's (the default), or one picked in Settings. */
enum class AppLanguage(val label: String) {
    SYSTEM("Phone's language"),
    ENGLISH("English"),
    KOREAN("한국어");

    /** Whether the app writes Korean on a phone set to `phone`. */
    fun isKorean(phone: Locale): Boolean = when (this) {
        SYSTEM -> phone.language == "ko"
        ENGLISH -> false
        KOREAN -> true
    }
}

/**
 * The app's text in the language picked. The sources are written in English; Korean is looked up
 * by the English text ([Korean]), so a text with no Korean yet shows in English instead of nothing.
 * Screens redraw by themselves when the language changes (it's Compose state).
 */
object Strings {
    private val koreanOn = mutableStateOf(false)

    val korean: Boolean get() = koreanOn.value

    /** For dates and numbers. */
    val locale: Locale get() = if (korean) Locale.KOREAN else Locale.US

    fun use(language: AppLanguage, phone: Locale = Locale.getDefault()) {
        koreanOn.value = language.isKorean(phone)
    }

    /** `english` in the language picked. */
    fun tr(english: String): String = if (korean) Korean.text[english] ?: english else english

    /**
     * A text with values in it: `tr("Saved to %s", name)`. The Korean may put them in another
     * order ("%2$s … %1$s").
     */
    fun tr(english: String, vararg args: Any?): String = tr(english).format(Locale.US, *args)

    /** "3 videos", "동영상 3개": `noun` in the singular ("video"). */
    fun count(n: Int, noun: String): String =
        if (korean) (Korean.counted[noun] ?: "$noun %d").format(Locale.US, n)
        else "$n ${if (n == 1) noun else noun + "s"}"
}

/** `english` in the language picked (see [Strings]). */
fun tr(english: String): String = Strings.tr(english)

fun tr(english: String, vararg args: Any?): String = Strings.tr(english, *args)

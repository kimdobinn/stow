package dev.stow.android.ui

import dev.stow.android.i18n.tr
import android.app.Activity
import android.content.Context
import android.provider.Settings
import android.view.WindowManager
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrightnessMedium
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlin.math.sqrt

/**
 * What a finger moving up or down on the full-screen video does, by where it started: the left half
 * sets the brightness, the right half pulls the video down to leave full screen.
 */
enum class DragZone {
    BRIGHTNESS, PULL,
    /** At the top or bottom edge of the left half: the system's own swipes and the seek bar. */
    NONE;

    companion object {
        fun at(x: Float, y: Float, width: Float, height: Float, edge: Float): DragZone = when {
            x >= width / 2 -> PULL
            y < edge || y > height - edge -> NONE
            else -> BRIGHTNESS
        }
    }
}

object LevelDrag {
    /** This share of the screen's height is the whole range, so a level can go end to end in one drag. */
    private const val TRAVEL = 0.75f

    /** The level (0 to 1) after the finger moved `dy` pixels (down is positive). */
    fun moved(level: Float, dy: Float, height: Float): Float =
        if (height <= 0) level else (level - dy / (height * TRAVEL)).coerceIn(0f, 1f)

    /**
     * Screens are set in light given off, but eyes tell dark shades apart far better: squared, half
     * way up looks half as bright. Never quite off.
     */
    fun toScreen(level: Float): Float = (level * level).coerceIn(MIN_SCREEN, 1f)
    fun fromScreen(brightness: Float): Float = sqrt(brightness.coerceIn(0f, 1f))
    private const val MIN_SCREEN = 0.004f
}

/** The brightness a drag on the full-screen video sets. */
@Stable
class ScreenLevels(private val activity: Activity?, context: Context) {
    /** The level (0 to 1) being set, for the bar over the video; null a moment after the finger lifts. */
    var shown by mutableStateOf<Float?>(null)
        private set
    var dragging by mutableStateOf(false)
        private set

    private val app = context.applicationContext
    /** The brightness chosen for this video (0 to 1 as the bar shows it); null: the phone's own. */
    private var brightness: Float? = null

    fun start() {
        if (activity == null) return
        dragging = true
        shown = brightness ?: LevelDrag.fromScreen(phoneBrightness())
    }

    fun drag(dy: Float, height: Float) {
        val from = shown
        if (!dragging || from == null) return
        val level = LevelDrag.moved(from, dy, height)
        shown = level
        brightness = level
        apply(LevelDrag.toScreen(level))
    }

    fun end() { dragging = false }
    fun hide() { if (!dragging) shown = null }

    /** Back in full screen: the brightness chosen before, if any. */
    fun enter() { brightness?.let { apply(LevelDrag.toScreen(it)) } }

    /** Out of full screen: the phone's own brightness. */
    fun leave() {
        dragging = false
        shown = null
        if (brightness != null) apply(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
    }

    /** The watch page was put away: the next video starts at the phone's brightness. */
    fun forget() {
        leave()
        brightness = null
    }

    private fun phoneBrightness(): Float {
        val window = activity?.window?.attributes?.screenBrightness ?: -1f
        if (window >= 0) return window
        return Settings.System.getInt(app.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128) / 255f
    }

    private fun apply(value: Float) {
        val window = activity?.window ?: return
        window.attributes = window.attributes.apply { screenBrightness = value }
    }
}

@Composable
fun rememberScreenLevels(activity: Activity?, context: Context, fullscreen: Boolean, expanded: Boolean): ScreenLevels {
    val levels = remember(activity) { ScreenLevels(activity, context) }
    DisposableEffect(levels, fullscreen) {
        if (fullscreen) levels.enter()
        onDispose { if (fullscreen) levels.leave() }
    }
    LaunchedEffect(levels, expanded) { if (!expanded) levels.forget() }
    LaunchedEffect(levels.dragging, levels.shown == null) {
        if (!levels.dragging && levels.shown != null) {
            kotlinx.coroutines.delay(500)
            levels.hide()
        }
    }
    return levels
}

/** The brightness being set: its icon and a bar, in a dark pill like the "2x" one. */
@Composable
fun LevelPill(levels: ScreenLevels, modifier: Modifier = Modifier) {
    val shown = rememberLast(levels.shown)
    Appear(levels.shown != null, modifier, enter = fadeIn(tween(100, easing = LinearEasing)), exit = fadeOut(tween(Motion.MEDIUM))) {
        if (shown == null) return@Appear
        Row(Modifier.background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(50)).padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.BrightnessMedium, contentDescription = tr("Brightness"), tint = Color.White, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Box(Modifier.width(140.dp).height(4.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.3f))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(shown).background(Color.White))
            }
        }
    }
}

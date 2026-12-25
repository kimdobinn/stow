package dev.stow.android.ui

import dev.stow.android.i18n.tr
import android.app.Activity
import android.content.Context
import android.media.AudioManager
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
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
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
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * What a finger moving up or down on the full-screen video does, by where it started, like MX
 * Player: brightness on the left third, volume on the right, and the middle pulls the video down
 * to leave full screen.
 */
enum class DragZone {
    BRIGHTNESS, VOLUME, PULL,
    /** At the top or bottom edge of a side: the system's own swipes and the seek bar. */
    NONE;

    companion object {
        fun at(x: Float, y: Float, width: Float, height: Float, edge: Float): DragZone = when {
            x in width / 3..width * 2 / 3 -> PULL
            y < edge || y > height - edge -> NONE
            x < width / 3 -> BRIGHTNESS
            else -> VOLUME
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

/** The brightness and volume a drag on the full-screen video sets. */
@Stable
class ScreenLevels(private val activity: Activity?, context: Context) {
    data class Shown(val zone: DragZone, val level: Float)

    /** The level being set, for the bar over the video; null a moment after the finger lifts. */
    var shown by mutableStateOf<Shown?>(null)
        private set
    var dragging by mutableStateOf(false)
        private set

    private val app = context.applicationContext
    private val audio = app.getSystemService(AudioManager::class.java)
    private var level = 0f
    private var zone = DragZone.NONE
    /** The brightness chosen for this video (0 to 1 as the bar shows it); null: the phone's own. */
    private var brightness: Float? = null

    /** False when there's nothing to set (a device whose volume is fixed, say). */
    fun start(zone: DragZone): Boolean {
        level = when (zone) {
            DragZone.BRIGHTNESS -> if (activity == null) return false else brightness ?: LevelDrag.fromScreen(phoneBrightness())
            DragZone.VOLUME -> {
                val max = audio?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 0
                if (audio == null || max <= 0 || audio.isVolumeFixed) return false
                audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
            }
            else -> return false
        }
        this.zone = zone
        dragging = true
        shown = Shown(zone, level)
        return true
    }

    fun drag(dy: Float, height: Float) {
        if (!dragging) return
        level = LevelDrag.moved(level, dy, height)
        shown = Shown(zone, level)
        if (zone == DragZone.BRIGHTNESS) {
            brightness = level
            apply(LevelDrag.toScreen(level))
        } else audio?.let {
            val step = (level * it.getStreamMaxVolume(AudioManager.STREAM_MUSIC)).roundToInt()
            // No flags: the phone's own volume panel stays away. Only when it's another step.
            if (step != it.getStreamVolume(AudioManager.STREAM_MUSIC)) runCatching { it.setStreamVolume(AudioManager.STREAM_MUSIC, step, 0) }
        }
    }

    fun end() { dragging = false }
    fun hide() { if (!dragging) shown = null }

    /** Back in full screen: the brightness chosen before, if any. */
    fun enter() { brightness?.let { apply(LevelDrag.toScreen(it)) } }

    /** Out of full screen: the phone's own brightness. The volume stays, as if set with the buttons. */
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

/** The level being set: its icon and a bar, in a dark pill like the "2x" one. */
@Composable
fun LevelPill(levels: ScreenLevels, modifier: Modifier = Modifier) {
    val shown = rememberLast(levels.shown)
    Appear(levels.shown != null, modifier, enter = fadeIn(tween(100, easing = LinearEasing)), exit = fadeOut(tween(Motion.MEDIUM))) {
        if (shown == null) return@Appear
        Row(Modifier.background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(50)).padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically) {
            val (icon, name) = when {
                shown.zone == DragZone.BRIGHTNESS -> Icons.Filled.BrightnessMedium to tr("Brightness")
                shown.level < 0.01f -> Icons.AutoMirrored.Filled.VolumeOff to tr("Volume")
                else -> Icons.AutoMirrored.Filled.VolumeUp to tr("Volume")
            }
            Icon(icon, contentDescription = name, tint = Color.White, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Box(Modifier.width(140.dp).height(4.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.3f))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(shown.level).background(Color.White))
            }
        }
    }
}

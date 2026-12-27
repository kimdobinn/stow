package dev.stow.music.offline

import android.graphics.BitmapFactory
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.stow.android.i18n.tr
import dev.stow.android.ui.LocalStowColors
import dev.stow.android.ui.Stow
import dev.stow.android.ui.StowColors
import dev.stow.android.ui.StowType
import dev.stow.android.ui.Text
import dev.stow.music.library.Song
import dev.stow.music.ui.LocalMusic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** The offline mode's look: like the phone's own apps on a Galaxy. Grey behind, lists on a rounded panel. */
private val Light = StowColors(
    background = Color(0xFFF2F2F5), groupedBackground = Color(0xFFF2F2F5),
    text = Color(0xFF0A0A0C), secondaryText = Color(0xFF6A6A70),
    chip = Color(0xFFE4E4E9), chipSelected = Color(0xFF0A0A0C), chipSelectedText = Color.White,
    divider = Color(0xFFE3E3E8), raised = Color(0xFFFDFDFF), accent = Color(0xFF1470E6),
)
private val Dark = StowColors(
    background = Color(0xFF000000), groupedBackground = Color(0xFF000000),
    text = Color(0xFFFAFAFC), secondaryText = Color(0xFF9C9CA3),
    chip = Color(0xFF2B2B2F), chipSelected = Color(0xFFFAFAFC), chipSelectedText = Color(0xFF0A0A0C),
    divider = Color(0xFF2E2E33), raised = Color(0xFF17171A), accent = Color(0xFF5B9DFF),
)

val HeartRed = Color(0xFFF0506E)
/** The corners of the panels. */
val PANEL = 26.dp

object OneType {
    val title = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold)
    val tab = TextStyle(fontSize = 17.sp, lineHeight = 22.sp)
    val row = TextStyle(fontSize = 16.sp, lineHeight = 21.sp)
    val detail = TextStyle(fontSize = 13.sp, lineHeight = 17.sp)
}

@Composable
fun OneUiTheme(dark: Boolean, content: @Composable () -> Unit) {
    val c = if (dark) Dark else Light
    CompositionLocalProvider(LocalStowColors provides c) {
        MaterialTheme(MaterialTheme.colorScheme.copy(
            primary = c.accent, background = c.background, onBackground = c.text, surface = c.background, onSurface = c.text,
            surfaceVariant = c.chip, onSurfaceVariant = c.secondaryText, surfaceContainer = c.raised, surfaceContainerHigh = c.raised,
            surfaceContainerHighest = c.raised, surfaceContainerLow = c.raised, outline = c.divider, outlineVariant = c.divider,
        ), content = content)
    }
}

/** Online or offline: the one the app is in has its name, the other is a tap away. */
@Composable
fun ModeSwitch(offline: Boolean, modifier: Modifier = Modifier) {
    val app = LocalMusic.current
    Row(modifier.clip(CircleShape).background(Stow.colors.chip).padding(3.dp), verticalAlignment = Alignment.CenterVertically) {
        ModeHalf(Icons.Rounded.Cloud, tr("Online"), !offline) { app.setOffline(false) }
        ModeHalf(Icons.Rounded.Smartphone, tr("Offline"), offline) { app.setOffline(true) }
    }
}

@Composable
private fun ModeHalf(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
    val tint = if (on) Stow.colors.text else Stow.colors.secondaryText
    Row(Modifier.height(34.dp).clip(CircleShape).background(if (on) Stow.colors.raised else Color.Transparent)
            .selectable(on, role = Role.Tab, onClick = onClick).semantics { if (!on) contentDescription = label }.padding(horizontal = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
        if (on) {
            Spacer(Modifier.width(6.dp))
            Text(label, style = StowType.footnote, fontWeight = FontWeight.SemiBold, color = tint, maxLines = 1)
        }
    }
}

/** A menu that drops from where it was asked for, with big round corners. */
@Composable
fun OneMenu(open: Boolean, onDismiss: () -> Unit, choices: List<Pair<String, () -> Unit>>, chosen: Int? = null) {
    DropdownMenu(open, onDismiss, shape = RoundedCornerShape(22.dp), containerColor = Stow.colors.raised) {
        choices.forEachIndexed { i, (label, action) ->
            DropdownMenuItem(text = { Text(label, style = OneType.row, fontWeight = if (i == chosen) FontWeight.Bold else null, color = if (i == chosen) Stow.colors.accent else Stow.colors.text) },
                onClick = { onDismiss(); action() }, modifier = Modifier.padding(horizontal = 6.dp))
        }
    }
}

/** The colour of a song's picture, dark enough for white words on it. */
@Composable
fun songColor(song: Song): Color {
    val art = LocalMusic.current.files.art(song.id)
    // The last song's until this one's is read, so it goes from one to the other.
    var found by remember { mutableStateOf(Tints.known(song.id) ?: Tints.PLAIN) }
    LaunchedEffect(song.id) { found = Tints.known(song.id) ?: withContext(Dispatchers.IO) { Tints.read(song.id, art) } }
    val shown by animateColorAsState(found, tween(400), label = "tint")
    return shown
}

object Tints {
    val PLAIN = Color(0xFF3B3D46)
    private val kept = java.util.concurrent.ConcurrentHashMap<String, Color>()
    fun known(id: String) = kept[id]

    fun read(id: String, file: File): Color {
        val bitmap = runCatching { BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = 16 }) }.getOrNull() ?: return PLAIN
        // The square in the middle: what's shown of it.
        val side = minOf(bitmap.width, bitmap.height)
        val pixels = IntArray(side * side)
        bitmap.getPixels(pixels, 0, side, (bitmap.width - side) / 2, (bitmap.height - side) / 2, side, side)
        bitmap.recycle()
        return Color(of(pixels)).also { kept[id] = it }
    }

    /** The average, colourful pixels counting for more than grey ones, at a brightness white text reads on. */
    fun of(pixels: IntArray): Int {
        var red = 0.0; var green = 0.0; var blue = 0.0; var all = 0.0
        for (p in pixels) {
            val r = p shr 16 and 255; val g = p shr 8 and 255; val b = p and 255
            val high = maxOf(r, g, b); val low = minOf(r, g, b)
            val weight = 0.05 + (high - low) / 255.0
            red += r * weight; green += g * weight; blue += b * weight; all += weight
        }
        if (all == 0.0) return 0xFF3B3D46.toInt()
        red /= all; green /= all; blue /= all
        val high = maxOf(red, green, blue).coerceAtLeast(1.0)
        // Half way to grey at the most colourful, and no brighter than this.
        val grey = (red + green + blue) / 3
        val scale = 96.0 / high
        fun mix(v: Double) = ((v * 0.8 + grey * 0.2) * scale).toInt().coerceIn(0, 110)
        return (0xFF shl 24) or (mix(red) shl 16) or (mix(green) shl 8) or mix(blue)
    }
}

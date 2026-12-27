package dev.stow.android.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.stow.android.ui.Text

/** A filter token: a capsule, filled with the text color when selected (no accent, so content leads). */
@Composable
@OptIn(ExperimentalFoundationApi::class)
fun Chip(label: String, selected: Boolean, onClick: () -> Unit, leading: (@Composable () -> Unit)? = null,
         onLongClick: (() -> Unit)? = null,
         /** After the label: a drop-down arrow on a chip that opens choices. */
         trailing: (@Composable () -> Unit)? = null) {
    val colors = Stow.colors
    // Selection changes colour quickly, with no slide, like YouTube's chips.
    val fill by animateColorAsState(if (selected) colors.chipSelected else colors.chip, tween(Motion.SHORT), label = "chip")
    val text by animateColorAsState(if (selected) colors.chipSelectedText else colors.text, tween(Motion.SHORT), label = "chip-text")
    val interaction = remember { MutableInteractionSource() }
    Row(
        Modifier.heightIn(min = 36.dp).pressScale(interaction).clip(CircleShape).drawBehind { drawRect(fill) }
            .combinedClickable(interactionSource = interaction, indication = LocalIndication.current, role = Role.Tab,
                               onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading?.let { it(); if (label.isNotEmpty()) Spacer(Modifier.width(6.dp)) }
        if (label.isNotEmpty()) {
            Text(label, style = StowType.subheadline, fontWeight = FontWeight.SemiBold, color = text, maxLines = 1)
        }
        trailing?.let { Spacer(Modifier.width(2.dp)); it() }
    }
}

@Composable
fun ChipRow(content: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

/** An iOS-style switch: green when on. */
@Composable
fun StowSwitch(checked: Boolean, onChange: ((Boolean) -> Unit)?) {
    androidx.compose.material3.Switch(
        checked = checked, onCheckedChange = onChange,
        colors = androidx.compose.material3.SwitchDefaults.colors(
            checkedTrackColor = Color(0xFF34C759), checkedThumbColor = Color.White, checkedBorderColor = Color.Transparent,
            uncheckedTrackColor = Stow.colors.divider, uncheckedThumbColor = Color.White, uncheckedBorderColor = Color.Transparent,
        ),
        thumbContent = null,
    )
}

/** A capsule button; `filled` is the screen's one primary action, in the accent. */
@Composable
fun PillButton(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector?, onClick: () -> Unit, filled: Boolean = false,
               /** The icon in another colour than the label (a like that's given). */
               iconTint: Color? = null,
               /** What the button is, for a screen reader, when its label is only a number. */
               description: String? = null) {
    val colors = Stow.colors
    val content = if (filled) Color.White else colors.text
    val interaction = remember { MutableInteractionSource() }
    Row(
        Modifier.heightIn(min = 40.dp).pressScale(interaction).clip(CircleShape).background(if (filled) colors.accent else colors.chip)
            .clickable(interactionSource = interaction, indication = LocalIndication.current, onClickLabel = description, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = description, tint = iconTint ?: content, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(label, style = StowType.subheadline, fontWeight = FontWeight.SemiBold, color = content, maxLines = 1)
    }
}

@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null) {
    // The title on one line, first: what's beside it (a button, a count) gets the room that's left,
    // and shortens its own text when that's not much, rather than pushing the title onto two lines.
    Row(modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 20.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = StowType.title3, fontWeight = FontWeight.Bold, color = Stow.colors.text,
             maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (trailing != null) Box(Modifier.weight(1f, fill = false).padding(start = 8.dp)) { trailing() }
    }
}

@Composable
fun EmptyState(text: String, padding: PaddingValues = PaddingValues(32.dp)) {
    Box(Modifier.fillMaxWidth().padding(padding), contentAlignment = Alignment.Center) {
        Text(text, color = Stow.colors.secondaryText, style = StowType.subheadline, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

/** An icon that changes with a quick crossfade and a slight grow (play ↔ pause), instead of swapping in one frame. */
@Composable
fun SwapIcon(icon: ImageVector, contentDescription: String?, tint: Color, modifier: Modifier = Modifier) {
    AnimatedContent(icon, modifier, contentAlignment = Alignment.Center, transitionSpec = {
        (fadeIn(tween(Motion.SHORT)) + scaleIn(tween(Motion.SHORT), initialScale = 0.8f)) togetherWith
            (fadeOut(tween(100)) + scaleOut(tween(100), targetScale = 0.8f))
    }, label = "icon") { shown ->
        Icon(shown, contentDescription = contentDescription, tint = tint, modifier = Modifier.fillMaxSize())
    }
}

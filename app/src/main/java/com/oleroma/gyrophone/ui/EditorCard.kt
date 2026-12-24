package com.oleroma.gyrophone.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.oleroma.gyrophone.core.model.OutputTarget

/* The drawn parts of the mapping editor's cards and chips (docs/spec/phone-pad-ui.md, Mapping editor). */

private val CARD_CUT = 10.dp
internal val CARD_SHAPE = CutCornerShape(topStart = CARD_CUT, bottomEnd = CARD_CUT)
internal val CHIP_SHAPE = CutCornerShape(topStart = 5.dp, bottomEnd = 5.dp)

/** How a card of the mapping editor shows, the strongest that holds. */
internal enum class CardLook {
    /** Maps nothing. */
    EMPTY,
    MAPPED,
    /** What is being dragged could be dropped here. */
    FITS,
    SELECTED,
    /** Moved by its handle. */
    LIFTED,
    /** A fitting drag is over it. */
    HOVER,
}

/** A card's cut panel in [look]; the picked one and the one under a drag get accent corners. */
internal fun Modifier.cardFrame(look: CardLook): Modifier = drawBehind {
    val accent = GpColor.accent
    fun tint(share: Float) = accent.copy(alpha = share).compositeOver(GpColor.glass)
    when (look) {
        CardLook.EMPTY -> cutBox(GpColor.glass, GpColor.hairline, CARD_CUT)
        CardLook.MAPPED -> cutBox(tint(0.05f), accent.copy(alpha = 0.4f), CARD_CUT)
        CardLook.FITS -> cutBox(tint(0.08f), accent.copy(alpha = 0.6f), CARD_CUT)
        CardLook.SELECTED -> cutBox(tint(0.16f), accent.copy(alpha = 0.7f), CARD_CUT)
        CardLook.LIFTED -> cutBox(tint(0.22f), accent, CARD_CUT)
        CardLook.HOVER -> cutBox(tint(0.34f), accent, CARD_CUT)
    }
    if (look < CardLook.SELECTED) return@drawBehind
    val w = 2.dp.toPx()
    val a = w / 2
    val r = size.width - a
    val b = size.height - a
    val cut = CARD_CUT.toPx()
    val arm = 8.dp.toPx()
    // The brackets follow the cuts at the top left and bottom right.
    val corners = Path().apply {
        moveTo(a, cut + arm); lineTo(a, cut); lineTo(cut, a); lineTo(cut + arm, a)
        moveTo(r - arm, a); lineTo(r, a); lineTo(r, a + arm)
        moveTo(r, b - cut - arm); lineTo(r, b - cut); lineTo(r - cut, b); lineTo(r - cut - arm, b)
        moveTo(a + arm, b); lineTo(a, b); lineTo(a, b - arm)
    }
    drawPath(corners, accent, style = Stroke(w, cap = StrokeCap.Square))
}

/** The body of a mapped chip: plain, or in its layer's [layer] colour. */
internal fun Modifier.chipBody(layer: Color?): Modifier = this
    .drawBehind {
        val c = layer ?: GpColor.accent
        cutBox(c.copy(alpha = if (layer == null) 0.12f else 0.24f), c.copy(alpha = if (layer == null) 0.55f else 0.85f), 5.dp)
    }

/** Where a dragged target lands: an open chip in the accent. */
@Composable
internal fun LandingChip(label: String) = Box(
    Modifier
        .clip(CHIP_SHAPE)
        .background(GpColor.accentFill)
        .border(1.5.dp, GpColor.accent, CHIP_SHAPE)
        .heightIn(min = 32.dp)
        .padding(horizontal = 12.dp),
    contentAlignment = Alignment.Center,
) {
    Text(label, style = MaterialTheme.typography.labelLarge, color = GpColor.accentText, maxLines = 1)
}

/** What kind of thing [t] sends, as a small mark: a key, the controller, the mouse, or what GP itself does. */
internal fun actionIcon(t: OutputTarget): ImageVector = when (t) {
    is OutputTarget.Pad, is OutputTarget.PadAxis -> GpIcons.Pad
    is OutputTarget.Key, is OutputTarget.Sequence, is OutputTarget.TypeText -> GpIcons.Key
    is OutputTarget.Mouse, is OutputTarget.MouseAxis, is OutputTarget.Wheel, is OutputTarget.SideWheel,
    is OutputTarget.Turn, OutputTarget.Zoom, OutputTarget.SwitchApps -> GpIcons.Mouse
    OutputTarget.GyroPause, OutputTarget.GyroHold, OutputTarget.GyroToggle, is OutputTarget.GyroPauseAxis,
    is OutputTarget.GyroSens, is OutputTarget.GyroGlide, is OutputTarget.TiltRange, is OutputTarget.Calibrate -> GpIcons.Aim
    is OutputTarget.Layer, OutputTarget.LayerBack, OutputTarget.LetGo -> GpIcons.Layers
    is OutputTarget.Haptic, is OutputTarget.HapticStep -> GpIcons.Buzz
    OutputTarget.NoOutput -> GpIcons.Close
    else -> GpIcons.Phone
}

/** [t]'s [actionIcon] before a chip's text. */
@Composable
internal fun ActionMark(t: OutputTarget, tint: Color = GpColor.textDim, modifier: Modifier = Modifier) = GpIcon(actionIcon(t), modifier, 14.dp, tint)

/** A small icon to tap in a card or a list; [box] is what the finger gets. */
@Composable
internal fun IconTap(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, tint: Color = GpColor.textDim, box: Dp = 40.dp) = Box(
    modifier.size(box).clip(CHIP_SHAPE).clickable(onClick = onClick), contentAlignment = Alignment.Center,
) {
    GpIcon(icon, tint = tint, label = label)
}

/** A button of the editor's top bar: [icon] and its name. */
@Composable
internal fun BarButton(icon: ImageVector, text: String, onClick: () -> Unit) =
    TextButton(onClick, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GpIcon(icon, size = 16.dp)
            Text(text)
        }
    }

/** A button of the top bar that is its [icon] alone: Undo and Redo, always in view. */
@Composable
internal fun BarIcon(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) = Box(
    Modifier.size(GpDim.touch).clip(CHIP_SHAPE).clickable(enabled, onClick = onClick), contentAlignment = Alignment.Center,
) {
    GpIcon(icon, size = 20.dp, tint = if (enabled) GpColor.accent else GpColor.edge, label = label)
}

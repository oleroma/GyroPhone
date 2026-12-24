package com.oleroma.gyrophone.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/*
 * The parts of edit mode's floating menu and of the pad's small notes, drawn as the rest of edit
 * mode (EditHud.kt): dark panels, hairlines, cut corners, the app's accent.
 */

/** A row of the menu, and every pill in it: tall enough for a thumb. */
internal val MENU_PILL_HEIGHT = 40.dp

/** The menu itself, and the menus it opens. */
internal val MENU_SHAPE = CutCornerShape(topStart = 10.dp, bottomEnd = 10.dp)

/** What a menu pill looks like: [tint] for what acts on the marked controls, else lit in the accent when [on]. */
internal fun Modifier.hudPill(on: Boolean, tint: Color? = null): Modifier {
    val fill = if (tint != null) lerp(GpColor.surface1, tint, 0.2f) else if (on) GpColor.accentFill else GpColor.surface1
    val edge = tint ?: if (on) GpColor.accent else GpColor.edge
    return clip(GpShape.button).background(fill).border(GpDim.hairline, edge, GpShape.button)
}

internal fun hudPillText(on: Boolean, tint: Color? = null): Color =
    if (tint != null) lerp(tint, Color.White, 0.55f) else if (on) GpColor.accentText else GpColor.text

/** A button of the floating menu. */
@Composable
internal fun HudPill(onClick: () -> Unit, modifier: Modifier = Modifier, on: Boolean = false, tint: Color? = null, content: @Composable RowScope.() -> Unit) = Row(
    modifier.height(MENU_PILL_HEIGHT).hudPill(on, tint).clickable(onClick = onClick).padding(horizontal = 14.dp),
    Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
) {
    CompositionLocalProvider(LocalContentColor provides hudPillText(on, tint)) {
        ProvideTextStyle(MaterialTheme.typography.labelLarge) { content() }
    }
}

/** The mark of something saved as a preset, before its name. */
@Composable
internal fun PresetMark() = Icon(ArrangeIcons.Preset, null, Modifier.size(14.dp))

/** The dots to drag the menu by. */
@Composable
internal fun GripDots(modifier: Modifier = Modifier) = Canvas(modifier.size(28.dp, MENU_PILL_HEIGHT)) {
    val d = 2.5f.dp.toPx()
    val gap = 6.dp.toPx()
    for (x in 0..1) for (y in 0..2) drawRect(
        GpColor.textDim, Offset(center.x + (x - 0.5f) * gap - d / 2, center.y + (y - 1) * gap - d / 2), Size(d, d),
    )
}

/** A short note over the pad (the workspace, the layer): [dot] is the layer's colour. */
@Composable
internal fun PadNote(text: String, modifier: Modifier = Modifier, dot: Color? = null, edge: Color = HUD_ACCENT.copy(alpha = 0.45f)) = Row(
    modifier.clip(GpShape.button).background(HUD_PANEL).border(GpDim.hairline, edge, GpShape.button).padding(horizontal = 14.dp, vertical = 6.dp),
    Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
) {
    if (dot != null) GpTick(dot, 12.dp)
    Text(text, color = HUD_TEXT, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** A cross that closes a small panel. */
@Composable
internal fun CloseButton(onClick: () -> Unit) = Icon(
    CLOSE, "Close", Modifier.size(GpDim.touch).clickable(onClick = onClick).padding(13.dp), tint = GpColor.textDim,
)

private val CLOSE: ImageVector = ImageVector.Builder("Close", 24.dp, 24.dp, 24f, 24f)
    .addPath(addPathNodes("M4,4L20,20M20,4L4,20"), stroke = SolidColor(Color.Black), strokeLineWidth = 2f).build()

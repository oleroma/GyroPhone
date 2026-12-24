package com.oleroma.gyrophone.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * The mapping editor's drawn parts share one look: hairlines, dim fills, two cut corners, corner brackets and
 * small spaced capitals, in the theme's own colours.
 */

/** The lines' thickness. */
internal val EDITOR_LINE = 1.dp

/** Small spaced capitals: what a part is called, never something to read. */
internal val EDITOR_TAG = TextStyle(fontSize = 11.sp, letterSpacing = 0.2.sp, fontWeight = FontWeight.Medium, lineHeight = 12.sp)

/** The outline of a part [size] large at [at], its corners round by [corner]. */
internal fun panePath(at: Offset, size: Size, corner: Float): Path = Path().apply { addRoundRect(RoundRect(Rect(at, size), CornerRadius(corner))) }

/** A part's body: [fill] and a hairline of [line], its corners round by [corner]. */
internal fun DrawScope.paneBox(fill: Color, line: Color, corner: Dp, width: Dp = EDITOR_LINE) {
    val w = width.toPx()
    val at = Offset(w / 2, w / 2)
    val s = Size(size.width - w, size.height - w)
    val r = CornerRadius(corner.toPx())
    if (fill.alpha > 0f) drawRoundRect(fill, at, s, r)
    if (line.alpha > 0f) drawRoundRect(line, at, s, r, style = Stroke(w))
}

internal fun Modifier.paneBox(fill: Color, line: Color, cut: Dp = 6.dp): Modifier = drawBehind { paneBox(fill, line, cut) }

/** A name in small spaced capitals ([EDITOR_TAG]). */
@Composable
internal fun EditorTag(text: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(text, modifier, color = color, style = EDITOR_TAG, maxLines = 1, softWrap = false)
}

/** One of a few choices side by side: their names alone, the chosen one on a lit pane. */
@Composable
internal fun EditorSegment(
    label: String,
    chosen: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 40.dp,
    /** Drawn before the label, in the label's colour. */
    icon: (@Composable (Color) -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val fg = if (chosen) GpColor.accentText else colors.onSurfaceVariant
    Box(
        modifier
            .height(height)
            .then(if (chosen) Modifier.gpGlass(GpShape.chip, true, touchBox = 40.dp) else Modifier)
            .clickable(onClick = onClick)
            .semantics { role = Role.Tab; selected = chosen }
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            icon?.invoke(fg)
            Text(label, color = fg, style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        }
    }
}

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
import androidx.compose.ui.geometry.Offset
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
internal val EDITOR_TAG = TextStyle(fontSize = 9.sp, letterSpacing = 1.4.sp, fontWeight = FontWeight.Medium, lineHeight = 12.sp)

/** The outline of a part [size] large at [at], its top left and bottom right corners cut by [cut]. */
internal fun cutPath(at: Offset, size: Size, cut: Float): Path = Path().apply {
    val c = cut.coerceAtMost(minOf(size.width, size.height) / 2)
    val r = at.x + size.width
    val b = at.y + size.height
    moveTo(at.x + c, at.y)
    lineTo(r, at.y)
    lineTo(r, b - c)
    lineTo(r - c, b)
    lineTo(at.x, b)
    lineTo(at.x, at.y + c)
    close()
}

/** A part's body: [fill] and a hairline of [line] on its [cutPath]. */
internal fun DrawScope.cutBox(fill: Color, line: Color, cut: Dp, width: Dp = EDITOR_LINE) {
    val w = width.toPx()
    val p = cutPath(Offset(w / 2, w / 2), Size(size.width - w, size.height - w), cut.toPx())
    // As glass: the light comes in from the top, and the edge goes out below.
    if (fill.alpha > 0f) drawPath(p, Brush.verticalGradient(0f to lerp(fill, line.copy(alpha = fill.alpha), 0.16f), 1f to lerp(fill, GpColor.glass.copy(alpha = fill.alpha), 0.6f), endY = size.height))
    if (line.alpha > 0f) drawPath(p, Brush.verticalGradient(0f to line, 1f to line.copy(alpha = line.alpha * 0.4f), endY = size.height), style = Stroke(w))
}

internal fun Modifier.cutBox(fill: Color, line: Color, cut: Dp = 6.dp): Modifier = drawBehind { cutBox(fill, line, cut) }

/** Four corner brackets round the whole part. */
internal fun DrawScope.brackets(color: Color, length: Dp = 10.dp, width: Dp = 1.5.dp, inset: Dp = 0.dp) {
    val l = length.toPx()
    val w = width.toPx()
    val a = inset.toPx() + w / 2
    val r = size.width - a
    val b = size.height - a
    for ((x, sx) in listOf(a to 1f, r to -1f)) for ((y, sy) in listOf(a to 1f, b to -1f)) {
        drawLine(color, Offset(x, y), Offset(x + sx * l, y), w, StrokeCap.Square)
        drawLine(color, Offset(x, y), Offset(x, y + sy * l), w, StrokeCap.Square)
    }
}

/** A name in small spaced capitals ([EDITOR_TAG]). */
@Composable
internal fun EditorTag(text: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(text.uppercase(), modifier, color = color, style = EDITOR_TAG, maxLines = 1, softWrap = false)
}

/** One of a few choices side by side: small panes of glass, the chosen one lit. */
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
            .gpGlass(GpShape.chip, chosen, touchBox = 40.dp)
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

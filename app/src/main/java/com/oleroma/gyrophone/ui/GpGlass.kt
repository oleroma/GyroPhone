package com.oleroma.gyrophone.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * GP's surfaces (docs/spec/phone-design.md): quiet panes told apart by their shade, and colour only
 * where something is picked, on or moving. Everything is drawn from brushes made once per size and colour.
 */

/** At rest: a neutral pane a shade lighter than the page, a touch more so at its top. [strength] adds the accent to one that is in use. */
internal fun restGlass(size: Size, accent: Color, strength: Float = 1f): Brush {
    val tint = 0.05f * (strength - 1f).coerceAtLeast(0f)
    return Brush.verticalGradient(0f to lerp(lerp(GpColor.surface2, GpColor.surface3, 0.45f), accent, tint), 1f to lerp(GpColor.surface2, accent, tint), endY = size.height)
}

/** Picked or on: the accent, mixed well into the dark, a little stronger at the top. */
internal fun litGlass(size: Size, accent: Color): Brush =
    Brush.verticalGradient(0f to lerp(GpColor.surface2, accent, 0.32f), 1f to lerp(GpColor.surface1, accent, 0.20f), endY = size.height)

/**
 * A pane in [shape] behind the content: something to press at rest, or [lit] once it is picked or on.
 * Only what is lit has colour and an edge. [accent] null: the app's. A finger gets the whole box; one
 * lower than [touchBox] draws its pane only [GLASS_HEIGHT] high.
 */
internal fun Modifier.gpGlass(shape: Shape, lit: Boolean = false, enabled: Boolean = true, accent: Color? = null, touchBox: Dp = 0.dp): Modifier = drawWithCache {
    val c = accent ?: GpColor.accent
    val slim = size.height > GLASS_HEIGHT.toPx() && size.height <= touchBox.toPx() + 1f
    val box = if (slim) Size(size.width, GLASS_HEIGHT.toPx()) else size
    val outline = shape.createOutline(box, layoutDirection, this)
    val on = lit && enabled
    val top = (size.height - box.height) / 2
    val fill = if (on) litGlass(box, c) else restGlass(box, c)
    val stroke = Stroke(GpDim.hairline.toPx())
    onDrawBehind {
        translate(top = top) {
            drawOutline(outline, fill, alpha = if (enabled) 1f else 0.5f)
            if (on) drawOutline(outline, c.copy(alpha = 0.42f), style = stroke)
        }
    }
}

/** How high a button's glass is inside the room a finger gets. */
private val GLASS_HEIGHT = 36.dp

/** A panel: one quiet surface with round corners, set off from the page by its shade and a hairline just lighter than it. [solid] floats over a page. */
internal fun Modifier.gpPanelGlass(corner: Dp = 14.dp, line: Color? = null, solid: Boolean = false): Modifier = drawWithCache {
    val r = CornerRadius(minOf(corner.toPx(), size.minDimension / 2))
    val w = GpDim.hairline.toPx()
    val fill = if (solid) GpColor.surface2 else GpColor.surface1
    val edge = line ?: if (solid) GpColor.surface3 else GpColor.hairline
    onDrawBehind {
        drawRoundRect(fill, cornerRadius = r)
        drawRoundRect(edge, Offset(w / 2, w / 2), Size(size.width - w, size.height - w), r, style = Stroke(w))
    }
}

/** Behind a page: its dark, a breath lighter at the top, with the least of the accent in it. */
internal fun Modifier.gpPage(): Modifier = drawWithCache {
    val c = GpColor.accent
    val light = Brush.verticalGradient(0f to c.copy(alpha = 0.035f), 1f to Color.Transparent, endY = size.minDimension * 0.7f)
    onDrawBehind {
        drawRect(GpColor.bg)
        drawRect(light)
    }
}

/** A small hub, as a stick's or a wheel's: a ring round dark glass, [lit] with a bright core. */
internal fun DrawScope.hub(at: Offset, r: Float, c: Color, lit: Boolean = true) {
    drawCircle(GpColor.glass, r, at)
    drawCircle(c, r, at, style = Stroke(1.5.dp.toPx()))
    if (lit) drawCircle(lerp(c, Color.White, 0.35f), r * 0.36f, at)
}

/** A bar along the top of a page, a hairline under it. */
internal fun Modifier.gpBar(): Modifier = drawBehind {
    drawRect(GpColor.surface1)
    drawLine(GpColor.hairline, Offset(0f, size.height), Offset(size.width, size.height), GpDim.hairline.toPx())
}

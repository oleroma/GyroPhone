package com.oleroma.gyrophone.ui

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/*
 * GP's material (docs/spec/phone-design.md): dark glass that takes a little of the accent toward its
 * far edge, and lit, light poured in from there, as the pad's Dial look and the action wheel have it.
 * Everything here is drawn from brushes made once per size and colour: nothing moves by itself.
 */

/** Glass at rest: nearly black in the middle, the accent's shade toward its top. */
internal fun restGlass(size: Size, accent: Color, strength: Float = 1f): Brush = Brush.verticalGradient(
    0f to lerp(GpColor.glass, accent, 0.13f * strength), 0.45f to lerp(GpColor.glass, accent, 0.045f * strength), 1f to GpColor.glass, endY = size.height,
)

/** Lit glass: the accent pours in from the top and dies toward the bottom. */
internal fun litGlass(size: Size, accent: Color): Brush = if (size.width > size.height * WIDE) Brush.verticalGradient(
    // Too wide for a pool of light: it would be bright all over.
    0f to lerp(GpColor.glass, accent, 0.52f), 0.4f to lerp(GpColor.glass, accent, 0.26f), 1f to lerp(GpColor.glass, accent, 0.10f), endY = size.height,
) else Brush.radialGradient(
    0.35f to lerp(GpColor.glass, accent, 0.16f), 0.7f to lerp(GpColor.glass, accent, 0.36f), 1f to lerp(GpColor.glass, accent, 0.68f),
    center = Offset(size.width / 2, size.height + max(size.width, size.height) * 0.55f), radius = size.height + max(size.width, size.height) * 0.55f,
)

private const val WIDE = 2f

/** Its edge: bright on top, going out toward the bottom. */
private fun edgeBrush(size: Size, c: Color): Brush = Brush.verticalGradient(0f to c, 1f to c.copy(alpha = c.alpha * 0.3f), endY = size.height)

/**
 * Glass in [shape] behind the content: something to press at rest, or [lit] once it is picked or on,
 * then with a bright line standing just off its top, as on a wheel's slot. [accent] null: the app's.
 * A finger gets the whole box; one lower than [touchBox] draws its glass only [GLASS_HEIGHT] high.
 */
internal fun Modifier.gpGlass(
    shape: Shape, lit: Boolean = false, enabled: Boolean = true, accent: Color? = null, arc: Boolean = lit, touchBox: Dp = 0.dp,
): Modifier = drawWithCache {
    val c = accent ?: GpColor.accent
    val w = GpDim.hairline.toPx()
    val slim = size.height > GLASS_HEIGHT.toPx() && size.height <= touchBox.toPx() + 1f
    val box = if (slim) Size(size.width, GLASS_HEIGHT.toPx()) else size
    val outline = shape.createOutline(box, layoutDirection, this)
    val path = Path().apply { addOutline(outline) }
    val on = lit && enabled
    val top = (size.height - box.height) / 2
    val fill = if (on) litGlass(box, c) else restGlass(box, c, if (enabled) 1f else 0f)
    val edge = edgeBrush(box, if (on) lerp(c, Color.White, 0.35f) else if (enabled) c.copy(alpha = 0.46f) else GpColor.hairline)
    onDrawBehind {
        translate(top = top) {
            drawPath(path, fill)
            drawPath(path, edge, style = Stroke(w))
            if (arc && enabled) {
                val inset = minOf(box.width * 0.18f, 14.dp.toPx())
                val y = -3.dp.toPx()
                drawLine(c, Offset(inset, y), Offset(box.width - inset, y), 2.dp.toPx())
            }
        }
    }
}

/** How high a button's glass is inside the room a finger gets. */
private val GLASS_HEIGHT = 36.dp

/** A panel of glass, its opposite corners cut, brightest along its top edge. */
internal fun Modifier.gpPanelGlass(cut: Dp = 10.dp, line: Color? = null, solid: Boolean = false): Modifier = drawWithCache {
    val c = GpColor.accent
    val k = minOf(cut.toPx(), size.minDimension / 2)
    val path = Path().apply {
        moveTo(k, 0f); lineTo(size.width, 0f); lineTo(size.width, size.height - k); lineTo(size.width - k, size.height); lineTo(0f, size.height); lineTo(0f, k); close()
    }
    val reach = minOf(size.height, 220.dp.toPx())
    val fill = Brush.verticalGradient(0f to lerp(GpColor.glass, c, if (solid) 0.12f else 0.085f).copy(alpha = if (solid) 1f else 0.94f), 1f to GpColor.glass.copy(alpha = if (solid) 1f else 0.82f), endY = reach)
    val edge = Brush.verticalGradient(0f to (line ?: c.copy(alpha = 0.42f)), 1f to (line ?: c).copy(alpha = 0.14f), endY = reach)
    val shine = Brush.horizontalGradient(0f to lerp(c, Color.White, 0.3f).copy(alpha = 0.9f), 0.35f to c.copy(alpha = 0f))
    onDrawBehind {
        drawPath(path, fill)
        drawPath(path, edge, style = Stroke(GpDim.hairline.toPx()))
        // The light catches one end of the top edge.
        drawLine(shine, Offset(k, 0f), Offset(size.width, 0f), 1.5.dp.toPx())
    }
}

/** Behind a page: a dark with some depth in the accent's light, and the rings of a large dial going off its top right corner. */
internal fun Modifier.gpPage(): Modifier = drawWithCache {
    val c = GpColor.accent
    val light = Brush.radialGradient(
        0f to c.copy(alpha = 0.13f), 0.5f to c.copy(alpha = 0.04f), 1f to Color.Transparent, center = Offset(size.width * 0.86f, -size.height * 0.05f), radius = size.maxDimension * 0.75f,
    )
    val at = Offset(size.width * 0.93f, size.minDimension * 0.10f)
    val r = size.minDimension * 0.36f
    val fine = Path()
    val coarse = Path()
    for (i in 0 until PAGE_MARKS) {
        val a = 2 * Math.PI * i / PAGE_MARKS
        val d = Offset(cos(a).toFloat(), sin(a).toFloat())
        val long = i % 6 == 0
        val from = at + d * (r * 1.06f)
        val to = from + d * (if (long) 9.dp else 4.dp).toPx()
        (if (long) coarse else fine).run { moveTo(from.x, from.y); lineTo(to.x, to.y) }
    }
    val hair = Stroke(1.dp.toPx())
    onDrawBehind {
        drawRect(GpColor.bg)
        drawRect(light)
        ring(at, r, 0f, 360f, c.copy(alpha = 0.16f), hair)
        drawPath(fine, c.copy(alpha = 0.10f), style = hair)
        drawPath(coarse, c.copy(alpha = 0.22f), style = hair)
        ring(at, r * 1.24f, 96f, 70f, c.copy(alpha = 0.24f), Stroke(2.dp.toPx()))
        ring(at, r * 1.24f, 176f, 60f, c.copy(alpha = 0.10f), hair)
        ring(at, r * 1.62f, 70f, 150f, c.copy(alpha = 0.08f), hair)
        ring(at, r * 2.1f, 100f, 90f, c.copy(alpha = 0.05f), hair)
    }
}

private const val PAGE_MARKS = 120

private fun DrawScope.ring(at: Offset, r: Float, from: Float, sweep: Float, c: Color, s: Stroke) =
    drawArc(c, from, sweep, false, at - Offset(r, r), Size(2 * r, 2 * r), style = s)

/** A small hub, as a stick's or a wheel's: a ring round dark glass, [lit] with a bright core. */
internal fun DrawScope.hub(at: Offset, r: Float, c: Color, lit: Boolean = true) {
    drawCircle(GpColor.glass, r, at)
    drawCircle(c, r, at, style = Stroke(1.5.dp.toPx()))
    if (lit) drawCircle(lerp(c, Color.White, 0.35f), r * 0.36f, at)
}

/** A bar along the top of a page: a sheen of the accent, and a line under it that goes out toward one end. */
internal fun Modifier.gpBar(): Modifier = drawWithCache {
    val c = GpColor.accent
    val fill = Brush.verticalGradient(0f to lerp(GpColor.glass, c, 0.10f), 1f to GpColor.glass, endY = size.height)
    val line = Brush.horizontalGradient(0f to c.copy(alpha = 0.75f), 0.55f to c.copy(alpha = 0.25f), 1f to c.copy(alpha = 0.05f))
    onDrawBehind {
        drawRect(fill)
        drawLine(line, Offset(0f, size.height), Offset(size.width, size.height), GpDim.hairline.toPx())
    }
}

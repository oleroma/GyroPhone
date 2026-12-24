package com.oleroma.gyrophone.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.oleroma.gyrophone.core.model.TouchControl
import com.oleroma.gyrophone.core.model.TouchKind
import com.oleroma.gyrophone.core.model.TouchShape
import com.oleroma.gyrophone.core.model.heightRatio
import com.oleroma.gyrophone.core.model.placeSize
import com.oleroma.gyrophone.core.model.placeX
import com.oleroma.gyrophone.core.model.placeY
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Where a dial's rings go behind the controls: round [at] (px), from [radius] out. */
private class Rings(val at: Offset, val radius: Float)

/**
 * The pad's background: a dark with some depth in the accent's light, and rings of an instrument fading
 * out round each stick and each wheel of slots. Drawn into a layer of its own once per layout and
 * colour, so touches and moving sticks never draw it again. [over] the gyro displays' layer it has only
 * the rings, and none in a display's box.
 */
@Composable
internal fun PadBackdrop(controls: List<TouchControl>, portrait: Boolean, accent: Color, modifier: Modifier = Modifier, over: Boolean = false) {
    Box(modifier.graphicsLayer {}.drawWithCache {
        val unit = size.minDimension
        val rings = rings(controls, portrait, size.width, size.height, unit)
        val light = Brush.radialGradient(
            0f to accent.copy(alpha = 0.085f), 0.55f to accent.copy(alpha = 0.03f), 1f to Color.Transparent,
            center = Offset(size.width / 2, -size.height * 0.15f), radius = size.maxDimension * 0.62f,
        )
        val shade = Brush.verticalGradient(0f to Color.Transparent, 0.55f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.45f))
        val hair = Stroke(1.dp.toPx())
        val scales = rings.map { r -> scale(r.at, r.radius + 0.085f * unit, 96, 3.dp.toPx()) }
        val boxes = Path().apply {
            if (over) for (c in controls) if (c.kind == TouchKind.DISPLAY) {
                val half = Offset(c.placeSize(portrait) * unit / 2, c.placeSize(portrait) * unit / 2 * c.heightRatio)
                val at = Offset(c.placeX(portrait) * size.width, c.placeY(portrait) * size.height)
                addRect(Rect(at - half, at + half))
            }
        }
        onDrawBehind {
            if (!over) {
                drawRect(light)
                drawRect(shade)
            }
            clipPath(boxes, ClipOp.Difference) {
            for ((i, r) in rings.withIndex()) {
                drawCircle(Brush.radialGradient(0.35f to Color.Black.copy(alpha = 0.5f), 1f to Color.Transparent, center = r.at, radius = r.radius * 1.5f), r.radius * 1.5f, r.at)
                drawPath(scales[i], accent.copy(alpha = 0.16f), style = hair)
                // Open arcs, turned against each other so they don't read as targets.
                arc(r, r.radius + 0.075f * unit, 118f, 124f, accent.copy(alpha = 0.22f), hair)
                arc(r, r.radius + 0.075f * unit, 298f, 124f, accent.copy(alpha = 0.22f), hair)
                arc(r, r.radius + 0.15f * unit, 20f, 64f, accent.copy(alpha = 0.12f), hair)
                arc(r, r.radius + 0.15f * unit, 200f, 64f, accent.copy(alpha = 0.12f), hair)
                arc(r, r.radius + 0.24f * unit, 148f, 92f, accent.copy(alpha = 0.07f), hair)
                arc(r, r.radius + 0.24f * unit, 328f, 92f, accent.copy(alpha = 0.07f), hair)
            }
            }
        }
    })
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.arc(r: Rings, radius: Float, from: Float, sweep: Float, c: Color, s: Stroke) =
    drawArc(c, from, sweep, false, r.at - Offset(radius, radius), Size(2 * radius, 2 * radius), style = s)

private fun scale(at: Offset, r: Float, n: Int, long: Float) = Path().apply {
    for (i in 0 until n) {
        val a = 2 * Math.PI * i / n
        val d = Offset(cos(a).toFloat(), sin(a).toFloat())
        val from = at + d * r
        val to = at + d * (r + if (i % 8 == 0) long * 1.8f else long * 0.7f)
        moveTo(from.x, from.y); lineTo(to.x, to.y)
    }
}

private fun rings(controls: List<TouchControl>, portrait: Boolean, w: Float, h: Float, unit: Float): List<Rings> = buildList {
    for (c in controls) if (c.kind == TouchKind.STICK) add(Rings(Offset(c.placeX(portrait) * w, c.placeY(portrait) * h), c.placeSize(portrait) * unit / 2))
    // Four slots, one each way, round one spot.
    val slots = controls.filter { it.shape == TouchShape.SEGMENT && it.kind == TouchKind.BUTTON }
    for (up in slots.filter { it.turn == 0 }) {
        val half = up.placeSize(portrait) * unit / 2
        val at = Offset(up.placeX(portrait) * w, up.placeY(portrait) * h + half * 0.93f)
        val others = slots.count { it !== up && (Offset(it.placeX(portrait) * w, it.placeY(portrait) * h) - at).getDistance() < half * 1.4f }
        if (others >= 2) add(Rings(at, half * 1.48f))
    }
}

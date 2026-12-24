package com.oleroma.gyrophone.ui

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import com.oleroma.gyrophone.core.model.FingerAxis
import com.oleroma.gyrophone.core.model.SliderFill
import com.oleroma.gyrophone.core.model.SliderHandle
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** A slider's colours, from its empty end to its full one. */
internal class SliderColors(val from: Color, val to: Color) {
    fun at(v: Float): Color = lerp(from, to, v)
}

/**
 * The filled part of a Position slider in [r] at [v] (0..1 along [axis]) in one of the looks other than
 * Classic, and its [handle]. [steps]: its Snap steps, which Segments shows one block each. The liquid's
 * waves go by the value, so a resting slider needs no frames.
 */
internal fun DrawScope.sliderFill(fill: SliderFill, handle: SliderHandle, r: Rect, axis: FingerAxis, v: Float, c: SliderColors, steps: Int?) {
    when (axis) {
        FingerAxis.X, FingerAxis.Y -> straight(fill, handle, r, axis == FingerAxis.Y, v, c, steps)
        FingerAxis.DISTANCE -> rings(fill, handle, r, v, c, steps)
        FingerAxis.ANGLE -> dial(fill, handle, r, v, c, steps)
    }
}

private const val SEGMENTS = 12
private const val MAX_SEGMENTS = 30
private const val DARK = 0.45f

private fun segments(steps: Int?) = steps?.takeIf { it in 2..MAX_SEGMENTS } ?: SEGMENTS

/** Light round a line at [a]..[b]: wide faint strokes under a narrow bright one. */
private fun DrawScope.neonLine(a: Offset, b: Offset, c: Color) {
    for (w in floatArrayOf(16f, 10f, 6f)) drawLine(c.copy(alpha = c.alpha * 0.16f), a, b, w.dp.toPx(), StrokeCap.Round)
    drawLine(shade(c, 0.55f), a, b, 2.5f.dp.toPx(), StrokeCap.Round)
}

private fun DrawScope.knob(at: Offset, radius: Float, c: Color) {
    drawCircle(Color.Black.copy(alpha = 0.35f), radius * 1.12f, at + Offset(0f, radius * 0.16f))
    drawCircle(Brush.radialGradient(0f to shade(c, 0.65f), 0.6f to c, 1f to shade(c, -0.4f), center = at - Offset(radius * 0.3f, radius * 0.35f), radius = radius * 1.5f), radius, at)
    drawCircle(Color.White.copy(alpha = 0.55f), radius, at, style = Stroke(1.dp.toPx()))
}

/** X (left to right) or, [up], Y (bottom to top). */
private fun DrawScope.straight(fill: SliderFill, handle: SliderHandle, r: Rect, up: Boolean, v: Float, c: SliderColors, steps: Int?) {
    val long = if (up) r.height else r.width
    val across = if (up) r.width else r.height
    /** The part [a]..[b] along it and [s]..[t] across it (all 0..1). */
    fun part(a: Float, b: Float, s: Float = 0f, t: Float = 1f): Rect =
        if (up) Rect(r.left + s * across, r.bottom - b * long, r.left + t * across, r.bottom - a * long)
        else Rect(r.left + a * long, r.top + s * across, r.left + b * long, r.top + t * across)
    fun at(a: Float, s: Float): Offset = if (up) Offset(r.left + s * across, r.bottom - a * long) else Offset(r.left + a * long, r.top + s * across)
    val whole = Brush.linearGradient(listOf(c.from, c.to), at(0f, 0.5f), at(1f, 0.5f))
    fun rect(p: Rect, b: Brush, alpha: Float = 1f, round: Float = 0f) = drawRoundRect(b, p.topLeft, p.size, CornerRadius(round), alpha = alpha)
    when (fill) {
        SliderFill.CLASSIC -> Unit
        SliderFill.SOLID -> part(0f, v).let { drawRect(c.from.copy(alpha = c.from.alpha * 0.6f), it.topLeft, it.size) }
        SliderFill.GRADIENT -> rect(part(0f, v), whole, 0.85f)
        SliderFill.TUBE -> {
            val s = 0.5f - min(0.22f, 13.dp.toPx() / across)
            val t = 1f - s
            val end = min(0.06f, 6.dp.toPx() / long)
            val channel = part(end, 1 - end, s, t)
            val round = min(channel.width, channel.height) / 2
            drawRoundRect(Color(0xD0080A0D), channel.topLeft, channel.size, CornerRadius(round))
            drawRoundRect(Color.White.copy(alpha = 0.16f), channel.topLeft, channel.size, CornerRadius(round), style = Stroke(1.dp.toPx()))
            // Never shorter than it is thick, so its round ends keep their shape.
            val least = (t - s) * across / long
            val to = end + (least + (1 - 2 * end - least) * v)
            val body = part(end, to, s, t)
            rect(body, whole, round = round)
            val shine = Brush.linearGradient(
                0f to Color.Black.copy(alpha = 0.25f), 0.3f to Color.White.copy(alpha = 0.5f), 0.55f to Color.Transparent, 1f to Color.Black.copy(alpha = DARK),
                start = at(0f, s), end = at(0f, t),
            )
            rect(body, shine, round = round)
        }
        SliderFill.LIQUID -> {
            // Its surface swings as the value moves and lies still with it.
            val swing = min(0.035f, 5.dp.toPx() / long) * min(1f, min(v, 1 - v) * 12)
            for (layer in 0..1) {
                val phase = v * 26f + layer * 2.1f
                val p = Path()
                at(0f, 0f).let { p.moveTo(it.x, it.y) }
                for (i in 0..WAVE) {
                    val s = i / WAVE.toFloat()
                    val y = v + swing * sin(phase + s * 2 * PI.toFloat() * 1.3f) * (if (layer == 0) 1.5f else 1f)
                    at(y.coerceIn(0f, 1f), s).let { p.lineTo(it.x, it.y) }
                }
                at(0f, 1f).let { p.lineTo(it.x, it.y) }
                p.close()
                if (layer == 0) drawPath(p, c.to.copy(alpha = c.to.alpha * 0.45f))
                else drawPath(p, Brush.linearGradient(listOf(shade(c.from, -DARK), c.from, c.at(0.6f)), at(0f, 0.5f), at(v.coerceAtLeast(0.02f), 0.5f)), alpha = 0.88f)
            }
            for (i in 0 until BUBBLES) {
                // Bubbles hang at set places and drift with the value.
                val a = (0.13f + i * 0.17f + v * (0.35f + 0.1f * i)).mod(1f) * v
                val s = 0.5f + 0.38f * sin(i * 2.4f + v * 5)
                if (v > 0.08f) drawCircle(Color.White.copy(alpha = 0.22f), (1.6f + i % 3 * 1.1f).dp.toPx(), at(a, s))
            }
        }
        SliderFill.SEGMENTS -> {
            val n = segments(steps)
            val gap = min(0.3f, 3.dp.toPx() / (long / n))
            for (i in 0 until n) {
                val p = part((i + gap / 2) / n, (i + 1 - gap / 2) / n, 0.08f, 0.92f)
                val on = v * n > i + 0.02f
                val color = c.at(i / (n - 1f))
                drawRoundRect(color.copy(alpha = color.alpha * if (on) 0.9f else 0.13f), p.topLeft, p.size, CornerRadius(2.dp.toPx()))
            }
        }
        SliderFill.NEON -> {
            val glow = Brush.linearGradient(listOf(c.from.copy(alpha = 0f), c.at(v).copy(alpha = 0.42f)), at(0f, 0.5f), at(v.coerceAtLeast(0.01f), 0.5f))
            rect(part(0f, v), glow)
            neonLine(at(v, 0f), at(v, 1f), c.at(v))
        }
    }
    val end = c.at(v)
    when (handle) {
        SliderHandle.NONE -> Unit
        // The neon look is its own line, and a segment's edge already shows the value.
        SliderHandle.LINE -> if (fill != SliderFill.NEON && fill != SliderFill.SEGMENTS) drawLine(shade(end, 0.4f), at(v, 0f), at(v, 1f), 3.dp.toPx())
        SliderHandle.KNOB -> {
            val radius = min(across * 0.3f, 17.dp.toPx())
            val k = min(0.5f, radius * 1.15f / long)
            knob(at(v.coerceIn(k, 1 - k), 0.5f), radius, end)
        }
    }
}

private const val WAVE = 18
private const val BUBBLES = 6

/** Position distance: out from the middle. */
private fun DrawScope.rings(fill: SliderFill, handle: SliderHandle, r: Rect, v: Float, c: SliderColors, steps: Int?) {
    val o = r.center
    val full = min(r.width, r.height) / 2
    val at = full * v
    val end = c.at(v)
    when (fill) {
        SliderFill.CLASSIC -> Unit
        SliderFill.SOLID -> drawCircle(c.from.copy(alpha = c.from.alpha * 0.6f), at, o)
        SliderFill.GRADIENT, SliderFill.LIQUID -> if (at > 0.5f)
            drawCircle(Brush.radialGradient(listOf(c.from, c.to), o, full), at, o, alpha = 0.85f)
        SliderFill.TUBE -> if (at > 0.5f)
            drawCircle(Brush.radialGradient(0f to shade(end, 0.5f), 0.6f to end, 1f to shade(end, -0.5f), center = o - Offset(at, at) * 0.3f, radius = at * 1.5f), at, o)
        SliderFill.SEGMENTS -> {
            val n = segments(steps)
            val w = full / n
            for (i in 0 until n) {
                val color = c.at(i / (n - 1f))
                drawCircle(color.copy(alpha = color.alpha * if (v * n > i + 0.02f) 0.9f else 0.13f), w * (i + 0.5f), o, style = Stroke(w * 0.66f))
            }
        }
        SliderFill.NEON -> if (at > 0.5f) {
            drawCircle(Brush.radialGradient(listOf(end.copy(alpha = 0f), end.copy(alpha = 0.4f)), o, at), at, o)
            for (w in floatArrayOf(14f, 8f)) drawCircle(end.copy(alpha = 0.18f), at, o, style = Stroke(w.dp.toPx()))
            drawCircle(shade(end, 0.55f), at, o, style = Stroke(2.5f.dp.toPx()))
        }
    }
    when (handle) {
        SliderHandle.NONE -> Unit
        SliderHandle.LINE -> if (fill != SliderFill.NEON && fill != SliderFill.SEGMENTS) drawCircle(shade(end, 0.4f), at, o, style = Stroke(3.dp.toPx()))
        SliderHandle.KNOB -> knob(o - Offset(0f, at.coerceAtMost(full * 0.86f)), min(full * 0.16f, 12.dp.toPx()), end)
    }
}

/** Position angle: clockwise from the top, as a gauge round the rim. */
private fun DrawScope.dial(fill: SliderFill, handle: SliderHandle, r: Rect, v: Float, c: SliderColors, steps: Int?) {
    val o = r.center
    val full = min(r.width, r.height) / 2
    val sweep = v * 360f
    val end = c.at(v)
    val band = full * 0.26f
    fun arc(brush: Brush, from: Float, by: Float, radius: Float, w: Float, alpha: Float = 1f, cap: StrokeCap = StrokeCap.Butt) =
        drawArc(brush, from - 90f, by, false, o - Offset(radius, radius), Size(2 * radius, 2 * radius), alpha, Stroke(w, cap = cap))
    fun solid(color: Color) = Brush.linearGradient(listOf(color, color))
    // A sweep gradient starts on the right: turned so that it starts at the top.
    fun swept(draw: () -> Unit) = rotate(-90f, o) { draw() }
    val around = Brush.sweepGradient(listOf(c.from, c.to), o)
    when (fill) {
        SliderFill.CLASSIC -> Unit
        SliderFill.SOLID -> drawArc(c.from.copy(alpha = c.from.alpha * 0.6f), -90f, sweep, true, o - Offset(full, full), Size(2 * full, 2 * full))
        SliderFill.GRADIENT, SliderFill.LIQUID -> swept { drawArc(around, 0f, sweep, true, o - Offset(full, full), Size(2 * full, 2 * full), alpha = 0.85f) }
        SliderFill.TUBE -> {
            val radius = full - band * 0.75f
            arc(solid(Color(0xD0080A0D)), 0f, 360f, radius, band)
            swept { drawArc(around, 0f, sweep, false, o - Offset(radius, radius), Size(2 * radius, 2 * radius), style = Stroke(band * 0.8f, cap = StrokeCap.Round)) }
            arc(solid(Color.White.copy(alpha = 0.4f)), 0f, sweep, radius + band * 0.17f, band * 0.14f, cap = StrokeCap.Round)
            arc(solid(Color.Black.copy(alpha = 0.3f)), 0f, sweep, radius - band * 0.28f, band * 0.18f)
        }
        SliderFill.SEGMENTS -> {
            val n = segments(steps) * if (steps == null) 2 else 1
            for (i in 0 until n) {
                val color = c.at(i / (n - 1f))
                arc(solid(color), (i + 0.15f) * 360f / n, 0.7f * 360f / n, full - band * 0.7f, band, if (v * n > i + 0.02f) 0.95f else 0.14f)
            }
        }
        SliderFill.NEON -> {
            val radius = full - 8.dp.toPx()
            for (w in floatArrayOf(14f, 8f)) arc(solid(end), 0f, sweep, radius, w.dp.toPx(), 0.18f, StrokeCap.Round)
            arc(solid(shade(end, 0.55f)), 0f, sweep, radius, 2.5f.dp.toPx(), cap = StrokeCap.Round)
        }
    }
    val a = (v * 2 * PI - PI / 2).toFloat()
    val dir = Offset(cos(a), sin(a))
    when (handle) {
        SliderHandle.NONE -> Unit
        SliderHandle.LINE -> when (fill) {
            SliderFill.NEON -> neonLine(o + dir * (full * 0.35f), o + dir * (full - 8.dp.toPx()), end)
            else -> drawLine(shade(end, 0.4f), o + dir * (full * 0.3f), o + dir * full, 3.dp.toPx(), StrokeCap.Round)
        }
        SliderHandle.KNOB -> knob(o + dir * (full - band * 0.75f), band * 0.55f, end)
    }
}

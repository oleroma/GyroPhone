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
 * Classic, and its [handle]. [steps]: its Snap steps, which Segments shows one block each. The wave
 * goes by the value, so a resting slider needs no frames.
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

/** Marks round a whole dial. */
private const val DIAL_TICKS = 60

private fun segments(steps: Int?) = steps?.takeIf { it in 2..MAX_SEGMENTS } ?: SEGMENTS

/** Light round a line at [a]..[b]: wide faint strokes under a narrow bright one. */
private fun DrawScope.neonLine(a: Offset, b: Offset, c: Color) {
    for (w in floatArrayOf(16f, 10f, 6f)) drawLine(c.copy(alpha = c.alpha * 0.16f), a, b, w.dp.toPx(), StrokeCap.Round)
    drawLine(shade(c, 0.55f), a, b, 2.5f.dp.toPx(), StrokeCap.Round)
}

/** The dark a track is cut into. */
private val DEEP = Color(0xE0080B0F)

/** A ring with a dot, over what is behind it. */
private fun DrawScope.knob(at: Offset, radius: Float, c: Color) {
    drawCircle(DEEP, radius, at)
    drawCircle(c, radius, at, style = Stroke(1.5f.dp.toPx()))
    drawCircle(c.copy(alpha = c.alpha * 0.35f), radius * 0.62f, at, style = Stroke(1.dp.toPx()))
    drawCircle(shade(c, 0.4f), radius * 0.2f, at)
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
        SliderFill.TRACK -> {
            val half = min(0.2f, 7.dp.toPx() / across)
            val end = min(0.06f, 6.dp.toPx() / long)
            val channel = part(end, 1 - end, 0.5f - half, 0.5f + half)
            drawRect(DEEP, channel.topLeft, channel.size)
            drawRect(c.from.copy(alpha = c.from.alpha * 0.4f), channel.topLeft, channel.size, style = Stroke(1.dp.toPx()))
            val body = part(end, end + (1 - 2 * end) * v, 0.5f - half * 0.55f, 0.5f + half * 0.55f)
            rect(body, whole)
        }
        SliderFill.GAUGE -> {
            val n = steps?.takeIf { it in 2..MAX_SEGMENTS }?.let { it * 2 } ?: (long / 5.dp.toPx()).toInt().coerceIn(10, 80) / 10 * 10
            rect(part(0f, v), Brush.linearGradient(listOf(c.from.copy(alpha = c.from.alpha * 0.05f), c.at(v).copy(alpha = 0.3f)), at(0f, 0.5f), at(v.coerceAtLeast(0.01f), 0.5f)))
            for (i in 1 until n) {
                val a = i / n.toFloat()
                val on = a <= v
                val reach = when { i * 2 == n -> 0.34f; i % 5 == 0 -> 0.24f; else -> 0.13f }
                val color = c.at(a).let { it.copy(alpha = it.alpha * if (on) 1f else 0.28f) }
                // From both sides, so the middle stays free for the label.
                drawLine(color, at(a, 0f), at(a, reach), 1.dp.toPx())
                drawLine(color, at(a, 1f), at(a, 1 - reach), 1.dp.toPx())
            }
        }
        SliderFill.WAVE -> {
            // Its phase goes by the value, so it runs as the finger moves and lies still with it.
            val p = Path()
            for (layer in 0 until WAVES) {
                p.reset()
                val points = (long * v / 3.dp.toPx()).toInt().coerceIn(2, WAVE_POINTS)
                for (i in 0..points) {
                    val a = v * i / points
                    // Quiet at both ends, widest between them.
                    val swing = 0.36f * sin(PI.toFloat() * i / points) * (1 - layer * 0.28f)
                    val s = 0.5f + swing * sin(a * long / 9.dp.toPx() + v * 18f * (1 + layer * 0.5f) + layer * 1.3f)
                    at(a, s).let { if (i == 0) p.moveTo(it.x, it.y) else p.lineTo(it.x, it.y) }
                }
                drawPath(p, whole, alpha = 1f - layer * 0.35f, style = Stroke((if (layer == 0) 1.75f else 1f).dp.toPx()))
            }
            drawLine(c.from.copy(alpha = c.from.alpha * 0.25f), at(v, 0.5f), at(1f, 0.5f), 1.dp.toPx())
        }
        SliderFill.SEGMENTS -> {
            val n = segments(steps)
            val gap = min(0.3f, 3.dp.toPx() / (long / n))
            for (i in 0 until n) {
                val p = part((i + gap / 2) / n, (i + 1 - gap / 2) / n, 0.08f, 0.92f)
                val on = v * n > i + 0.02f
                val color = c.at(i / (n - 1f))
                drawRoundRect(color.copy(alpha = color.alpha * if (on) 0.9f else 0.13f), p.topLeft, p.size, CornerRadius(1.dp.toPx()))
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
        SliderHandle.LINE -> if (fill != SliderFill.NEON && fill != SliderFill.SEGMENTS) drawLine(shade(end, 0.4f), at(v, 0f), at(v, 1f), 2.dp.toPx())
        SliderHandle.KNOB -> {
            val radius = min(across * 0.3f, 17.dp.toPx())
            val k = min(0.5f, radius * 1.15f / long)
            knob(at(v.coerceIn(k, 1 - k), 0.5f), radius, end)
        }
    }
}

private const val WAVES = 3
private const val WAVE_POINTS = 160

/** Position distance: out from the middle. */
private fun DrawScope.rings(fill: SliderFill, handle: SliderHandle, r: Rect, v: Float, c: SliderColors, steps: Int?) {
    val o = r.center
    val full = min(r.width, r.height) / 2
    val at = full * v
    val end = c.at(v)
    when (fill) {
        SliderFill.CLASSIC -> Unit
        SliderFill.SOLID -> drawCircle(c.from.copy(alpha = c.from.alpha * 0.6f), at, o)
        SliderFill.GRADIENT -> if (at > 0.5f)
            drawCircle(Brush.radialGradient(listOf(c.from, c.to), o, full), at, o, alpha = 0.85f)
        SliderFill.TRACK -> {
            drawCircle(DEEP, full, o)
            if (at > 0.5f) drawCircle(end.copy(alpha = end.alpha * 0.35f), at, o)
        }
        SliderFill.GAUGE, SliderFill.WAVE -> {
            if (at > 0.5f) drawCircle(Brush.radialGradient(listOf(end.copy(alpha = 0.02f), end.copy(alpha = 0.3f)), o, at), at, o)
            val n = (full / 6.dp.toPx()).toInt().coerceIn(4, 24)
            for (i in 1 until n) {
                val a = i / n.toFloat()
                // A wave's rings lean toward the value.
                val radius = full * if (fill == SliderFill.WAVE) a * a * (1 - v) + a * v else a
                drawCircle(c.at(a).copy(alpha = if (a <= v) 0.75f else 0.16f), radius, o, style = Stroke(1.dp.toPx()))
            }
        }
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
        SliderHandle.LINE -> if (fill != SliderFill.NEON && fill != SliderFill.SEGMENTS) drawCircle(shade(end, 0.4f), at, o, style = Stroke(2.dp.toPx()))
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
        SliderFill.GRADIENT -> swept { drawArc(around, 0f, sweep, true, o - Offset(full, full), Size(2 * full, 2 * full), alpha = 0.85f) }
        SliderFill.TRACK -> {
            val radius = full - 9.dp.toPx()
            arc(solid(DEEP), 0f, 360f, radius, 12.dp.toPx())
            for (side in -1..1 step 2) arc(solid(c.from), 0f, 360f, radius + side * 6.dp.toPx(), 1.dp.toPx(), 0.4f)
            swept { drawArc(around, 0f, sweep, false, o - Offset(radius, radius), Size(2 * radius, 2 * radius), style = Stroke(6.dp.toPx())) }
        }
        SliderFill.GAUGE, SliderFill.WAVE -> {
            val n = steps?.takeIf { it in 2..MAX_SEGMENTS } ?: DIAL_TICKS
            swept { drawArc(Brush.sweepGradient(listOf(c.from.copy(alpha = 0.03f), c.to.copy(alpha = 0.3f)), o), 0f, sweep, true, o - Offset(full, full), Size(2 * full, 2 * full)) }
            for (i in 0 until n) {
                val a = i / n.toFloat()
                val turn = (a * 2 * PI - PI / 2).toFloat()
                val dir = Offset(cos(turn), sin(turn))
                val swing = if (fill == SliderFill.WAVE) 0.5f + 0.5f * sin(a * 40f + v * 18f) else if (i % 5 == 0) 1f else 0.4f
                val color = c.at(a).let { it.copy(alpha = it.alpha * if (a <= v) 1f else 0.28f) }
                drawLine(color, o + dir * (full - 3.dp.toPx() - band * swing), o + dir * (full - 3.dp.toPx()), 1.25f.dp.toPx())
            }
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
            else -> drawLine(shade(end, 0.4f), o + dir * (full * 0.3f), o + dir * full, 2.dp.toPx())
        }
        SliderHandle.KNOB -> knob(o + dir * (full - band * 0.75f), band * 0.55f, end)
    }
}

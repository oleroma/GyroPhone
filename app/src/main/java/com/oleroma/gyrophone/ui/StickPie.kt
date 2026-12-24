package com.oleroma.gyrophone.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.oleroma.gyrophone.core.model.Direction
import com.oleroma.gyrophone.core.model.StickTuning
import com.oleroma.gyrophone.core.model.TriggerTuning
import com.oleroma.gyrophone.runtime.StickWatch
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A physical stick's tuning [t] as a round scope: the dead zone hatched in the middle, the band the
 * stick acts in, its outer edge, the Outer ring (dashed) and the direction pies' borders. A dot
 * follows the real stick ([right]: the right one) through [watch] while it is shown, or the finger
 * on the circle, with what that way presses. [only]: the direction whose card opened it, its pie
 * filled (null: all alike).
 */
@Composable
internal fun StickPiePicture(t: StickTuning, watch: StickWatch, right: Boolean, only: Direction?) {
    var touch by remember { mutableStateOf<Offset?>(null) }
    var stick by remember { mutableStateOf(Offset.Zero) }
    // The stick, read once a frame while shown: the readers feed the watch only meanwhile.
    DisposableEffect(watch) {
        watch.watch()
        onDispose { watch.stop() }
    }
    LaunchedEffect(watch, right) {
        while (true) {
            withFrameNanos { }
            val p = Offset(watch.x(right), watch.y(right))
            if (p != stick) stick = p
            delay(LIVE_LOOK_MS)
        }
    }
    val at = touch ?: stick.takeIf { hypot(it.x, it.y) > STICK_REST }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Canvas(
            Modifier
                .size(168.dp)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val r = size.width.coerceAtMost(size.height) / 2f * SCOPE
                        val c = Offset(size.width / 2f, size.height / 2f)
                        touch = (down.position - c) / r
                        do {
                            val e = awaitPointerEvent()
                            val p = e.changes.firstOrNull() ?: break
                            touch = (p.position - c) / r
                            p.consume()
                        } while (p.pressed)
                        touch = null
                    }
                },
        ) { stickScope(t, only, at) }
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(3.dp)) {
            ScopeValue("Dead zone", "%.0f%%".format(t.inner * 100))
            ScopeValue("Full from", "%.0f%%".format(t.outer * 100))
            ScopeValue("Outer ring", "%.0f%%".format(t.outerRing * 100))
            Text(
                if (at == null) "Push the stick or touch the circle to try a way." else wayText(t, at.x, at.y),
                Modifier.padding(top = 4.dp),
                style = MaterialTheme.typography.bodySmall,
                color = if (at != null) GpColor.accentText else GpColor.textDim,
                minLines = 2,
            )
        }
    }
}

/** A value of the picture beside it, by the name its slider has. */
@Composable
private fun ScopeValue(name: String, value: String) = Row(verticalAlignment = Alignment.CenterVertically) {
    GpTag(name, Modifier.width(96.dp))
    Text(value, style = GpText.value, color = GpColor.text)
}

private fun DrawScope.stickScope(t: StickTuning, only: Direction?, at: Offset?) {
    val r = size.minDimension / 2f * SCOPE
    val c = center
    val hair = Stroke(1.dp.toPx())
    val outer = r * t.outer
    val inner = r * t.inner
    val accent = GpColor.accent
    val line = GpColor.edge
    fun polar(deg: Float, len: Float) = Offset(cos(Math.toRadians(deg.toDouble())).toFloat(), sin(Math.toRadians(deg.toDouble())).toFloat()) * len
    drawCircle(GpColor.bg, r, c)
    // Where it acts, from the dead zone to the outer edge.
    val mid = (outer + inner) / 2f
    drawCircle(accent.copy(alpha = 0.07f), mid, c, style = Stroke(outer - inner))
    for (d in Direction.entries) {
        val w = pie(t, d)
        val from = d.deg - 90f - w / 2f
        if (only == d) drawArc(
            accent.copy(alpha = 0.22f), from, w, useCenter = false,
            topLeft = Offset(c.x - mid, c.y - mid), size = Size(2 * mid, 2 * mid), style = Stroke(outer - inner),
        )
        val border = if (only == null || only == d) accent.copy(alpha = 0.45f) else line.copy(alpha = 0.35f)
        for (a in listOf(from, from + w)) drawLine(border, c + polar(a, inner), c + polar(a, outer), hair.width)
    }
    // Ticks round the rim, longer on the four ways.
    for (i in 0 until TICKS) {
        val long = i % (TICKS / 4) == 0
        val a = i * 360f / TICKS
        drawLine(line.copy(alpha = if (long) 1f else 0.6f), c + polar(a, r + 2.dp.toPx()), c + polar(a, r + (if (long) 7 else 4).dp.toPx()), hair.width)
    }
    // Past the outer edge: all the way, whichever way.
    if (t.outer < 1f) drawCircle(line.copy(alpha = 0.22f), (r + outer) / 2f, c, style = Stroke(r - outer))
    drawCircle(line, r, c, style = hair)
    drawCircle(accent.copy(alpha = 0.8f), outer, c, style = hair)
    drawCircle(
        GpColor.text.copy(alpha = 0.7f), r * (t.inner + t.outerRing * (t.outer - t.inner)), c,
        style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))),
    )
    // The dead zone: hatched, nothing happens in it.
    if (inner > 0f) {
        drawCircle(GpColor.surface2, inner, c)
        val step = 4.dp.toPx()
        var x = -inner + step / 2
        while (x < inner) {
            val half = sqrt(inner * inner - x * x)
            // Lines across the circle, turned 45 degrees.
            fun turned(a: Float, b: Float) = Offset((a - b) * HALF_ROOT, (a + b) * HALF_ROOT)
            drawLine(line.copy(alpha = 0.55f), c + turned(x, -half), c + turned(x, half), hair.width)
            x += step
        }
        drawCircle(line, inner, c, style = hair)
    }
    if (at == null) return
    val len = at.getDistance()
    val p = c + (if (len > 1f) at / len else at) * r
    val acts = len > t.inner
    val dot = if (acts) accent else GpColor.textDim
    drawLine(dot.copy(alpha = 0.7f), c, p, 1.5.dp.toPx())
    drawCircle(dot.copy(alpha = 0.25f), 9.dp.toPx(), p)
    drawCircle(dot, 4.dp.toPx(), p)
}

/** The scope's circle in its box: the ticks stand round it. */
private const val SCOPE = 0.9f
private const val TICKS = 36
private const val HALF_ROOT = 0.70710677f

/**
 * A physical trigger's tuning [t] as a bar: where its Press and its Full pull start, filled as far
 * as the real trigger is pulled ([pull], looked at while it is shown).
 */
@Composable
internal fun TriggerBar(t: TriggerTuning, pull: () -> Float) {
    var now by remember { mutableFloatStateOf(0f) }
    val latest by rememberUpdatedState(pull)
    LaunchedEffect(Unit) {
        while (true) {
            withFrameNanos { }
            now = latest()
            delay(LIVE_LOOK_MS)
        }
    }
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
        Canvas(Modifier.fillMaxWidth().height(30.dp)) {
            val hair = 1.dp.toPx()
            val top = 7.dp.toPx()
            val h = size.height - 2 * top
            fun x(v: Float) = v.coerceIn(0f, 1f) * size.width
            drawRect(GpColor.bg, Offset(0f, top), Size(size.width, h))
            drawRect(GpColor.accent.copy(alpha = 0.10f), Offset(x(t.press), top), Size(x(t.full) - x(t.press), h))
            drawRect(GpColor.accent.copy(alpha = 0.22f), Offset(x(t.full), top), Size(size.width - x(t.full), h))
            val on = now > 0f && now >= t.press
            drawRect((if (on) GpColor.accent else GpColor.textDim).copy(alpha = 0.6f), Offset(0f, top), Size(x(now), h))
            drawRect(GpColor.edge, Offset(0f, top), Size(size.width, h), style = Stroke(hair))
            for (i in 1..9) drawLine(GpColor.edge.copy(alpha = 0.6f), Offset(x(i / 10f), top + h), Offset(x(i / 10f), top + h - 3.dp.toPx()), hair)
            for (v in listOf(t.press, t.full)) drawLine(GpColor.accent, Offset(x(v).coerceIn(hair, size.width - hair), 0f), Offset(x(v).coerceIn(hair, size.width - hair), size.height), 2 * hair)
        }
        Text(
            "Pulled %.0f%% · ".format(now * 100) + when {
                now <= 0f || now < t.press -> "nothing yet"
                now < t.full -> "Press"
                else -> "Press + Full pull"
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (now > 0f && now >= t.press) GpColor.accentText else GpColor.textDim,
        )
    }
}

/** A stick this close to the centre is resting: no dot. */
private const val STICK_REST = 0.02f

private fun pie(t: StickTuning, d: Direction): Float =
    (if (d.x) t.pieX else t.pieY).coerceIn(StickTuning.MIN_PIE, StickTuning.MAX_PIE)

/** What the stick at ([x], [y]) (y down, 1 = all the way) presses with tuning [t], as the engine judges it. */
internal fun wayText(t: StickTuning, x: Float, y: Float): String {
    val r = hypot(x, y)
    if (r <= t.inner) return "Deadzone: nothing"
    val travel = ((r - t.inner) / (t.outer - t.inner).coerceAtLeast(0.01f)).coerceIn(0f, 1f)
    val dirs = Direction.entries.filter { d ->
        // Along the direction, and within half its pie of it (MappingEngine.inPie).
        val along = when (d) { Direction.UP -> -y; Direction.DOWN -> y; Direction.LEFT -> -x; Direction.RIGHT -> x }
        val other = if (d.x) y else x
        along > 0f && Math.toDegrees(atan2(abs(other), along).toDouble()) <= pie(t, d) / 2.0
    }
    val ways = dirs.joinToString(" + ") { it.label }.ifEmpty { "No direction (gap)" }
    return ways + " · %.0f%%".format(travel * 100) + if (travel >= t.outerRing) " · Outer" else ""
}

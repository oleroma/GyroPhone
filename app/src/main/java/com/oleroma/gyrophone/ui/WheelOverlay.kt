package com.oleroma.gyrophone.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oleroma.gyrophone.core.engine.ActionWheel
import com.oleroma.gyrophone.core.engine.WheelGeometry
import com.oleroma.gyrophone.core.model.ButtonLook
import com.oleroma.gyrophone.core.model.Mapping
import com.oleroma.gyrophone.core.model.SlideMode
import com.oleroma.gyrophone.core.model.TouchControl
import com.oleroma.gyrophone.core.model.WheelSettings
import com.oleroma.gyrophone.core.model.wheelLabels
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/** What an action wheel shows: its slots' [labels] ([WheelSettings.shown]; "" = nothing mapped) in its button's [accent]. */
internal data class WheelMark(val id: String, val count: Int, val center: Boolean, val labels: List<String>, val accent: Color)

/** The colour [look]'s wheel or dial lights up in: the button's own when it has one. */
internal fun slideAccent(look: ButtonLook): Color = (look.pressColor ?: look.color)?.let(::argb) ?: DEFAULT_ACCENT

/** The marks of [controls]' wheels with the mappings in use ([inUse], by control). */
internal fun wheelMarks(controls: List<TouchControl>, inUse: (String) -> List<Mapping>, look: (String) -> ButtonLook): List<WheelMark> =
    controls.filter { it.slide == SlideMode.WHEEL }.map { c ->
        WheelMark(c.id, c.wheel.count, c.wheel.center, wheelLabels(c, inUse(c.id)), slideAccent(look(c.id)))
    }

/** Draws one wheel of radius [outer] px as [mark] says. Its shapes and texts are made once, not per frame. */
internal class WheelPainter(private val mark: WheelMark, val outer: Float, private val dp: Float, measurer: TextMeasurer) {
    private val inner = outer * INNER_SHARE
    private val width = WheelGeometry.FULL_TURN / mark.count
    private val hub = if (mark.center) inner - 9 * dp else inner * 0.36f

    /** The slot at the top, round (0, 0); the others are it turned. */
    private val segment = segmentPath(inner, outer, width, GAP_DP * dp, CUT_DP * dp)
    private val hairline = Stroke(1 * dp)
    private val litLine = Stroke(1.5f * dp)
    private val bracket = Stroke(2 * dp)
    private val texts: List<Pair<TextLayoutResult, TextLayoutResult>?> = mark.labels.mapIndexed { i, label ->
        val middle = i == mark.count
        val room = if (middle) hub * 1.5f else min(outer - inner - 3 * dp, chord(mark.count) - 8 * dp)
        if (label.isEmpty()) return@mapIndexed null
        // One size for both, the bold one's, so pointing at a slot does not resize its label.
        val large = text(measurer, label, room, LABEL_SP, lit = true)
        val fits = !large.hasVisualOverflow && !breaksWord(large, label)
        val size = if (fits) LABEL_SP else SMALL_LABEL_SP
        text(measurer, label, room, size, lit = false) to (if (fits) large else text(measurer, label, room, size, lit = true))
    }

    /** The room across a slot where its label is. */
    private fun chord(n: Int): Float = if (n == 2) outer else 2 * (inner + outer) / 2 * sin(Math.PI / n).toFloat()

    private fun text(m: TextMeasurer, s: String, room: Float, size: Float, lit: Boolean): TextLayoutResult = m.measure(
        s, TextStyle(if (lit) Color.White else LABEL, size.sp, if (lit) FontWeight.Bold else FontWeight.Medium, textAlign = TextAlign.Center, lineHeight = (size + 2).sp),
        overflow = TextOverflow.Ellipsis, maxLines = 2, constraints = Constraints(maxWidth = room.toInt().coerceAtLeast(1)),
    )

    /** A line ends inside a word. */
    private fun breaksWord(r: TextLayoutResult, s: String): Boolean =
        r.lineCount > 1 && r.getLineEnd(0).let { e -> e in 1 until s.length && s[e - 1] != ' ' && s[e] != ' ' }

    /**
     * The wheel round [at], [pointed] at a slot by a finger [finger] px from where it opened. [shown] 0..1: how far it is open.
     * [flash] 0..1: the slot [fired] as the finger let go, lit on while the rest fades.
     */
    fun draw(scope: DrawScope, at: Offset, pointed: Int, finger: Offset, shown: Float, fired: Int = ActionWheel.NONE, flash: Float = 0f) = with(scope) {
        val back = outer * 1.4f
        drawCircle(Brush.radialGradient(0f to BACKDROP.copy(alpha = 0.72f * shown), 0.68f to BACKDROP.copy(alpha = 0.5f * shown), 1f to Color.Transparent, center = at, radius = back), back, at)
        scale(0.88f + 0.12f * shown, at) {
            translate(at.x, at.y) {
                ticks(shown)
                for (i in 0 until mark.count) {
                    val lit = i == pointed
                    val a = if (i == fired) maxOf(shown, flash) else shown
                    if (a > 0f) slot(i, lit || i == fired, a)
                }
                hub(pointed, finger, shown, fired == WheelSettings.CENTER)
            }
        }
    }

    private fun DrawScope.slot(i: Int, lit: Boolean, a: Float) {
        val mapped = mark.labels[i].isNotEmpty()
        val turn = i * width
        val push = if (lit) 3 * dp else 0f
        rotate(turn, Offset.Zero) {
            translate(0f, -push) {
                if (lit) {
                    val c = mark.accent
                    drawPath(segment, PANEL.copy(alpha = 0.9f * a))
                    drawPath(segment, Brush.radialGradient(0.5f to c.copy(alpha = 0.16f * a), 1f to c.copy(alpha = (if (mapped) 0.62f else 0.28f) * a), center = Offset.Zero, radius = outer))
                    drawPath(segment, lerp(c, Color.White, 0.35f).copy(alpha = a), style = litLine)
                    val r = outer + 5 * dp
                    val half = width / 2 - 3f
                    drawArc(c.copy(alpha = a), -90f - half, 2 * half, false, Offset(-r, -r), Size(2 * r, 2 * r), style = bracket)
                } else {
                    drawPath(segment, PANEL.copy(alpha = (if (mapped) 0.8f else 0.5f) * a))
                    drawPath(segment, mark.accent.copy(alpha = (if (mapped) 0.42f else 0.16f) * a), style = hairline)
                }
            }
        }
        val rad = Math.toRadians(turn.toDouble())
        val r = (inner + outer) / 2 + push
        val c = Offset(r * sin(rad).toFloat(), -r * cos(rad).toFloat())
        val t = texts[i]
        if (t == null) drawLine(LABEL.copy(alpha = 0.35f * a), c - Offset(4 * dp, 0f), c + Offset(4 * dp, 0f), dp)
        else (if (lit) t.second else t.first).let { drawText(it, topLeft = c - Offset(it.size.width / 2f, it.size.height / 2f), alpha = a) }
    }

    /** A fine scale round the ring, longer where a slot ends. */
    private fun DrawScope.ticks(a: Float) {
        val per = when {
            mark.count <= 6 -> 12; mark.count <= 9 -> 8; else -> 6
        }
        val n = mark.count * per
        val r = outer + 9 * dp
        for (k in 0 until n) {
            val border = (k + per / 2) % per == 0
            val rad = 2 * Math.PI * k / n
            val dir = Offset(sin(rad).toFloat(), -cos(rad).toFloat())
            drawLine(mark.accent.copy(alpha = (if (border) 0.55f else 0.22f) * a), dir * r, dir * (r + (if (border) 6 else 3) * dp), dp)
        }
    }

    /** The middle: a small reticle with the way the finger slides, or the middle slot. */
    private fun DrawScope.hub(pointed: Int, finger: Offset, a: Float, fired: Boolean) {
        val c = mark.accent
        val here = pointed == WheelSettings.CENTER
        // The button under it does not show through.
        drawCircle(BACKDROP.copy(alpha = 0.82f * a), inner - 1 * dp, Offset.Zero)
        val far = hypot(finger.x, finger.y)
        if (far > 3 * dp) {
            // A pointer on the ring's inner edge, toward the finger.
            rotate(WheelGeometry.angle(finger.x, finger.y), Offset.Zero) {
                val r = inner - 4 * dp
                drawPath(Path().apply { moveTo(0f, -r); lineTo(-3.5f * dp, -r + 6 * dp); lineTo(3.5f * dp, -r + 6 * dp); close() }, c.copy(alpha = (if (here) 0.4f else 1f) * a))
            }
        }
        if (mark.center) {
            val lit = here || fired
            drawCircle(PANEL.copy(alpha = 0.85f * a), hub, Offset.Zero)
            if (lit) drawCircle(c.copy(alpha = 0.28f * a), hub, Offset.Zero)
            drawCircle(if (lit) lerp(c, Color.White, 0.35f).copy(alpha = a) else c.copy(alpha = 0.42f * a), hub, Offset.Zero, style = if (lit) litLine else hairline)
            val t = texts[mark.count]
            if (t == null) cross(3.5f * dp, LABEL.copy(alpha = 0.6f * a))
            else (if (lit) t.second else t.first).let { drawText(it, topLeft = Offset(-it.size.width / 2f, -it.size.height / 2f), alpha = a) }
            return
        }
        drawCircle(c.copy(alpha = (if (here) 0.8f else 0.35f) * a), hub, Offset.Zero, style = hairline)
        for (k in 0 until 4) rotate(90f * k, Offset.Zero) { drawLine(c.copy(alpha = 0.6f * a), Offset(0f, -hub - 2 * dp), Offset(0f, -hub - 7 * dp), dp) }
        // Letting go here cancels.
        cross(4 * dp, Color.White.copy(alpha = (if (here) 0.9f else 0.35f) * a))
    }

    private fun DrawScope.cross(r: Float, c: Color) {
        drawLine(c, Offset(-r, -r), Offset(r, r), 1.5f * dp, StrokeCap.Round)
        drawLine(c, Offset(-r, r), Offset(r, -r), 1.5f * dp, StrokeCap.Round)
    }

    companion object {
        const val INNER_SHARE = 0.48f
        private const val GAP_DP = 5f
        private const val CUT_DP = 6f
        private const val LABEL_SP = 11.5f
        private const val SMALL_LABEL_SP = 10f
        private val BACKDROP = Color(0xFF05080D)
        private val PANEL = Color(0xFF0C131C)
        private val LABEL = Color(0xFFC6D2E0)

        /** The slot at the top of a ring round (0, 0): [width] degrees less a gap of the same [gap] px all along, its outer corners cut by [cut] px. */
        fun segmentPath(inner: Float, outer: Float, width: Float, gap: Float, cut: Float): Path {
            /** Half the slot's degrees at radius [r]. */
            fun half(r: Float) = width / 2 - Math.toDegrees(asin((gap / 2 / r).toDouble())).toFloat()
            fun at(r: Float, degrees: Float) = Math.toRadians(degrees.toDouble()).let { Offset(r * sin(it).toFloat(), -r * cos(it).toFloat()) }
            fun ring(r: Float) = Rect(-r, -r, r, r)
            val out = half(outer) - Math.toDegrees((cut / outer).toDouble()).toFloat()
            val side = half(outer - cut)
            val into = half(inner)
            return Path().apply {
                at(inner, -into).let { moveTo(it.x, it.y) }
                at(outer - cut, -side).let { lineTo(it.x, it.y) }
                at(outer, -out).let { lineTo(it.x, it.y) }
                arcTo(ring(outer), -90f - out, 2 * out, false)
                at(outer - cut, side).let { lineTo(it.x, it.y) }
                at(inner, into).let { lineTo(it.x, it.y) }
                arcTo(ring(inner), -90f + into, -2 * into, false)
                close()
            }
        }
    }
}

/** One wheel on the pad as it was last read, and since when it is open or closing (frame ms). */
private class WheelView(val id: String) {
    var pointed = ActionWheel.NONE
    var fired = ActionWheel.NONE
    var at = Offset.Zero
    var finger = Offset.Zero
    var openedAt = -1L
    var closedAt = -1L
    private val now = FloatArray(5)

    /** Reads the wheel at frame time [ms]; true when it must be drawn (again). */
    fun read(ms: Long, engine: (String, FloatArray) -> Int): Boolean {
        val slot = engine(id, now)
        if (slot == ActionWheel.NONE) {
            if (openedAt < 0) return false
            if (closedAt < 0) {
                closedAt = ms; fired = now[4].toInt(); pointed = ActionWheel.NONE
            } else if (ms - closedAt > FLASH_MS) openedAt = -1L
            return true
        }
        val from = Offset(now[0], now[1])
        val to = Offset(now[2], now[3]) - from
        val moved = closedAt >= 0 || openedAt < 0 || slot != pointed || to != finger
        if (openedAt < 0 || closedAt >= 0) { openedAt = ms; closedAt = -1L; fired = ActionWheel.NONE }
        at = from; finger = to; pointed = slot
        return moved || ms - openedAt <= OPEN_MS + FRAME_MS
    }

    val busy: Boolean get() = openedAt >= 0

    fun shown(ms: Long): Float {
        if (closedAt >= 0) return (1f - (ms - closedAt) / CLOSE_MS).coerceIn(0f, 1f)
        val x = ((ms - openedAt + FRAME_MS) / OPEN_MS).coerceIn(0f, 1f)
        return 1f - (1f - x) * (1f - x) * (1f - x)
    }

    fun flash(ms: Long): Float = if (closedAt < 0) 0f else (1f - (ms - closedAt) / FLASH_MS).coerceIn(0f, 1f)

    private companion object {
        const val OPEN_MS = 110f
        const val CLOSE_MS = 90f
        const val FLASH_MS = 170f

        /** The first frame already shows some of it. */
        const val FRAME_MS = 16f
    }
}

/**
 * The open action wheels ([marks]) over the pad, in a layer of their own. Reads the engine ([read]:
 * [com.oleroma.gyrophone.core.engine.MappingEngine.wheelNow]) once a frame, only while a finger is on
 * a button ([touched]) or a wheel is closing, and only redraws: nothing else of the pad recomposes.
 */
@Composable
internal fun WheelOverlay(marks: List<WheelMark>, touched: () -> Boolean, read: (String, FloatArray) -> Int, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val density = LocalDensity.current.density
    val ids = marks.map { it.id }
    val views = remember(ids) { ids.map(::WheelView) }
    val frame = remember { mutableIntStateOf(0) }
    val time = remember { LongArray(1) }
    val readNow by rememberUpdatedState(read)
    val on = touched()
    LaunchedEffect(views, on) {
        while (on || views.any { it.busy }) withFrameMillis { ms ->
            time[0] = ms
            var changed = false
            for (v in views) if (v.read(ms, readNow)) changed = true
            if (changed) frame.intValue++
        }
    }
    val painters = remember(marks, density) { HashMap<Pair<String, Float>, WheelPainter>() }
    Canvas(modifier.graphicsLayer {}) {
        frame.intValue
        val outer = min(WHEEL_RADIUS_DP * density, size.minDimension * MAX_WHEEL_SHARE)
        for (i in views.indices) {
            val v = views[i]
            if (!v.busy) continue
            val p = painters.getOrPut(v.id to outer) { WheelPainter(marks[i], outer, density, measurer) }
            val r = outer + WHEEL_MARGIN_DP * density
            val at = Offset(WheelGeometry.drawnAt(v.at.x, r, size.width), WheelGeometry.drawnAt(v.at.y, r, size.height))
            p.draw(this, at, v.pointed, v.finger, v.shown(time[0]), v.fired, v.flash(time[0]))
        }
    }
}

/**
 * What a wheel or dial button wears inside its edge, over [LiveControl]: a wheel's slots as a thin
 * cut ring, a dial's steps as a fine scale with its marker, which follows the finger while
 * [pressed] ([read]: [com.oleroma.gyrophone.core.engine.MappingEngine.dialNow]).
 */
@Composable
internal fun SlideOrnament(control: TouchControl, accent: Color, pressed: () -> Boolean, read: (String) -> Float, modifier: Modifier = Modifier) {
    val readNow by rememberUpdatedState(read)
    var angle by remember(control.id) { mutableFloatStateOf(-1f) }
    if (control.slide == SlideMode.DIAL) {
        val on = pressed()
        LaunchedEffect(control.id, control.dial, on) {
            angle = readNow(control.id)
            while (on) withFrameMillis { angle = readNow(control.id) }
        }
    }
    Canvas(modifier) {
        when (control.slide) {
            SlideMode.OFF -> Unit
            SlideMode.WHEEL -> slotRing(control.wheel.count, control.wheel.center, accent)
            SlideMode.DIAL -> dialRing(control.dial.count, angle, accent)
        }
    }
}

/** A wheel button at rest: its slots as a thin cut ring. */
internal fun DrawScope.slotRing(count: Int, middle: Boolean, accent: Color) {
    val r = size.minDimension / 2 - RING_INSET_DP.dp.toPx()
    if (r <= 0f) return
    val width = WheelGeometry.FULL_TURN / count
    val gap = min(width / 3, Math.toDegrees((4.dp.toPx() / r).toDouble()).toFloat())
    val c = lerp(accent, Color.White, 0.25f).copy(alpha = 0.7f)
    for (i in 0 until count) {
        drawArc(c, i * width - 90f - (width - gap) / 2, width - gap, false, center - Offset(r, r), Size(2 * r, 2 * r), style = Stroke(1.5.dp.toPx()))
    }
    if (middle) drawCircle(c, 1.5.dp.toPx(), center + Offset(0f, r - 7.dp.toPx()))
}

/** A dial of [steps] standing at [at] ([com.oleroma.gyrophone.core.engine.MappingEngine.dialNow]): its scale, lit round the marker. */
internal fun DrawScope.dialRing(steps: Int, at: Float, accent: Color) {
    val turning = at >= 0f
    val angle = if (turning) at else -1f - at
    val r = size.minDimension / 2 - RING_INSET_DP.dp.toPx()
    val long = min(7.dp.toPx(), r * 0.2f)
    if (r <= long) return
    val width = WheelGeometry.FULL_TURN / steps
    // A coarse dial has finer marks between its steps, so it still reads as a scale.
    val per = if (steps >= 24) 1 else 36 / steps
    val n = steps * per
    val rest = if (turning) 0.5f else 0.38f
    for (k in 0 until n) {
        val step = k % per == 0
        val deg = k * width / per
        val near = (1f - abs(WheelGeometry.wrap(deg - angle)) / LIT_DEGREES).coerceIn(0f, 1f) * (if (turning) 1f else 0.45f)
        val rad = Math.toRadians(deg.toDouble())
        val dir = Offset(sin(rad).toFloat(), -cos(rad).toFloat())
        val len = if (step) long * (0.7f + 0.3f * near) else long * 0.35f
        drawLine(lerp(Color.White.copy(alpha = if (step) rest else rest * 0.5f), accent, near), center + dir * r, center + dir * (r - len), (1f + near * 0.6f).dp.toPx())
    }
    // The marker: a small caret inside the scale.
    rotate(angle, center) {
        val tip = r - long - 2.dp.toPx()
        val s = 4.dp.toPx()
        drawPath(Path().apply { moveTo(center.x, center.y - tip); lineTo(center.x - s * 0.75f, center.y - tip + s * 1.3f); lineTo(center.x + s * 0.75f, center.y - tip + s * 1.3f); close() },
            if (turning) accent else accent.copy(alpha = 0.75f))
        if (turning) drawArc(accent, -90f - 11f, 22f, false, center - Offset(r, r) - Offset(2.5.dp.toPx(), 2.5.dp.toPx()), Size(2 * r + 5.dp.toPx(), 2 * r + 5.dp.toPx()), style = Stroke(1.5.dp.toPx()))
    }
}

private val DEFAULT_ACCENT get() = GpColor.accent
private const val WHEEL_RADIUS_DP = 122f

/** The scale and bracket round a wheel's ring, kept on the pad too. */
private const val WHEEL_MARGIN_DP = 16f
private const val MAX_WHEEL_SHARE = 0.44f
private const val RING_INSET_DP = 5f
private const val LIT_DEGREES = 40f

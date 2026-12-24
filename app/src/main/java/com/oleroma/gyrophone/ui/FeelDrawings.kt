package com.oleroma.gyrophone.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import com.oleroma.gyrophone.core.model.GyroDisplay
import com.oleroma.gyrophone.core.model.GyroDisplayColor
import com.oleroma.gyrophone.core.model.GyroDisplayKind
import com.oleroma.gyrophone.core.model.Workspace
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * Small drawings beside the settings that are about a feel. Each redraws only when its value
 * changes; none moves by itself.
 */

/** Tap time [ms] on a time line: a press let go before it is a tap, one held past it a long press, a second one within it a double tap. */
@Composable
internal fun TapTimeline(ms: Int) = Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
    val span = max(MIN_TIMELINE_MS, Workspace.MAX_LONG_PRESS_MS).toFloat()
    val at = (ms / span).coerceIn(0.02f, 0.98f)
    Canvas(Modifier.fillMaxWidth().height(34.dp)) {
        val y = 8.dp.toPx()
        val h = 14.dp.toPx()
        val x = at * size.width
        drawRect(GpColor.accentFill, Offset(0f, y), Size(x, h))
        drawRect(GpColor.accent, Offset(0f, y), Size(x, h), style = Stroke(1.dp.toPx()))
        // Held on: hatched, as it goes on until the finger lifts.
        clipRect(x, y, size.width, y + h) {
            var hx = x - h
            while (hx < size.width) {
                drawLine(GpColor.edge, Offset(hx, y + h), Offset(hx + h, y), 1.dp.toPx())
                hx += 7.dp.toPx()
            }
        }
        drawLine(GpColor.accent, Offset(x, 0f), Offset(x, y + h + 5.dp.toPx()), 2.dp.toPx())
        var t = 0
        while (t <= span) {
            val tx = t / span * size.width
            drawLine(GpColor.edge, Offset(tx, y + h + 3.dp.toPx()), Offset(tx, y + h + (if (t % 500 == 0) 9 else 6).dp.toPx()), 1.dp.toPx())
            t += 100
        }
    }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        GpTag("Tap · double tap gap", color = GpColor.accentText)
        GpTag("Long press")
    }
}

private const val MIN_TIMELINE_MS = 500

/** A finger position's value (up) by where the finger is (across): flat to [start], full from [end], in steps of [snap] (0 = smooth). */
@Composable
internal fun TravelPicture(start: Float, end: Float, snap: Float) = Canvas(Modifier.fillMaxWidth().height(64.dp).padding(vertical = 4.dp)) {
    val steps = if (snap > 0f) (1f / snap).roundToInt().coerceAtLeast(1) else 0
    val p = Path()
    val n = 160
    for (i in 0..n) {
        val at = i / n.toFloat()
        var v = if (end <= start) (if (at >= end) 1f else 0f) else ((at - start) / (end - start)).coerceIn(0f, 1f)
        if (steps > 0) v = (v * steps).roundToInt() / steps.toFloat()
        val o = Offset(at * size.width, size.height * (1f - v))
        if (i == 0) p.moveTo(o.x, o.y) else p.lineTo(o.x, o.y)
    }
    for (x in listOf(start, end)) drawLine(GpColor.edge, Offset(x * size.width, 0f), Offset(x * size.width, size.height), 1.dp.toPx())
    drawLine(GpColor.hairline, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
    val under = Path().apply { addPath(p); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
    drawPath(under, GpColor.accent, alpha = 0.12f)
    drawPath(p, GpColor.accent, style = Stroke(2.dp.toPx()))
}

/** A click as a burst: as tall as it is strong and as wide as it is long (both 0..1). */
@Composable
internal fun TickPicture(strength: Float, length: Float) = Canvas(Modifier.fillMaxWidth().height(40.dp).padding(vertical = 4.dp)) {
    val mid = size.height / 2
    drawLine(GpColor.edge, Offset(0f, mid), Offset(size.width, mid), 1.dp.toPx())
    val step = 5.dp.toPx()
    val bars = (size.width * length.coerceIn(0f, 1f) / step).toInt().coerceAtLeast(1)
    for (i in 0 until bars) {
        val x = step / 2 + i * step
        // Every other bar shorter, as the motor swings.
        val h = mid * strength.coerceIn(0.03f, 1f) * (if (i % 2 == 0) 1f else 0.6f)
        drawLine(GpColor.accent, Offset(x, mid - h), Offset(x, mid + h), 2.dp.toPx())
    }
}

/** A still sketch of display [d] in its colours, so a colour shows where it goes. [accent]: the app's. */
@Composable
internal fun DisplaySample(d: GyroDisplay, accent: Long) = Canvas(Modifier.fillMaxWidth().padding(vertical = 6.dp).height(116.dp).gpPanel()) {
    sketch(d, { c -> Color(d.color(c, accent).toInt()) }, 46.dp.toPx())
}

private fun DrawScope.sketch(d: GyroDisplay, col: (GyroDisplayColor) -> Color, r: Float) {
    val c = center
    val line = Stroke(1.5f.dp.toPx())
    val box = Size(2 * r, 2 * r)
    val corner = c - Offset(r, r)
    fun way(deg: Float) = Offset(cos(deg * PI / 180).toFloat(), sin(deg * PI / 180).toFloat())
    fun arrow(color: Color, deg: Float, len: Float) = drawLine(color, c, c + way(deg) * len, 2.dp.toPx())
    /** The sphere's lines: rings seen from the side. */
    fun globe(color: Color) {
        drawCircle(color, r, c, style = line)
        for (k in listOf(0.35f, 0.75f)) {
            drawOval(color, c - Offset(r * k, r), Size(2 * r * k, 2 * r), style = line)
            drawOval(color, c - Offset(r, r * k * 0.5f), Size(2 * r, r * k), style = line)
        }
    }
    when (d.kind) {
        GyroDisplayKind.PHONE -> rotate(18f, c) {
            val s = Size(r * 0.95f, r * 1.8f)
            val at = c - Offset(s.width / 2, s.height / 2)
            drawRect(col(GyroDisplayColor.PHONE_SIDE), at + Offset(5.dp.toPx(), 5.dp.toPx()), s)
            drawRect(col(GyroDisplayColor.PHONE_FRONT), at, s)
            drawRect(col(GyroDisplayColor.PHONE_EDGE), at, s, style = line)
            if (d.axes) {
                arrow(col(GyroDisplayColor.PHONE_X), 0f, r * 0.9f)
                arrow(col(GyroDisplayColor.PHONE_Y), -90f, r)
                arrow(col(GyroDisplayColor.PHONE_Z), 135f, r * 0.6f)
            }
        }
        GyroDisplayKind.RATCHET_RING -> for ((i, k) in listOf(GyroDisplayColor.RING_YAW, GyroDisplayColor.RING_PITCH, GyroDisplayColor.RING_ROLL).withIndex())
            drawArc(col(k), -90f + i * 120f + 8f, 104f, false, corner, box, style = Stroke(6.dp.toPx()))
        GyroDisplayKind.GRAPH -> {
            val w = r * 5
            val at = Offset(c.x - w / 2, c.y - r)
            drawRect(col(GyroDisplayColor.GRAPH_BACK), at, Size(w, 2 * r))
            drawRect(col(GyroDisplayColor.GRAPH_HELD), at + Offset(w * 0.55f, 0f), Size(w * 0.2f, 2 * r))
            for ((i, k) in listOf(GyroDisplayColor.GRAPH_YAW, GyroDisplayColor.GRAPH_PITCH, GyroDisplayColor.GRAPH_ROLL).withIndex()) {
                val p = Path()
                for (x in 0..60) {
                    val y = sin(x / 60f * (5f + 2 * i) + i * 2f) * (0.75f - 0.2f * i)
                    if (x == 0) p.moveTo(at.x, c.y - y * r) else p.lineTo(at.x + w * x / 60f, c.y - y * r)
                }
                drawPath(p, col(k), style = line)
            }
        }
        GyroDisplayKind.HORIZON -> {
            val round = Path().apply { addOval(Rect(corner, box)) }
            drawContext.canvas.save()
            drawContext.canvas.clipPath(round)
            rotate(-14f, c) {
                drawRect(col(GyroDisplayColor.HORIZON_SKY), c - Offset(2 * r, 2 * r), Size(4 * r, 2 * r))
                drawRect(col(GyroDisplayColor.HORIZON_GROUND), c - Offset(2 * r, 0f), Size(4 * r, 2 * r))
                drawLine(col(GyroDisplayColor.HORIZON_LINE), c - Offset(2 * r, 0f), c + Offset(2 * r, 0f), 2.dp.toPx())
                for (k in listOf(-0.55f, -0.28f, 0.28f, 0.55f)) drawLine(col(GyroDisplayColor.HORIZON_LADDER), c + Offset(-r * 0.3f, r * k), c + Offset(r * 0.3f, r * k), 1.5f.dp.toPx())
            }
            drawContext.canvas.restore()
            drawCircle(col(GyroDisplayColor.HORIZON_RIM), r, c, style = line)
            for (s in listOf(-1f, 1f)) drawLine(col(GyroDisplayColor.HORIZON_AIRCRAFT), c + Offset(s * r * 0.2f, 0f), c + Offset(s * r * 0.6f, 0f), 3.dp.toPx())
        }
        GyroDisplayKind.DISK -> {
            drawCircle(col(GyroDisplayColor.DISK_FACE), r, c)
            drawCircle(col(GyroDisplayColor.DISK_RIM), r, c, style = line)
            for (i in 0 until 12) drawLine(col(if (i == 0) GyroDisplayColor.DISK_NORTH else GyroDisplayColor.DISK_MARKS), c + way(i * 30f - 90f) * r, c + way(i * 30f - 90f) * (r * 0.86f), 2.dp.toPx())
            if (d.crosshair) for (a in listOf(0f, 90f)) drawLine(col(GyroDisplayColor.DISK_CROSS), c - way(a) * (r * 0.8f), c + way(a) * (r * 0.8f), 1.dp.toPx())
            drawCircle(col(GyroDisplayColor.DISK_DOT), 5.dp.toPx(), c + Offset(r * 0.3f, -r * 0.22f))
        }
        GyroDisplayKind.BALL -> {
            if (d.fillFaces) drawCircle(col(GyroDisplayColor.BALL_BODY), r, c)
            globe(col(GyroDisplayColor.BALL_LINES))
            if (d.equator) drawOval(col(GyroDisplayColor.BALL_EQUATOR), c - Offset(r, r * 0.15f), Size(2 * r, r * 0.3f), style = Stroke(2.dp.toPx()))
            if (d.screenMark) drawCircle(col(GyroDisplayColor.BALL_MARK), 5.dp.toPx(), c + Offset(r * 0.2f, r * 0.1f))
            if (d.topMark) drawCircle(col(GyroDisplayColor.BALL_POLE), 4.dp.toPx(), c - Offset(0f, r))
        }
        GyroDisplayKind.LASER -> {
            drawCircle(col(GyroDisplayColor.LASER_SPHERE), r, c)
            if (d.laserGrid) globe(col(GyroDisplayColor.LASER_GRID))
            if (d.laserAxes) {
                arrow(col(GyroDisplayColor.LASER_X), 15f, r * 0.7f)
                arrow(col(GyroDisplayColor.LASER_Y), -90f, r * 0.7f)
                arrow(col(GyroDisplayColor.LASER_Z), 145f, r * 0.7f)
            }
            arrow(col(GyroDisplayColor.LASER_BEAM), -35f, r * 0.9f)
            drawCircle(col(GyroDisplayColor.LASER_DOT), 4.dp.toPx(), c + way(-35f) * (r * 0.9f))
        }
    }
}

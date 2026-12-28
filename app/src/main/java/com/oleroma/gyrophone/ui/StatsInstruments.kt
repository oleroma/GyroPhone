package com.oleroma.gyrophone.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.oleroma.gyrophone.core.engine.LogHist
import kotlin.math.ln
import kotlin.math.roundToInt

/** The speed scale's end, °/s; it starts at 1 and is logarithmic. */
private const val TOP_SPEED = 2000.0

/** Where [dps] lies on the speed scale, 0..1. */
private fun speedAt(dps: Double): Float = (ln(dps.coerceIn(1.0, TOP_SPEED)) / ln(TOP_SPEED)).toFloat()

/** One kind of moment of the Turning speed instrument, drawn in [color]. */
internal class SpeedLine(val name: String, val hist: LogHist, val color: Color)

/** The three lines, told apart by brightness: the accent is what the page is about. */
internal fun speedLines(aiming: LogHist, moving: LogHist, firing: LogHist) = listOf(
    SpeedLine("Aiming", aiming, GpColor.accent), SpeedLine("Moving", moving, GpColor.edge), SpeedLine("Firing", firing, GpColor.warn),
)

/**
 * How fast you turn: a line per kind with its typical speed (a mark) up to the 1-in-10 one (the bar's
 * end) on one log scale, over the share of the time at each speed. Without data it is the empty instrument.
 */
@Composable
internal fun SpeedInstrument(lines: List<SpeedLine>) = Column {
    val total = lines.sumOf { it.hist.total }
    for (l in lines) {
        val mid = l.hist.quantile(0.5)
        val high = l.hist.quantile(0.9)
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            GpTick(l.color)
            Text(l.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = GpColor.text)
            Text(if (mid == null || high == null) "–" else "${mid.roundToInt()} to ${high.roundToInt()}°/s", style = GpText.value, color = GpColor.text)
            Text(if (total > 0) "${(100 * l.hist.total / total).roundToInt()}%".padStart(4) else "   –", style = GpText.value, color = GpColor.textDim)
        }
        Canvas(Modifier.fillMaxWidth().height(12.dp)) {
            val y = size.height / 2
            drawLine(GpColor.hairline, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
            if (mid == null || high == null) return@Canvas
            val a = speedAt(mid) * size.width
            val b = speedAt(high) * size.width
            drawRect(l.color.copy(alpha = 0.3f), Offset(a, y - 2.dp.toPx()), Size(b - a, 4.dp.toPx()))
            drawLine(l.color, Offset(a, 0f), Offset(a, size.height), 2.dp.toPx())
            drawLine(l.color, Offset(b, y - 4.dp.toPx()), Offset(b, y + 4.dp.toPx()), 1.dp.toPx())
        }
    }
    Canvas(Modifier.fillMaxWidth().padding(top = 8.dp).height(84.dp)) {
        speedScale()
        val top = lines.maxOf { l -> l.hist.total.let { t -> if (t > 0) l.hist.counts.max() / t else 0.0 } }
        if (top <= 0.0) return@Canvas
        val base = size.height - 8.dp.toPx()
        for (l in lines) {
            val t = l.hist.total
            if (t <= 0) continue
            val n = l.hist.counts.size
            val path = Path()
            for (i in 0 until n) {
                val x = size.width * (i + 0.5f) / n
                val y = (base * (1 - 0.94 * l.hist.counts[i] / t / top)).toFloat()
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, l.color, style = Stroke(1.5f.dp.toPx()))
        }
    }
    Row(Modifier.fillMaxWidth()) {
        for ((label, span) in listOf("1" to 10.0, "10" to 10.0, "100" to 10.0)) GpTag(label, Modifier.weight(ln(span).toFloat()))
        GpTag("1000 °/s")
    }
}

/** The log scale under the speed graph: a hairline up at each power of ten, small ticks between. */
private fun DrawScope.speedScale() {
    val base = size.height - 8.dp.toPx()
    val w = 1.dp.toPx()
    drawLine(GpColor.edge, Offset(0f, base), Offset(size.width, base), w)
    var decade = 1.0
    while (decade < TOP_SPEED) {
        for (k in 1..9) {
            val v = decade * k
            if (v > TOP_SPEED) break
            val x = speedAt(v) * size.width
            if (k == 1) drawLine(GpColor.hairline, Offset(x, 0f), Offset(x, base), w)
            drawLine(if (k == 1) GpColor.edge else GpColor.hairline, Offset(x, base), Offset(x, base + (if (k == 1) 7 else 4).dp.toPx()), w)
        }
        decade *= 10
    }
}

/** A thin bar [share] (0..1) long, on ticks of tenths: how much an input shakes against the worst one. */
@Composable
internal fun ShareBar(share: Float, modifier: Modifier = Modifier) = Canvas(modifier.fillMaxWidth().height(8.dp)) {
    val base = size.height - 1f
    drawLine(GpColor.hairline, Offset(0f, base), Offset(size.width, base), 1.dp.toPx())
    for (i in 0..10) (size.width * i / 10).coerceIn(0.5f, size.width - 0.5f).let { drawLine(GpColor.hairline, Offset(it, base - 3.dp.toPx()), Offset(it, base), 1.dp.toPx()) }
    drawRect(GpColor.accent, Offset(0f, base - 2.dp.toPx()), Size(size.width * share.coerceIn(0f, 1f), 2.dp.toPx()))
}

/** The page before there is anything to show: what to do, the step you are at lit, and the empty instrument it will fill. */
@Composable
internal fun StatsEmpty(collecting: Boolean, workspace: String) = GpPanel(spacing = 10.dp) {
    GpHeading("Nothing measured yet")
    EmptyStep(1, "Turn Collect on", "The switch above.", done = collecting, now = !collecting)
    EmptyStep(2, "Play with the gyro on", "In $workspace. Only time with the gyro moving something counts, so hold your ratchet if you use one.", done = false, now = collecting)
    EmptyStep(3, "Come back here", "After a minute you see how fast you turn; after 10 presses, how much each button shakes your aim.", done = false, now = false)
    SpeedInstrument(LogHist.speed().let { speedLines(it, it, it) })
}

@Composable
private fun EmptyStep(n: Int, title: String, note: String, done: Boolean, now: Boolean) = Row(
    Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
) {
    val color = if (now || done) GpColor.accent else GpColor.edge
    androidx.compose.foundation.layout.Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(28.dp)) {
            val edge = GpShape.button.createOutline(size, layoutDirection, this)
            val path = (edge as? androidx.compose.ui.graphics.Outline.Generic)?.path ?: return@Canvas
            if (now) drawPath(path, GpColor.accentFill)
            drawPath(path, color, style = Stroke(1.dp.toPx()))
        }
        Text(if (done) "✓" else "$n", style = GpText.value, color = if (now) GpColor.accentText else color)
    }
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.bodyMedium, color = if (now) GpColor.accentText else GpColor.text)
        Text(note, style = MaterialTheme.typography.bodySmall, color = GpColor.textDim)
    }
}

package com.oleroma.gyrophone.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oleroma.gyrophone.link.LinkStats
import com.oleroma.gyrophone.link.TransportKind
import kotlin.math.ceil

/** Seconds of delay the readout's history line keeps. */
internal const val LINK_HISTORY = 60
/** The delay scale's end: a link that is over it is slow, however much. */
private const val SCALE_MS = 20
private const val SCALE_LONG_TICK_MS = 5

/** The link's stats now, and the delay of each of the last [LINK_HISTORY] seconds the page was open, oldest first (null: none known). */
internal class LinkReading(val stats: LinkStats, val delays: List<Float?>) {
    /** With one more second. */
    fun next(s: LinkStats) = LinkReading(s, (delays + delayOf(s)).takeLast(LINK_HISTORY))

    companion object {
        fun first(s: LinkStats) = LinkReading(s, listOf(delayOf(s)))
        /** One way as the PC measured it, else the round trip. */
        fun delayOf(s: LinkStats): Float? = s.latP50Ms ?: s.rttMs
    }
}

/** How the packets go, in a word or two. */
private fun wayOf(transport: TransportKind, s: LinkStats): String = when {
    transport == TransportKind.BLUETOOTH -> "Bluetooth"
    s.hotspot -> "Phone hotspot"
    s.ethernet -> "Ethernet"
    s.usbDirect -> "USB cable"
    s.usb -> "USB tethering"
    else -> "Wi-Fi"
}

private fun ms(v: Float) = if (v < 10) "%.1f".format(v) else "%.0f".format(v)

/** The link while a PC is connected: its name and way, the delay on a scale with its last minute, and loss and rates. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LinkReadout(name: String, detail: String, transport: TransportKind, reading: LinkReading) {
    val s = reading.stats
    val delay = LinkReading.delayOf(s)
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GpTick(height = 34.dp)
            Column(Modifier.weight(1f)) {
                GpTag("Connected · " + wayOf(transport, s), color = GpColor.accent)
                Text(name, style = MaterialTheme.typography.titleMedium, color = GpColor.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (delay != null) Column(horizontalAlignment = Alignment.End) {
                GpTag(if (s.latP50Ms != null) "Delay" else "Round trip")
                Text(ms(delay) + " ms", color = GpColor.accentText, fontFamily = GP_MONO, fontSize = 24.sp, lineHeight = 28.sp, maxLines = 1)
            }
        }
        if (delay != null) {
            DelayScale(delay, s.latP99Ms.takeIf { s.latP50Ms != null })
            DelayHistory(reading.delays)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (s.latP50Ms != null) {
                s.latP99Ms?.let { Cell("Slowest 1%", ms(it) + " ms") }
                s.rttMs?.let { Cell("Round trip", ms(it) + " ms") }
            }
            s.lossPercent?.let { Cell("Lost", "%.1f %%".format(it), if (it >= 1f) GpColor.warn else GpColor.text) }
            Cell("Sent", "${s.sentPerSecond}/s")
            s.hostRxPerSecond?.let { Cell("PC got", "$it/s") }
            if (s.failedPerSecond > 0) Cell("Refused", "${s.failedPerSecond}/s", GpColor.warn)
        }
        if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodySmall, color = GpColor.textDim)
    }
}

@Composable
private fun Cell(name: String, value: String, color: Color = GpColor.text) = Column {
    GpTag(name)
    Text(value, color = color, style = GpText.value, maxLines = 1)
}

/** 0 to [SCALE_MS] ms in ticks: a pointer at the usual delay [p50], a band on to the slowest 1% [p99]. */
@Composable
private fun DelayScale(p50: Float, p99: Float?) = Column {
    Canvas(Modifier.fillMaxWidth().height(20.dp)) {
        fun x(ms: Float) = size.width * (ms / SCALE_MS).coerceIn(0f, 1f)
        val base = size.height - 1.dp.toPx()
        if (p99 != null && p99 > p50) drawRect(GpColor.accent.copy(alpha = 0.18f), Offset(x(p50), 6.dp.toPx()), Size(x(p99) - x(p50), base - 6.dp.toPx()))
        for (i in 0..SCALE_MS) {
            val long = i % SCALE_LONG_TICK_MS == 0
            val at = x(i.toFloat()).coerceIn(0.5f, size.width - 0.5f)
            drawLine(if (long) GpColor.edge else GpColor.hairline, Offset(at, base - (if (long) 9 else 5).dp.toPx()), Offset(at, base), 1.dp.toPx())
        }
        drawLine(GpColor.edge, Offset(0f, base), Offset(size.width, base), 1.dp.toPx())
        val at = x(p50).coerceIn(1.dp.toPx(), size.width - 1.dp.toPx())
        drawLine(GpColor.accent, Offset(at, 5.dp.toPx()), Offset(at, base), 2.dp.toPx())
        val r = 4.dp.toPx()
        drawPath(Path().apply { moveTo(at - r, 0f); lineTo(at + r, 0f); lineTo(at, r * 1.4f); close() }, GpColor.accent)
    }
    Row(Modifier.fillMaxWidth()) {
        GpTag("0", Modifier.weight(1f))
        GpTag("$SCALE_MS ms")
    }
}

/** The delay of the last minute, newest on the right, its top the worst of it (at least 5 ms). */
@Composable
private fun DelayHistory(delays: List<Float?>) {
    val top = ceil(maxOf(5f, delays.maxOf { it ?: 0f }))
    Column {
        Canvas(Modifier.fillMaxWidth().height(36.dp)) {
            val step = size.width / (LINK_HISTORY - 1)
            val base = size.height - 1f
            for (sec in 0 until LINK_HISTORY step 10) drawLine(GpColor.hairline, Offset(size.width - sec * step, 0f), Offset(size.width - sec * step, base), 1.dp.toPx())
            drawLine(GpColor.hairline, Offset(0f, base), Offset(size.width, base), 1.dp.toPx())
            history(delays, step, top)
        }
        Row(Modifier.fillMaxWidth()) {
            GpTag("Last minute", Modifier.weight(1f))
            GpTag("Top ${top.toInt()} ms")
        }
    }
}

private fun DrawScope.history(delays: List<Float?>, step: Float, top: Float) {
    val path = Path()
    var open = false
    var last: Offset? = null
    delays.forEachIndexed { i, d ->
        if (d == null) { open = false; return@forEachIndexed }
        val p = Offset(size.width - (delays.lastIndex - i) * step, (size.height - 1f) * (1f - (d / top).coerceIn(0f, 1f) * 0.92f))
        if (open) path.lineTo(p.x, p.y) else path.moveTo(p.x, p.y)
        open = true
        last = p
    }
    drawPath(path, GpColor.accent, style = Stroke(1.25f.dp.toPx()))
    last?.let { drawCircle(GpColor.accent, 2.dp.toPx(), it.copy(x = it.x - 2.dp.toPx())) }
}

/** What the link does while no PC is connected ([status]) and the one thing to do next, with its button if the app can do it. */
internal class LinkStep(val status: String, val next: String, val problem: Boolean = false, val action: String? = null, val onAction: () -> Unit = {})

/** [step], with [action] as the page's one lit button. */
@Composable
internal fun NextStep(step: LinkStep) = Row(
    Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
) {
    GpTick(if (step.problem) GpColor.warn else GpColor.edge, height = 44.dp)
    Column(Modifier.weight(1f)) {
        GpTag(step.status, color = if (step.problem) GpColor.warn else GpColor.textDim)
        Text(step.next, style = MaterialTheme.typography.bodyLarge, color = GpColor.text)
    }
    if (step.action != null) Button(onClick = step.onAction) { Text(step.action) }
}

package com.oleroma.gyrophone.ui

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oleroma.gyrophone.core.engine.MappingEngine
import com.oleroma.gyrophone.core.model.ButtonLook
import com.oleroma.gyrophone.core.model.Describe
import com.oleroma.gyrophone.core.model.FingerAxis
import com.oleroma.gyrophone.core.model.GameSens
import com.oleroma.gyrophone.core.model.InputSource
import com.oleroma.gyrophone.core.model.Mapping
import com.oleroma.gyrophone.core.model.MappingProfiles
import com.oleroma.gyrophone.core.model.OutputTarget
import com.oleroma.gyrophone.core.model.SliderFill
import com.oleroma.gyrophone.core.model.SliderHandle
import com.oleroma.gyrophone.core.model.TouchShape
import com.oleroma.gyrophone.core.model.isTouchpad
import com.oleroma.gyrophone.core.model.nothing
import com.oleroma.gyrophone.core.model.slides
import com.oleroma.gyrophone.core.model.valueTarget
import com.oleroma.gyrophone.core.net.OverlayBar
import com.oleroma.gyrophone.core.net.OverlayFrames
import com.oleroma.gyrophone.core.net.OverlayLine
import com.oleroma.gyrophone.core.net.OverlayMark
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * A button (or, [id] "", the workspace touchpad) with a frame ([ValueBars]): its rectangle in px
 * (left, top, right, bottom), [round] or not, and whether any chip on it is a Toggle value chip
 * ([set]: the sliders icon).
 */
data class ValueMark(
    val id: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val round: Boolean,
    val set: Boolean,
    /** It has a button frame (the touchpad has none): the bars stay inside it. */
    val framed: Boolean = true,
    /** Each Position axis's Snap steps ([com.oleroma.gyrophone.core.model.FingerAxisSettings.steps]); none = smooth. */
    val steps: Map<FingerAxis, Int> = emptyMap(),
    /** Every line its frame could show ([frameLines]): whether they fit decides inside or outside, once. */
    val possible: List<String> = emptyList(),
    val shape: TouchShape = if (round) TouchShape.CIRCLE else TouchShape.SQUARE,
    val turn: Int = 0,
    /** How its sliders look, every level resolved. */
    val look: ButtonLook = ButtonLook.BUILT_IN,
)

/**
 * Each button's frame on the pad, read from the engine once for both layers ([ValueFramesBehind]
 * and [ValueBarsOverlay]). With [frames] (Show mappings on buttons) it lists the button's mappings
 * active now, one line each ("LMB"; one fired by a tap or long press stays a moment), and every
 * Toggle it has, on or off ("Crouch on", green; "Crouch off", grey). With [bars] (Show sliders on
 * buttons) the value chips' lines follow ("62 · RT 62 %": where the value is in its range (0..100)
 * and what it sends; chips sending the same share a line, RWS named when the game is set), and
 * the Position bars show. Whether the frame sits in the middle of its button, in place of its
 * label, or outside it by its top-right corner ([framePlace], behind the buttons) is decided once,
 * from every line the button could show ([ValueMark.possible]): stacked, else on one row, when
 * that fits inside. A Held value chip shows only while it is driven. It reads the engine every
 * frame while [active] (a finger is down, or a gesture may still fire), else a few times a second,
 * and redraws only when something changed.
 */
class ValueBars internal constructor(val marks: List<ValueMark>, val bars: Boolean, val frames: Boolean) {
    internal var frame by mutableLongStateOf(0L)
    internal val chips = ArrayList<Mapping>()
    internal val values = FloatArray(2 * MAX_SHOWN)

    /** Each of [chips]: a held button sets its sensitivity itself now, so it is grayed. */
    internal val overridden = BooleanArray(MAX_SHOWN)
    internal val labels = arrayOfNulls<AnnotatedString>(marks.size)
    internal val laid = arrayOfNulls<TextLayoutResult>(marks.size)

    /** Each mark's lines as text and colour, for the PC's phone overlay ([toOverlay]). */
    internal val plain = arrayOfNulls<List<OverlayLine>>(marks.size)

    /** Each mark's frame sits in its middle, else outside. */
    internal val inside = BooleanArray(marks.size)

    /** Inside, its lines go on one row (stacked they don't fit). */
    internal val row = BooleanArray(marks.size)

    /** The buttons whose frame shows in their middle now: they hide their label meanwhile. */
    var centered by mutableStateOf(emptySet<String>())
        internal set
}

/**
 * The lines button [id]'s frame could show: from [ms] (the workspace's touch mappings in every
 * set, with their buttons' How, [com.oleroma.gyrophone.core.model.ButtonHow.touch]) its mappings
 * ([frames]; a Toggle as "… off") and its value chips at their range's end ([bars]).
 */
fun frameLines(id: String, ms: List<Mapping>, toggles: (Mapping) -> Boolean, counts: Float, bars: Boolean, frames: Boolean): List<String> {
    val out = LinkedHashSet<String>()
    for (m in ms) {
        if (frameId(m) != id) continue
        if (valueLine(m)) {
            if (bars) out.add(linePart(m, m.range?.to ?: 1f, counts).text())
        } else if (frames && framesMapping(m)) {
            out.add(Describe.shortTarget(m.target) + if (toggles(m)) OFF else "")
        }
    }
    return out.toList()
}

/** The frame a mapping's line goes in: its button's id, "" for the touchpad, null for none. */
private fun frameId(m: Mapping): String? =
    MappingProfiles.touchId(m.source) ?: if (m.source.isTouchpad) "" else null

/** A value chip's line (sliders), not a mapping line. */
private fun valueLine(m: Mapping) = m.target.valueTarget && m.source.slides

/** A mapping that gets a line of its own: not a haptic, an empty one or a gyro card. */
private fun framesMapping(m: Mapping): Boolean {
    val t = m.target
    if (t.nothing || Describe.isHaptic(t)) return false
    val s = m.source
    return s !is InputSource.Gyro && s !is InputSource.Tilt && s !is InputSource.Shake
}

/** The pad's [ValueBars] for [marks], kept reading [engine] while shown. */
@Composable
fun rememberValueBars(engine: MappingEngine, marks: List<ValueMark>, active: () -> Boolean, bars: Boolean = true, frames: Boolean = true): ValueBars {
    val vb = remember(marks, bars, frames) { ValueBars(marks, bars, frames) }
    if (marks.isEmpty()) return vb
    val text = rememberTextMeasurer()
    val density = LocalDensity.current
    val isActive by rememberUpdatedState(active)
    LaunchedEffect(vb) {
        val reader = ValueBarsReader(vb, engine, text)
        reader.placeLabels(pad = with(density) { FRAME_PAD_DP.dp.toPx() }, inset = with(density) { FRAME_DP.dp.toPx() })
        var first = true
        while (true) {
            // The first read is at once: a new overlay shows the values from its first frame.
            if (first) first = false else if (isActive()) withFrameMillis { } else delay(IDLE_MS)
            reader.pass(SystemClock.uptimeMillis())
        }
    }
    return vb
}

/** Reads [engine] into [vb] a pass at a time: the chips' values, the frames' lines, and their labels laid out by [text]. */
private class ValueBarsReader(private val vb: ValueBars, private val engine: MappingEngine, private val text: TextMeasurer) {
    private val readChips = ArrayList<Mapping>()
    private val readValues = FloatArray(vb.values.size)
    private val readOver = BooleanArray(vb.overridden.size)
    private val lines = ArrayList<LinePart>()

    // The mappings that get lines, of the set in use; those active now and the Toggles' states.
    private var inUseSeen: List<Mapping>? = null
    private var shownMs: List<Mapping> = emptyList()
    private val toggles = HashMap<Mapping, Boolean>()
    private val live = ArrayList<String>()
    private val lastLive = arrayOfNulls<List<String>>(vb.marks.size)
    private val liveUntil = LongArray(vb.marks.size)

    // What the labels were last built from: a pass where none of it changed (a finger resting, no
    // lingering line running out) builds nothing.
    private var builtShown: List<Mapping>? = null
    private var builtActive: Set<Mapping>? = null
    private val builtToggles = HashMap<Mapping, Boolean>()
    private var builtCounts = Float.NaN
    private var lingerEnds = Long.MAX_VALUE

    /** Inside or outside, once: from every line the button could show, not the ones it shows now. [pad], [inset] in px. */
    fun placeLabels(pad: Float, inset: Float) {
        for ((k, mk) in vb.marks.withIndex()) {
            if (!mk.framed || mk.possible.isEmpty()) continue
            // In the button's middle when it fits there (a round one: in the square inside its circle).
            val room = if (mk.round) 0.7f else 1f
            val fitW = (mk.right - mk.left) * room - 2 * (inset + pad)
            val fitH = (mk.bottom - mk.top) * room - 2 * (inset + pad)
            fun fits(s: String) = text.measure(s, VALUE_STYLE).let { it.size.width <= fitW && it.size.height <= fitH }
            when {
                fits(mk.possible.joinToString("\n")) -> vb.inside[k] = true
                mk.possible.size > 1 && fits(mk.possible.joinToString(ROW)) -> { vb.inside[k] = true; vb.row[k] = true }
            }
        }
    }

    /** One read at [now] (uptime ms): the values and lines again, the labels rebuilt only when something they show changed. */
    fun pass(now: Long) {
        var changed = vb.bars && readBars()
        val active = if (vb.frames) readFrames() else emptySet()
        val counts = engine.workspace.gyro.gameCountsPer360
        if (!changed && now < lingerEnds && shownMs === builtShown && active == builtActive &&
            toggles == builtToggles && counts.toBits() == builtCounts.toBits()
        ) return
        builtShown = shownMs
        builtActive = active
        builtToggles.clear(); builtToggles.putAll(toggles)
        builtCounts = counts
        if (buildLabels(active, counts, now)) changed = true
        lingerEnds = Long.MAX_VALUE
        for (t in liveUntil) if (t > now && t < lingerEnds) lingerEnds = t
        if (changed) vb.frame++
    }

    /** The chips' values and overrides; true when any changed. */
    private fun readBars(): Boolean {
        val n = engine.valuesShown(readChips, readValues)
        var changed = n != vb.chips.size || readChips != vb.chips
        if (!changed) for (i in 0 until 2 * n) if (readValues[i].toBits() != vb.values[i].toBits()) {
            changed = true; break
        }
        for (i in 0 until n) {
            readOver[i] = engine.valueOverridden(readChips[i])
            if (!changed && readOver[i] != vb.overridden[i]) changed = true
        }
        if (changed) {
            vb.chips.clear(); vb.chips.addAll(readChips)
            readValues.copyInto(vb.values)
            readOver.copyInto(vb.overridden)
        }
        return changed
    }

    /** The mappings that get frame lines and the Toggles' states; returns those active now. */
    private fun readFrames(): Set<Mapping> {
        val inUse = engine.touchMappingsInUse
        if (inUse !== inUseSeen) {
            inUseSeen = inUse
            shownMs = inUse.filter { frameId(it) != null && !valueLine(it) && framesMapping(it) }
        }
        val active = engine.activeMappings(shownMs).toHashSet()
        engine.togglesOn(shownMs, toggles)
        return active
    }

    /** Each mark's label (laid out when it changed) and the marks shown inside their button; true when a label changed. */
    private fun buildLabels(active: Set<Mapping>, counts: Float, now: Long): Boolean {
        var changed = false
        var centered: MutableSet<String>? = null
        for ((k, mk) in vb.marks.withIndex()) {
            val plainLines = ArrayList<OverlayLine>()
            val label = buildAnnotatedString {
                var any = false
                val line: (String, Color?) -> Unit = { s, c ->
                    if (any) append(if (vb.row[k]) ROW else "\n")
                    any = true
                    if (c == null) append(s) else withStyle(SpanStyle(color = c)) { append(s) }
                    plainLines.add(OverlayLine(s, if (c == TOGGLE_ON) OverlayLine.ON else if (c == TOGGLE_OFF) OverlayLine.OFF else OverlayLine.PLAIN))
                }
                if (vb.frames) frameLines(k, mk, active, now, line)
                if (vb.bars) barLines(mk, counts, line)
            }.takeIf { it.isNotEmpty() }
            if (label != vb.labels[k]) {
                vb.labels[k] = label
                vb.plain[k] = plainLines.takeIf { it.isNotEmpty() }
                vb.laid[k] = label?.let { text.measure(it, VALUE_STYLE) }
                changed = true
            }
            if (label != null && vb.inside[k]) (centered ?: HashSet<String>().also { centered = it }).add(mk.id)
        }
        val now2 = centered ?: emptySet()
        if (now2 != vb.centered) vb.centered = now2
        return changed
    }

    /** Mark [k]'s frame lines: its Toggles with their state, then what fires now (a tap's for a moment longer). */
    private fun frameLines(k: Int, mk: ValueMark, active: Set<Mapping>, now: Long, line: (String, Color?) -> Unit) {
        live.clear()
        for (m in shownMs) {
            if (frameId(m) != mk.id) continue
            val on = toggles[m]
            val name = Describe.shortTarget(m.target)
            if (on != null) line(name + if (on) ON else OFF, if (on) TOGGLE_ON else TOGGLE_OFF)
            else if (m in active && name !in live) live.add(name)
        }
        // A tap's or long press's mapping fires for a moment: it stays a while longer.
        if (live.isNotEmpty()) {
            lastLive[k] = ArrayList(live); liveUntil[k] = now + LIVE_LINGER_MS
        }
        val shown = if (live.isNotEmpty()) live else if (now < liveUntil[k]) lastLive[k].orEmpty() else emptyList()
        for (s in shown) line(s, null)
    }

    /** Mark [mk]'s value lines: chips at the same place sending the same share one line ("40 · Yaw Pitch 4.50 RWS"). */
    private fun barLines(mk: ValueMark, counts: Float, line: (String, Color?) -> Unit) {
        lines.clear()
        for (j in vb.chips.indices) {
            val m = vb.chips[j]
            if ((MappingProfiles.touchId(m.source) ?: "") != mk.id) continue
            val p = linePart(m, vb.values[2 * j + 1], counts).also { it.over = vb.overridden[j] }
            val same = lines.firstOrNull { it.pct == p.pct && it.kind == p.kind && it.value == p.value && it.over == p.over }
            if (same == null) lines.add(p) else if (p.names[0] !in same.names) same.names.add(p.names[0])
        }
        for (p in lines) line(p.text(), if (p.over) OVERRIDDEN else null)
    }
}

/**
 * What the pad shows over its buttons now, for the PC's phone overlay to show the same ([OverlayFrames]):
 * each mark's frame lines and where they sit, its sliders icon and its Position bars (one per axis: the
 * first chip driven on it, as [ValueBarsOverlay] draws them, in [barColor]). [textPx] and [dp] in pad pixels.
 */
fun ValueBars.toOverlay(textPx: Float, dp: Float, barColor: Int): OverlayFrames {
    val out = ArrayList<OverlayMark>(marks.size)
    for ((k, mk) in marks.withIndex()) {
        val bars = ArrayList<OverlayBar>()
        if (this.bars) {
            for (axis in FingerAxis.entries) {
                for (j in chips.indices) {
                    val src = chips[j].source as? InputSource.Finger ?: continue
                    if (src.id != mk.id || src.axis != axis) continue
                    val v = values[2 * j]
                    if (v.isNaN()) continue
                    bars.add(OverlayBar(axis.ordinal, v, mk.steps[axis] ?: 0, overridden[j]))
                    break
                }
            }
        }
        val lines = plain[k].orEmpty()
        if (lines.isEmpty() && bars.isEmpty() && !mk.set) continue
        out.add(OverlayMark(mk.id, inside[k] && mk.framed, row[k], mk.set, lines, bars))
    }
    return OverlayFrames(textPx, dp, barColor, out)
}

/** The frames' text size in px ([VALUE_STYLE]'s, as measured with [density]). */
fun valueTextPx(density: androidx.compose.ui.unit.Density): Float = with(density) { VALUE_STYLE.fontSize.toPx() }

/** The frames outside their buttons ([ValueBars]): drawn behind the buttons. */
@Composable
fun ValueFramesBehind(vb: ValueBars, modifier: Modifier = Modifier) {
    if (vb.marks.isEmpty()) return
    Canvas(modifier.graphicsLayer()) {
        @Suppress("UNUSED_EXPRESSION") vb.frame // redrawn when a value changed
        for ((k, mk) in vb.marks.withIndex()) {
            if (!mk.framed || vb.inside[k]) continue
            val label = vb.laid[k] ?: continue
            val pad = FRAME_PAD_DP.dp.toPx()
            val bw = label.size.width + 2 * pad
            val bh = label.size.height + 2 * pad
            val (bx, by) = framePlace(mk, bw, bh, size.width, size.height)
            valueFrame(label, bx, by, bw, bh, pad)
        }
    }
}

/**
 * The frames and value sliders over the buttons ([ValueBars]): on each mark a sliders icon in its
 * top-left corner when a chip on it is a Toggle value chip; with [ValueBars.bars], for each
 * Position value chip (Held or Toggle) a bar across the button where its value is (upright for X,
 * flat for Y, a ring for distance, a needle for angle; the part from 0 lightly filled, ticks at
 * its Snap steps), clipped by the button's edge; the frames that sit in the middle of their
 * button; the touchpad's in its top-right corner.
 */
@Composable
fun ValueBarsOverlay(vb: ValueBars, color: Color, modifier: Modifier = Modifier) {
    if (vb.marks.isEmpty()) return
    // Each button's edge, made once: the bars redraw with every move of a finger.
    val inset = with(LocalDensity.current) { FRAME_DP.dp.toPx() }
    val clips = remember(vb.marks, inset) { arrayOfNulls<Path>(vb.marks.size) }
    Canvas(modifier.graphicsLayer()) {
        @Suppress("UNUSED_EXPRESSION") vb.frame // redrawn when a value changed
        for ((k, mk) in vb.marks.withIndex()) {
            val w = mk.right - mk.left
            val h = mk.bottom - mk.top
            if (w <= 0f || h <= 0f) continue
            if (mk.set) tuneIcon(Offset(mk.left + 6.dp.toPx(), mk.top + 6.dp.toPx()), color)
            if (vb.bars && vb.hasBar(mk)) {
                // The bars, clipped by the button's edge.
                // Inside the button's frame (its 2 dp border; a square's corners rounded by 12 % as the button's).
                val clip = clips[k] ?: (if (mk.framed) framePath(mk, inset) else Path().apply { addRect(androidx.compose.ui.geometry.Rect(mk.left, mk.top, mk.right, mk.bottom)) })
                    .also { clips[k] = it }
                clipPath(clip) {
                    // One bar per axis: the chips on one Position share it (the first one driven shows where it is).
                    for (axis in FingerAxis.entries) {
                        for (j in vb.chips.indices) {
                            val src = vb.chips[j].source as? InputSource.Finger ?: continue
                            if (src.id != mk.id || src.axis != axis) continue
                            val v = vb.values[2 * j]
                            if (v.isNaN()) continue
                            bar(mk, axis, v, sliderColors(mk.look, color, vb.overridden[j]), if (mk.look.showsTicks) snapTicks(mk.steps[axis], axis, mk) else emptyList())
                            break
                        }
                    }
                }
            }
            val label = vb.laid[k] ?: continue
            val pad = FRAME_PAD_DP.dp.toPx()
            val bw = label.size.width + 2 * pad
            val bh = label.size.height + 2 * pad
            when {
                // In place of the button's label.
                vb.inside[k] -> valueFrame(label, (mk.left + mk.right - bw) / 2, (mk.top + mk.bottom - bh) / 2, bw, bh, pad)
                !mk.framed -> valueFrame(label, (mk.right - bw - 4.dp.toPx()).coerceAtLeast(0f), mk.top + 4.dp.toPx(), bw, bh, pad)
            }
        }
    }
}

/** Any of its Position chips has a value to show. */
private fun ValueBars.hasBar(mk: ValueMark): Boolean {
    for (j in chips.indices) if (!values[2 * j].isNaN() && (chips[j].source as? InputSource.Finger)?.id == mk.id) return true
    return false
}

/** [mk]'s edge, [inset] px in. */
private fun framePath(mk: ValueMark, inset: Float): Path =
    controlPath(mk.shape, mk.turn, mk.look.rounding ?: 0f, androidx.compose.ui.geometry.Rect(mk.left + inset, mk.top + inset, mk.right - inset, mk.bottom - inset))

/** A value frame: [label] on a dark rounded box [bw] × [bh] at ([bx], [by]). */
private fun DrawScope.valueFrame(label: TextLayoutResult, bx: Float, by: Float, bw: Float, bh: Float, pad: Float) {
    drawRoundRect(Color(0xEB141418), Offset(bx, by), Size(bw, bh), CornerRadius(8.dp.toPx()))
    drawRoundRect(Color(0xFF666666), Offset(bx, by), Size(bw, bh), CornerRadius(8.dp.toPx()), style = Stroke(1.dp.toPx()))
    drawText(label, topLeft = Offset(bx + pad, by + pad))
}

/** The values' text, and the padding round it in its frame (dp). */
private val VALUE_STYLE = TextStyle(color = Color.White, fontSize = 13.sp)
private const val FRAME_PAD_DP = 6f

/** A button's frame (border) width in dp, as the pad draws it. */
private const val FRAME_DP = 2f

/** At most this many value chips show at once. */
private const val MAX_SHOWN = 32

/** How often the values are read while no finger is down (a timer or a Let go may end one). */
private const val IDLE_MS = 120L

/** How long a mapping line stays after its mapping stops (a tap's fires only for a moment). */
private const val LIVE_LINGER_MS = 700L

/** Lines on one row are this far apart. */
private const val ROW = "   "

/** A Toggle's line: its state after its name, green while on, grey while off. */
private const val ON = " on"
private const val OFF = " off"
private val TOGGLE_ON = Color(0xFF8FE39A)
private val TOGGLE_OFF = Color(0xFF9E9E9E)

/** A slider's line and bar while a held button sets its sensitivity itself (it isn't in effect). */
private val OVERRIDDEN = Color(0xFF7A7A7A)

/**
 * One chip's part of a corner line: where [out] is in its range (0..100), its kind, its own name
 * ("Yaw", "RT") and what it sends; chips alike but for the name share a line ([text]).
 */
private class LinePart(val pct: String, val kind: Int, name: String, val value: String) {
    val names = arrayListOf(name)

    /** A held button sets this sensitivity itself now: the line is grayed. */
    var over = false

    /** "40 · Yaw Pitch 4.50 RWS", "40 · Yaw sens 16", "40 · Sens 16", "62 · RT 62 %", "50 · Tap 300 ms". */
    fun text(): String {
        val n = names.filter { it.isNotEmpty() }.joinToString(" ")
        val what = when (kind) {
            KIND_RWS -> listOf(n, "$value RWS")
            KIND_SENS -> listOf(if (n.isEmpty()) "Sens" else "$n sens", value)
            KIND_TOUCH -> listOf("Touch sens", n, value)
            else -> listOf(n, value)
        }.filter { it.isNotEmpty() }.joinToString(" ")
        return "$pct · $what"
    }
}

private const val KIND_RWS = 0
private const val KIND_SENS = 1
private const val KIND_TOUCH = 2
private const val KIND_PAD = 3

/** Chip [m]'s [LinePart] at output [out]; [counts] = the workspace game's counts per 360 for RWS (0 = none). */
private fun linePart(m: Mapping, out: Float, counts: Float): LinePart {
    val r = m.range
    val pct = if (r != null && r.to != r.from) (out - r.from) / (r.to - r.from) else out
    val p = "%.0f".format(pct.coerceIn(0f, 1f) * 100)
    return when (val t = m.target) {
        is OutputTarget.GyroSens -> {
            val name = if (t.named > 0) com.oleroma.gyrophone.core.model.NamedSens.nameOf(t.named, false) else if (t.axis == com.oleroma.gyrophone.core.model.MotionAxis.NONE) "" else t.axis.label
            if (t.named > 0 && counts <= 0f) LinePart(p, KIND_PAD, name, "%.1f".format(out).removeSuffix(".0").removeSuffix(",0"))
            else if (counts > 0f) LinePart(p, KIND_RWS, name, "%.2f".format(GameSens.rws(out, counts)))
            else LinePart(p, KIND_SENS, name, "%.1f".format(out).removeSuffix(".0").removeSuffix(",0"))
        }
        is OutputTarget.TouchSens ->
            if (t.named > 0) LinePart(p, KIND_PAD, com.oleroma.gyrophone.core.model.NamedSens.nameOf(t.named, true), "%.2f".format(out))
            else LinePart(p, KIND_TOUCH, t.axis?.name ?: "", "%.2f".format(out))
        OutputTarget.TapTime -> LinePart(p, KIND_PAD, "Tap", "%.0f ms".format(out))
        is OutputTarget.GyroGlide, is OutputTarget.TiltRange ->
            LinePart(p, KIND_PAD, Describe.shortTarget(t), if (t is OutputTarget.GyroGlide) "%.0f ms".format(out) else "%.0f°".format(out))
        else -> LinePart(p, KIND_PAD, Describe.shortTarget(t), "%.0f %%".format(kotlin.math.abs(out) * 100))
    }
}

/**
 * Where a value frame [bw] × [bh] goes by button [mk] on a [sw] × [sh] screen: outside the button by
 * its top-right corner, never sticking out past the corner. A wide (or square) button has it above,
 * lined up with its right edge (below near the top edge); a tall one beside it on the right, lined
 * up with its top (on the left near the screen's right edge). Always kept on screen.
 */
private fun DrawScope.framePlace(mk: ValueMark, bw: Float, bh: Float, sw: Float, sh: Float): Pair<Float, Float> {
    val gap = 4.dp.toPx()
    // The touchpad fills the screen: its frame stays inside its top-right corner.
    if (!mk.framed) return (mk.right - bw - gap).coerceAtLeast(0f) to (mk.top + gap)
    val w = mk.right - mk.left
    val h = mk.bottom - mk.top
    var x: Float
    var y: Float
    if (w >= h) {
        y = mk.top - gap - bh
        if (y < 0f) y = mk.bottom + gap
        x = mk.right - bw
    } else {
        x = mk.right + gap
        if (x + bw > sw) x = mk.left - gap - bw
        y = mk.top
    }
    return x.coerceIn(0f, (sw - bw).coerceAtLeast(0f)) to y.coerceIn(0f, (sh - bh).coerceAtLeast(0f))
}

/**
 * The ruler ticks of a Position on [mk] along [axis], as (place 0..1, long) pairs: with its Snap
 * ([n] steps, the ones its value lands on) one at each step (every 2nd, 5th, 10th… when they would
 * sit closer than [MIN_TICK_DP]; every 5th shown one long), else every 10 % (long at 50 %).
 */
private fun DrawScope.snapTicks(n: Int?, axis: FingerAxis, mk: ValueMark): List<Pair<Float, Boolean>> {
    if (n == null) return DEFAULT_TICKS
    val w = mk.right - mk.left
    val h = mk.bottom - mk.top
    val length = when (axis) {
        FingerAxis.X -> w
        FingerAxis.Y -> h
        FingerAxis.DISTANCE -> minOf(w, h) / 2
        FingerAxis.ANGLE -> (minOf(w, h) * PI).toFloat()
    }
    val spacing = length / n
    if (spacing <= 0f) return DEFAULT_TICKS
    val min = MIN_TICK_DP.dp.toPx()
    var every = 1
    val thin = intArrayOf(1, 2, 5)
    var k = 0
    while (spacing * every < min && every < n) {
        k++
        every = thin[k % 3] * pow10(k / 3)
    }
    // The ends are the button's edges: no tick there.
    return (1 until n).filter { it % every == 0 }.map { i -> i.toFloat() / n to ((i / every) % 5 == 0) }
}

private fun pow10(e: Int): Int { var v = 1; repeat(e) { v *= 10 }; return v }

/** Without a Snap: a tick every 10 %, long at 50 %. */
private val DEFAULT_TICKS = (1..9).map { it / 10f to (it == 5) }

/** Snap ticks closer than this are thinned. */
private const val MIN_TICK_DP = 6f

/**
 * A Position chip's bar on [mk] at its value [v] (0..1) of [axis]: the part from 0 lightly filled,
 * a scale of [ticks] ([snapTicks]; rings for distance, notches round the rim for angle, longest
 * at the top), and a line at the value. Its look other than Classic draws its own part and mark
 * ([sliderFill]) under the same scale.
 */
private fun DrawScope.bar(mk: ValueMark, axis: FingerAxis, v: Float, colors: SliderColors, ticks: List<Pair<Float, Boolean>>) {
    val look = mk.look.slider ?: SliderFill.CLASSIC
    val c = if (look == SliderFill.CLASSIC) colors.from else Color.Transparent
    if (look != SliderFill.CLASSIC) {
        sliderFill(look, mk.look.sliderHandle ?: SliderHandle.LINE, androidx.compose.ui.geometry.Rect(mk.left, mk.top, mk.right, mk.bottom), axis, v, colors, mk.steps[axis])
    }
    val w = mk.right - mk.left
    val h = mk.bottom - mk.top
    val fill = c.copy(alpha = c.alpha * 0.18f)
    val line = 3.dp.toPx()
    // The scale, as the Move ruler's ticks: white, every 10 %, longer at 50 %.
    val tick = Color.White.copy(alpha = 0.75f)
    val stroke = TICK_STROKE_DP.dp.toPx()
    val minor = MINOR_DP.dp.toPx()
    val major = MAJOR_DP.dp.toPx()
    fun len(long: Boolean) = if (long) major else minor
    when (axis) {
        FingerAxis.X -> {
            val x = mk.left + v * w
            drawRect(fill, Offset(mk.left, mk.top), Size(x - mk.left, h))
            for ((p, long) in ticks) {
                val tx = mk.left + p * w
                drawLine(tick, Offset(tx, mk.bottom), Offset(tx, mk.bottom - len(long)), stroke, StrokeCap.Round)
            }
            drawLine(c, Offset(x, mk.top), Offset(x, mk.bottom), line)
        }
        FingerAxis.Y -> {
            val y = mk.bottom - v * h
            drawRect(fill, Offset(mk.left, y), Size(w, mk.bottom - y))
            for ((p, long) in ticks) {
                val ty = mk.bottom - p * h
                drawLine(tick, Offset(mk.left, ty), Offset(mk.left + len(long), ty), stroke, StrokeCap.Round)
            }
            drawLine(c, Offset(mk.left, y), Offset(mk.right, y), line)
        }
        FingerAxis.DISTANCE -> {
            val centre = Offset((mk.left + mk.right) / 2, (mk.top + mk.bottom) / 2)
            val full = minOf(w, h) / 2
            val r = full * v
            drawCircle(fill, r, centre)
            for ((p, long) in ticks) drawCircle(tick.copy(alpha = if (long) 0.5f else 0.22f), full * p, centre, style = Stroke(stroke))
            drawCircle(c, r, centre, style = Stroke(line))
        }
        FingerAxis.ANGLE -> {
            val centre = Offset((mk.left + mk.right) / 2, (mk.top + mk.bottom) / 2)
            val r = minOf(w, h) / 2
            val sweep = v * 360f
            drawArc(fill, -90f, sweep, true, Offset(centre.x - r, centre.y - r), Size(2 * r, 2 * r))
            // The top (0 and 100 %) always has the long notch.
            for ((p, long) in ticks + (0f to true)) {
                val ta = (p * 2 * PI - PI / 2).toFloat()
                val l = len(long)
                drawLine(
                    tick, Offset(centre.x + cos(ta) * r, centre.y + sin(ta) * r),
                    Offset(centre.x + cos(ta) * (r - l), centre.y + sin(ta) * (r - l)), stroke, StrokeCap.Round,
                )
            }
            val a = (v * 2 * PI - PI / 2).toFloat()
            drawLine(c, centre, Offset(centre.x + cos(a) * r, centre.y + sin(a) * r), line, StrokeCap.Round)
        }
    }
}

/** One slider at [v] on [mk], inside its edge, as the pad draws it: for the Look settings' sample. */
internal fun DrawScope.sliderSample(mk: ValueMark, axis: FingerAxis, v: Float, base: Color) {
    val inset = FRAME_DP.dp.toPx()
    clipPath(framePath(mk, inset)) {
        bar(mk, axis, v, sliderColors(mk.look, base, false), if (mk.look.showsTicks) snapTicks(mk.steps[axis], axis, mk) else emptyList())
    }
}

/** The scale is drawn over the fill; the looks made of marks bring their own. */
private val ButtonLook.showsTicks: Boolean
    get() = sliderTicks != false && slider != SliderFill.GAUGE && slider != SliderFill.WAVE && slider != SliderFill.SEGMENTS

/** A slider's colours: its look's, else the app's slider colour ([base]) to a lighter one; grey while [overridden]. */
internal fun sliderColors(look: ButtonLook, base: Color, overridden: Boolean): SliderColors {
    if (overridden) return SliderColors(OVERRIDDEN, OVERRIDDEN)
    val from = look.sliderColor?.let(::argb) ?: base
    return SliderColors(from, look.sliderColor2?.let(::argb) ?: shade(from, 0.4f))
}

/** The scale's ticks, as the Move ruler's (dp). */
private const val MINOR_DP = 8f
private const val MAJOR_DP = 16f
private const val TICK_STROKE_DP = 2f

/** The slider (Toggle) mark: a small sliders icon (three lines with knobs) with its top-left at [at]. */
private fun DrawScope.tuneIcon(at: Offset, c: Color) {
    val s = 14.dp.toPx()
    val stroke = 1.6f.dp.toPx()
    drawRoundRect(Color(0xB0141418), Offset(at.x - 3.dp.toPx(), at.y - 3.dp.toPx()), Size(s + 6.dp.toPx(), s + 6.dp.toPx()), CornerRadius(5.dp.toPx()))
    val knobs = floatArrayOf(0.3f, 0.7f, 0.45f)
    for (i in 0 until 3) {
        val y = at.y + s * (i + 0.5f) / 3f
        drawLine(Color.White, Offset(at.x, y), Offset(at.x + s, y), stroke, StrokeCap.Round)
        drawCircle(c, 2.4f.dp.toPx(), Offset(at.x + s * knobs[i], y))
    }
}

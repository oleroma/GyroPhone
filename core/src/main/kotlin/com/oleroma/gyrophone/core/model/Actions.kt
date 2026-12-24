package com.oleroma.gyrophone.core.model

import com.oleroma.gyrophone.core.hid.HidUsage
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

/**
 * How fast a stick (or tilt) moves the mouse at full push ([OutputTarget.MouseAxis.stick]). A move
 * goes by [degPerS] once the workspace knows its game's full turn ([GyroSettings.gameCountsPer360]),
 * else by [countsPerS]; scrolling by [notchesPerS]. [curve] shapes how far the stick is pushed,
 * whichever way, so a diagonal stays straight.
 */
@Serializable
data class StickSpeed(
    val degPerS: Float = 180f,
    val countsPerS: Float = 1500f,
    val notchesPerS: Float = 12f,
    val curve: StickCurve = StickCurve.LINEAR,
) {
    companion object {
        val DEFAULT = StickSpeed()
        const val MAX_DEG_PER_S = 720f
        const val MAX_COUNTS_PER_S = 8000f
        const val MAX_NOTCHES_PER_S = 60f
    }
}

/**
 * An input that keeps moving the mouse while it is off its rest (a velocity, [StickSpeed]): a whole
 * stick axis or tilt axis. A physical mouse's own axes move it by their travel instead.
 */
val InputSource.movesMouseAtSpeed: Boolean
    get() = when (this) {
        is InputSource.Axis -> half == AxisHalf.FULL && stage == AxisStage.NONE && axis != AndroidAxis.MOUSE_X && axis != AndroidAxis.MOUSE_Y
        is InputSource.TouchStick -> half == AxisHalf.FULL && !outer
        is InputSource.Tilt -> half == AxisHalf.FULL
        else -> false
    }

/** What one step of a sequence does ([SequenceStep]). */
@Serializable
enum class StepKind(val label: String) {
    /** Presses its output for the step's time, then lets it go. */
    @SerialName("tap") TAP("Tap"),

    /** Presses its output; it stays down over the next steps until a Release of it, or the end. */
    @SerialName("press") PRESS("Press"),
    @SerialName("release") RELEASE("Release"),

    /** Nothing changes for the step's time. */
    @SerialName("wait") WAIT("Wait"),
}

/**
 * One step of an [OutputTarget.Sequence]: [kind] of [target] (null for a wait). [ms]: how long a
 * tap is held or a wait lasts.
 */
@Serializable
data class SequenceStep(val kind: StepKind, val target: OutputTarget? = null, val ms: Int = 0) {
    companion object {
        const val MAX_STEPS = 32
        const val DEFAULT_TAP_MS = 50
        const val DEFAULT_WAIT_MS = 100

        /** The longest tap or wait. */
        const val MAX_STEP_MS = 5_000

        /** A sequence stops and lets everything go after this long. */
        const val MAX_TOTAL_MS = 30_000

        /** Outputs a step can hold down: keys, mouse buttons, game pad buttons. */
        fun holds(t: OutputTarget?): Boolean =
            (t is OutputTarget.Key && t.mode == KeyMode.HOLD) || t is OutputTarget.Mouse || t is OutputTarget.Pad

        /** Outputs a tap step fires at once instead: a wheel notch, a camera turn. */
        fun fires(t: OutputTarget?): Boolean =
            t is OutputTarget.Wheel || t is OutputTarget.SideWheel || t is OutputTarget.Turn

        /** Whether a step of [kind] can have output [t]. */
        fun takes(kind: StepKind, t: OutputTarget): Boolean = when (kind) {
            StepKind.TAP -> holds(t) || fires(t)
            StepKind.PRESS, StepKind.RELEASE -> holds(t)
            StepKind.WAIT -> false
        }

        /** [ts] pressed together as steps: all but the last held around a tap of it (Ctrl + C). */
        fun combo(ts: List<OutputTarget>): List<SequenceStep> {
            if (ts.isEmpty()) return emptyList()
            val around = ts.dropLast(1).filter(::holds)
            return around.map { SequenceStep(StepKind.PRESS, it) } + SequenceStep(StepKind.TAP, ts.last(), DEFAULT_TAP_MS) +
                around.reversed().map { SequenceStep(StepKind.RELEASE, it) }
        }
    }
}

/** When a sequence's outputs are down, for the editor's picture of it. */
class SequenceTimeline private constructor(val bars: List<Bar>, val totalMs: Int) {
    /** [target] is down from [fromMs] to [toMs]; a step that fires at once has both the same. */
    data class Bar(val target: OutputTarget, val fromMs: Int, val toMs: Int)

    /** Past the longest a sequence plays: its end is cut off. */
    val tooLong: Boolean get() = totalMs > SequenceStep.MAX_TOTAL_MS

    companion object {
        /** [steps] as they play, without the short gaps the player adds so the PC sees each press. */
        fun of(steps: List<SequenceStep>): SequenceTimeline {
            val bars = ArrayList<Bar>()
            // Each output that is down, by its bar: they stay in the order they were pressed.
            val down = HashMap<OutputTarget, Int>()
            var t = 0
            for (s in steps.take(SequenceStep.MAX_STEPS)) {
                val o = s.target
                val ms = s.ms.coerceIn(0, SequenceStep.MAX_STEP_MS)
                when (s.kind) {
                    StepKind.WAIT -> t += ms
                    StepKind.PRESS -> if (o != null && o !in down) {
                        down[o] = bars.size
                        bars.add(Bar(o, t, t))
                    }
                    StepKind.RELEASE -> if (o != null) down.remove(o)?.let { bars[it] = bars[it].copy(toMs = t) }
                    StepKind.TAP -> when {
                        o == null -> Unit
                        SequenceStep.fires(o) -> bars.add(Bar(o, t, t))
                        else -> {
                            val i = down.remove(o)
                            if (i == null) bars.add(Bar(o, t, t + ms))
                            t += ms
                            if (i != null) bars[i] = bars[i].copy(toMs = t)
                        }
                    }
                }
            }
            for (i in down.values) bars[i] = bars[i].copy(toMs = t)
            return SequenceTimeline(bars, t)
        }
    }
}

/**
 * Turns what is pressed live (the editor's Record) into steps: each press and release as it came,
 * the time between as waits. A press let go before anything else happens is one tap.
 */
class SequenceRecorder {
    private class Edge(val target: OutputTarget, val down: Boolean, val atMs: Long)

    private val edges = ArrayList<Edge>()

    /** What each input that is down now pressed, by its id: a release only names the input. */
    private val held = HashMap<String, OutputTarget>()

    /** Room for the steps an edge may make: itself and a wait before it. */
    val full: Boolean get() = steps().size >= SequenceStep.MAX_STEPS - 1

    /** Input [id] went down at [atMs], pressing [t] (null, or something no step takes: left out). */
    fun press(id: String, t: OutputTarget?, atMs: Long) {
        if (t == null || !SequenceStep.takes(StepKind.TAP, t) || isDown(t)) return
        edges.add(Edge(t, true, atMs))
        if (SequenceStep.holds(t)) held[id] = t
    }

    fun release(id: String, atMs: Long) {
        held.remove(id)?.let { edges.add(Edge(it, false, atMs)) }
    }

    private fun isDown(t: OutputTarget): Boolean = held.containsValue(t)

    fun steps(): List<SequenceStep> {
        val out = ArrayList<SequenceStep>()
        var i = 0
        while (i < edges.size) {
            val e = edges[i]
            val next = edges.getOrNull(i + 1)
            var end = e.atMs
            when {
                SequenceStep.fires(e.target) -> out.add(SequenceStep(StepKind.TAP, e.target))
                e.down && next != null && !next.down && next.target == e.target -> {
                    out.add(SequenceStep(StepKind.TAP, e.target, rounded(next.atMs - e.atMs).coerceAtLeast(ROUND_MS)))
                    end = next.atMs
                    i++
                }
                else -> out.add(SequenceStep(if (e.down) StepKind.PRESS else StepKind.RELEASE, e.target))
            }
            i++
            val gap = edges.getOrNull(i)?.let { rounded(it.atMs - end) } ?: 0
            if (gap > 0) out.add(SequenceStep(StepKind.WAIT, ms = gap))
        }
        return out.take(SequenceStep.MAX_STEPS)
    }

    private fun rounded(ms: Long): Int =
        ((ms.toFloat() / ROUND_MS).roundToInt() * ROUND_MS).coerceIn(0, SequenceStep.MAX_STEP_MS)

    private companion object {
        const val ROUND_MS = 10
    }
}

/**
 * Text as key taps ([OutputTarget.TypeText]). The phone sends key positions, so a character is
 * looked for among what the PC says its keys type ([HidUsage.pcLabels]) first, then on the US
 * layout with Shift.
 */
object TextTyping {
    const val MAX_CHARS = 100

    /** [steps] type a text; [missing]: its characters no key types (left out); [unsure]: those the PC's layout may type differently. */
    class Typed(val steps: List<SequenceStep>, val missing: String, val unsure: String)

    private class KeyStroke(val usage: Int, val shift: Boolean)

    private const val SHIFTED = 0x100

    /** US layout: character to its usage, with [SHIFTED] where Shift is held. */
    private val us: Map<Char, Int> = buildMap {
        for (i in 0 until 26) {
            put('a' + i, 0x04 + i); put('A' + i, 0x04 + i or SHIFTED)
        }
        fun row(plain: String, shifted: String, usages: List<Int>) {
            plain.forEachIndexed { i, c -> put(c, usages[i]) }
            shifted.forEachIndexed { i, c -> put(c, usages[i] or SHIFTED) }
        }
        row("1234567890", "!@#$%^&*()", (0x1E..0x27).toList())
        row("-=[]\\", "_+{}|", (0x2D..0x31).toList())
        row(";'`,./", ":\"~<>?", (0x33..0x38).toList())
        put(' ', 0x2C); put('\n', 0x28); put('\t', 0x2B)
    }

    /** The character keys the PC names: the main block and the key beside left Shift. */
    private fun isCharacterKey(usage: Int) = usage in 0x04..0x27 || usage in 0x2D..0x38 || usage == 0x64

    fun type(text: String, pcLabels: Map<Int, String> = HidUsage.pcLabels): Typed {
        val keys = pcLabels.filter { (u, l) -> isCharacterKey(u) && l.length == 1 }
        // Some key types something else than on a US keyboard: Shift's symbols may differ too.
        val otherLayout = keys.any { (u, l) -> HidUsage.names[u]?.let { it.length == 1 && !it.equals(l, ignoreCase = true) } == true }
        val missing = LinkedHashSet<Char>()
        val unsure = LinkedHashSet<Char>()
        fun stroke(c: Char): KeyStroke? {
            keys.entries.firstOrNull { it.value.equals(c.toString(), ignoreCase = true) }?.let { return KeyStroke(it.key, c.isUpperCase()) }
            val k = us[c]
            if (k == null) {
                missing.add(c)
                return null
            }
            if (otherLayout && !c.isWhitespace()) unsure.add(c)
            return KeyStroke(k and 0xFF, k and SHIFTED != 0)
        }

        val steps = ArrayList<SequenceStep>()
        val shift = OutputTarget.Key(HidUsage.LEFT_SHIFT)
        var shifted = false
        for (c in text.take(MAX_CHARS + 1)) {
            val k = stroke(c) ?: continue
            // Space types the same with Shift: no need to let go of it between capitals.
            if (k.shift != shifted && c != ' ') {
                steps.add(SequenceStep(if (k.shift) StepKind.PRESS else StepKind.RELEASE, shift))
                shifted = k.shift
            }
            steps.add(SequenceStep(StepKind.TAP, OutputTarget.Key(k.usage)))
        }
        if (shifted) steps.add(SequenceStep(StepKind.RELEASE, shift))
        return Typed(steps, missing.joinToString(""), unsure.joinToString(""))
    }
}

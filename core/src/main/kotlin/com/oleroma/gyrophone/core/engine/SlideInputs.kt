package com.oleroma.gyrophone.core.engine

import com.oleroma.gyrophone.core.model.How
import com.oleroma.gyrophone.core.model.InputSource
import com.oleroma.gyrophone.core.model.MapOptions
import com.oleroma.gyrophone.core.model.Mapping
import com.oleroma.gyrophone.core.model.SlideMode
import com.oleroma.gyrophone.core.model.SpinWay
import com.oleroma.gyrophone.core.model.SurfaceInput
import com.oleroma.gyrophone.core.model.TouchKind
import com.oleroma.gyrophone.core.model.Workspace
import kotlin.math.max
import kotlin.math.min

/**
 * The action wheels and dials of the workspace in use, for [MappingEngine] and under its lock.
 * Nothing here runs while [any] is false.
 */
internal class SlideInputs {
    var wheels: Map<String, ActionWheel> = emptyMap(); private set
    var dials: Map<String, Dial> = emptyMap(); private set
    private var wheelList = emptyArray<ActionWheel>()
    private var dialList = emptyArray<Dial>()

    /** The control whose wheel ([wheelList]) or dial ([dialList]) it is, and whether it ticks. */
    private var wheelIds = emptyArray<String>()
    private var wheelTicks = BooleanArray(0)

    var any = false; private set

    /** A dial with the mappings each way has in the layers in use, by [SpinWay.ordinal]. */
    class Dial(val id: String, val jog: JogDial, val ticks: Boolean) {
        /** What a step fires itself, at once (a scroll, a layer), as often as it turned. */
        val direct = Array<List<Mapping>>(SpinWay.entries.size) { emptyList() }

        /** Every mapping of that way. */
        val mapped = Array<List<Mapping>>(SpinWay.entries.size) { emptyList() }

        /** Some mapping of that way needs each step as a press. */
        val pressed = BooleanArray(SpinWay.entries.size)
    }

    fun load(w: Workspace) {
        val buttons = w.touchControls.filter { it.kind == TouchKind.BUTTON && it.slide != SlideMode.OFF }
        any = buttons.isNotEmpty()
        val ws = buttons.filter { it.slide == SlideMode.WHEEL }
        wheels = ws.associate { it.id to ActionWheel(it.wheel) }
        wheelIds = wheels.keys.toTypedArray()
        wheelList = wheels.values.toTypedArray()
        wheelTicks = BooleanArray(wheelIds.size) { i -> ws.first { it.id == wheelIds[i] }.wheel.tick }
        dials = buttons.filter { it.slide == SlideMode.DIAL }.associate { it.id to Dial(it.id, JogDial(it.dial), it.dial.tick) }
        dialList = dials.values.toTypedArray()
    }

    /**
     * The touch mappings in use are [ms]. [firesItself]: a step may fire that mapping directly.
     * [minPulseNs]: the shortest press. [passes]: that button's fingers run the touchpad's inputs.
     */
    fun use(ms: List<Mapping>, minPulseNs: Long, passes: (String) -> Boolean, firesItself: (Mapping) -> Boolean) {
        if (!any) return
        for ((id, wheel) in wheels) {
            wheel.mapped = ms.any { (it.source as? InputSource.WheelSlot)?.id == id }
            wheel.flicks = !passes(id) && ms.none { m -> slides(m.source, id) }
        }
        for (d in dialList) for (way in SpinWay.entries) {
            val mine = ms.filter { it.source == InputSource.Spin(d.id, way) }
            // Steps turned for what it mapped before must not press what it maps now.
            if (mine != d.mapped[way.ordinal]) d.jog.dropWaiting()
            d.mapped[way.ordinal] = mine
            d.direct[way.ordinal] = mine.filter(firesItself)
            d.pressed[way.ordinal] = mine.any { !firesItself(it) || it.buzz }
            d.jog.periodNs[way.ordinal] = mine.maxOfOrNull { periodOf(it.options, minPulseNs) } ?: 0L
        }
    }

    /** [s] is something button [id] does with a finger that slides (not its touches in place). */
    private fun slides(s: InputSource, id: String): Boolean =
        s is InputSource.Surface && s.id == id && s.fingers == 1 && s.input !in IN_PLACE

    /** How long a press with [o] takes until the next may start, so that steps never run into each other. */
    private fun periodOf(o: MapOptions?, minPulseNs: Long): Long {
        if (o == null) return 0L
        val hold = max(o.minHoldMs * MS, minPulseNs)
        val presses = if (o.mode == How.REPEAT) 2 * o.repeat.coerceIn(MapOptions.MIN_REPEAT, MapOptions.MAX_REPEAT) - 1 else 1
        return o.startDelayMs * MS + hold * presses + o.endDelayMs * MS + minPulseNs
    }

    fun setPxPerDp(v: Float) {
        for (w in wheelList) w.pxPerDp = v
        for (d in dialList) d.jog.pxPerDp = v
    }

    fun setArea(w: Float, h: Float) {
        for (wheel in wheelList) { wheel.areaW = w; wheel.areaH = h }
    }

    fun reset() {
        for (w in wheelList) w.reset()
        for (d in dialList) d.jog.reset()
    }

    fun value(s: InputSource.WheelSlot): Boolean = wheels[s.id]?.on(s.slot) == true

    fun value(s: InputSource.Spin): Boolean = dials[s.id]?.jog?.on(s.way) == true

    fun due(now: Long, minPulseNs: Long): Boolean {
        for (w in wheelList) if (w.due(now, minPulseNs)) return true
        for (d in dialList) if (d.jog.due(now, minPulseNs)) return true
        return false
    }

    fun deadline(minPulseNs: Long): Long {
        var t = Long.MAX_VALUE
        for (w in wheelList) t = min(t, w.deadline(minPulseNs))
        for (d in dialList) t = min(t, d.jog.deadline(minPulseNs))
        return t
    }

    fun resolve(now: Long, minPulseNs: Long) {
        for (w in wheelList) { w.resolve(now); w.endPulse(now, minPulseNs) }
        for (d in dialList) d.jog.resolve(now, minPulseNs)
    }

    fun markSeen() {
        for (w in wheelList) w.markSeen()
        for (d in dialList) d.jog.markSeen()
    }

    /** [tick] for each control whose wheel moved to another slot or whose dial stepped since the last call: one per snapshot, however fast. */
    inline fun drainTicks(tick: (String) -> Unit) {
        for (i in wheelList.indices) if (wheelList[i].takeTicks() > 0 && wheelTicks[i]) tick(wheelIds[i])
        for (d in dialList) if (d.jog.takeTicks() > 0 && d.ticks) tick(d.id)
    }

    private companion object {
        const val MS = 1_000_000L

        /** One-finger inputs a finger needn't slide for. */
        val IN_PLACE = setOf(
            SurfaceInput.HOLD, SurfaceInput.PRESS, SurfaceInput.TAP, SurfaceInput.LONG_PRESS, SurfaceInput.RELEASE, SurfaceInput.DOUBLE_TAP,
        )
    }
}

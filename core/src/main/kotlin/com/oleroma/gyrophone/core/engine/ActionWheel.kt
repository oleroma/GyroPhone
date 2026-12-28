package com.oleroma.gyrophone.core.engine

import com.oleroma.gyrophone.core.model.WheelFire
import com.oleroma.gyrophone.core.model.WheelSettings
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/** Where an action wheel's slots are: shared by the engine ([ActionWheel]) and the drawing. */
object WheelGeometry {
    /** Degrees clockwise from straight up (0..360) of the way ([dx], [dy]) (screen axes, y down). */
    fun angle(dx: Float, dy: Float): Float {
        val a = Math.toDegrees(atan2(dx.toDouble(), -dy.toDouble())).toFloat()
        return if (a < 0f) a + FULL_TURN else a
    }

    /** [degrees] as the shortest turn, -180..180. */
    fun wrap(degrees: Float): Float {
        var d = degrees % FULL_TURN
        if (d > FULL_TURN / 2) d -= FULL_TURN
        if (d < -FULL_TURN / 2) d += FULL_TURN
        return d
    }

    /**
     * The slot of [count] at [angle] ([WheelGeometry.angle]). The slot pointed at now ([current], -1 =
     * none) keeps a little more than its own share, so a finger resting on an edge does not flicker.
     */
    fun slotAt(angle: Float, count: Int, current: Int = -1): Int {
        val width = FULL_TURN / count
        if (current in 0 until count) {
            val keep = width / 2 + min(MAX_KEEP_DEGREES, width * KEEP_SHARE)
            if (abs(wrap(angle - current * width)) <= keep) return current
        }
        return (angle / width).roundToInt() % count
    }

    /**
     * How far (px) a finger that opened the wheel at ([x], [y]) slides toward ([dx], [dy]) to point at
     * a slot: [full], less where the pad area ([w] × [h]; 0 = unknown) ends sooner, so the slots
     * toward a near edge can be reached too, but at least [least].
     */
    fun reach(x: Float, y: Float, dx: Float, dy: Float, w: Float, h: Float, full: Float, least: Float): Float {
        if (w <= 0f || h <= 0f) return full
        val d = hypot(dx, dy)
        if (d <= 0f) return full
        var room = Float.MAX_VALUE
        if (dx > 0f) room = min(room, (w - x) * d / dx) else if (dx < 0f) room = min(room, x * d / -dx)
        if (dy > 0f) room = min(room, (h - y) * d / dy) else if (dy < 0f) room = min(room, y * d / -dy)
        return (room / 2).coerceIn(least, full)
    }

    /** Where a wheel of radius [r] opened at [at] is drawn along a side of [size]: wholly on it, or in its middle when it does not fit. */
    fun drawnAt(at: Float, r: Float, size: Float): Float = if (size <= 2 * r) size / 2 else at.coerceIn(r, size - r)

    const val FULL_TURN = 360f
    private const val MAX_KEEP_DEGREES = 4f
    private const val KEEP_SHARE = 0.15f
}

/**
 * One touch button's action wheel ([WheelSettings]). The first finger on the button waits
 * [WheelSettings.delayMs], then the wheel opens where it is; from there the way it slides points at
 * a slot, whatever the wheel's drawing does near an edge. Under the engine's lock; allocates nothing.
 */
class ActionWheel(private val settings: WheelSettings) {
    private enum class Phase {
        IDLE, WAITING, OPEN,

        /** This touch is a swipe or belongs to nothing: no wheel until the finger lifts. */
        GIVEN_UP,
    }

    private val count = settings.count
    private val delayNs = settings.delayMs.coerceIn(0, WheelSettings.MAX_DELAY_MS) * 1_000_000L
    private val pointing = settings.fire == WheelFire.POINTING

    var pxPerDp = 1f

    /** The pad area in px; 0 = unknown. */
    var areaW = 0f
    var areaH = 0f

    /** The button's Tap time: a shorter touch that points at nothing stays the button's tap. */
    var tapNs = DEFAULT_TAP_NS

    /** Some slot is mapped in the layers in use: else the button has no wheel. */
    var mapped = false

    /** The button does nothing with a slide itself, so a flick before the delay opens the wheel at once. */
    var flicks = true

    private var phase = Phase.IDLE
    private var pointer = 0L
    private var downNs = 0L
    private var pointedNs = 0L

    /** The slot pointed at was in a snapshot. */
    private var shown = false

    private var pulse = NONE
    private var pulseNs = 0L
    private var pulseSeen = false

    /** Where the wheel opened (while waiting: where the finger landed), px. */
    var originX = 0f; private set
    var originY = 0f; private set

    /** The finger, px. */
    var x = 0f; private set
    var y = 0f; private set

    /** The slot pointed at, [WheelSettings.CENTER] in the middle, [NONE] while the wheel is not open. */
    var pointed = NONE; private set

    /** The slot the last wheel fired as the finger let go; [NONE] = cancelled. */
    var fired = NONE; private set

    /** The finger is the wheel's alone now: the button's taps, swipes and long press no longer get it. */
    var claimed = false; private set

    /** When it became so: just before the Tap time ran out if that is why, however late it is noticed, so the button's long press never starts. */
    var claimNs = 0L; private set

    /** Slot changes to tick for since [takeTicks]. */
    private var ticks = 0

    val open: Boolean get() = phase == Phase.OPEN

    fun owns(p: Long): Boolean = phase != Phase.IDLE && pointer == p

    fun down(p: Long, px: Float, py: Float, now: Long) {
        // A second finger never touches the first one's wheel.
        if (phase != Phase.IDLE || !mapped) return
        // Nothing sent it in time (no PC): it must not fire late.
        if (pulse != NONE && !pulseSeen) pulse = NONE
        phase = Phase.WAITING
        pointer = p; downNs = now
        originX = px; originY = py; x = px; y = py
        claimed = false
        if (delayNs == 0L) open()
    }

    fun move(p: Long, px: Float, py: Float, now: Long) {
        if (!owns(p)) return
        resolve(now)
        x = px; y = py
        val far = hypot(px - originX, py - originY)
        if (phase == Phase.WAITING && far > FLICK_DP * pxPerDp) {
            if (flicks) open() else phase = Phase.GIVEN_UP
        }
        if (phase != Phase.OPEN) return
        point(now)
        if (!claimed && (pointed >= 0 || far > STILL_DP * pxPerDp)) {
            claimed = true; claimNs = now
        }
    }

    /** The finger lifted: what it points at fires; in the middle only a mapped middle slot, and never for a tap. */
    fun up(p: Long, now: Long, minPulseNs: Long) {
        if (!owns(p)) return
        resolve(now)
        if (phase == Phase.OPEN) {
            val slot = if (firable(pointed)) pointed else NONE
            fired = slot
            if (slot != NONE && !pointing) startPulse(slot, now, seen = false)
            // Held as long as pointed at, but at least one press long.
            else if (slot != NONE && (!shown || now - pointedNs < minPulseNs)) startPulse(slot, pointedNs, seen = shown)
        }
        end()
    }

    /** The system took the finger: nothing fires. */
    fun cancel(p: Long) {
        if (!owns(p)) return
        fired = NONE
        end()
    }

    fun reset() {
        end(); pulse = NONE; fired = NONE; ticks = 0
    }

    private fun end() {
        phase = Phase.IDLE; pointed = NONE; claimed = false
    }

    private fun open() {
        phase = Phase.OPEN; pointed = WheelSettings.CENTER; pointedNs = downNs; shown = false
    }

    private fun startPulse(slot: Int, now: Long, seen: Boolean) {
        pulse = slot; pulseNs = now; pulseSeen = seen
    }

    private fun firable(slot: Int) = slot >= 0 || (slot == WheelSettings.CENTER && settings.center && claimed)

    private fun point(now: Long) {
        val dx = x - originX
        val dy = y - originY
        val reach = WheelGeometry.reach(originX, originY, dx, dy, areaW, areaH, REACH_DP * pxPerDp, MIN_REACH_DP * pxPerDp)
        val back = if (pointed >= 0) BACK_SHARE else 1f
        val slot = if (hypot(dx, dy) < reach * back) WheelSettings.CENTER
        else WheelGeometry.slotAt(WheelGeometry.angle(dx, dy), count, pointed)
        if (slot == pointed) return
        pointed = slot; pointedNs = now; shown = false
        if (slot >= 0) ticks++
    }

    /** What time alone changes: the wheel opens where the finger is by then, and past the Tap time the touch is its own. */
    fun resolve(now: Long) {
        if (phase == Phase.WAITING && now - downNs >= delayNs) {
            originX = x; originY = y
            open()
        }
        if (phase == Phase.OPEN && !claimed && now - downNs >= tapNs) {
            claimed = true
            claimNs = if (delayNs < tapNs) downNs + tapNs - 1 else now
            if (pointed == WheelSettings.CENTER) { pointedNs = now; shown = false }
        }
    }

    /** Ends a pulse a snapshot has shown for long enough. */
    fun endPulse(now: Long, minPulseNs: Long) {
        if (pulseDone(now, minPulseNs)) pulse = NONE
    }

    private fun pulseDone(now: Long, minPulseNs: Long) = pulse != NONE && pulseSeen && now - pulseNs >= minPulseNs

    fun due(now: Long, minPulseNs: Long): Boolean = now >= timer() || pulseDone(now, minPulseNs)

    private fun timer(): Long = when {
        phase == Phase.WAITING -> downNs + delayNs
        phase == Phase.OPEN && !claimed -> downNs + tapNs
        else -> Long.MAX_VALUE
    }

    /** When it next changes without input; Long.MAX_VALUE = never. */
    fun deadline(minPulseNs: Long): Long = min(timer(), if (pulse == NONE) Long.MAX_VALUE else pulseNs + minPulseNs)

    /** Slot [slot] is pressed. */
    fun on(slot: Int): Boolean = pulse == slot || (pointing && phase == Phase.OPEN && pointed == slot && firable(slot))

    /** A snapshot has the slots as they are now. */
    fun markSeen() {
        if (pulse != NONE) pulseSeen = true
        if (phase == Phase.OPEN) shown = true
    }

    /** Slot changes since the last call. */
    fun takeTicks(): Int = ticks.also { ticks = 0 }

    companion object {
        /** [pointed]: the wheel is not open. */
        const val NONE = -2

        /** How far the finger slides from where the wheel opened to point at a slot; less near an edge. */
        const val REACH_DP = 26f
        const val MIN_REACH_DP = 6f

        /** Pointing at a slot, the finger is back in the middle at this share of the reach. */
        private const val BACK_SHARE = 0.7f

        /** Past this before the delay a touch is a flick (or the button's own swipe). */
        const val FLICK_DP = 14f

        /** Past this with the wheel open the touch is no tap. */
        private const val STILL_DP = 8f
        private const val DEFAULT_TAP_NS = 250_000_000L
    }
}

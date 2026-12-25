package com.oleroma.gyrophone.core.engine

import com.oleroma.gyrophone.core.model.DialSettings
import com.oleroma.gyrophone.core.model.SpinWay
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/**
 * One touch button that is a dial ([DialSettings]): the first finger on it turns it round the
 * button's centre, in steps. A step fires at once ([move] returns them), or for what must be held a
 * moment (a key) as one press each, in order ([queue]). Under the engine's lock; allocates nothing.
 */
class JogDial(settings: DialSettings) {
    private val stepDegrees = WheelGeometry.FULL_TURN / settings.count

    var pxPerDp = 1f

    private var active = false
    private var pointer = 0L
    private var cx = 0f
    private var cy = 0f
    private var dead = 0f
    private var downX = 0f
    private var downY = 0f
    private var lastAngle = Float.NaN

    /** Turned since the last step, degrees. */
    private var turned = 0f

    /** The dial's position in degrees, clockwise from the top; stays where the last finger left it. */
    var position = 0f; private set

    /** The finger has turned the dial: it is the dial's alone now, no tap or swipe. */
    var claimed = false; private set

    val touched: Boolean get() = active

    private var ticks = 0

    fun owns(p: Long): Boolean = active && pointer == p

    /** A finger landed at ([px], [py]) on the button, whose centre is ([centerX], [centerY]) and half size [half]. */
    fun down(p: Long, px: Float, py: Float, centerX: Float, centerY: Float, half: Float) {
        if (active) return
        active = true; pointer = p
        cx = centerX; cy = centerY
        dead = max(half * DEAD_SHARE, DEAD_DP * pxPerDp)
        downX = px; downY = py
        turned = 0f; claimed = false
        lastAngle = angleAt(px, py)
    }

    /** NaN in the middle, where a small move would be a wild turn. */
    private fun angleAt(px: Float, py: Float): Float =
        if (hypot(px - cx, py - cy) < dead) Float.NaN else WheelGeometry.angle(px - cx, py - cy)

    /** The finger moved: the steps it turned, clockwise ones positive. */
    fun move(p: Long, px: Float, py: Float): Int {
        if (!owns(p)) return 0
        val angle = angleAt(px, py)
        val last = lastAngle
        lastAngle = angle
        if (angle.isNaN() || last.isNaN()) return 0
        val delta = WheelGeometry.wrap(angle - last)
        turned += delta
        // A resting finger's jitter turns nothing; once it moves, all it turned since it landed counts.
        if (!claimed) {
            if (hypot(px - downX, py - downY) < START_DP * pxPerDp) return 0
            claimed = true
            position += turned
        } else position += delta
        position %= WheelGeometry.FULL_TURN
        val steps = ((turned + (if (turned < 0) -ROUNDING else ROUNDING)) / stepDegrees).toInt()
        turned -= steps * stepDegrees
        ticks += abs(steps)
        return steps
    }

    /** The finger lifted or was cancelled; steps already turned still play. */
    fun up(p: Long) {
        if (owns(p)) { active = false; claimed = false }
    }

    fun reset() {
        active = false; claimed = false; waiting = 0; on = false; ticks = 0; gapEndNs = Long.MIN_VALUE
    }

    /** Steps turned since the last call. */
    fun takeTicks(): Int = ticks.also { ticks = 0 }

    // ---- Steps as presses ----

    /** The steps to press, oldest first from [first]: 1 clockwise, -1 counter-clockwise. */
    private val steps = ByteArray(MAX_WAITING)
    private var first = 0
    private var waiting = 0

    /** The oldest one is pressed. */
    private var on = false
    private var onNs = 0L
    private var seen = false

    /** After a press: it shows as let go until then, and in a snapshot. */
    private var gapEndNs = Long.MIN_VALUE
    private var gapSeen = true

    /** How long after its press began a way's next step may press ([SpinWay.ordinal]): what a delay or Repeat needs. 0 = a press and its gap. */
    val periodNs = LongArray(SpinWay.entries.size)

    /** Presses [n] steps (their sign the way) one after another. */
    fun queue(n: Int, now: Long) {
        if (n == 0) return
        // Nothing sends them (no PC): they must not play late.
        if (on && !seen && now - onNs > STALE_NS) { waiting = 0; on = false }
        val way = if (n > 0) 1 else -1
        repeat(abs(n)) {
            if (waiting == MAX_WAITING) return@repeat
            steps[(first + waiting++) % MAX_WAITING] = way.toByte()
        }
        startNext(now)
    }

    /** Forgets the steps not pressed yet; the one pressed now ends as usual. */
    fun dropWaiting() {
        waiting = if (on) 1 else 0
    }

    private fun startNext(now: Long) {
        if (on || waiting == 0 || !gapSeen || now < gapEndNs) return
        on = true; onNs = now; seen = false
    }

    /** With several waiting, plain presses play faster, so a quick spin does not run on long after it. */
    private fun pressNs(minPulseNs: Long): Long =
        if (waiting > CATCH_UP && periodNs[frontWay.ordinal] == 0L) minPulseNs / 2 else minPulseNs

    private val frontWay: SpinWay get() = if (steps[first] > 0) SpinWay.CLOCKWISE else SpinWay.COUNTER

    /** Ends a press that was seen long enough and starts the next. */
    fun resolve(now: Long, minPulseNs: Long) {
        if (on && seen && now - onNs >= pressNs(minPulseNs)) {
            gapEndNs = max(now + pressNs(minPulseNs), onNs + periodNs[frontWay.ordinal])
            gapSeen = false
            on = false
            first = (first + 1) % MAX_WAITING; waiting--
        }
        startNext(now)
    }

    fun due(now: Long, minPulseNs: Long): Boolean =
        if (on) seen && now - onNs >= pressNs(minPulseNs) else waiting > 0 && gapSeen && now >= gapEndNs

    /** When the steps next change without input; Long.MAX_VALUE = never. */
    fun deadline(minPulseNs: Long): Long = when {
        on -> onNs + pressNs(minPulseNs)
        waiting > 0 -> gapEndNs
        else -> Long.MAX_VALUE
    }

    /** A step turning [way] is pressed. */
    fun on(way: SpinWay): Boolean = on && frontWay == way

    fun markSeen() {
        if (on) seen = true else gapSeen = true
    }

    companion object {
        /** The dead middle: this share of the button's half size, at least [DEAD_DP]. */
        const val DEAD_SHARE = 0.2f
        const val DEAD_DP = 10f

        /** The finger moves this far from where it landed before the dial turns. */
        const val START_DP = 6f

        /** Degrees a step may be short of by rounding. */
        private const val ROUNDING = 0.01f

        /** Steps past this are dropped: a dial still pressing seconds after the finger left would be worse. */
        private const val MAX_WAITING = 64
        private const val CATCH_UP = 3
        private const val STALE_NS = 500_000_000L
    }
}

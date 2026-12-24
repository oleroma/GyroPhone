package com.oleroma.gyrophone.core.engine

import com.oleroma.gyrophone.core.hid.MouseState
import com.oleroma.gyrophone.core.model.MouseMotion
import com.oleroma.gyrophone.core.model.StickSpeed
import kotlin.math.abs
import kotlin.math.min

/**
 * Sticks and tilt moving the mouse at a speed ([com.oleroma.gyrophone.core.model.OutputTarget.MouseAxis.stick]).
 * Each snapshot sums the speeds wanted now ([add]) and [step] turns the time since the last one into
 * whole counts, keeping the part left over. A deflection just seen moves one [STEP_NS]'s worth at once
 * rather than waiting for the next step; the last part step before it is let go is not sent in return.
 * Not thread-safe (the engine's lock).
 */
internal class StickMouse {
    /** What [step] moved, by [MouseMotion] ordinal: counts, or wheel units. */
    val out = IntArray(MouseMotion.entries.size)

    /** Units per second wanted by the inputs added since the last [step]. */
    private val speed = FloatArray(out.size)
    private val rest = DoubleArray(out.size)
    private var lastNs = 0L

    /** Something moved in the last [step]: the next is due [STEP_NS] later ([deadline]). */
    var moving = false
        private set

    /**
     * An input at [value] (-1..1, + right or down) of a stick pushed [push] (0..1) in all moves
     * [motion] times [scale] by [s], in a game of [countsPer360] (0 = unknown).
     */
    fun add(motion: MouseMotion, value: Float, push: Float, scale: Float, s: StickSpeed, countsPer360: Float) {
        if (value == 0f || push <= 0f) return
        // The curve is the whole stick's, so it bends no diagonal.
        val v = value * (s.curve.apply(min(1f, push)) / push) * scale
        speed[motion.ordinal] += when (motion) {
            MouseMotion.MOVE_X, MouseMotion.MOVE_Y ->
                v * if (countsPer360 > 0f) s.degPerS * countsPer360 / 360f else s.countsPerS
            // Pushed up it scrolls up.
            MouseMotion.WHEEL -> -v * s.notchesPerS * MouseState.WHEEL_UNIT
            MouseMotion.HWHEEL -> v * s.notchesPerS * MouseState.WHEEL_UNIT
        }
    }

    /** Works out [out] for the time up to [now] and forgets the speeds added; false = nothing pushed. */
    fun step(now: Long): Boolean {
        var any = false
        for (i in speed.indices) if (abs(speed[i]) > 0f) any = true
        if (!any) {
            moving = false
            return false
        }
        // After a stall (nothing sent for a while) it goes on from here rather than jumping ahead.
        val dt = if (moving) now - lastNs else STEP_NS
        val seconds = (if (dt > MAX_GAP_NS) STEP_NS else dt) / 1e9
        moving = true
        lastNs = now
        for (i in speed.indices) {
            val total = rest[i] + speed[i] * seconds
            val whole = total.toInt()
            out[i] = whole
            rest[i] = total - whole
            speed[i] = 0f
        }
        return true
    }

    /** When the next [step] is due; [Long.MAX_VALUE] while nothing is pushed. */
    fun deadline(): Long = if (moving) lastNs + STEP_NS else Long.MAX_VALUE

    fun reset() {
        moving = false
        speed.fill(0f); rest.fill(0.0)
    }

    companion object {
        /** A pushed stick moves the mouse at least this often: as a touchpad's glide does. */
        const val STEP_NS = Touchpad.GLIDE_STEP_NS
        const val MAX_GAP_NS = 100_000_000L
    }
}

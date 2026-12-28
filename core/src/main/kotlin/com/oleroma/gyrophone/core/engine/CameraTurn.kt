package com.oleroma.gyrophone.core.engine

import com.oleroma.gyrophone.core.model.Direction
import com.oleroma.gyrophone.core.model.OutputTarget

/**
 * Camera turns by degrees ([OutputTarget.Turn]), as mouse counts: at once, or evenly over a time.
 * Turns add up (two 90° in a row are 180°), and the part of a count left over goes to the next, so
 * four 90° turns end within a count of where they began. Not thread-safe (the engine's lock).
 */
internal class CameraTurn {
    private class Run {
        var total = 0.0
        var sent = 0.0
        var startNs = 0L
        var overNs = 0L
        var x = true
    }

    private val runs = ArrayList<Run>()

    /** Turns done, kept for the next ones. */
    private val spare = ArrayList<Run>()
    private var restX = 0.0
    private var restY = 0.0
    private var lastNs = 0L

    /** Whole counts to move now, worked out by [start] and [step]; the caller takes them ([take]). */
    var dx = 0
        private set
    var dy = 0
        private set

    val turning: Boolean get() = runs.isNotEmpty()

    /** Starts [t] at [now] in a game of [countsPer360]; unknown (0), nothing turns. */
    fun start(t: OutputTarget.Turn, countsPer360: Float, now: Long) {
        if (countsPer360 <= 0f) return
        val degrees = t.degrees.coerceIn(0f, OutputTarget.Turn.MAX_DEGREES)
        val sign = if (t.way == Direction.LEFT || t.way == Direction.UP) -1 else 1
        val counts = sign * degrees.toDouble() * countsPer360 / 360.0
        val overNs = t.overMs.coerceIn(0, OutputTarget.Turn.MAX_OVER_MS) * 1_000_000L
        if (overNs == 0L || runs.size == MAX_RUNS) {
            move(counts, t.way.x)
            return
        }
        val r = if (spare.isEmpty()) Run() else spare.removeAt(spare.size - 1)
        r.total = counts; r.sent = 0.0; r.startNs = now; r.overNs = overNs; r.x = t.way.x
        if (runs.isEmpty()) lastNs = now
        runs.add(r)
    }

    /** Moves every turn under way to where it should be at [now]. */
    fun step(now: Long) {
        lastNs = now
        for (i in runs.indices.reversed()) {
            val r = runs[i]
            val done = ((now - r.startNs).toDouble() / r.overNs).coerceIn(0.0, 1.0)
            val at = r.total * done
            move(at - r.sent, r.x)
            r.sent = at
            if (done >= 1.0) spare.add(runs.removeAt(i))
        }
    }

    private fun move(counts: Double, x: Boolean) {
        val total = (if (x) restX else restY) + counts
        val whole = total.toInt()
        if (x) {
            dx += whole; restX = total - whole
        } else {
            dy += whole; restY = total - whole
        }
    }

    /** [dx] and [dy] were sent. */
    fun take() {
        dx = 0; dy = 0
    }

    fun deadline(): Long = if (runs.isEmpty()) Long.MAX_VALUE else lastNs + StickMouse.STEP_NS

    fun reset() {
        runs.clear()
        restX = 0.0; restY = 0.0
        take()
    }

    private companion object {
        /** More turns at once than this go at once instead of over their time. */
        const val MAX_RUNS = 8
    }
}

package com.oleroma.gyrophone.core.engine

import com.oleroma.gyrophone.core.hid.HidUsage
import com.oleroma.gyrophone.core.model.OutputTarget
import com.oleroma.gyrophone.core.model.SequenceStep
import com.oleroma.gyrophone.core.model.StepKind
import kotlin.math.max
import kotlin.math.min

/**
 * Plays lists of steps ([OutputTarget.Sequence], a [OutputTarget.TypeText]'s taps), several at once,
 * each to its end and never again. It has no thread: the engine calls [advance] from its snapshots,
 * which come when [deadline] says, and holds what [forEachHeld] gives like any other mapping's
 * output, so a key two of them (or a button) hold stays down until the last lets go.
 *
 * What the PC must see is timed from the snapshot that showed it: a press lasts at least the pulse
 * [advance] is given, and so does the gap before the same output is pressed again or, once a modifier
 * was let go, before the next press (the PC companion presses new keys before it lets go of old ones,
 * so a late Shift would stick to it). Waits run on the ideal clock, so those delays don't add up.
 * Not thread-safe (the engine's lock).
 */
internal class SequencePlayer(
    /** Fires a step's output that isn't held ([SequenceStep.fires]). */
    private val fire: (OutputTarget) -> Unit,
) {
    /** One output a run has pressed: down since [downNs], or let go at [upNs]. */
    private class Held {
        var target: OutputTarget? = null
        var down = false
        var downNs = 0L
        var upNs = 0L
    }

    private inner class Run {
        lateinit var of: OutputTarget
        var steps: List<SequenceStep> = emptyList()
        var batch = 0
        var startNs = 0L

        /** Where the steps before [at] ended by their own times. */
        var clockNs = 0L
        var at = 0

        /** The step [at] is under way (a tap's press, a wait) until [stepEndNs]. */
        var inStep = false
        var stepEndNs = 0L
        var modifierUpNs = 0L
        var dueNs = 0L
        val held = ArrayList<Held>()
        var heldSize = 0

        fun start(of: OutputTarget, steps: List<SequenceStep>, batch: Int, now: Long) {
            this.of = of; this.steps = steps; this.batch = batch
            startNs = now; clockNs = now; dueNs = now
            at = 0; inStep = false; heldSize = 0
            modifierUpNs = LONG_AGO
        }

        fun entry(t: OutputTarget): Held {
            for (i in 0 until heldSize) if (held[i].target == t) return held[i]
            if (heldSize == held.size) held.add(Held())
            return held[heldSize++].also { it.target = t; it.down = false; it.upNs = LONG_AGO }
        }

        /** Presses [e] at [now]; false = not yet, wait until [dueNs]. */
        fun press(e: Held, now: Long, pulse: Long): Boolean {
            val ready = max(e.upNs, modifierUpNs) + pulse
            if (now < ready) {
                dueNs = ready
                return false
            }
            e.down = true; e.downNs = now
            catchUp(now)
            return true
        }

        fun release(e: Held, now: Long) {
            e.down = false; e.upNs = now
            val t = e.target
            if (t is OutputTarget.Key && HidUsage.isModifier(t.usage)) modifierUpNs = now
        }

        /** After a stall the clock goes on from [now]: the waits to come keep their length. */
        fun catchUp(now: Long) {
            if (now - clockNs > MAX_LATE_NS) clockNs = now
        }

        /** Runs the steps due by [now]; true once it is over with everything let go. */
        fun advance(now: Long, pulse: Long): Boolean {
            if (now - startNs >= MAX_TOTAL_NS) return true
            while (at < steps.size) {
                val s = steps[at]
                val t = s.target
                val done = when {
                    s.kind == StepKind.WAIT -> wait(s, now)
                    t == null || !SequenceStep.takes(s.kind, t) -> true
                    s.kind == StepKind.TAP && SequenceStep.fires(t) -> {
                        fire(t)
                        true
                    }
                    s.kind == StepKind.TAP -> tap(s, entry(t), now, pulse)
                    s.kind == StepKind.PRESS -> entry(t).let { it.down || press(it, now, pulse) }
                    else -> let(entry(t), now, pulse)
                }
                if (!done) {
                    dueNs = min(dueNs, startNs + MAX_TOTAL_NS)
                    return false
                }
                at++
            }
            // The end lets go of what is still down, once each press has been shown long enough.
            var last = 0L
            for (i in 0 until heldSize) if (held[i].down) last = max(last, held[i].downNs + pulse)
            dueNs = last
            return now >= last
        }

        private fun wait(s: SequenceStep, now: Long): Boolean {
            if (!inStep) {
                catchUp(now)
                stepEndNs = clockNs + msOf(s)
                inStep = true
            }
            return ended(now)
        }

        /** The step under way is over at [now]; else [dueNs] says when. */
        private fun ended(now: Long): Boolean {
            if (now < stepEndNs) {
                dueNs = stepEndNs
                return false
            }
            clockNs = stepEndNs
            inStep = false
            return true
        }

        private fun tap(s: SequenceStep, e: Held, now: Long, pulse: Long): Boolean {
            if (!inStep) {
                if (!e.down && !press(e, now, pulse)) return false
                stepEndNs = max(clockNs + msOf(s), e.downNs + pulse)
                inStep = true
            }
            if (!ended(now)) return false
            release(e, now)
            return true
        }

        private fun let(e: Held, now: Long, pulse: Long): Boolean {
            if (!e.down) return true
            val ready = e.downNs + pulse
            if (now < ready) {
                dueNs = ready
                return false
            }
            release(e, now)
            return true
        }

        private fun msOf(s: SequenceStep): Long = s.ms.coerceIn(0, SequenceStep.MAX_STEP_MS) * 1_000_000L
    }

    private val runs = ArrayList<Run>()

    /** Runs that are over, kept for the next ones. */
    private val spare = ArrayList<Run>()

    val playing: Boolean get() = runs.isNotEmpty()

    /**
     * Plays [steps] once for the action [of], pressed at [now] in input event [batch] (see
     * [cancelBefore]). Does nothing while [of] still plays, or with [MAX_RUNS] playing.
     */
    fun start(of: OutputTarget, steps: List<SequenceStep>, batch: Int, now: Long) {
        if (steps.isEmpty() || runs.size == MAX_RUNS) return
        for (i in runs.indices) if (runs[i].of == of) return
        val r = if (spare.isEmpty()) Run() else spare.removeAt(spare.size - 1)
        r.start(of, steps, batch, now)
        runs.add(r)
    }

    /** Runs every sequence's steps due by [now]; each press shows for at least [pulse] ns. */
    fun advance(now: Long, pulse: Long) {
        for (i in runs.indices.reversed()) if (runs[i].advance(now, pulse)) stop(i)
    }

    /** Gives [block] each output the sequences hold down now. */
    fun forEachHeld(block: (OutputTarget) -> Unit) {
        for (i in runs.indices) {
            val r = runs[i]
            for (k in 0 until r.heldSize) if (r.held[k].down) block(r.held[k].target!!)
        }
    }

    /** When [advance] is due next; [Long.MAX_VALUE] with nothing playing. */
    fun deadline(): Long {
        var d = Long.MAX_VALUE
        for (i in runs.indices) d = min(d, runs[i].dueNs)
        return d
    }

    /** The action [of] stops where it is, everything it holds let go. */
    fun cancel(of: OutputTarget) {
        for (i in runs.indices.reversed()) if (runs[i].of == of) stop(i)
    }

    /** Stops every sequence but those the input event [batch] itself started (a button that changes the layer and plays one). */
    fun cancelBefore(batch: Int) {
        for (i in runs.indices.reversed()) if (runs[i].batch != batch) stop(i)
    }

    fun reset() {
        for (i in runs.indices.reversed()) stop(i)
    }

    private fun stop(i: Int) {
        val r = runs.removeAt(i)
        r.heldSize = 0
        spare.add(r)
    }

    private companion object {
        /** Sequences playing at once; one more pressed meanwhile does nothing. */
        const val MAX_RUNS = 8
        const val MAX_TOTAL_NS = SequenceStep.MAX_TOTAL_MS * 1_000_000L

        /** Later than this behind its own clock, a sequence goes on from now ([Run.catchUp]). */
        const val MAX_LATE_NS = 30_000_000L

        /** Before any clock's now, far enough from overflow to add a pulse to. */
        const val LONG_AGO = Long.MIN_VALUE / 4
    }
}

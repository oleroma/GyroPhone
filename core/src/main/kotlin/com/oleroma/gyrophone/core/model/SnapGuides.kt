package com.oleroma.gyrophone.core.model

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** A line edit mode draws while a control lines up with something. Lengths in px of the pad area. */
sealed interface Guide {
    /** An edge, or with [center] the middle, in line with another's: at [at], from [from] to [to] along it. */
    data class Line(val vertical: Boolean, val at: Float, val from: Float, val to: Float, val center: Boolean) : Guide

    /** One of the equal gaps, from [from] to [to] ([across]: left to right), drawn at [at]. */
    data class Gap(val across: Boolean, val from: Float, val to: Float, val at: Float) : Guide

    /** A width ([across]) or height the same as another's, from [from] to [to], measured at the edge [at]. */
    data class Same(val across: Boolean, val from: Float, val to: Float, val at: Float) : Guide
}

/**
 * Edit mode's smart guides for one drag or pinch: what moves is pulled the last [stick] px onto a line
 * with the edges and middles of [others] and the pad ([area]), or to the gap or size its neighbours
 * have. It stays there until the finger is [release] px away, so it lets go when pulled on.
 *
 * Made once as the gesture starts (all that depends on the others is worked out then); each step only
 * runs over those arrays.
 */
class SnapGuides(others: List<PadBox>, area: PadArea, stick: Float, release: Float) {
    private val across = Axis(others.map { it.left }, others.map { it.right }, others.map { it.top }, others.map { it.bottom }, area.width, area.height)
    private val down = Axis(others.map { it.top }, others.map { it.bottom }, others.map { it.left }, others.map { it.right }, area.height, area.width)
    private val pullX = Pull(stick, release)
    private val pullY = Pull(stick, release)

    /** A stretched box's right and bottom edges, which stick on their own. */
    private val pullRight = Pull(stick, release)
    private val pullBottom = Pull(stick, release)

    /** The last step stuck to something the one before did not: time for a tick. */
    var caught = false
        private set

    /** [box] (where the finger wants it) moved onto what is near. */
    fun move(box: PadBox): PadBox {
        across.seekMove(pullX, box.left, box.right, box.top, box.bottom)
        down.seekMove(pullY, box.top, box.bottom, box.left, box.right)
        settle()
        return box.moved(pullX.delta, pullY.delta)
    }

    /**
     * A pinched rectangle: with [wide] its left and right edges each stick on their own (none near:
     * its width to a width another has), else it only moves; [high] the same for its height.
     */
    fun stretch(box: PadBox, wide: Boolean, high: Boolean): PadBox {
        if (wide) across.seekStretch(pullX, pullRight, box.left, box.right)
        else across.seekMove(pullX, box.left, box.right, box.top, box.bottom).also { pullRight.clear() }
        if (high) down.seekStretch(pullY, pullBottom, box.top, box.bottom)
        else down.seekMove(pullY, box.top, box.bottom, box.left, box.right).also { pullBottom.clear() }
        settle()
        val (left, right) = stretched(box.left, box.right, wide, pullX, pullRight)
        val (top, bottom) = stretched(box.top, box.bottom, high, pullY, pullBottom)
        return PadBox(left, top, right, bottom)
    }

    /** A pinched box that keeps its shape (a round control, a group): the scale about its middle that puts an edge or its size right. */
    fun zoom(box: PadBox): Float {
        across.seekZoom(pullX, box.left, box.right)
        down.seekZoom(pullY, box.top, box.bottom)
        // One scale can only please one of them: the nearer.
        if (pullX.cost <= pullY.cost) pullY.clear() else pullX.clear()
        settle()
        val width = max(1f, box.width)
        val height = max(1f, box.height)
        return if (pullX.sticks) (width + 2f * pullX.delta) / width else (height + 2f * pullY.delta) / height
    }

    private fun settle() {
        // Every one of them settles (no short cut), so each remembers where it is.
        val fresh = listOf(pullX, pullY, pullRight, pullBottom).count { it.settle() }
        caught = fresh > 0
    }

    private fun stretched(start: Float, end: Float, sized: Boolean, pull: Pull, pullEnd: Pull): Pair<Float, Float> = when {
        !sized -> start + pull.delta to end + pull.delta
        pull.fit == Fit.SIZE -> start - pull.delta to end + pull.delta
        else -> start + pull.delta to end + pullEnd.delta
    }

    /** What [box], as placed, lines up with now; with [sized] also whose size it has. */
    fun guides(box: PadBox, sized: Boolean): List<Guide> {
        val out = ArrayList<Guide>()
        across.addGuides(out, true, box.left, box.right, box.top, box.bottom, sized)
        down.addGuides(out, false, box.top, box.bottom, box.left, box.right, sized)
        return out
    }

    /** What is put in place: an edge, the middle, the gap to a neighbour, or the size. */
    private enum class Fit { START, CENTER, END, GAP, SIZE }

    /** The best place found in this step on one axis, and the one held since the step before, which has a longer pull. */
    private class Pull(private val stick: Float, private val release: Float) {
        var fit: Fit? = null
            private set
        var delta = 0f
            private set
        var cost = Float.MAX_VALUE
            private set
        private var at = 0f
        private var held: Fit? = null
        private var heldAt = 0f
        val sticks: Boolean get() = fit != null

        /** Finds nothing this step. */
        fun clear() {
            fit = null
            delta = 0f
            cost = Float.MAX_VALUE
        }

        /** [what] could be put on [target] by moving [by]. */
        fun offer(what: Fit, target: Float, by: Float) {
            val isHeld = what == held && abs(target - heldAt) < NEAR_PX
            val reach = if (isHeld) release else stick
            if (abs(by) > reach) return
            // About as near, middles win over edges: they line up whatever the sizes.
            val c = abs(by) / reach + if (what == Fit.CENTER) 0f else NOT_CENTER_COST
            if (c >= cost) return
            fit = what
            at = target
            delta = by
            cost = c
        }

        /** Remembers this step's find; true when it is a new one. */
        fun settle(): Boolean {
            val fresh = fit != null && !(fit == held && abs(at - heldAt) < NEAR_PX)
            held = fit
            heldAt = at
            return fresh
        }
    }

    /** One direction: the others' edges along it, and across it (which of them are in the same row). */
    private class Axis(
        starts: List<Float>, ends: List<Float>, crossStarts: List<Float>, crossEnds: List<Float>,
        private val side: Float, private val crossSide: Float,
    ) {
        private val start = starts.toFloatArray()
        private val end = ends.toFloatArray()
        private val crossStart = crossStarts.toFloatArray()
        private val crossEnd = crossEnds.toFloatArray()

        /** Each one's nearest neighbour before and after it in its row; -1 = none. */
        private val before = IntArray(start.size) { neighbour(false, start[it], end[it], crossStart[it], crossEnd[it], it) }
        private val after = IntArray(start.size) { neighbour(true, start[it], end[it], crossStart[it], crossEnd[it], it) }

        private fun center(i: Int) = (start[i] + end[i]) / 2f

        /** The nearest box fully before (or [later], after) s..e whose cross extent meets cs..ce, else -1. */
        private fun neighbour(later: Boolean, s: Float, e: Float, cs: Float, ce: Float, self: Int = -1): Int {
            var best = -1
            for (i in start.indices) {
                if (i == self || crossEnd[i] <= cs || crossStart[i] >= ce) continue
                if (later) {
                    if (start[i] > e && (best < 0 || start[i] < start[best])) best = i
                } else {
                    if (end[i] < s && (best < 0 || end[i] > end[best])) best = i
                }
            }
            return best
        }

        fun seekMove(pull: Pull, s: Float, e: Float, cs: Float, ce: Float) {
            pull.clear()
            val c = (s + e) / 2f
            pull.offer(Fit.CENTER, side / 2f, side / 2f - c)
            for (i in start.indices) pull.offer(Fit.CENTER, center(i), center(i) - c)
            seekEdges(pull, pull, s, e)
            val b = neighbour(false, s, e, cs, ce)
            val a = neighbour(true, s, e, cs, ce)
            if (b >= 0 && a >= 0) offerGap(pull, (end[b] + start[a] - (e - s)) / 2f, s)
            if (b >= 0 && before[b] >= 0) offerGap(pull, end[b] + start[b] - end[before[b]], s)
            if (a >= 0 && after[a] >= 0) offerGap(pull, start[a] - (start[after[a]] - end[a]) - (e - s), s)
        }

        /** [at]: where the start edge would be. */
        private fun offerGap(pull: Pull, at: Float, s: Float) = pull.offer(Fit.GAP, at, at - s)

        private fun seekEdges(starts: Pull, ends: Pull, s: Float, e: Float) {
            starts.offer(Fit.START, 0f, -s)
            ends.offer(Fit.END, side, side - e)
            for (i in start.indices) {
                starts.offer(Fit.START, start[i], start[i] - s)
                ends.offer(Fit.END, end[i], end[i] - e)
            }
        }

        fun seekStretch(starts: Pull, ends: Pull, s: Float, e: Float) {
            starts.clear()
            ends.clear()
            seekEdges(starts, ends, s, e)
            if (!starts.sticks && !ends.sticks) seekSize(starts, e - s)
        }

        /** Each edge moves by the pull's delta, outwards. */
        fun seekZoom(pull: Pull, s: Float, e: Float) {
            pull.clear()
            pull.offer(Fit.START, 0f, s)
            pull.offer(Fit.END, side, side - e)
            for (i in start.indices) {
                pull.offer(Fit.START, start[i], s - start[i])
                pull.offer(Fit.END, end[i], end[i] - e)
            }
            seekSize(pull, e - s)
        }

        private fun seekSize(pull: Pull, size: Float) {
            for (i in start.indices) (end[i] - start[i]).let { pull.offer(Fit.SIZE, it, (it - size) / 2f) }
        }

        fun addGuides(out: MutableList<Guide>, isX: Boolean, s: Float, e: Float, cs: Float, ce: Float, sized: Boolean) {
            val c = (s + e) / 2f
            addLine(out, isX, c, cs, ce, center = true, onPad = side / 2f) { near(center(it), c) }
            // One in line by its middle is shown so, not by its edges too.
            addLine(out, isX, s, cs, ce, center = false, onPad = 0f) { near(start[it], s) && !near(center(it), c) }
            addLine(out, isX, e, cs, ce, center = false, onPad = side) { near(end[it], e) && !near(center(it), c) }
            addGaps(out, isX, s, e, cs, ce)
            if (sized) addSame(out, isX, s, e, cs, ce)
        }

        /** One line through everything that [meets] at [at]; one with the pad ([onPad]) goes all across it. */
        private inline fun addLine(
            out: MutableList<Guide>, isX: Boolean, at: Float, cs: Float, ce: Float, center: Boolean, onPad: Float, meets: (Int) -> Boolean,
        ) {
            var from = cs
            var to = ce
            var any = false
            for (i in start.indices) if (meets(i)) {
                any = true
                from = min(from, crossStart[i])
                to = max(to, crossEnd[i])
            }
            if (near(at, onPad)) out += Guide.Line(isX, onPad, 0f, crossSide, center)
            else if (any) out += Guide.Line(isX, at, from, to, center)
        }

        private fun addGaps(out: MutableList<Guide>, isX: Boolean, s: Float, e: Float, cs: Float, ce: Float) {
            val b = neighbour(false, s, e, cs, ce)
            val a = neighbour(true, s, e, cs, ce)
            val gapB = if (b >= 0) s - end[b] else 0f
            val gapA = if (a >= 0) start[a] - e else 0f
            val between = b >= 0 && a >= 0 && near(gapA, gapB)
            val chainB = b >= 0 && before[b] >= 0 && near(gapB, start[b] - end[before[b]])
            val chainA = a >= 0 && after[a] >= 0 && near(gapA, start[after[a]] - end[a])
            if (between || chainB) out += Guide.Gap(isX, end[b], s, meet(cs, ce, crossStart[b], crossEnd[b]))
            if (between || chainA) out += Guide.Gap(isX, e, start[a], meet(cs, ce, crossStart[a], crossEnd[a]))
            if (chainB) out += gapOf(isX, before[b], b)
            if (chainA) out += gapOf(isX, a, after[a])
        }

        private fun gapOf(isX: Boolean, i: Int, j: Int) =
            Guide.Gap(isX, end[i], start[j], meet(crossStart[i], crossEnd[i], crossStart[j], crossEnd[j]))

        /** The middle of where two cross extents meet. */
        private fun meet(s1: Float, e1: Float, s2: Float, e2: Float) = (max(s1, s2) + min(e1, e2)) / 2f

        /** The nearest one of the same size, and this one. */
        private fun addSame(out: MutableList<Guide>, isX: Boolean, s: Float, e: Float, cs: Float, ce: Float) {
            fun away(i: Int) = abs(center(i) - (s + e) / 2f) + abs(crossStart[i] + crossEnd[i] - cs - ce) / 2f
            var best = -1
            for (i in start.indices) {
                if (near(end[i] - start[i], e - s) && (best < 0 || away(i) < away(best))) best = i
            }
            if (best < 0) return
            out += Guide.Same(isX, s, e, ce)
            out += Guide.Same(isX, start[best], end[best], crossEnd[best])
        }

        private fun near(a: Float, b: Float) = abs(a - b) < NEAR_PX
    }

    private companion object {
        /** In line, as far as the eye can tell (placements are saved as fractions, so never exact). */
        const val NEAR_PX = 0.6f

        /** Everything but a middle has to be nearer than one by this share of the pull. */
        const val NOT_CENTER_COST = 0.35f
    }
}

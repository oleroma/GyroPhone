package com.oleroma.gyrophone.core.model

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * The corners of the shapes with straight sides, one list for drawing and for touches, so a touch
 * lands exactly on what is drawn. All convex, clockwise from the top.
 *
 * Each corner is four numbers: its place in -1..1 of the shape's rectangle (x, y), then how far it
 * is moved from there (x, y) in half short sides. So a cut corner keeps its 45° however long the shape is.
 */
object ShapeOutline {
    /** Numbers per corner. */
    private const val STRIDE = 4

    /** How much an octagon's corners are cut, and a [TouchShape.CHAMFER]'s two. */
    private const val CUT = 0.58f
    private const val CHAMFER = 0.5f

    /**
     * A [TouchShape.SEGMENT]'s inner radius, of its outer one. Drawn, its inner edge curves in by
     * [SEGMENT_HOLLOW] of the way to its middle; touches take the straight edge, so a finger in the
     * hollow still counts.
     */
    const val SEGMENT_INNER = 0.42f
    const val SEGMENT_HOLLOW = 0.7f

    /** The [TouchControl.aspect] that makes a [TouchShape.SEGMENT] a true quarter ring, and how far its middle is from the ring's, of its width. */
    const val SEGMENT_ASPECT = 0.497f
    const val SEGMENT_REACH = 0.459f

    /** How far a slant's sides lean. */
    private const val LEAN = 0.55f

    /** Pointing up; empty for CIRCLE, SQUARE and PILL. */
    private fun upright(shape: TouchShape): FloatArray = when (shape) {
        TouchShape.HEXAGON -> floatArrayOf(-1f, -1f, 0.5f, 0f, 1f, -1f, -0.5f, 0f, 1f, 0f, 0f, 0f, 1f, 1f, -0.5f, 0f, -1f, 1f, 0.5f, 0f, -1f, 0f, 0f, 0f)
        TouchShape.OCTAGON -> floatArrayOf(
            -1f, -1f, CUT, 0f, 1f, -1f, -CUT, 0f, 1f, -1f, 0f, CUT, 1f, 1f, 0f, -CUT,
            1f, 1f, -CUT, 0f, -1f, 1f, CUT, 0f, -1f, 1f, 0f, -CUT, -1f, -1f, 0f, CUT,
        )
        TouchShape.DIAMOND -> floatArrayOf(0f, -1f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, -1f, 0f, 0f, 0f)
        TouchShape.ARROW -> floatArrayOf(0f, -1f, 0f, 0f, 1f, -1f, 0f, 0.7f, 1f, 1f, 0f, 0f, -1f, 1f, 0f, 0f, -1f, -1f, 0f, 0.7f)
        TouchShape.TRIANGLE -> floatArrayOf(0f, -1f, 0f, 0f, 1f, 1f, 0f, 0f, -1f, 1f, 0f, 0f)
        TouchShape.SHIELD -> floatArrayOf(
            -1f, -1f, 0f, 0f, 1f, -1f, 0f, 0f, 1f, 0.2f, 0f, 0f, 0.55f, 0.75f, 0f, 0f, 0f, 1f, 0f, 0f, -0.55f, 0.75f, 0f, 0f, -1f, 0.2f, 0f, 0f,
        )
        TouchShape.SLANT -> floatArrayOf(-1f, -1f, LEAN, 0f, 1f, -1f, 0f, 0f, 1f, 1f, -LEAN, 0f, -1f, 1f, 0f, 0f)
        TouchShape.CHAMFER -> floatArrayOf(
            -1f, -1f, CHAMFER, 0f, 1f, -1f, 0f, 0f, 1f, 1f, 0f, -CHAMFER, 1f, 1f, -CHAMFER, 0f, -1f, 1f, 0f, 0f, -1f, -1f, 0f, CHAMFER,
        )
        // The outer curve in six straight pieces, its two ends cut, then the inner edge's ends.
        TouchShape.SEGMENT -> floatArrayOf(
            -0.94f, -0.046f, 0f, 0f, -0.909f, -0.334f, 0f, 0f, -0.598f, -0.733f, 0f, 0f, -0.294f, -0.938f, 0f, 0f, 0f, -1f, 0f, 0f,
            0.294f, -0.938f, 0f, 0f, 0.598f, -0.733f, 0f, 0f, 0.909f, -0.334f, 0f, 0f, 0.94f, -0.046f, 0f, 0f,
            SEGMENT_INNER, 1f, 0f, 0f, -SEGMENT_INNER, 1f, 0f, 0f,
        )
        TouchShape.CIRCLE, TouchShape.SQUARE, TouchShape.PILL -> FloatArray(0)
    }

    private val turned: Array<Array<FloatArray>> = Array(TouchShape.entries.size) { s ->
        Array(QUARTERS) { t ->
            val p = upright(TouchShape.entries[s])
            repeat(t) {
                for (i in p.indices step 2) { val x = p[i]; p[i] = -p[i + 1]; p[i + 1] = x }
            }
            p
        }
    }

    private const val QUARTERS = 4

    private fun table(shape: TouchShape, turn: Int): FloatArray = turned[shape.ordinal][if (shape.turns) turn.mod(QUARTERS) else 0]

    /** [shape]'s corners after [turn] quarter turns, x, y pairs from its middle for [half] × [halfH] px; empty when it has none of its own. */
    fun corners(shape: TouchShape, turn: Int, half: Float, halfH: Float): FloatArray {
        val p = table(shape, turn)
        val short = min(half, halfH)
        return FloatArray(p.size / 2) { i ->
            val c = i / 2 * STRIDE
            if (i % 2 == 0) p[c] * half + p[c + 2] * short else p[c + 1] * halfH + p[c + 3] * short
        }
    }

    /** The point [dx], [dy] px from the middle is on [shape] ([half] × [halfH] px), or within [margin] of it. */
    fun contains(shape: TouchShape, turn: Int, dx: Float, dy: Float, half: Float, halfH: Float, margin: Float): Boolean {
        val short = min(half, halfH)
        if (shape == TouchShape.PILL) return hypot(max(abs(dx) - (half - short), 0f), max(abs(dy) - (halfH - short), 0f)) <= short + margin
        val p = table(shape, turn)
        for (i in p.indices step STRIDE) {
            val j = (i + STRIDE) % p.size
            val ax = p[i] * half + p[i + 2] * short
            val ay = p[i + 1] * halfH + p[i + 3] * short
            val ex = p[j] * half + p[j + 2] * short - ax
            val ey = p[j + 1] * halfH + p[j + 3] * short - ay
            // Outside the side by more than the margin (the corners run clockwise, y down).
            if ((ex * (dy - ay) - ey * (dx - ax)) < -margin * hypot(ex, ey)) return false
        }
        return true
    }
}

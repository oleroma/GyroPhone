package com.oleroma.gyrophone.core.model

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * The corners of the shapes with straight sides, one list for drawing and for touches, so a touch
 * lands exactly on what is drawn. All convex, clockwise from the top.
 */
object ShapeOutline {
    /** How much of an octagon's or shield's side a cut corner takes. */
    private const val CUT = 0.29f

    /** How far a slant's sides lean, of its width. */
    private const val LEAN = 0.22f

    /** x, y pairs in -1..1 of the shape's rectangle, pointing up; empty for CIRCLE, SQUARE and PILL. */
    private fun upright(shape: TouchShape): FloatArray = when (shape) {
        TouchShape.HEXAGON -> floatArrayOf(-0.5f, -1f, 0.5f, -1f, 1f, 0f, 0.5f, 1f, -0.5f, 1f, -1f, 0f)
        TouchShape.OCTAGON -> (1f - 2 * CUT).let { c -> floatArrayOf(-c, -1f, c, -1f, 1f, -c, 1f, c, c, 1f, -c, 1f, -1f, c, -1f, -c) }
        TouchShape.DIAMOND -> floatArrayOf(0f, -1f, 1f, 0f, 0f, 1f, -1f, 0f)
        TouchShape.ARROW -> floatArrayOf(0f, -1f, 1f, -0.3f, 1f, 1f, -1f, 1f, -1f, -0.3f)
        TouchShape.TRIANGLE -> floatArrayOf(0f, -1f, 1f, 1f, -1f, 1f)
        TouchShape.SHIELD -> floatArrayOf(-1f, -1f, 1f, -1f, 1f, 0.2f, 0.55f, 0.75f, 0f, 1f, -0.55f, 0.75f, -1f, 0.2f)
        TouchShape.SLANT -> (1f - 2 * LEAN).let { l -> floatArrayOf(-l, -1f, 1f, -1f, l, 1f, -1f, 1f) }
        TouchShape.CIRCLE, TouchShape.SQUARE, TouchShape.PILL -> FloatArray(0)
    }

    private val turned: Array<Array<FloatArray>> = Array(TouchShape.entries.size) { s ->
        Array(4) { t ->
            val p = upright(TouchShape.entries[s])
            repeat(t) {
                for (i in p.indices step 2) { val x = p[i]; p[i] = -p[i + 1]; p[i + 1] = x }
            }
            p
        }
    }

    /** [shape]'s corners after [turn] quarter turns; empty when it has none of its own. Don't change the array. */
    fun corners(shape: TouchShape, turn: Int): FloatArray = turned[shape.ordinal][if (shape.turns) turn.mod(4) else 0]

    /** The point [dx], [dy] px from the middle is on [shape] ([half] × [halfH] px), or within [margin] of it. */
    fun contains(shape: TouchShape, turn: Int, dx: Float, dy: Float, half: Float, halfH: Float, margin: Float): Boolean {
        if (shape == TouchShape.PILL) {
            val r = min(half, halfH)
            return hypot(max(abs(dx) - (half - r), 0f), max(abs(dy) - (halfH - r), 0f)) <= r + margin
        }
        val p = corners(shape, turn)
        for (i in p.indices step 2) {
            val j = (i + 2) % p.size
            val ax = p[i] * half
            val ay = p[i + 1] * halfH
            val ex = p[j] * half - ax
            val ey = p[j + 1] * halfH - ay
            // Outside the side by more than the margin (the corners run clockwise, y down).
            if ((ex * (dy - ay) - ey * (dx - ax)) < -margin * hypot(ex, ey)) return false
        }
        return true
    }
}

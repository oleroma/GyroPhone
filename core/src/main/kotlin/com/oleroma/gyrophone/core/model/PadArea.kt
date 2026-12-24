package com.oleroma.gyrophone.core.model

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** A box on the pad, px of the pad area. */
data class PadBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f

    fun moved(dx: Float, dy: Float) = PadBox(left + dx, top + dy, right + dx, bottom + dy)

    fun contains(x: Float, y: Float): Boolean = x in left..right && y in top..bottom

    companion object {
        fun around(x: Float, y: Float, width: Float, height: Float) =
            PadBox(x - width / 2f, y - height / 2f, x + width / 2f, y + height / 2f)

        /** The box between two corners given in any order. */
        fun between(x1: Float, y1: Float, x2: Float, y2: Float) = PadBox(min(x1, x2), min(y1, y2), max(x1, x2), max(y1, y2))

        /** The box around all of [boxes] (at least one). */
        fun around(boxes: List<PadBox>): PadBox = PadBox(
            boxes.minOf { it.left }, boxes.minOf { it.top }, boxes.maxOf { it.right }, boxes.maxOf { it.bottom },
        )
    }
}

/** The pad area in px: turns a control's placement (fractions) into its box and back. */
data class PadArea(val width: Float, val height: Float) {
    val portrait: Boolean get() = height > width

    /** What a control's size is a fraction of: the shorter side. */
    val unit: Float get() = min(width, height)

    /** This pad held the other way. */
    val turned: PadArea get() = PadArea(height, width)

    fun box(c: TouchControl): PadBox {
        val w = c.placeSize(portrait) * unit
        return PadBox.around(c.placeX(portrait) * width, c.placeY(portrait) * height, w, w * c.heightRatio)
    }

    /** [c] with its centre at [x], [y] px, its size kept; itself when it is there already. */
    fun centered(c: TouchControl, x: Float, y: Float): TouchControl {
        val same = abs(c.placeX(portrait) * width - x) < SAME_PX && abs(c.placeY(portrait) * height - y) < SAME_PX
        return if (same) c else c.withPlacement(portrait, x / width, y / height, c.placeSize(portrait))
    }

    /** [box] moved the least that puts all of it on the pad (one larger than the pad: so that it covers it). */
    fun inside(box: PadBox): PadBox =
        box.moved(shiftIn(box.left, box.right, width), shiftIn(box.top, box.bottom, height))

    private fun shiftIn(start: Float, end: Float, side: Float): Float {
        val a = -start
        val b = side - end
        // a = what brings the start edge to 0, b = the end edge to the side: anything between keeps it in.
        return 0f.coerceIn(min(a, b), max(a, b))
    }

    private companion object {
        const val SAME_PX = 0.01f
    }
}

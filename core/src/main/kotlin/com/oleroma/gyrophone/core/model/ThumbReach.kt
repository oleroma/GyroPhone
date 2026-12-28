package com.oleroma.gyrophone.core.model

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot

/** How well a thumb gets to a place on the pad. */
enum class Reach(val label: String) { TUCKED("Tucked in"), EASY("Easy"), STRETCH("Stretch"), FAR("Far") }

/**
 * Where the thumbs reach on a phone held in two hands: each turns about a point just off the screen,
 * low on its side. An average hand, in millimetres of the real screen ([pxPerMm]): a guide for
 * placing buttons, nothing more.
 */
class ThumbReach(val area: PadArea, private val pxPerMm: Float) {
    /** Where the thumbs turn, px: the left one's x, the right one's, and the y they share. */
    val leftX: Float = -OFF_EDGE_MM * pxPerMm
    val rightX: Float = area.width - leftX
    val pivotY: Float = area.height - (if (area.portrait) UP_PORTRAIT_MM else UP_LANDSCAPE_MM) * pxPerMm

    /** Radii, px: nearer than [tucked] the thumb bends too far, up to [easy] it rests, up to [stretch] it can still go. */
    val tucked: Float = TUCKED_MM * pxPerMm
    val easy: Float = EASY_MM * pxPerMm
    val stretch: Float = STRETCH_MM * pxPerMm

    fun of(x: Float, y: Float): Reach {
        val d = hypot(x - pivotX(x), y - pivotY)
        return when {
            d < tucked -> Reach.TUCKED
            d <= easy -> Reach.EASY
            d <= stretch -> Reach.STRETCH
            else -> Reach.FAR
        }
    }

    /** The thumb of the half [x] is in. */
    fun pivotX(x: Float): Float = if (x < area.width / 2f) leftX else rightX

    /** The angle of [x], [y] seen from its thumb, radians clockwise from straight right, -PI/2 = up; the right thumb's run on past -PI. */
    fun angle(x: Float, y: Float, pivotX: Float): Float {
        val a = atan2(y - pivotY, x - pivotX)
        return if (pivotX > area.width / 2f && a > 0f) a - 2f * PI.toFloat() else a
    }

    companion object {
        private const val OFF_EDGE_MM = 4f
        private const val UP_LANDSCAPE_MM = 15f
        private const val UP_PORTRAIT_MM = 32f
        private const val TUCKED_MM = 20f
        private const val EASY_MM = 47f
        private const val STRETCH_MM = 60f
    }
}

package com.oleroma.gyrophone.core.model

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Which controls edit mode's taps and lassos take. */
object EditPicking {
    /**
     * A tap at [x], [y] that hit nothing: the nearest control too small for a finger, whose own area
     * made [target] px wide and high would have caught it. null = none.
     */
    fun near(controls: List<TouchControl>, x: Float, y: Float, area: PadArea, target: Float): TouchControl? {
        var best: TouchControl? = null
        var bestAway = Float.MAX_VALUE
        for (c in controls) {
            val box = area.box(c)
            val slack = (target - min(box.width, box.height)) / 2f
            val away = hypot(max(0f, max(box.left - x, x - box.right)), max(0f, max(box.top - y, y - box.bottom)))
            if (away > slack || away >= bestAway) continue
            best = c
            bestAway = away
        }
        return best
    }

    /** What [lasso] takes: every control whose middle is in it, with its whole group. */
    fun inside(controls: List<TouchControl>, lasso: PadBox, area: PadArea): Set<String> =
        ControlGroups.expand(controls, controls.filter { c -> area.box(c).let { lasso.contains(it.centerX, it.centerY) } }.map { it.id })

    /**
     * [picked] after a tap in Select on [under] (front first). One control: picked or dropped. Several
     * on top of each other: each tap swaps the picked one for the next behind it, then drops it.
     */
    fun tapped(controls: List<TouchControl>, picked: Set<String>, under: List<TouchControl>): Set<String> {
        if (under.isEmpty()) return picked
        val at = under.indexOfFirst { it.id in picked }
        val without = if (at < 0) picked else picked - ControlGroups.unitOf(controls, under[at].id)
        val next = if (at < 0) under.first() else under.drop(at + 1).firstOrNull { it.id !in picked }
        return if (next == null) without else without + ControlGroups.unitOf(controls, next.id)
    }
}

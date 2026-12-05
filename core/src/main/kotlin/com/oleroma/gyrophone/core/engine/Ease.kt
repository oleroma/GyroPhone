package com.oleroma.gyrophone.core.engine

/** Linear easing of a display's 0 .. 1 amounts (aim, a gun's raise and hip fire), one frame at a time. */
object Ease {
    /**
     * [was] moved toward [goal] by a frame of [dt] ms: a whole move takes [upMs] when rising and [downMs] when
     * falling. Without time (the first frame, or no duration) it is there at once.
     */
    fun toward(was: Float, goal: Float, dt: Float, upMs: Float, downMs: Float): Float {
        if (was == goal) return goal
        val ms = if (goal > was) upMs else downMs
        val step = if (dt <= 0f || ms <= 0f) 1f else dt / ms
        return if (goal > was) minOf(goal, was + step) else maxOf(goal, was - step)
    }
}

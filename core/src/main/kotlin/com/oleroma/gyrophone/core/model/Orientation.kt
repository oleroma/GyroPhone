package com.oleroma.gyrophone.core.model

/** What Set orientation saves. */
object Orientation {
    /**
     * [profile] with [axis] and [gripPitch] as the base orientation of workspace [index], its own from now
     * on, and every pose display on its pad starting level from [levelUp] (the way up, in the frame the
     * display is fed in), its saved grip cleared. A global display does so in every workspace.
     */
    fun set(profile: Profile, index: Int, axis: YawAxis, gripPitch: Float, levelUp: List<Float>): Profile {
        fun level(c: TouchControl): TouchControl {
            val d = c.display?.takeIf { it.kind.pose } ?: return c
            return c.copy(display = d.copy(rest = null, levelUp = levelUp))
        }
        val edited = profile.updateWorkspace(index) { w ->
            w.copy(gyro = w.gyro.copy(yawAxis = axis, gripPitch = gripPitch), touchControls = w.touchControls.map(::level))
        }
        return GlobalControls.sync(profile, WorkspaceDefaults.markOwn(profile, edited.copy(corners = edited.corners.map(::level))))
    }
}

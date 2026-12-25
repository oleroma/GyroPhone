package com.oleroma.gyrophone.core.model

/**
 * (Named for the game's first name, Peak.) What the game Off Kilter does with each gamepad output while it reads GP's controls directly
 * ([GyroSettings.emulatorControls]): the mapping library's Off Kilter tab. An action is that plain output, so
 * it goes on any touch or physical button, stick or trigger the output fits, and is saved as one.
 */
object PeakActions {
    class Action(val name: String, val target: OutputTarget)

    private fun pad(name: String, b: GamepadButton) = Action(name, OutputTarget.Pad(b))
    private fun axis(name: String, a: GamepadAxis) = Action(name, OutputTarget.PadAxis(a))

    val all: List<Action> = listOf(
        axis("Fire", GamepadAxis.RT),
        axis("Aim", GamepadAxis.LT),
        pad("Ratchet", GamepadButton.LB),
        axis("Move sideways", GamepadAxis.LX),
        axis("Move forward / back", GamepadAxis.LY),
        pad("Sprint", GamepadButton.LS),
        pad("Jump", GamepadButton.A),
        pad("Crouch", GamepadButton.B),
        pad("Reload", GamepadButton.X),
        pad("Next weapon", GamepadButton.Y),
        pad("Corner", GamepadButton.RB),
        pad("Swap hands", GamepadButton.RS),
        pad("Treat wound", GamepadButton.DPAD_UP),
        pad("Lean mode", GamepadButton.DPAD_DOWN),
        pad("Gyro sensitivity −", GamepadButton.DPAD_LEFT),
        pad("Gyro sensitivity +", GamepadButton.DPAD_RIGHT),
        pad("Recentre", GamepadButton.START),
        pad("Gyro on / off", GamepadButton.SHARE),
        pad("Settings menu", GamepadButton.BACK),
    )

    private val names: Map<OutputTarget, String> = all.associate { it.target to it.name }

    val targets: List<OutputTarget> = all.map { it.target }

    /** [t]'s Off Kilter name with the output it is, as its chips on the cards say ("Fire · RT"); null = not Off Kilter's. */
    fun label(t: OutputTarget): String? = names[t]?.let { it + " · " + Describe.shortTarget(t) }
}

package com.oleroma.gyrophone.core.model

/** What a chip put on a card in the mapping editor starts with, and how it compares with the ones there. */
object ChipEdit {
    /** A new Tap time chip's range (ms). */
    val TAP_TIME_RANGE = AxisRange(150f, 600f)

    /** A new Gyro glide chip's range (ms). */
    val GLIDE_RANGE = AxisRange(150f, 600f)

    /** A new Tilt range chip's range (degrees). */
    val TILT_RANGE = AxisRange(15f, 45f)

    private const val SENS_BELOW = 0.8f
    private const val SENS_ABOVE = 1.2f

    /** A new sensitivity chip's range: around [sensitivity], the one it would change. */
    fun aroundSens(sensitivity: Float) = AxisRange(sensitivity * SENS_BELOW, sensitivity * SENS_ABOVE)

    /** The range a new chip of [target] needs to do anything, from the settings it is edited with; null = it needs none. */
    fun startRange(target: OutputTarget, gyro: GyroSettings, touchSens: Float): AxisRange? = when (target) {
        OutputTarget.TapTime -> TAP_TIME_RANGE
        is OutputTarget.GyroGlide -> GLIDE_RANGE
        is OutputTarget.TiltRange -> TILT_RANGE
        is OutputTarget.TouchSens -> aroundSens(touchSens)
        is OutputTarget.GyroSens -> aroundSens(
            when {
                target.named > 0 -> gyro.sensitivity
                target.axis == MotionAxis.NONE -> gyro.sensitivityOf(MotionAxis.ROLL)
                else -> gyro.sensitivityOf(target.axis)
            },
        )
        else -> null
    }

    /** An output that does nothing until it is set up: a sequence without steps, no text to type. */
    fun needsSetup(target: OutputTarget): Boolean =
        (target is OutputTarget.Sequence && target.steps.isEmpty()) || (target is OutputTarget.TypeText && target.text.isEmpty())

    /** How long [input]'s Cycle waits before it starts over ([MapOptions.cycleResetMs]), as its chips have it. */
    fun cycleReset(ms: List<Mapping>, input: BindableInput): Int =
        ms.filter { Bindings.belongs(it, input) }.mapNotNull { it.options }.filter { it.cycle }.maxOfOrNull { it.cycleResetMs } ?: 0

    /** [ms] with [resetMs] on every Cycle chip of [input]: they take turns together. */
    fun withCycleReset(ms: List<Mapping>, input: BindableInput, resetMs: Int): List<Mapping> = ms.map { m ->
        val o = m.options
        if (o == null || !o.cycle || o.cycleResetMs == resetMs || !Bindings.belongs(m, input)) m
        else m.copy(options = o.copy(cycleResetMs = resetMs))
    }

    /**
     * [ms] with speed [stick] on every mouse output of the stick that [source] is an axis of, both its
     * axes, that moves the same thing as [target] (the pointer, or the wheel): two speeds would bend diagonals.
     */
    fun withStickSpeed(ms: List<Mapping>, source: InputSource, target: OutputTarget.MouseAxis, stick: StickSpeed?): List<Mapping> = ms.map { m ->
        val t = m.target
        if (t !is OutputTarget.MouseAxis || t.motion.scrolls != target.motion.scrolls || !m.source.movesMouseAtSpeed || !sameStick(m.source, source)) m
        else m.copy(target = t.copy(stick = stick))
    }

    private fun sameStick(a: InputSource, b: InputSource): Boolean = when (a) {
        is InputSource.TouchStick -> b is InputSource.TouchStick && a.id == b.id
        is InputSource.Tilt -> b is InputSource.Tilt && a.id == b.id
        is InputSource.Axis -> b is InputSource.Axis &&
            (a.axis == b.axis || PhysicalSticks.sticks.values.any { (x, y) -> (a.axis == x && b.axis == y) || (a.axis == y && b.axis == x) })
        else -> false
    }

    /** [entry]'s How and Repeat count on [source], its button's ([how], [repeat]) where it follows that. */
    fun shapeOn(entry: Bindings.Entry, source: InputSource, how: How?, repeat: Int): Pair<How, Int> =
        (ButtonHow.options(entry.options, entry.target, source, how, repeat) ?: MapOptions()).shape
}

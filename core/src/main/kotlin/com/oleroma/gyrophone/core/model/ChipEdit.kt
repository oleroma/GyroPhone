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

    /** [entry]'s How and Repeat count on [source], its button's ([how], [repeat]) where it follows that. */
    fun shapeOn(entry: Bindings.Entry, source: InputSource, how: How?, repeat: Int): Pair<How, Int> =
        (ButtonHow.options(entry.options, entry.target, source, how, repeat) ?: MapOptions()).shape
}

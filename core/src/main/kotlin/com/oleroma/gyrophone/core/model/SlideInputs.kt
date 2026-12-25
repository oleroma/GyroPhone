package com.oleroma.gyrophone.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * What sliding a finger on a touch button does besides its touches, moves and swipes
 * ([TouchControl.slide]). WHEEL: an action wheel opens round the finger ([WheelSettings],
 * [InputSource.WheelSlot]). DIAL: the button is a dial ([DialSettings], [InputSource.Spin]).
 */
@Serializable
enum class SlideMode(val label: String) {
    @SerialName("off") OFF("Off"),
    @SerialName("wheel") WHEEL("Action wheel"),
    @SerialName("dial") DIAL("Dial"),
}

/** When a wheel's slot fires: as the finger lets go on it, or held for as long as the finger points at it. */
@Serializable
enum class WheelFire(val label: String) {
    @SerialName("release") RELEASE("On release"),
    @SerialName("pointing") POINTING("While pointing"),
}

/**
 * An action wheel ([SlideMode.WHEEL]): [slots] slots clockwise from the top one (and with [center]
 * one in the middle), opened [delayMs] after the finger lands (0 = at once). [tick]: the phone ticks
 * as the finger reaches another slot. [names]: a slot's own label by its number, else it shows what it maps.
 */
@Serializable
data class WheelSettings(
    val slots: Int = DEFAULT_SLOTS,
    val center: Boolean = false,
    val delayMs: Int = DEFAULT_DELAY_MS,
    val fire: WheelFire = WheelFire.RELEASE,
    val tick: Boolean = true,
    val names: Map<Int, String> = emptyMap(),
) {
    val count: Int get() = slots.coerceIn(MIN_SLOTS, MAX_SLOTS)

    /** The slots in use, the middle one last. */
    val shown: List<Int> get() = (0 until count) + if (center) listOf(CENTER) else emptyList()

    /** With slot [slot] named [name]; blank: it shows what it maps again. */
    fun named(slot: Int, name: String): WheelSettings =
        copy(names = if (name.isBlank()) names - slot else names + (slot to name))

    companion object {
        const val MIN_SLOTS = 2
        const val MAX_SLOTS = 12
        const val DEFAULT_SLOTS = 8
        const val DEFAULT_DELAY_MS = 150
        const val MAX_DELAY_MS = 1000

        /** The middle slot's number. */
        const val CENTER = -1

        private const val ARROWS = "↑↗→↘↓↙←↖"

        /** Slot [slot] of [count] as the editor names it: "Slot 3 →", "Middle slot". */
        fun slotName(slot: Int, count: Int): String =
            if (slot == CENTER) "Middle slot"
            else "Slot ${slot + 1} " + ARROWS[Math.round(slot * ARROWS.length / count.toFloat()) % ARROWS.length]
    }
}

/** A dial ([SlideMode.DIAL]): [steps] steps in a full turn; [tick]: the phone ticks on each. */
@Serializable
data class DialSettings(val steps: Int = DEFAULT_STEPS, val tick: Boolean = true) {
    val count: Int get() = steps.coerceIn(MIN_STEPS, MAX_STEPS)

    companion object {
        const val MIN_STEPS = 6
        const val MAX_STEPS = 72
        const val DEFAULT_STEPS = 24
    }
}

/** The way a dial turns ([InputSource.Spin]). */
@Serializable
enum class SpinWay(val label: String) {
    @SerialName("cw") CLOCKWISE("Spin clockwise ↻"),
    @SerialName("ccw") COUNTER("Spin counter-clockwise ↺"),
}

/** A wheel's slot or a dial's step: an input of [TouchControl.slide]. */
val InputSource.slideInput: Boolean get() = this is InputSource.WheelSlot || this is InputSource.Spin

/** The inputs [control]'s wheel or dial has ([TouchControl.slide]); none when it is off. */
fun slideInputs(control: TouchControl): List<BindableInput> = when (control.slide) {
    SlideMode.OFF -> emptyList()
    SlideMode.WHEEL -> control.wheel.shown.map { slot ->
        BindableInput(WheelSettings.slotName(slot, control.wheel.count), listOf(InputSource.WheelSlot(control.id, slot)))
    }
    SlideMode.DIAL -> SpinWay.entries.map { way -> BindableInput(way.label, listOf(InputSource.Spin(control.id, way))) }
}

/** What each slot of [control]'s wheel shows, by [WheelSettings.shown]: its own name, else what [ms] (the mappings in use) map it to; "" = nothing. */
fun wheelLabels(control: TouchControl, ms: List<Mapping>): List<String> = control.wheel.shown.map { slot ->
    control.wheel.names[slot] ?: ms.filter { m ->
        m.source == InputSource.WheelSlot(control.id, slot) && !m.target.nothing && !Describe.isHaptic(m.target)
    }.map { Describe.shortTarget(it.target).removePrefix("Key ") }.distinct().joinToString(" + ")
}

package com.oleroma.gyrophone.core.model

import kotlinx.serialization.Serializable

/** What fills a control. */
@Serializable
enum class LookFill(val label: String) { NONE("None"), SOLID("Solid"), LINEAR("Gradient"), RADIAL("Radial") }

/** The line round a control. */
@Serializable
enum class LookOutline(val label: String) { NONE("None"), SOLID("Solid"), GRADIENT("Gradient"), DASHED("Dashed"), DOTTED("Dotted"), DOUBLE("Double") }

/** How a control stands out of the pad. */
@Serializable
enum class LookDepth(val label: String) { FLAT("Flat"), RAISED("Raised"), SUNKEN("Sunken"), GLASS("Glass") }

/**
 * What a control plays as one of its mappings starts. Those with [spot] start where the finger
 * landed (the middle for one pressed by something else).
 */
@Serializable
enum class PressEffect(val label: String, val spot: Boolean = false) {
    NONE("None"),
    RIPPLE("Ripple", spot = true),
    PULSE("Pulse"),
    FILL_UP("Fill up"),
    SWEEP("Sweep"),
    SPARKS("Sparks", spot = true),
    FLASH("Flash"),
    SCAN("Scan"),
}

/** What a control does for as long as it is held or on. */
@Serializable
enum class HoldEffect(val label: String) { STEADY("Steady"), BREATHE("Breathe"), ORBIT("Orbit") }

/** Where a control's main colour comes from. */
@Serializable
enum class LookTint(val label: String) {
    OWN("Pick"),

    /** From what it sends: A green, B red, X blue, Y yellow, mouse, keys, gyro each their own ([ActionColors]). */
    ACTION("By action"),
}

/** How a Position slider on a button is drawn. */
@Serializable
enum class SliderFill(val label: String) {
    CLASSIC("Classic"),
    SOLID("Solid"),
    GRADIENT("Gradient"),
    TUBE("Tube"),
    LIQUID("Liquid"),
    SEGMENTS("Segments"),
    NEON("Neon line"),
}

/** What marks a slider's value. */
@Serializable
enum class SliderHandle(val label: String) { LINE("Line"), KNOB("Knob"), NONE("None") }

/**
 * How a touch control looks. Every field left null follows the level above, live: a control its
 * workspace ([Workspace.look]), a workspace the Defaults, the Defaults [BUILT_IN]. Colours are
 * ARGB. Drawing only: nothing here changes what a control sends or where it takes a touch
 * (its [TouchShape] does the latter).
 */
@Serializable
data class ButtonLook(
    val tint: LookTint? = null,
    /** The main colour: the fill's (its first), and the outline's and label's while they have none. */
    val color: Long? = null,
    /** A gradient's second colour; null at every level: a darker shade of the main one. */
    val color2: Long? = null,
    val fill: LookFill? = null,
    /** 0..1: how solid the fill is at rest. */
    val fillAlpha: Float? = null,
    /** A gradient's direction, degrees clockwise from left-to-right. */
    val fillAngle: Int? = null,
    val outline: LookOutline? = null,
    val outlineColor: Long? = null,
    /** dp. */
    val outlineWidth: Float? = null,
    /** How round a shape's corners are, 0..1 (a circle and a pill have none to round). */
    val rounding: Float? = null,
    val depth: LookDepth? = null,
    /** 0..1: how strong the depth is. */
    val depthAmount: Float? = null,
    /** 0..1: light round the edge at rest. */
    val glow: Float? = null,
    /** While pressed; null at every level: the pad's blue, or the main colour once one is set. */
    val pressColor: Long? = null,
    val press: PressEffect? = null,
    val pressMs: Int? = null,
    /** 0..1: light round the edge while pressed. */
    val pressGlow: Float? = null,
    /** 0..1: how far it sinks under the finger ([MAX_SINK] of its size at 1). */
    val sink: Float? = null,
    val hold: HoldEffect? = null,
    val labelColor: Long? = null,
    /** Times the usual size. */
    val labelScale: Float? = null,
    val labelBold: Boolean? = null,
    val slider: SliderFill? = null,
    val sliderColor: Long? = null,
    /** The colour at the slider's full end; null at every level: a lighter shade of [sliderColor]. */
    val sliderColor2: Long? = null,
    val sliderHandle: SliderHandle? = null,
    val sliderTicks: Boolean? = null,
) {
    /** This level's own fields over [parent]'s. */
    fun over(parent: ButtonLook): ButtonLook = when {
        this == NOTHING -> parent
        parent == NOTHING -> this
        else -> LookField.entries.fold(parent) { r, f -> if (f.isSet(this)) f.take(r, this) else r }
    }

    companion object {
        /** Sets nothing: everything follows the level above. */
        val NOTHING = ButtonLook()

        const val DEFAULT_COLOR = 0xFFFFFFFFL
        const val MIN_OUTLINE_DP = 0.5f
        const val MAX_OUTLINE_DP = 8f
        const val MIN_PRESS_MS = 100
        const val MAX_PRESS_MS = 1500
        const val MIN_LABEL_SCALE = 0.5f
        const val MAX_LABEL_SCALE = 2.5f

        /** [sink] 1 makes a pressed control this much smaller. */
        const val MAX_SINK = 0.2f

        /** The Defaults' parent: the pad as it looked before controls had looks. */
        val BUILT_IN = ButtonLook(
            tint = LookTint.OWN, fill = LookFill.NONE, fillAlpha = 0.35f, fillAngle = 90,
            outline = LookOutline.SOLID, outlineWidth = 2f, rounding = 0.24f,
            depth = LookDepth.FLAT, depthAmount = 0.5f, glow = 0f,
            press = PressEffect.NONE, pressMs = 420, pressGlow = 0f, sink = 0f, hold = HoldEffect.STEADY,
            labelScale = 1f, labelBold = false,
            slider = SliderFill.CLASSIC, sliderHandle = SliderHandle.LINE, sliderTicks = true,
        )
    }
}

/**
 * Each field of a [ButtonLook] apart, so a level can be asked, copied and set back field by field:
 * [isSet], and [take]: [to] with [from]'s own value (null included).
 */
enum class LookField(private val get: (ButtonLook) -> Any?, val take: (to: ButtonLook, from: ButtonLook) -> ButtonLook) {
    TINT({ it.tint }, { t, f -> t.copy(tint = f.tint) }),
    COLOR({ it.color }, { t, f -> t.copy(color = f.color) }),
    COLOR2({ it.color2 }, { t, f -> t.copy(color2 = f.color2) }),
    FILL({ it.fill }, { t, f -> t.copy(fill = f.fill) }),
    FILL_ALPHA({ it.fillAlpha }, { t, f -> t.copy(fillAlpha = f.fillAlpha) }),
    FILL_ANGLE({ it.fillAngle }, { t, f -> t.copy(fillAngle = f.fillAngle) }),
    OUTLINE({ it.outline }, { t, f -> t.copy(outline = f.outline) }),
    OUTLINE_COLOR({ it.outlineColor }, { t, f -> t.copy(outlineColor = f.outlineColor) }),
    OUTLINE_WIDTH({ it.outlineWidth }, { t, f -> t.copy(outlineWidth = f.outlineWidth) }),
    ROUNDING({ it.rounding }, { t, f -> t.copy(rounding = f.rounding) }),
    DEPTH({ it.depth }, { t, f -> t.copy(depth = f.depth) }),
    DEPTH_AMOUNT({ it.depthAmount }, { t, f -> t.copy(depthAmount = f.depthAmount) }),
    GLOW({ it.glow }, { t, f -> t.copy(glow = f.glow) }),
    PRESS_COLOR({ it.pressColor }, { t, f -> t.copy(pressColor = f.pressColor) }),
    PRESS({ it.press }, { t, f -> t.copy(press = f.press) }),
    PRESS_MS({ it.pressMs }, { t, f -> t.copy(pressMs = f.pressMs) }),
    PRESS_GLOW({ it.pressGlow }, { t, f -> t.copy(pressGlow = f.pressGlow) }),
    SINK({ it.sink }, { t, f -> t.copy(sink = f.sink) }),
    HOLD({ it.hold }, { t, f -> t.copy(hold = f.hold) }),
    LABEL_COLOR({ it.labelColor }, { t, f -> t.copy(labelColor = f.labelColor) }),
    LABEL_SCALE({ it.labelScale }, { t, f -> t.copy(labelScale = f.labelScale) }),
    LABEL_BOLD({ it.labelBold }, { t, f -> t.copy(labelBold = f.labelBold) }),
    SLIDER({ it.slider }, { t, f -> t.copy(slider = f.slider) }),
    SLIDER_COLOR({ it.sliderColor }, { t, f -> t.copy(sliderColor = f.sliderColor) }),
    SLIDER_COLOR2({ it.sliderColor2 }, { t, f -> t.copy(sliderColor2 = f.sliderColor2) }),
    SLIDER_HANDLE({ it.sliderHandle }, { t, f -> t.copy(sliderHandle = f.sliderHandle) }),
    SLIDER_TICKS({ it.sliderTicks }, { t, f -> t.copy(sliderTicks = f.sliderTicks) });

    fun isSet(look: ButtonLook): Boolean = get(look) != null

    /** [look] following the level above for this field again. */
    fun reset(look: ButtonLook): ButtonLook = take(look, ButtonLook.NOTHING)
}

/** A ready look, one tap in the Look settings; it sets the fields it needs and clears the rest of that level's. */
enum class LookTheme(val label: String, val look: ButtonLook) {
    CLASSIC("Classic", ButtonLook.NOTHING),
    NEON("Neon", ButtonLook(
        color = 0xFF22E6FF, color2 = 0xFFB14DFF, fill = LookFill.LINEAR, fillAlpha = 0.14f, fillAngle = 45,
        outline = LookOutline.GRADIENT, outlineWidth = 2.5f, glow = 0.55f, pressGlow = 1f, press = PressEffect.PULSE, pressMs = 450,
        hold = HoldEffect.ORBIT, labelBold = true,
        slider = SliderFill.NEON, sliderColor = 0xFF22E6FF, sliderColor2 = 0xFFB14DFF,
    )),
    GLASS("Glass", ButtonLook(
        color = 0xFFBFD9FF, color2 = 0xFF6C8FC9, fill = LookFill.LINEAR, fillAlpha = 0.26f, fillAngle = 90,
        outline = LookOutline.SOLID, outlineColor = 0x99FFFFFF, outlineWidth = 1f, rounding = 0.45f, depth = LookDepth.GLASS, depthAmount = 0.7f,
        press = PressEffect.RIPPLE, pressMs = 500, sink = 0.2f,
        slider = SliderFill.LIQUID, sliderColor = 0xFF5AA9FF, sliderHandle = SliderHandle.NONE,
    )),
    ARCADE("Arcade", ButtonLook(
        tint = LookTint.ACTION, fill = LookFill.RADIAL, fillAlpha = 1f, outline = LookOutline.SOLID, outlineColor = 0xFF0B0D11, outlineWidth = 3f,
        depth = LookDepth.RAISED, depthAmount = 0.9f, press = PressEffect.FLASH, pressMs = 260, pressGlow = 0.7f, sink = 0.45f,
        labelColor = 0xFFFFFFFF, labelBold = true, labelScale = 1.15f,
        slider = SliderFill.TUBE, sliderColor = 0xFFFFC23D, sliderHandle = SliderHandle.KNOB,
    )),
    CONTROLLER("Controller", ButtonLook(
        tint = LookTint.ACTION, fill = LookFill.LINEAR, fillAlpha = 0.95f, fillAngle = 90, color2 = 0xFF15181E,
        outline = LookOutline.SOLID, outlineWidth = 1.5f, depth = LookDepth.RAISED, depthAmount = 0.6f,
        press = PressEffect.RIPPLE, pressMs = 350, pressGlow = 0.5f, sink = 0.3f, labelBold = true,
        slider = SliderFill.SEGMENTS, sliderColor = 0xFF6CDB7B, sliderColor2 = 0xFFFF5A4D,
    )),
    EMBER("Ember", ButtonLook(
        color = 0xFFFF7A29, color2 = 0xFFB3123A, fill = LookFill.LINEAR, fillAlpha = 0.55f, fillAngle = 90,
        outline = LookOutline.GRADIENT, outlineWidth = 2f, glow = 0.3f, depth = LookDepth.RAISED, depthAmount = 0.4f,
        pressColor = 0xFFFFD166, press = PressEffect.SPARKS, pressMs = 650, pressGlow = 0.9f, hold = HoldEffect.BREATHE,
        slider = SliderFill.LIQUID, sliderColor = 0xFFFF5A1F, sliderColor2 = 0xFFFFD166, sliderHandle = SliderHandle.NONE,
    )),
    CARBON("Carbon", ButtonLook(
        color = 0xFF3A414C, color2 = 0xFF1A1D23, fill = LookFill.LINEAR, fillAlpha = 0.95f, fillAngle = 90,
        outline = LookOutline.SOLID, outlineColor = 0xFF59616E, outlineWidth = 1f, rounding = 0.2f, depth = LookDepth.SUNKEN, depthAmount = 0.6f,
        pressColor = 0xFFFF3B4E, press = PressEffect.SWEEP, pressMs = 320, pressGlow = 0.6f, labelColor = 0xFFE4E8EE,
        slider = SliderFill.SEGMENTS, sliderColor = 0xFFFF3B4E,
    )),
    TERMINAL("Terminal", ButtonLook(
        color = 0xFF4DFF88, fill = LookFill.SOLID, fillAlpha = 0.08f, outline = LookOutline.DASHED, outlineWidth = 1.5f, rounding = 0f,
        press = PressEffect.SCAN, pressMs = 380, pressGlow = 0.4f,
        slider = SliderFill.SEGMENTS, sliderColor = 0xFF4DFF88, sliderHandle = SliderHandle.NONE, sliderTicks = false,
    )),
}

/** [LookTint.ACTION]'s colours: the game pad's own for its face buttons, one per kind of output for the rest. */
object ActionColors {
    private const val GREEN = 0xFF4FC25BL
    private const val RED = 0xFFE5484DL
    private const val BLUE = 0xFF3E8BFFL
    private const val YELLOW = 0xFFF2B72EL
    private const val PAD = 0xFF8E9BB3L
    private const val KEY = 0xFF7F8CFFL
    private const val MOUSE = 0xFFFF8A3DL
    private const val GYRO = 0xFF21C7B7L
    private const val LAYER = 0xFFC277FFL
    private const val APP = 0xFF9AA3AFL

    fun of(t: OutputTarget): Long = when (t) {
        is OutputTarget.Pad -> when (t.button) {
            GamepadButton.A -> GREEN
            GamepadButton.B -> RED
            GamepadButton.X -> BLUE
            GamepadButton.Y -> YELLOW
            else -> PAD
        }
        is OutputTarget.PadAxis -> PAD
        is OutputTarget.Key, is OutputTarget.Sequence, is OutputTarget.TypeText -> KEY
        is OutputTarget.Mouse, is OutputTarget.MouseAxis, is OutputTarget.Wheel, is OutputTarget.SideWheel,
        is OutputTarget.Turn, OutputTarget.Zoom, OutputTarget.SwitchApps -> MOUSE
        OutputTarget.GyroPause, OutputTarget.GyroHold, OutputTarget.GyroToggle, is OutputTarget.GyroPauseAxis,
        is OutputTarget.GyroSens, is OutputTarget.GyroGlide, is OutputTarget.TiltRange, is OutputTarget.Calibrate,
        is OutputTarget.SetOrientation -> GYRO
        is OutputTarget.Layer, OutputTarget.LayerBack, OutputTarget.LetGo -> LAYER
        else -> APP
    }
}

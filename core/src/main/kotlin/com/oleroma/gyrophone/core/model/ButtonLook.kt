package com.oleroma.gyrophone.core.model

import kotlinx.serialization.Serializable

/** What fills a control. */
@Serializable
enum class LookFill(val label: String) {
    NONE("None"), SOLID("Solid"), LINEAR("Gradient"), RADIAL("Radial"),

    /** Lit along the inside of the edge, clear in the middle. */
    EDGE("Edge light"),
    SCANLINES("Scan lines"), HATCH("Hatch"), DOTS("Dots"),

    /** Dark glass, faintly lit toward the edge; pressed, light pours in from the far side. */
    DEEP("Deep"),
}

/** The line round a control. */
@Serializable
enum class LookOutline(val label: String) {
    NONE("None"), SOLID("Line"),

    /** Only pieces of the line: at the corners of a shape that has them, at four sides of a round one. */
    BRACKETS("Brackets"),

    /** A thin line with stronger pieces at [BRACKETS]' places. */
    FRAME("Frame"),
    SEGMENTED("Segments"), TICKS("Ticks"), DOUBLE("Double"), GRADIENT("Gradient"), DASHED("Dashed"), DOTTED("Dotted"),

    /** A hairline with a second one inside it and a fine scale round it. */
    DIAL("Dial"),
}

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

    /** Brackets close in on it from outside. */
    LOCK_ON("Lock on"),

    /** Lights race round the edge, one after another. */
    CHARGE("Charge"),

    /** A bright arc opens on its far side and stays while it is held. */
    ARC("Arc"),
}

/** What a control does for as long as it is held or on. */
@Serializable
enum class HoldEffect(val label: String) { STEADY("Steady"), BREATHE("Breathe"), ORBIT("Orbit"),

    /** A broken ring turns slowly round it. */
    RING("Ring") }

/** What light does along a control's outline as it is pressed, starting where the finger is. */
@Serializable
enum class EdgeLight(val label: String) {
    NONE("Off"),

    /** Runs both ways round from the finger, meets on the far side and stays while held. */
    RUN("Run round"),

    /** One highlight passes round once. */
    GLINT("Glint"),

    /** The whole outline flares and settles. */
    FLARE("Flare"),

    /** Brightest by the finger, and moves with it. */
    FOLLOW("Follow finger"),
}

/** The light behind a pressed control, on the pad round it. */
@Serializable
enum class Backlight(val label: String) {
    NONE("Off"),
    GLOW("Glow"),

    /** Swells with the press and settles to a glow. */
    PULSE("Pulse"),

    /** Beats for as long as it is held. */
    BEAT("Heartbeat"),

    /** Pushes the water behind the pad with a round drop: rings run out across it. */
    WAVE("Round waves"),

    /** Pushes the water behind the pad with its own shape: waves of that shape run out across it. */
    SHAPE("Shape waves"),
}

/** Where a control's main colour comes from. */
@Serializable
enum class LookTint(val label: String) {
    /** The app's accent colour. */
    ACCENT("Accent"),
    OWN("Own"),

    /** From what it sends: A green, B red, X blue, Y yellow, mouse, keys, gyro each their own ([ActionColors]). */
    ACTION("By action"),
}

/** How a control's label is set. */
@Serializable
enum class LabelStyle(val label: String) {
    PLAIN("Plain"),

    /** Small, spaced and even-width, as on an instrument. */
    TECH("Tech"),
}

/** How a Position slider on a button is drawn. */
@Serializable
enum class SliderFill(val label: String) {
    CLASSIC("Classic"),
    SOLID("Solid"),
    GRADIENT("Gradient"),

    /** Fine marks that light up to the value, with a pointer at it. */
    GAUGE("Gauge"),
    TRACK("Track"),
    WAVE("Wave"),
    SEGMENTS("Segments"),
    NEON("Light line"),
}

/** What marks a slider's value. */
@Serializable
enum class SliderHandle(val label: String) { LINE("Line"), KNOB("Ring"), NONE("None") }

/**
 * How a touch control looks. Every field left null follows the level above, live: a control its
 * workspace ([Workspace.look]), a workspace the Defaults, the Defaults [BUILT_IN]. Colours are
 * ARGB. Drawing only: nothing here changes what a control sends or where it takes a touch
 * (its [TouchShape] does the latter).
 */
@Serializable
data class ButtonLook(
    val tint: LookTint? = null,
    /** With [LookTint.OWN], the main colour: the fill's (its first), and the outline's while it has none. */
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
    val labelStyle: LabelStyle? = null,
    val slider: SliderFill? = null,
    val sliderColor: Long? = null,
    /** The colour at the slider's full end; null at every level: a lighter shade of [sliderColor]. */
    val sliderColor2: Long? = null,
    val sliderHandle: SliderHandle? = null,
    val sliderTicks: Boolean? = null,
    val edgeLight: EdgeLight? = null,
    val backlight: Backlight? = null,
    /** 0..1: how bright [edgeLight] and [backlight] are. */
    val lightAmount: Float? = null,
    /** How long the light takes to run, and to fade after the lift. */
    val lightMs: Int? = null,
    /** 0..1: how much the controls round a lit one catch its light. */
    val lightNear: Float? = null,
    /** null at every level: the control's own colour. */
    val lightColor: Long? = null,
    /** How many waves a press sends with [Backlight.WAVE] or [Backlight.SHAPE], one behind the other. */
    val waveCount: Int? = null,
    /** dp: how wide a crest is; the trough behind it is as wide. */
    val waveWidth: Float? = null,
    /** 0..1: how the waves catch the light, from a narrow glint on one side to an even glow. */
    val waveSoft: Float? = null,
    /** Times the usual speed. */
    val waveSpeed: Float? = null,
    /** About how far they run, dp. */
    val waveReach: Int? = null,
    /** Sends one more now and then for as long as it is held. */
    val waveHold: Boolean? = null,
    /** 0..1: light under a finger on the touchpad. A workspace's and the Defaults' only. */
    val touchLight: Float? = null,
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
        const val MAX_WAVES = 6
        const val MIN_WAVE_WIDTH = 6f
        const val MAX_WAVE_WIDTH = 60f
        const val MIN_WAVE_SPEED = 0.4f
        const val MAX_WAVE_SPEED = 3f
        const val MIN_WAVE_REACH = 40
        const val MAX_WAVE_REACH = 500
        const val MIN_LIGHT_MS = 150
        const val MAX_LIGHT_MS = 1500
        const val MIN_LABEL_SCALE = 0.5f
        const val MAX_LABEL_SCALE = 2.5f

        /** [sink] 1 makes a pressed control this much smaller. */
        const val MAX_SINK = 0.2f

        /** The Defaults' parent. */
        val BUILT_IN = ButtonLook(
            tint = LookTint.ACCENT, fill = LookFill.DEEP, fillAlpha = 1f, fillAngle = 90,
            outline = LookOutline.DIAL, outlineWidth = 1f, rounding = 0.3f,
            depth = LookDepth.FLAT, depthAmount = 0.5f, glow = 0f,
            press = PressEffect.ARC, pressMs = 200, pressGlow = 0.1f, sink = 0f, hold = HoldEffect.STEADY,
            labelScale = 1f, labelBold = false, labelStyle = LabelStyle.PLAIN,
            slider = SliderFill.GAUGE, sliderHandle = SliderHandle.LINE, sliderTicks = true,
            edgeLight = EdgeLight.RUN, backlight = Backlight.PULSE, lightAmount = 0.6f, lightMs = 450, lightNear = 0.5f, touchLight = 0.35f,
            waveCount = 2, waveWidth = 14f, waveSoft = 0.25f, waveSpeed = 1f, waveReach = 200, waveHold = true,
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
    LABEL_STYLE({ it.labelStyle }, { t, f -> t.copy(labelStyle = f.labelStyle) }),
    SLIDER({ it.slider }, { t, f -> t.copy(slider = f.slider) }),
    SLIDER_COLOR({ it.sliderColor }, { t, f -> t.copy(sliderColor = f.sliderColor) }),
    SLIDER_COLOR2({ it.sliderColor2 }, { t, f -> t.copy(sliderColor2 = f.sliderColor2) }),
    SLIDER_HANDLE({ it.sliderHandle }, { t, f -> t.copy(sliderHandle = f.sliderHandle) }),
    SLIDER_TICKS({ it.sliderTicks }, { t, f -> t.copy(sliderTicks = f.sliderTicks) }),
    EDGE_LIGHT({ it.edgeLight }, { t, f -> t.copy(edgeLight = f.edgeLight) }),
    BACKLIGHT({ it.backlight }, { t, f -> t.copy(backlight = f.backlight) }),
    LIGHT_AMOUNT({ it.lightAmount }, { t, f -> t.copy(lightAmount = f.lightAmount) }),
    LIGHT_MS({ it.lightMs }, { t, f -> t.copy(lightMs = f.lightMs) }),
    LIGHT_NEAR({ it.lightNear }, { t, f -> t.copy(lightNear = f.lightNear) }),
    LIGHT_COLOR({ it.lightColor }, { t, f -> t.copy(lightColor = f.lightColor) }),
    WAVE_COUNT({ it.waveCount }, { t, f -> t.copy(waveCount = f.waveCount) }),
    WAVE_WIDTH({ it.waveWidth }, { t, f -> t.copy(waveWidth = f.waveWidth) }),
    WAVE_SOFT({ it.waveSoft }, { t, f -> t.copy(waveSoft = f.waveSoft) }),
    WAVE_SPEED({ it.waveSpeed }, { t, f -> t.copy(waveSpeed = f.waveSpeed) }),
    WAVE_REACH({ it.waveReach }, { t, f -> t.copy(waveReach = f.waveReach) }),
    WAVE_HOLD({ it.waveHold }, { t, f -> t.copy(waveHold = f.waveHold) }),
    TOUCH_LIGHT({ it.touchLight }, { t, f -> t.copy(touchLight = f.touchLight) });

    fun isSet(look: ButtonLook): Boolean = get(look) != null

    /** [a] and [b] have the same value here. */
    fun same(a: ButtonLook, b: ButtonLook): Boolean = get(a) == get(b)

    /** [look] following the level above for this field again. */
    fun reset(look: ButtonLook): ButtonLook = take(look, ButtonLook.NOTHING)

    companion object {
        /** What a [LightPreset] sets. */
        val LIGHT = listOf(EDGE_LIGHT, BACKLIGHT, LIGHT_AMOUNT, LIGHT_MS, LIGHT_NEAR, TOUCH_LIGHT)

        /** All of the light, which a [LookTheme] leaves alone: a preset leaves its colour and how its waves are. */
        val ALL_LIGHT = LIGHT + listOf(LIGHT_COLOR, WAVE_COUNT, WAVE_WIDTH, WAVE_SOFT, WAVE_SPEED, WAVE_REACH, WAVE_HOLD)
    }
}

/** How lively the pad's light is, in one tap. It sets every field of [LookField.LIGHT]; the light's colour and how its waves are stay. */
enum class LightPreset(val label: String, private val look: ButtonLook) {
    OFF("Off", ButtonLook(edgeLight = EdgeLight.NONE, backlight = Backlight.NONE, lightAmount = 0f, lightMs = 450, lightNear = 0f, touchLight = 0f)),
    CALM("Calm", ButtonLook(edgeLight = EdgeLight.FOLLOW, backlight = Backlight.GLOW, lightAmount = 0.4f, lightMs = 350, lightNear = 0.25f, touchLight = 0.2f)),

    /** The built-in one. */
    ALIVE("Alive", ButtonLook.BUILT_IN),
    WAVES("Waves", ButtonLook(edgeLight = EdgeLight.RUN, backlight = Backlight.SHAPE, lightAmount = 0.8f, lightMs = 600, lightNear = 0.9f, touchLight = 0.5f)),
    ;

    fun over(to: ButtonLook): ButtonLook = LookField.LIGHT.fold(to) { r, f -> f.take(r, look) }

    fun matches(shown: ButtonLook): Boolean = LookField.LIGHT.all { it.same(shown, look) }
}

/**
 * A ready look, one tap in the Look settings: it sets the fields it needs and clears the rest of that
 * level's. None but CLASSIC and TITAN names a colour, so each comes in the accent, or in any colour picked for it.
 */
enum class LookTheme(val label: String, val look: ButtonLook) {
    DIAL("Dial", ButtonLook.NOTHING),
    HUD("HUD", ButtonLook(
        fill = LookFill.SOLID, fillAlpha = 0.07f, outline = LookOutline.FRAME, outlineWidth = 1.25f, rounding = 0.06f,
        press = PressEffect.LOCK_ON, pressMs = 260, pressGlow = 0.45f, labelStyle = LabelStyle.TECH,
    )),
    HOLO("Holo", ButtonLook(
        fill = LookFill.SCANLINES, fillAlpha = 0.3f, outline = LookOutline.SOLID, outlineWidth = 1f, glow = 0.28f,
        press = PressEffect.SCAN, pressMs = 340, pressGlow = 0.7f, hold = HoldEffect.BREATHE, slider = SliderFill.WAVE, labelStyle = LabelStyle.TECH,
    )),
    REACTOR("Reactor", ButtonLook(
        fill = LookFill.EDGE, fillAlpha = 0.45f, outline = LookOutline.SEGMENTED, outlineWidth = 2f, glow = 0.12f,
        press = PressEffect.CHARGE, pressMs = 380, pressGlow = 0.8f, hold = HoldEffect.RING, slider = SliderFill.SEGMENTS, labelStyle = LabelStyle.TECH,
    )),
    TACTICAL("Tactical", ButtonLook(
        fill = LookFill.HATCH, fillAlpha = 0.22f, outline = LookOutline.BRACKETS, outlineWidth = 1.5f, rounding = 0f,
        press = PressEffect.SWEEP, pressMs = 220, pressGlow = 0.3f, labelBold = true, slider = SliderFill.GAUGE, labelStyle = LabelStyle.TECH,
    )),
    PLASMA("Plasma", ButtonLook(
        fill = LookFill.EDGE, fillAlpha = 0.6f, outline = LookOutline.DOUBLE, outlineWidth = 1.25f, rounding = 0.3f, glow = 0.55f,
        press = PressEffect.PULSE, pressMs = 420, pressGlow = 1f, hold = HoldEffect.ORBIT, slider = SliderFill.NEON, labelStyle = LabelStyle.TECH,
    )),
    GRID("Grid", ButtonLook(
        fill = LookFill.DOTS, fillAlpha = 0.35f, outline = LookOutline.TICKS, outlineWidth = 1f,
        press = PressEffect.RIPPLE, pressMs = 420, pressGlow = 0.35f, slider = SliderFill.GAUGE, labelStyle = LabelStyle.TECH,
    )),
    TITAN("Titan", ButtonLook(
        tint = LookTint.OWN, color = 0xFF39424C, color2 = 0xFF161B21, fill = LookFill.LINEAR, fillAlpha = 0.96f, fillAngle = 60,
        outline = LookOutline.SOLID, outlineColor = 0xFF5F6D7A, outlineWidth = 1f, rounding = 0.1f, depth = LookDepth.SUNKEN, depthAmount = 0.45f,
        press = PressEffect.SWEEP, pressMs = 260, pressGlow = 0.6f, sink = 0.15f, slider = SliderFill.TRACK, labelStyle = LabelStyle.TECH,
    )),
    ACTION("By action", ButtonLook(
        tint = LookTint.ACTION, fill = LookFill.EDGE, fillAlpha = 0.4f, outline = LookOutline.SOLID, outlineWidth = 1.5f,
        press = PressEffect.RIPPLE, pressMs = 320, pressGlow = 0.6f, slider = SliderFill.TRACK, sliderHandle = SliderHandle.KNOB, labelStyle = LabelStyle.TECH,
    )),

    /** The pad as it looked before controls had looks. */
    CLASSIC("Classic", ButtonLook(
        tint = LookTint.OWN, fill = LookFill.NONE, outline = LookOutline.SOLID, outlineWidth = 2f, rounding = 0.24f,
        press = PressEffect.NONE, pressGlow = 0f, labelStyle = LabelStyle.PLAIN, slider = SliderFill.CLASSIC,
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

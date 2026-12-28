package com.oleroma.gyrophone.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/** Buttons of the game pad the host sees. Bit index = HID button number - 1. */
@Serializable
enum class GamepadButton(val bit: Int, val label: String) {
    A(0, "A"), B(1, "B"), X(2, "X"), Y(3, "Y"),
    LB(4, "LB"), RB(5, "RB"), BACK(6, "View"), START(7, "Menu"),
    LS(8, "LS"), RS(9, "RS"), GUIDE(10, "Guide"),
    M1(11, "M1"), M2(12, "M2"), M3(13, "M3"), M4(14, "M4"), SHARE(15, "Share"),

    // D-pad buttons are folded into the hat switch, not the button bitmask.
    DPAD_UP(-1, "Up"), DPAD_DOWN(-1, "Down"), DPAD_LEFT(-1, "Left"), DPAD_RIGHT(-1, "Right");
}

@Serializable
enum class GamepadAxis {
    LX, LY, RX, RY, LT, RT;

    val isTrigger: Boolean get() = this == LT || this == RT
}

@Serializable
enum class AxisHalf { FULL, POSITIVE, NEGATIVE }

/**
 * A digital stage of a physical stick or trigger axis ([InputSource.Axis.stage]), set by its
 * preset's tuning ([StickTuning], [TriggerTuning]).
 */
@Serializable
enum class AxisStage {
    /** The axis itself (analog). */
    NONE,

    /**
     * A stick pushed past its outer ring, only in that direction's pie: a direction card's outer zone
     * (its chips after the separator). FULL (any direction) is no longer made: older ones become the
     * four directions' ([DevicePresets.foldOuterAny]).
     */
    OUTER,

    /** A trigger pulled past its press point. */
    PRESS,

    /** A trigger pulled all the way (past its full pull point). */
    FULL_PULL,
}

@Serializable
enum class StickAxis { X, Y }

/** Relative mouse output of a swipe axis ([OutputTarget.MouseAxis]). */
@Serializable
enum class MouseMotion(val label: String) {
    MOVE_X("Mouse move X"), MOVE_Y("Mouse move Y"), WHEEL("Scroll"), HWHEEL("Scroll sideways");

    /** The wheel's, not the pointer's. */
    val scrolls: Boolean get() = this == WHEEL || this == HWHEEL
}

/**
 * Where a finger is on a touch button or the workspace touchpad ([InputSource.Finger]), 0..1:
 * X from the left edge, Y from the bottom edge; on round buttons also DISTANCE from the centre
 * (0) to the rim (1) and ANGLE, a dial from the top (0) clockwise once around (to 1).
 */
@Serializable
enum class FingerAxis(val label: String, val roundOnly: Boolean = false) {
    X("Position X"), Y("Position Y"), DISTANCE("Position distance", roundOnly = true), ANGLE("Position angle", roundOnly = true),
}

/**
 * A chip's output range ([Mapping.range]): its input's value 0..1 (its size, for a -1..1 axis)
 * goes from [from] to [to] in a straight line while the input is active; [from] > [to] reverses
 * it. In the output's own unit: 0..1 of a pad axis or trigger, counts per degree for
 * [OutputTarget.GyroSens], ms for [OutputTarget.TapTime].
 */
@Serializable
data class AxisRange(val from: Float, val to: Float) {
    fun of(v: Float): Float = from + (to - from) * v.coerceIn(0f, 1f)
}

/** A diagonal zone of a touch stick split into 8 directions ([StickZones.EIGHT]). */
@Serializable
enum class StickDiagonal(val label: String) {
    UP_LEFT("Up-left"), UP_RIGHT("Up-right"), DOWN_LEFT("Down-left"), DOWN_RIGHT("Down-right"),
}

@Serializable
enum class MouseButton(val bit: Int) { LEFT(0), RIGHT(1), MIDDLE(2), BACK(3), FORWARD(4) }

/**
 * When an [InputSource.TouchArea] is held. HELD (sticks): from touch-down on the stick until
 * lift. OUTSIDE: while a finger that touched down on the control is outside its area. ZONE (shown as Area): while
 * any finger is inside its area, wherever it touched down.
 */
@Serializable
enum class TouchAreaKind(val label: String) { HELD("On touch"), OUTSIDE("Outside"), ZONE("Inside") }

/**
 * A mappable input of a touch surface (the workspace touchpad), per finger count
 * ([InputSource.Surface]). TAP: a short pulse on a still, quick lift; DOUBLE_TAP: a second tap
 * soon after (within the workspace's double-tap window; with one finger it is held from that touch
 * down until it lifts, so moving drags with it held); TAP_DRAG (one finger): held from a tap's
 * lift while a second touch may follow, through that touch (a drag); HOLD: while exactly that
 * many fingers are down; LONG_PRESS: once they have stayed still for the long-press time, until
 * they lift; RELEASE: a pulse each time the fingers all lift. A tap waits out the double-tap
 * window only when its double tap does something else (see [ButtonGesture]). MOTION_X / Y:
 * the fingers' travel (cursor, scroll, a stick from the touch-down point, switching apps);
 * SWIPE_*: a pulse each time the fingers have travelled a distance since turning that way; HOLD_*:
 * held as [TouchpadSettings.holdMode] says (direction pies, distances and the latch are in
 * [TouchpadSettings]). PINCH: the spread change (zoom); PINCH_IN / OUT: held while pinching.
 */
@Serializable
enum class SurfaceInput(val label: String, val motion: Boolean = false) {
    TAP("Tap"), DOUBLE_TAP("Double tap"), TAP_DRAG("Tap-drag"), HOLD("Hold"), LONG_PRESS("Long press"),
    RELEASE("Release"),
    MOTION_X("Move X", motion = true), MOTION_Y("Move Y", motion = true),
    SWIPE_LEFT("Quick swipe ←"), SWIPE_RIGHT("Quick swipe →"), SWIPE_UP("Quick swipe ↑"), SWIPE_DOWN("Quick swipe ↓"),
    HOLD_LEFT("Swipe ←"), HOLD_RIGHT("Swipe →"), HOLD_UP("Swipe ↑"), HOLD_DOWN("Swipe ↓"),
    PINCH("Pinch", motion = true), PINCH_IN("Pinch in"), PINCH_OUT("Pinch out"),

    /** A pulse each time exactly that many fingers come down (the hold starting). */
    PRESS("Press"),

    /**
     * HOLD_ANY: held while the finger is past the hold distance from where it touched down, in any
     * direction (straight-line distance; its zones go by that distance). SWIPE_ANY: a pulse with
     * each quick swipe, whichever way. Every swipe direction's chips share one Swipe row, each
     * chip with its own direction ([Bindings.swipeWheres]).
     */
    HOLD_ANY("Swipe"), SWIPE_ANY("Quick swipe any way"),
}

/** The swipe slots, by [holdSlot]: the four directions ([Direction.ordinal]), then any way ([ANY_SLOT]). */
const val SWIPE_SLOTS = 5
const val ANY_SLOT = 4

/** The slot of a held swipe input (Swipe ←→↑↓: [Direction.ordinal]; Swipe any way: [ANY_SLOT]), else -1. */
val SurfaceInput.holdSlot: Int
    get() = holdDirection?.ordinal ?: if (this == SurfaceInput.HOLD_ANY) ANY_SLOT else -1

/** The slot of a quick swipe input, as [holdSlot], else -1. */
val SurfaceInput.quickSlot: Int
    get() = swipeDirection?.ordinal ?: if (this == SurfaceInput.SWIPE_ANY) ANY_SLOT else -1

/** A held swipe input (any direction, or any way): it has length zones and swipe triggers. */
val SurfaceInput.heldSwipe: Boolean get() = holdSlot >= 0

/** The held swipe input of [slot] ([holdSlot]). */
fun holdInputOf(slot: Int): SurfaceInput = when (slot) {
    0 -> SurfaceInput.HOLD_UP
    1 -> SurfaceInput.HOLD_RIGHT
    2 -> SurfaceInput.HOLD_DOWN
    3 -> SurfaceInput.HOLD_LEFT
    else -> SurfaceInput.HOLD_ANY
}

/** The quick swipe input of [slot] ([quickSlot]). */
fun quickInputOf(slot: Int): SurfaceInput = when (slot) {
    0 -> SurfaceInput.SWIPE_UP
    1 -> SurfaceInput.SWIPE_RIGHT
    2 -> SurfaceInput.SWIPE_DOWN
    3 -> SurfaceInput.SWIPE_LEFT
    else -> SurfaceInput.SWIPE_ANY
}

/** The direction of a swipe input (Swipe ←→↑↓), else null. */
val SurfaceInput.swipeDirection: Direction?
    get() = when (this) {
        SurfaceInput.SWIPE_UP -> Direction.UP
        SurfaceInput.SWIPE_RIGHT -> Direction.RIGHT
        SurfaceInput.SWIPE_DOWN -> Direction.DOWN
        SurfaceInput.SWIPE_LEFT -> Direction.LEFT
        else -> null
    }

/** The direction of a held direction input (Hold ←→↑↓), else null. */
val SurfaceInput.holdDirection: Direction?
    get() = when (this) {
        SurfaceInput.HOLD_UP -> Direction.UP
        SurfaceInput.HOLD_RIGHT -> Direction.RIGHT
        SurfaceInput.HOLD_DOWN -> Direction.DOWN
        SurfaceInput.HOLD_LEFT -> Direction.LEFT
        else -> null
    }

/**
 * The gestures every button-like input offers (touch buttons, controller and keyboard keys, touch
 * surfaces): a tap is a short press, fired on its lift; a double tap a second press within the
 * double-tap window after a tap, held while that press is held (never a tap or long press too);
 * a long press one held for the long-press time, until it lifts (never a tap); a release fires on
 * every lift. A tap waits out the double-tap window only when the double tap does something else,
 * so a tap and double tap mapped alike (a double click) stay instant.
 */
@Serializable
enum class ButtonGesture(val label: String) {
    TAP("Tap"), DOUBLE_TAP("Double tap"), LONG_PRESS("Long press"), RELEASE("Release"),

    /** A pulse at every press, however long it is held. */
    PRESS("Press"),
}

/** Something on the phone side that produces input. */
@Serializable
sealed interface InputSource {
    /** A key or button of any input device attached to the phone (gamepad, keyboard...). */
    @Serializable
    @SerialName("key")
    data class Key(val keyCode: Int) : InputSource

    /** A [ButtonGesture] of a key or button of an attached device (see [Key]). */
    @Serializable
    @SerialName("key_gesture")
    data class KeyGesture(val keyCode: Int, val gesture: ButtonGesture) : InputSource

    /**
     * An analog axis of an attached device. [half] picks one direction for axis-to-button use.
     * [stage]: a digital stage of it instead ([AxisStage]): a stick's outer ring, a trigger's press
     * or full pull.
     */
    @Serializable
    @SerialName("axis")
    data class Axis(val axis: Int, val half: AxisHalf = AxisHalf.FULL, val stage: AxisStage = AxisStage.NONE) : InputSource

    /** A virtual touchscreen button, by [TouchControl.id]: held from touch-down to lift. */
    @Serializable
    @SerialName("touch")
    data class Touch(val id: String) : InputSource

    /**
     * A touch button's tap: a press shorter than the long-press time ([TouchControl.longPress]),
     * fired as a short press when it lifts. With a [TouchDoubleTap] mapping it waits out the
     * double-tap window first, and the taps of a double tap are not taps.
     */
    @Serializable
    @SerialName("touch_tap")
    data class TouchTap(val id: String) : InputSource

    /** A touch button's long press: on once held past the long-press time, until it lifts. */
    @Serializable
    @SerialName("touch_long")
    data class TouchLongPress(val id: String) : InputSource

    /** A touch button's release: a short press each time the button lets go. */
    @Serializable
    @SerialName("touch_release")
    data class TouchRelease(val id: String) : InputSource

    /**
     * A touch button's double tap: a second press within the double-tap window
     * ([TouchControl.doubleTap]) after a tap, held while that press is held.
     */
    @Serializable
    @SerialName("touch_double")
    data class TouchDoubleTap(val id: String) : InputSource

    /**
     * One axis of a virtual touchscreen stick. [outer]: a direction's outer zone, on while that
     * direction is pressed and the stick is pushed past its [TouchControl.outerRing].
     */
    @Serializable
    @SerialName("touch_stick")
    data class TouchStick(val id: String, val axis: StickAxis, val half: AxisHalf = AxisHalf.FULL, val outer: Boolean = false) : InputSource

    /** A diagonal zone of a virtual touchscreen stick with 8 zones; [outer] as [TouchStick.outer]. */
    @Serializable
    @SerialName("touch_stick_diagonal")
    data class TouchStickDiagonal(val id: String, val diagonal: StickDiagonal, val outer: Boolean = false) : InputSource

    /**
     * A swipe on a touch button in swipe mode ([TouchControl.swipe]). FULL: the axis, as relative
     * motion for [OutputTarget.MouseAxis] and as the distance from the touch-down point (a floating
     * stick) for everything else; a half: that direction of the distance, pressed past half of it.
     */
    @Serializable
    @SerialName("touch_swipe")
    data class TouchSwipe(val id: String, val axis: StickAxis, val half: AxisHalf = AxisHalf.FULL) : InputSource

    /**
     * Where fingers are relative to a touch control's area (see [TouchAreaKind]); the pad screen
     * drives it. [on]: its trigger ([Trigger]), worked out from that on / off by the engine (Area
     * and Outside only; HOLD = while it is on).
     */
    @Serializable
    @SerialName("touch_area")
    data class TouchArea(val id: String, val kind: TouchAreaKind, val on: Trigger = Trigger.HOLD) : InputSource

    /**
     * An input of a touch surface with [fingers] (1..4) down; [id] "" = the workspace touchpad.
     * [zone]: for a held direction (Hold ←→↑↓), its length zone from 0 (the first, from the hold
     * distance on; see [TouchpadSettings.holdZone]); 0 for every other input.
     * [on]: when a swipe fires ([Triggers]): HOLD = as the input itself; on a held direction
     * LONG_PRESS (held long enough) or RELEASE (its lift), on a swipe DOUBLE_TAP (a second swipe
     * soon after). The engine works these out from the input itself ([MappingEngine]).
     */
    @Serializable
    @SerialName("surface")
    data class Surface(
        val fingers: Int,
        val input: SurfaceInput,
        val id: String = "",
        val zone: Int = 0,
        val on: Trigger = Trigger.HOLD,
    ) : InputSource

    /**
     * The phone turning about gyro [axis] (yaw right, pitch up, roll clockwise as the player sees
     * it are +), in °/s, while gyro is on. [id] "" = the workspace's, always; else touch button
     * [id]'s, only while it is pressed: it then takes that axis over from the workspace (of
     * several, the last pressed).
     */
    @Serializable
    @SerialName("gyro")
    data class Gyro(val axis: MotionAxis, val id: String = "") : InputSource

    /**
     * How far the phone is tilted ([com.oleroma.gyrophone.core.engine.TiltShake]): X sideways
     * (+ right, turning it like a wheel), Y forward and back (+ back, the top edge toward you;
     * forward pushes a stick up), full at the tilt range. [half] as for an [Axis]. [id] "" = the
     * workspace's, always; else touch button [id]'s, only while it is pressed.
     */
    @Serializable
    @SerialName("tilt")
    data class Tilt(val axis: StickAxis, val half: AxisHalf = AxisHalf.FULL, val id: String = "") : InputSource

    /**
     * Where the first finger is on touch button [id] ("" = the workspace touchpad, its first
     * finger), 0..1 along [axis] ([FingerAxis]), past the input's deadzones
     * ([FingerAxisSettings]); active from touch-down to lift (0 is a value too while touching).
     */
    @Serializable
    @SerialName("finger")
    data class Finger(val id: String, val axis: FingerAxis) : InputSource

    /**
     * Slot [slot] of touch button [id]'s action wheel ([SlideMode.WHEEL]): 0 at the top, then
     * clockwise, [WheelSettings.CENTER] the middle one. A short press as the finger lets go on it,
     * or held while the finger points at it ([WheelSettings.fire]).
     */
    @Serializable
    @SerialName("wheel_slot")
    data class WheelSlot(val id: String, val slot: Int) : InputSource

    /** One step of touch button [id]'s dial ([SlideMode.DIAL]) turning [way]: a short press each. */
    @Serializable
    @SerialName("spin")
    data class Spin(val id: String, val way: SpinWay) : InputSource

    /** A shake of the phone: a short press. [id] as for [Tilt]. */
    @Serializable
    @SerialName("shake")
    data class Shake(val id: String = "") : InputSource
}

/** Something the host PC receives. */
@Serializable
sealed interface OutputTarget {
    @Serializable
    @SerialName("pad")
    data class Pad(val button: GamepadButton) : OutputTarget

    /** Game pad axis; [scale] is applied to the source value (-1 inverts, digital sources give ±scale). */
    @Serializable
    @SerialName("pad_axis")
    data class PadAxis(val axis: GamepadAxis, val scale: Float = 1f) : OutputTarget

    /** Keyboard key by HID usage ID (see HidUsage), held as [mode] says. */
    @Serializable
    @SerialName("key")
    data class Key(val usage: Int, val mode: KeyMode = KeyMode.HOLD) : OutputTarget

    @Serializable
    @SerialName("mouse")
    data class Mouse(val button: MouseButton) : OutputTarget

    /**
     * Mouse motion or scrolling that follows a swipe axis ([InputSource.TouchSwipe] FULL), scaled
     * by the button's swipe sensitivity. Scrolling is natural (the page follows the finger);
     * [scale] -1 reverses. On a stick or tilt axis ([movesMouseAtSpeed]) it keeps moving while the
     * axis is off its rest, as fast as [stick] says (null = [StickSpeed.DEFAULT]).
     */
    @Serializable
    @SerialName("mouse_axis")
    data class MouseAxis(val motion: MouseMotion, val scale: Float = 1f, val stick: StickSpeed? = null) : OutputTarget

    /** Mouse wheel, +1 up / -1 down per press. */
    @Serializable
    @SerialName("wheel")
    data class Wheel(val step: Int) : OutputTarget

    /** Sideways wheel, one notch right (+1) or left (-1) per press. */
    @Serializable
    @SerialName("side_wheel")
    data class SideWheel(val step: Int) : OutputTarget

    /**
     * Turns the camera by [degrees] toward [way] with the mouse, by the game's full turn
     * ([GyroSettings.gameCountsPer360]; without it set it does nothing): at once, or evenly over
     * [overMs]. Each press turns once.
     */
    @Serializable
    @SerialName("turn")
    data class Turn(val degrees: Float = 180f, val way: Direction = Direction.RIGHT, val overMs: Int = 0) : OutputTarget {
        companion object {
            const val MAX_DEGREES = 360f
            const val MAX_OVER_MS = 2_000
        }
    }

    /**
     * One press plays [steps] once, however long it is held; a press while it still plays does
     * nothing. [stopOnLetGo]: letting go ends it. Whatever it holds is let go when it ends, is
     * stopped, the layers or the workspace change, or everything is released.
     */
    @Serializable
    @SerialName("sequence")
    data class Sequence(
        val steps: List<SequenceStep> = emptyList(),
        val stopOnLetGo: Boolean = false,
        val name: String = "",
    ) : OutputTarget {
        // Held event targets sit in the engine's hash sets: the steps are hashed once.
        @Transient
        private val hash: Int = java.util.Objects.hash(steps, stopOnLetGo, name)
        override fun hashCode(): Int = hash
    }

    /** One press types [text] once ([TextTyping]), then Enter with [enter]; otherwise as a [Sequence]. */
    @Serializable
    @SerialName("type_text")
    data class TypeText(val text: String = "", val enter: Boolean = false) : OutputTarget

    /** From before the hold / toggle mode went: now works as a ratchet ([GyroPause]). */
    @Serializable
    @SerialName("gyro_hold")
    data object GyroHold : OutputTarget

    /**
     * Toggle gyro: each press swaps "ratchet disables" and "ratchet enables" (until the workspace
     * changes). Does nothing while gyro is off ([GyroMode.SENSOR_OFF]).
     */
    @Serializable
    @SerialName("gyro_toggle")
    data object GyroToggle : OutputTarget

    /**
     * Ratchet: while the source is held, gyro in "ratchet disables" pauses (re-centre the phone) and
     * gyro in "ratchet enables" engages. See [GyroMode].
     */
    @Serializable
    @SerialName("gyro_pause")
    data object GyroPause : OutputTarget

    /** A ratchet ([GyroPause]) of gyro [axis] only, as that axis's ratchet mode says ([GyroSettings.modeOf]). */
    @Serializable
    @SerialName("gyro_pause_axis")
    data class GyroPauseAxis(val axis: MotionAxis) : OutputTarget

    /**
     * Windows app switching from a surface's Move X: Alt is held while the fingers stay down and
     * Tab (moving right) or Shift+Tab (moving left) is sent per step of travel.
     */
    @Serializable
    @SerialName("switch_apps")
    data object SwitchApps : OutputTarget

    /** Zoom from a surface's Pinch: Ctrl + wheel, spreading apart zooms in. */
    @Serializable
    @SerialName("zoom")
    data object Zoom : OutputTarget

    /**
     * The phone vibrates (only while a PC is connected): a tick when the source engages and/or
     * lets go (entering / leaving a zone) as [edge] says, or while it is [held] (an axis: stronger
     * the further it is pushed). [feel] and [edge] null = the workspace's ([Workspace.haptics],
     * [Workspace.hapticEdge]).
     */
    @Serializable
    @SerialName("haptic")
    data class Haptic(val held: Boolean = false, val feel: HapticFeel? = null, val edge: HapticEdge? = null) :
        OutputTarget

    /**
     * A haptic tick each time the source's value crosses a step of [percent] % (detents along an
     * axis; a button ticks on press and release). [feel] as in [Haptic].
     */
    @Serializable
    @SerialName("haptic_step")
    data class HapticStep(val percent: Int = DEFAULT_STEP_PERCENT, val feel: HapticFeel? = null) : OutputTarget {
        companion object {
            const val DEFAULT_STEP_PERCENT = 10
            const val MIN_STEP_PERCENT = 2
            const val MAX_STEP_PERCENT = 50
        }
    }

    /**
     * A layer action on the mapping sets ([Mapping.set]). Not [override]: the mapping set — every
     * input does what set [set] maps, and nothing if it maps nothing; it clears the overrides.
     * [override]: set [set] is laid over the current set — inputs it maps do that, every other
     * input keeps the current set's; pressed again (or any mapping set) it goes. [whileHeld]: only
     * while the source is held; on release things go back. Inputs held at the change keep pressing
     * what they pressed until released, unless they follow layers ([TouchControl.followLayers]);
     * [switchHeld] is no longer used (it was this per action). The source that holds the action always keeps it; with
     * [whileHeld] it also presses what the new set maps it to (not that set's layer actions).
     */
    @Serializable
    @SerialName("layer")
    data class Layer(
        val set: Int,
        val override: Boolean = false,
        val whileHeld: Boolean = false,
        val switchHeld: Boolean = false,
    ) : OutputTarget

    /**
     * Back to the mapping sets in use before the last layer change ([Layer] press or release, or
     * another Layer back): pressed twice it swaps back again.
     */
    @Serializable
    @SerialName("layer_back")
    data object LayerBack : OutputTarget

    /** Ends the toggles that end on it ([MapOptions.endsOnLetGo]); shown as "(Let go)". */
    @Serializable
    @SerialName("let_go")
    data object LetGo : OutputTarget

    /**
     * The phone's pad screen goes black (touch buttons off) until it is tapped: saves battery while
     * only a controller is used. Nothing is sent to the PC.
     */
    @Serializable
    @SerialName("black_screen")
    data object BlackScreen : OutputTarget

    /** The pad shows the workspace before this one (the last one with wrap-around). Nothing is sent to the PC. */
    @Serializable
    @SerialName("previous_workspace")
    data object PreviousWorkspace : OutputTarget

    /** The pad shows the workspace after this one (the first one with wrap-around). Nothing is sent to the PC. */
    @Serializable
    @SerialName("next_workspace")
    data object NextWorkspace : OutputTarget

    /** The pad goes fullscreen (the buttons at its top hide), or back. Nothing is sent to the PC. */
    @Serializable
    @SerialName("fullscreen")
    data object Fullscreen : OutputTarget

    /**
     * Set orientation: the way the phone is held now becomes the workspace's base orientation
     * ([GyroSettings.yawAxis], Set grip) for everything gyro, and every gyro display in the
     * workspace and every PC overlay starts level from it. Not [granular]: the grip snaps to the
     * nearest screen axis, either way up; [granular]: the exact tilt back ([GyroSettings.gripPitch]),
     * side tilt left out. Saved by its old name ("Level displays").
     */
    @Serializable
    @SerialName("level_displays")
    data class SetOrientation(val granular: Boolean = false) : OutputTarget

    /**
     * Calibrate the gyro's drift (GP's drift correction): the pad shows a popup counting down
     * [countdownS] seconds to lay the phone still, then measures for [measureS] seconds (longer
     * averages out more noise). Pressed again while it counts or measures, it cancels. Nothing is
     * sent to the PC.
     */
    @Serializable
    @SerialName("calibrate_gyro")
    data class Calibrate(val countdownS: Int = DEFAULT_COUNTDOWN_S, val measureS: Int = DEFAULT_MEASURE_S) : OutputTarget {
        companion object {
            const val DEFAULT_COUNTDOWN_S = 3
            const val MAX_COUNTDOWN_S = 10
            const val DEFAULT_MEASURE_S = 2
            const val MIN_MEASURE_S = 1
            const val MAX_MEASURE_S = 10
        }
    }

    /** Clears every laser pointer display's paint and trail in the workspace and on the PC overlays. */
    @Serializable
    @SerialName("clear_displays")
    data object ClearDisplays : OutputTarget

    /**
     * Gyro sensitivity of [axis] ([MotionAxis.NONE] = every axis) from the source's value, through
     * the chip's range ([Mapping.range], counts per degree) while the source is active. It wins over
     * every other sensitivity (the button's held, the workspace's); of several active, the last
     * activated wins.
     */
    /**
     * With [named] (a [NamedSens.id]) it is one of the workspace's named sensitivities instead: a value
     * of its own (until set, the shared Sensitivity) that any gyro sensitivity can follow
     * ([SensLink]); [axis] is then [MotionAxis.NONE].
     */
    @Serializable
    @SerialName("gyro_sens")
    data class GyroSens(val axis: MotionAxis = MotionAxis.NONE, val named: Int = 0) : OutputTarget

    /**
     * Touch sensitivity: the touchpad's Move sensitivity ([TouchpadSettings.sensitivity]; [axis]
     * null = every Move, X / Y = the one-finger Move X / Y) from the source's value, through the
     * chip's range, like [GyroSens].
     */
    /** With [named] (a [NamedSens.id]) one of the workspace's named touch sensitivities instead, like [GyroSens.named]; [axis] is then null. */
    @Serializable
    @SerialName("touch_sens")
    data class TouchSens(val axis: StickAxis? = null, val named: Int = 0) : OutputTarget

    /**
     * Tap time ([Workspace.longPressMs], ms) from the source's value, through the chip's range, like
     * [GyroSens]: the one the workspace's touch buttons, touchpad and keys follow (those with their
     * own Tap time keep it). It is read as each tap is judged, so it changes the taps to come.
     */
    @Serializable
    @SerialName("tap_time")
    data object TapTime : OutputTarget

    /**
     * Gyro inertia glide of [axis] ([MotionAxis.NONE] = every axis; [GyroSettings.glideMs], ms) from
     * the source's value, through the chip's range, like [GyroSens]. It changes only how long a
     * glide lasts: Inertia itself stays on or off as set.
     */
    @Serializable
    @SerialName("gyro_glide")
    data class GyroGlide(val axis: MotionAxis = MotionAxis.NONE) : OutputTarget

    /**
     * Tilt range ([GyroSettings.tiltRangeDeg], degrees; [axis] null = both, X = sideways, Y =
     * forward and back): how far a tilt goes for full, from the source's value through the
     * chip's range, like [GyroSens].
     */
    @Serializable
    @SerialName("tilt_range")
    data class TiltRange(val axis: StickAxis? = null) : OutputTarget

    /** Does nothing: in a set used as an override, it stops an input falling through to the set below. */
    @Serializable
    @SerialName("nothing")
    data object NoOutput : OutputTarget

    /**
     * Does nothing, and stops the one chip of [of] this input would take from the level above
     * (an "override" of an inherited chip, [Inheritance]); the level above's other chips still come.
     */
    @Serializable
    @SerialName("off")
    data class Off(val of: OutputTarget) : OutputTarget
}

/** A chip that does nothing: [OutputTarget.NoOutput] or an [OutputTarget.Off]. */
val OutputTarget.nothing: Boolean get() = this == OutputTarget.NoOutput || this is OutputTarget.Off

/**
 * How a key target ([OutputTarget.Key]) holds its key. HOLD: while the source is held. TOGGLE:
 * each press turns it on or off. NEXT_KEY: a press holds it until the next other key has been
 * pressed and let go (a sticky Shift); pressed again before that, it lets go.
 */
@Serializable
enum class KeyMode(val label: String) { HOLD("Hold"), TOGGLE("Toggle"), NEXT_KEY("Next key only") }

/**
 * [source] presses [target] while mapping set [set] (0 = Base) is in use ([OutputTarget.Layer]),
 * shaped by [options] (null = as the source is held).
 */
@Serializable
data class Mapping(
    val source: InputSource,
    val target: OutputTarget,
    val set: Int = 0,
    val options: MapOptions? = null,
    /** An analog chip's output range ([AxisRange]); null = the input's value as it is. */
    val range: AxisRange? = null,
    /**
     * A Move value chip's change per dp the finger slides, in its output's unit (as [range]);
     * null = the default ([SetValue.defaultPerDp]).
     */
    val perDp: Float? = null,
    /**
     * Buzz: the phone ticks as this chip presses (and lets go, by the haptic edge), with its
     * button's haptic feel ([TouchControl.haptics]) or else the workspace's. The mapping editor's
     * card Buzz switch sets it on every chip of the card.
     */
    val buzz: Boolean = false,
) {
    // The engine looks mappings up in hash maps on every snapshot: the hash of all its parts is
    // worked out once, as it never changes. Equal mappings still have equal hashes.
    @Transient
    private val hash: Int = java.util.Objects.hash(source, target, set, options, range, perDp, buzz)

    /**
     * A value chip on a Position or Move input with How Toggle keeps its value once its input lets
     * go ([SetValue]), until one of its Toggle ends; null = it does not.
     */
    @Transient
    val setValue: SetValue? = options?.takeIf { it.mode == How.TOGGLE && target.valueTarget && source.slides }?.let {
        SetValue(it.endsOnNextInput, it.endsOnLetGo, it.endsAfterMs, it.endsOnTap)
    }

    override fun hashCode(): Int = hash
}

/**
 * A kept value of a value chip ([Mapping.setValue]: a game pad axis or trigger, Gyro or Touch
 * sensitivity, on a Position or Move input, with How Toggle): it keeps the value its input gave
 * it after the finger lifts. With no end ticked, a sensitivity becomes the workspace's slider
 * override ([SliderOverride], saved); a pad axis stays held. It ends (Toggle's "Also ends on") on [endsOnNextInput] (another key, mouse
 * or pad button pressed), [endsOnLetGo] (a [OutputTarget.LetGo] firing), [endsAfterMs] (a timer
 * from the lift; 0 = none) or [endsOnTap] (a tap on its button; Move only, since a tap on a
 * Position input sets the value). Then a sensitivity goes back to its setting, a pad axis to rest.
 */
@Serializable
data class SetValue(
    val endsOnNextInput: Boolean = false,
    val endsOnLetGo: Boolean = false,
    val endsAfterMs: Int = 0,
    val endsOnTap: Boolean = false,
) {
    /** Some end is ticked: the value is held until then, never saved. */
    val ends: Boolean get() = endsOnNextInput || endsOnLetGo || endsAfterMs > 0 || endsOnTap

    companion object {
        /** A value chip to [t] first made a Toggle: sensitivities stay; pad axes end on a Let go. */
        fun initial(t: OutputTarget): SetValue = SetValue(endsOnLetGo = t is OutputTarget.PadAxis)

        /** A Move slide this long (dp) covers a chip's whole range by default (a stick's: from centre to full, as a floating stick). */
        const val FULL_SLIDE_DP = 300f
        const val STICK_FULL_DP = 40f

        /** The default per-dp change of a Move chip to [t] over [range] (its output's unit). */
        fun defaultPerDp(t: OutputTarget, range: AxisRange?): Float {
            if (t is OutputTarget.PadAxis && !t.axis.isTrigger) return 1f / STICK_FULL_DP
            val span = range?.let { kotlin.math.abs(it.to - it.from) } ?: 1f
            return span / FULL_SLIDE_DP
        }
    }
}

/** A chip's output that takes a value and can keep it (How Toggle on Position or Move): a pad axis or trigger, or a [settingTarget]. */
val OutputTarget.valueTarget: Boolean
    get() = this is OutputTarget.PadAxis || settingTarget

/**
 * A chip's output that drives a workspace setting (Gyro or Touch sensitivity, Tap time, Gyro glide,
 * Tilt range): its value
 * lies over the setting while it is active, and a Toggle one with no end is kept as the
 * workspace's slider override ([SliderOverride]).
 */
val OutputTarget.settingTarget: Boolean
    get() = this is OutputTarget.GyroSens || this is OutputTarget.TouchSens || this is OutputTarget.TapTime ||
        this is OutputTarget.GyroGlide || this is OutputTarget.TiltRange

/** A Position or Move input: one a value chip can slide and Set value works on. */
val InputSource.slides: Boolean
    get() = this is InputSource.Finger ||
        (this is InputSource.Surface && (input == SurfaceInput.MOTION_X || input == SurfaceInput.MOTION_Y))

/**
 * How a mapping's output follows its activations ("How" in the editor): HELD for as long as the
 * activation lasts, ONCE a short press as it starts, TOGGLE each activation turns it on, the next
 * off, REPEAT [MapOptions.repeat] short presses as it starts.
 */
@Serializable
enum class How(val label: String, val mark: String) {
    @SerialName("held") HELD("Held", ""),
    @SerialName("once") ONCE("Once", "¹"),
    @SerialName("toggle") TOGGLE("Toggle", "⟲"),
    /** [MapOptions.repeat] short presses one after another as it starts (Repeat ×2: a double click). */
    @SerialName("repeat") REPEAT("Repeat", "×"),
}

/**
 * How a mapping turns its source's activations into output: [how] (see [How]). [cycle]: the mappings of one source and set with cycle on take turns, one per activation, in
 * list order; unused for [cycleResetMs] (0 = never) it starts from the first again. [startDelayMs]: output starts this long after the activation; [minHoldMs]: it lasts
 * at least this long (default [DEFAULT_MIN_HOLD_MS], long enough for apps that poll keys, such as
 * OBS hotkeys; never shorter than the engine's minimum pulse); [endDelayMs]: it lasts this much longer after the source lets go.
 * A TOGGLE also ends ("Also ends on") on [endsOnTap] (the next touch of the same button or
 * surface), [endsOnLetGo] (a [OutputTarget.LetGo] mapping firing), [endsAfterMs] (a timer; 0 =
 * none) and [endsOnNextInput] (once the next other key, mouse button or pad button has been
 * pressed and let go: a sticky Shift) and [endsOnSame] (the same output, its key or button,
 * pressed by another mapping).
 */
@Serializable
data class MapOptions(
    /** Null: Held, or its button's How ([ButtonHow]) on a button that sets one. */
    val how: How? = null,
    /** Superseded by [how] (TOGGLE); still read. */
    val toggle: Boolean = false,
    val cycle: Boolean = false,
    val startDelayMs: Int = 0,
    val endDelayMs: Int = 0,
    val minHoldMs: Int = DEFAULT_MIN_HOLD_MS,
    val endsOnTap: Boolean = false,
    val endsOnLetGo: Boolean = false,
    val endsAfterMs: Int = 0,
    val endsOnNextInput: Boolean = false,
    val endsOnSame: Boolean = false,
    /** [How.REPEAT]: how many short presses ([MIN_REPEAT]..[MAX_REPEAT]). */
    val repeat: Int = 2,
    /** [cycle]: the next activation after this long without one starts the turns over; 0 = never. The longest of the taking-turns mappings counts. */
    val cycleResetMs: Int = 0,
) {
    /** Changes nothing (such a mapping keeps no options). */
    val none: Boolean get() = this == MapOptions()

    /** [how], with the older toggle switch read as TOGGLE. */
    val mode: How get() = if (toggle) How.TOGGLE else how ?: How.HELD

    companion object {
        const val MAX_DELAY_MS = 2000

        /** OBS checks hotkeys every 25-31 ms and needs a combo seen on two checks in a row. */
        const val DEFAULT_MIN_HOLD_MS = 80
        const val MAX_TOGGLE_MS = 60_000
        const val MIN_REPEAT = 2
        const val MAX_REPEAT = 5
        const val MAX_CYCLE_RESET_MS = 30_000
    }

    /** What it outputs as it fires, to tell whether two mappings of a target do the same: its How, and a Repeat's count. */
    val shape: Pair<How, Int> get() = mode to if (mode == How.REPEAT) repeat.coerceIn(MIN_REPEAT, MAX_REPEAT) else 1
}

/**
 * A named mapping set of a [Workspace] (set 0, Base, needs none). [settings]: the workspace
 * settings this layer sets itself while it is in use ([Workspace.ownSettings] of it names them,
 * [WorkspaceDefaults.layerKeys] only); every other one follows the workspace. Null: none.
 */
@Serializable
data class MappingSet(val id: Int, val name: String = "", val settings: Workspace? = null) {
    val label: String get() = name.ifBlank { "Layer $id" }

    companion object {
        const val BASE = 0
        const val MAX = 9
    }
}

/**
 * Which mappings are in use: those of [full] with each of [overrides] (bottom to top) laid over
 * it. For each input the topmost override that maps it wins, else [full]'s mappings. Mappings to
 * [OutputTarget.NoOutput] are dropped unless [keepNothing]. Base with no overrides on a list with
 * no other sets is [ms] itself.
 */
fun layered(ms: List<Mapping>, full: Int, overrides: List<Int>, keepNothing: Boolean = false): List<Mapping> {
    if (full == MappingSet.BASE && overrides.isEmpty() && ms.none { it.set != 0 || (!keepNothing && it.target.nothing) }) return ms
    var out = ms.filter { it.set == full }
    for (o in overrides) {
        if (o == full) continue
        val top = ms.filter { it.set == o }
        if (top.isEmpty()) continue
        val sources = top.mapTo(HashSet()) { it.source }
        out = out.filterNot { it.source in sources } + top
    }
    return if (keepNothing) out else out.filter { !it.target.nothing }
}

/**
 * How a haptic target feels. [system]: Android's own click effects (they follow the phone's
 * touch feedback setting), [strength] picking light / medium / strong; else the motor at
 * [strength] (1..255). [lengthMs]: a tick's length (custom only).
 */
/** When a haptic tick ([OutputTarget.Haptic]) plays: as its source engages, lets go, or both. */
@Serializable
enum class HapticEdge(val label: String) {
    PRESS("On press / enter"),
    RELEASE("On release / exit"),
    BOTH("Both"),
}

@Serializable
data class HapticFeel(val system: Boolean = true, val strength: Int = 160, val lengthMs: Int = 20) {
    companion object {
        const val MIN_LENGTH_MS = 5
        const val MAX_LENGTH_MS = 200
    }
}

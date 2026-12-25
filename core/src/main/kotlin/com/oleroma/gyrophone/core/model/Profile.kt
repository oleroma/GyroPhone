package com.oleroma.gyrophone.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.min
import kotlin.math.roundToInt

@Serializable
/**
 * FULLSCREEN: a workspace corner (see [NavCorners]); it lives in [Profile.corners], never in a
 * workspace. DISPLAY: a gyro display ([TouchControl.display]): placed like a button in edit mode,
 * drawn under everything in play, never touched.
 */
/** CURVE: a curve frame ([CurveFrame]), an acceleration curve edited on the pad. */
enum class TouchKind { BUTTON, STICK, FULLSCREEN, DISPLAY, CURVE }

/**
 * A control's outline. Every one but CIRCLE lies in a rectangle [TouchControl.size] wide and
 * [TouchControl.aspect] times as high ([ShapeOutline] has their corners); ARROW and TRIANGLE point
 * up until turned ([TouchControl.turn]).
 */
@Serializable
enum class TouchShape(val label: String, val turns: Boolean = false) {
    CIRCLE("Circle"), SQUARE("Square"), PILL("Pill"), HEXAGON("Hexagon", turns = true), OCTAGON("Octagon"), DIAMOND("Diamond"),
    ARROW("Arrow", turns = true), TRIANGLE("Triangle", turns = true), SHIELD("Shield", turns = true), SLANT("Slant", turns = true),
    CHAMFER("Cut corners", turns = true),

    /** A quarter of a ring, its curve up until turned: four round one spot make a wheel. */
    SEGMENT("Wheel slot", turns = true);

    /** It has a width and a height of its own; a circle has one size. */
    val rect: Boolean get() = this != CIRCLE
}

/** Where a control sits among overlapping ones: AUTO by size ([hitOrder]), or always in front / behind. */
@Serializable
enum class TouchLayer(val label: String) { AUTO("Auto"), FRONT("Front"), BACK("Back") }

/**
 * How a touch stick turns into directions for its Left / Right / Up / Down mappings. OVERLAP:
 * each half on its own, so a diagonal presses two; FOUR: one of 4 zones at a time; EIGHT: 8 zones,
 * a diagonal zone fires its own mapping ([InputSource.TouchStickDiagonal]), or both neighbours
 * when it has none.
 */
@Serializable
enum class StickZones(val label: String) {
    OVERLAP("4, diagonals press two"),
    FOUR("4 zones"),
    EIGHT("8 zones"),
}

/** Centre (0..1 of the pad area) and size (fraction of the pad area's shorter side). */
@Serializable
data class Placement(val x: Float, val y: Float, val size: Float)

/** How toggle-synced buttons' states go together ([TouchControl.toggleSync]). */
@Serializable
enum class ToggleRule {
    /** A touch on any of them turns them all: they stay as their initial states are to each other (same or opposite). */
    FLIP,

    /**
     * "Never both" ("One at a time" for three or more): at most one of them is away from its
     * initial state; turning one turns the one turned before back.
     */
    NEVER_BOTH,
}

/**
 * A control drawn on the touchscreen. Position is the centre, normalised to the pad area (0..1);
 * size is the diameter (circle) or width (square) as a fraction of the pad area's shorter
 * side (its height in landscape); a square button's height is size × [aspect]. [x], [y] and [size] are the landscape placement; [portrait] is
 * the portrait one, or null to derive it from the landscape placement.
 */
@Serializable
data class TouchControl(
    val id: String,
    val kind: TouchKind,
    val label: String,
    val x: Float,
    val y: Float,
    val size: Float = 0.16f,
    val shape: TouchShape = TouchShape.CIRCLE,
    /** Portrait placement; null = derived from the landscape one. Keep last (positional callers). */
    val portrait: Placement? = null,
    /** Height / width of a SQUARE button (circles and sticks stay even), in both orientations. */
    val aspect: Float = 1f,
    /** STICK: deflection (0..1 of the radius) that counts as centred; the rest is rescaled to 0..1. */
    val deadzone: Float = 0f,
    /** STICK: how deflection becomes directions. */
    val zones: StickZones = StickZones.OVERLAP,
    /** Before every button was a touch surface: this one was. No longer read. */
    val swipe: Boolean = false,
    /**
     * Before swipe buttons were touch surfaces: swipe sensitivity across and down (mouse counts
     * per dp). Only read for a button with no [surface] settings yet ([surfaceSettings]).
     */
    val swipeSensX: Float = 1.5f,
    val swipeSensY: Float = 1.5f,
    /**
     * Before one gesture set per swipe button: in swipe mode the press waited for a still tap's
     * lift. Only read by [Bindings.matchSwipeModes], which turns it into one-finger tap mappings.
     */
    val swipeTapOnRelease: Boolean = false,
    /**
     * Before tap and long press mappings: with a double tap mapping, the press waited out a
     * possible double tap. Only read by [ButtonActivators.upgrade], which turns it into tap and
     * long press mappings.
     */
    val doubleTapWaits: Boolean = false,
    /**
     * Before tap mappings: the release mapping fired only after a press shorter than this (ms).
     * Only read by [ButtonActivators.upgrade], which turns it into a tap mapping.
     */
    val releaseTapMs: Int = 0,
    /** BUTTON: how long a press must be held to be a long press (ms); null = the workspace's. */
    val longPressMs: Int? = null,
    /** BUTTON: the longest gap between the taps of a double tap (ms); null = the workspace's. */
    val doubleTapMs: Int? = null,
    /**
     * BUTTON: how its chips press when they don't set their own ([ButtonHow]); null = Held. Toggle
     * also keeps its own gyro cards and gyro settings on from one touch to the next.
     */
    val how: How? = null,
    /** BUTTON: [how] Repeat's count. */
    val repeat: Int = 2,
    /**
     * BUTTON with [how] Toggle, its "Initial state": on (true) or off when the workspace opens. A
     * touch turns it to the other state; ending ("Also ends on" below) turns it back to this one.
     */
    val initialOn: Boolean = false,
    /** BUTTON with [how] Toggle: a Let go mapping turns it back to [initialOn]. */
    val endsOnLetGo: Boolean = false,
    /** BUTTON with [how] Toggle: this long (ms) after a touch turned it, it goes back to [initialOn]; 0 = never. */
    val endsAfterMs: Int = 0,
    /** BUTTON with [how] Toggle: the next other input (pressed and let go) turns it back to [initialOn]. */
    val endsOnNextInput: Boolean = false,
    /** BUTTON with [how] Toggle: another mapping pressing one of its outputs turns it back to [initialOn]. */
    val endsOnSame: Boolean = false,
    /**
     * BUTTON with [how] Toggle: buttons sharing a toggle sync id change state together by
     * [toggleRule] ([ToggleSyncs]); null = none.
     */
    val toggleSync: String? = null,
    /** With [toggleSync]: how its buttons' states go together (the same for all of them). */
    val toggleRule: ToggleRule = ToggleRule.FLIP,
    /**
     * Zone mapping ([TouchAreaKind.ZONE]): a finger that slides in from elsewhere stops what it
     * was doing (cursor, stick, another button) while it is in the zone, and one that lands on
     * the zone but on no other control starts no cursor.
     */
    val zoneInterrupt: Boolean = false,
    /** With [zoneInterrupt]: the stopped job resumes when the finger leaves (off: stopped until it lifts). */
    val zoneResume: Boolean = false,
    /**
     * Held while the mapping set changes ([OutputTarget.Layer]), the control lets go of what it
     * pressed and takes the new set's mapping at once; off: it keeps pressing it until released.
     */
    val followLayers: Boolean = false,
    /**
     * Swipe mode: the touch surface settings this button changes from the workspace touchpad's;
     * null (a button from before) = its old swipe sensitivities, no acceleration, no inertia.
     */
    val surface: SurfaceSettings? = null,
    /** Among overlapping controls ([hitOrder]). */
    val layer: TouchLayer = TouchLayer.AUTO,
    /** A finger landing here while another control is in front also works this control. */
    val sharesTouches: Boolean = false,
    /**
     * BUTTON: the touchpad's actions (editor cards) it takes, its Inherit switches on: a finger on
     * it also does what the touchpad maps on them ([Inheritance.toButtons]). Empty = it does only
     * what it maps itself.
     */
    val inherit: Set<InheritCard> = emptySet(),
    /** BUTTON: its own gyro sensitivities while held, per mapping set ([gyroIn]); none = the workspace's. */
    val gyro: List<ButtonGyro> = emptyList(),
    /** DISPLAY: what it shows and how. */
    val display: GyroDisplay? = null,
    /** CURVE: its acceleration curve, range and axis. */
    val curveFrame: CurveFrame? = null,
    /** Edit mode: controls sharing a group id move and size together ([ControlGroups]); null = none. */
    val group: String? = null,
    /**
     * Edit mode: controls sharing a size sync id keep their own places but change size together,
     * by the same amount ([ControlGroups.syncSize]); null = none. Never with a [group].
     */
    val sizeSync: String? = null,
    /** BUTTON: its finger position inputs' own settings ([InputSource.Finger]); an axis not listed has the defaults. */
    val fingers: List<FingerAxisSettings> = emptyList(),
    /** Its own opacity in play ([Profile.MIN_CONTROL_OPACITY]..1); null = the workspace's control opacity. */
    val opacity: Float? = null,
    /**
     * Fade when idle: the opacity it fades to ([Profile.MIN_CONTROL_OPACITY].. its opacity) a few
     * seconds ([FADE_AFTER_MS]) after it was last touched; a touch brings it back. null = never fades.
     */
    val fade: Float? = null,
    /**
     * In every workspace ([GlobalControls]): the same control (id, place, size, look and mappings)
     * in each, a change to one made to all.
     */
    val global: Boolean = false,
    /**
     * The mapping editor's card order for this control, as card keys (the editor's own); empty =
     * the default order. The first card's first mapping names a control with no label of its own.
     */
    val cardOrder: List<String> = emptyList(),
    /** The card order last arranged by hand ([cardOrder] after a drag): the editor's Sort > Custom brings it back. */
    val customOrder: List<String> = emptyList(),
    /**
     * STICK: how far it is pushed (0..1 past the [deadzone]) for a direction's outer zone (its
     * chips after the separator, [InputSource.TouchStick.outer]), such as Shift to sprint.
     */
    val outerRing: Float = DEFAULT_OUTER_RING,
    /**
     * STICK: flick stick ([com.oleroma.gyrophone.core.engine.FlickStick]): it turns the camera
     * (mouse) the way it points, by the game's full turn; its own mappings do nothing then.
     */
    val flick: Boolean = false,
    /** BUTTON or STICK: how its haptic ticks and Buzz chips feel; null = the workspace's ([Workspace.haptics]). */
    val haptics: HapticFeel? = null,
    /** BUTTON or STICK: when its ticks and Buzz chips play; null = the workspace's ([Workspace.hapticEdge]). */
    val hapticEdge: HapticEdge? = null,
    /** BUTTON or STICK: how it looks; what it leaves open follows the workspace's ([Workspace.look]). */
    val look: ButtonLook = ButtonLook.NOTHING,
    /** A shape that points somewhere ([TouchShape.turns]): quarter turns clockwise, 0..3. */
    val turn: Int = 0,
    /** BUTTON: it opens an action wheel or is a dial; the settings of the one not in use are kept. */
    val slide: SlideMode = SlideMode.OFF,
    val wheel: WheelSettings = WheelSettings(),
    val dial: DialSettings = DialSettings(),
) {
    /** Finger position input [axis]'s settings. */
    fun fingerOf(axis: FingerAxis): FingerAxisSettings = fingers.fingerOf(axis)

    /**
     * Every button is a touch surface: its fingers drive the touch inputs ([InputSource.Surface]
     * with its id) it maps or inherits from the workspace, its one-finger hold being its press.
     */
    val swipes: Boolean get() = kind == TouchKind.BUTTON

    /**
     * Its gyro sensitivities with mapping sets [sets] in use (bottom to top, Base first): each
     * set's own over the ones below.
     */
    fun gyroIn(sets: List<Int>): ButtonGyro =
        sets.fold(ButtonGyro()) { r, id -> gyro.firstOrNull { it.set == id }?.let { r.under(it) } ?: r }

    /** Copy with set [set]'s gyro sensitivities changed by [change] (one that sets nothing goes). */
    fun withGyro(set: Int, change: (ButtonGyro) -> ButtonGyro): TouchControl {
        val g = change(gyro.firstOrNull { it.set == set } ?: ButtonGyro(set))
        return copy(gyro = gyro.filterNot { it.set == set } + listOfNotNull(g.takeIf { it.any }))
    }

    /** The long-press time in effect (ms), its own or [w]'s. */
    fun longPress(w: Workspace): Int =
        (longPressMs ?: w.longPressMs).coerceIn(Workspace.MIN_LONG_PRESS_MS, Workspace.MAX_LONG_PRESS_MS)

    /** The double-tap window in effect (ms): the one Tap time ([longPress]; [doubleTapMs] is no longer read). */
    fun doubleTap(w: Workspace): Int = longPress(w)

    companion object {
        const val MIN_SIZE = 0.06f

        /** Fractions of the shorter side: over 1 a control can span the long side (and fill the screen). */
        const val MAX_SIZE = 3f
        const val MAX_DEADZONE = 0.6f
        const val DEFAULT_OUTER_RING = 0.85f
        const val MIN_OUTER_RING = 0.5f
        const val MAX_SWIPE_SENS = 12f
        const val MAX_RELEASE_TAP_MS = 1000

        /**
         * Derived portrait layout: the landscape layout squeezed into the lower part (the top is
         * left for the touchpad), sizes scaled down, centres pulled in so nothing leaves the width.
         */
        const val PORTRAIT_TOP = 0.45f
        const val PORTRAIT_SIZE_SCALE = 0.75f

        /** Fade when idle: how long after its last touch a control fades. */
        const val FADE_AFTER_MS = 3000L

        /** Fade when idle: the faded opacity a control starts with. */
        const val DEFAULT_FADE = 0.25f
    }
}

/**
 * The explicit portrait placement, else the builtin one for a control still at its builtin
 * landscape placement (copies of the Virtual gamepad saved before portrait existed), else null.
 */
private fun TouchControl.portraitOrBuiltin(): Placement? = portrait ?: BuiltinProfiles.builtinPortrait(this)

fun TouchControl.placeX(inPortrait: Boolean): Float {
    if (!inPortrait) return x
    portraitOrBuiltin()?.let { return it.x }
    // Portrait sizes are fractions of the width, so the half-extent in x is half the size.
    val half = size * TouchControl.PORTRAIT_SIZE_SCALE / 2f
    return x.coerceIn(half, 1f - half)
}

fun TouchControl.placeY(inPortrait: Boolean): Float =
    if (!inPortrait) y else portraitOrBuiltin()?.y ?: (TouchControl.PORTRAIT_TOP + y * (1f - TouchControl.PORTRAIT_TOP))

fun TouchControl.placeSize(inPortrait: Boolean): Float =
    if (!inPortrait) size else portraitOrBuiltin()?.size ?: (size * TouchControl.PORTRAIT_SIZE_SCALE)

/**
 * Touchpad settings a swipe-mode button sets for itself; null fields follow the workspace
 * touchpad ([TouchpadSettings.with]).
 */
/**
 * A finger position input's settings ([InputSource.Finger]): [locked] keeps the value from where
 * the finger landed until it lifts (else it follows the finger). [start] and [end] are its
 * deadzones, 0..1 of the raw position: the value is 0 up to [start], 1 from [end], a straight line
 * between.
 */
@Serializable
data class FingerAxisSettings(
    val axis: FingerAxis,
    val locked: Boolean = false,
    val start: Float = 0f,
    val end: Float = 1f,
    /**
     * Snap: the value goes in steps of this share of its travel (0.25: 0, 25, 50, 75, 100 %), so
     * every chip on the input lands on the same step of its own range; 0 = smooth.
     */
    val snap: Float = 0f,
) {
    /** How many equal steps [snap] cuts the travel into (the nearest whole number); null = smooth. */
    val steps: Int? get() = if (snap > 0f) kotlin.math.round(1f / snap).toInt().coerceIn(1, MAX_STEPS) else null

    /** The value of raw position [raw] (0..1), on its nearest step with a [snap]. */
    fun shape(raw: Float): Float {
        val a = start.coerceIn(0f, 1f)
        val b = end.coerceIn(0f, 1f)
        val v = if (b <= a) (if (raw >= a) 1f else 0f) else ((raw - a) / (b - a)).coerceIn(0f, 1f)
        val n = steps ?: return v
        return kotlin.math.round(v * n) / n
    }

    /** Changes nothing (it need not be kept). */
    val none: Boolean get() = !locked && start == 0f && end == 1f && snap == 0f

    companion object {
        const val MAX_STEPS = 100
    }
}

/** The settings of [axis] in this list, or the defaults. */
fun List<FingerAxisSettings>.fingerOf(axis: FingerAxis): FingerAxisSettings =
    firstOrNull { it.axis == axis } ?: FingerAxisSettings(axis)

/** Copy with [s] in place of its axis's settings (dropped when it changes nothing). */
fun List<FingerAxisSettings>.withFinger(s: FingerAxisSettings): List<FingerAxisSettings> =
    filter { it.axis != s.axis } + listOfNotNull(s.takeUnless { it.none })

@Serializable
data class SurfaceSettings(
    val sensitivity: Float? = null,
    val acceleration: Float? = null,
    val scrollSpeed: Float? = null,
    val naturalScroll: Boolean? = null,
    val inertia: Boolean? = null,
    val releaseTapMs: Int? = null,
    val cursorDeadzoneDp: Float? = null,
    val catchUpMs: Int? = null,
    val deadzoneRearmMs: Int? = null,
    val deadzoneStillDp: Float? = null,
    val moveMode: MoveMode? = null,
    val movePieX: Float? = null,
    val movePieY: Float? = null,
    val moveSampleDp: Float? = null,
    val moveLock: Boolean? = null,
    val moveTurnDp: Float? = null,
    val movePieMargin: Float? = null,
    val holdStopsMove: Boolean? = null,
    val swipePieX: Float? = null,
    val swipePieY: Float? = null,
    val swipeSampleDp: Float? = null,
    val swipeDp: Float? = null,
    val swipeLock: Boolean? = null,
    val swipeTurnDp: Float? = null,
    val holdPieX: Float? = null,
    val holdPieY: Float? = null,
    val holdSampleDp: Float? = null,
    val holdDp: Float? = null,
    val holdLock: Boolean? = null,
    val holdTurnDp: Float? = null,
    val holdMode: HoldMode? = null,
    val dragStart: Boolean? = null,
    val releaseDp: Float? = null,
    val latch: Boolean? = null,
    val latchReleaseMs: Int? = null,
    /** The button's own length zones (never the touchpad's: they go with its own mappings). */
    val holdZones: List<HoldZone>? = null,
    val dirHoldZones: List<List<HoldZone>>? = null,
    /** Per direction ([Direction.ordinal]), what it sets over the parent's direction settings. */
    val dirs: List<DirSettings>? = null,
    /** Per Move X / Y of each finger count ([MoveSlot.ordinal]), what it sets over the parent's. */
    val moves: List<MoveSettings>? = null,
    /** The workspace touchpad's own on / off (a swipe button is always on). */
    val enabled: Boolean? = null,
    val inertiaGlideMs: Float? = null,
    val inertiaCurve: InertiaCurve? = null,
)

/**
 * One direction's own settings over the shared ones of its surface (null = the shared value):
 * its Swipe's pie, sample and distance, its Swipe hold's pie, sample, hold distance and latch.
 */
@Serializable
data class DirSettings(
    val swipePie: Float? = null,
    val swipeDp: Float? = null,
    val holdPie: Float? = null,
    val holdDp: Float? = null,
    val latch: Boolean? = null,
    val swipeSample: Float? = null,
    val holdSample: Float? = null,
    val swipeLock: Boolean? = null,
    val swipeTurn: Float? = null,
    val holdLock: Boolean? = null,
    val holdTurn: Float? = null,
) {
    /** These with [over]'s own values in place of theirs. */
    fun under(over: DirSettings?): DirSettings = if (over == null) this else DirSettings(
        over.swipePie ?: swipePie, over.swipeDp ?: swipeDp, over.holdPie ?: holdPie, over.holdDp ?: holdDp, over.latch ?: latch,
        over.swipeSample ?: swipeSample, over.holdSample ?: holdSample,
        over.swipeLock ?: swipeLock, over.swipeTurn ?: swipeTurn, over.holdLock ?: holdLock, over.holdTurn ?: holdTurn,
    )

    val isEmpty: Boolean get() = this == NONE

    companion object {
        val NONE = DirSettings()

        /** [base] with [over] on top, per direction; null when neither has any. */
        fun merge(base: List<DirSettings>?, over: List<DirSettings>?): List<DirSettings>? =
            if (base == null && over == null) null
            else List(4) { (base?.getOrNull(it) ?: NONE).under(over?.getOrNull(it)) }.takeUnless { l -> l.all { it.isEmpty } }
    }
}

/** These settings with [o]'s own values in place of theirs; length zones are only [o]'s. */
fun TouchpadSettings.with(o: SurfaceSettings?): TouchpadSettings = if (o == null) this else copy(
    sensitivity = o.sensitivity ?: sensitivity,
    acceleration = o.acceleration ?: acceleration,
    scrollSpeed = o.scrollSpeed ?: scrollSpeed,
    naturalScroll = o.naturalScroll ?: naturalScroll,
    inertia = o.inertia ?: inertia,
    releaseTapMs = o.releaseTapMs ?: releaseTapMs,
    cursorDeadzoneDp = o.cursorDeadzoneDp ?: cursorDeadzoneDp,
    catchUpMs = o.catchUpMs ?: catchUpMs,
    deadzoneRearmMs = o.deadzoneRearmMs ?: deadzoneRearmMs,
    deadzoneStillDp = o.deadzoneStillDp ?: deadzoneStillDp,
    moveMode = o.moveMode ?: moveMode,
    movePieX = o.movePieX ?: movePieX,
    movePieY = o.movePieY ?: movePieY,
    moveSampleDp = o.moveSampleDp ?: moveSampleDp,
    moveLock = o.moveLock ?: moveLock,
    moveTurnDp = o.moveTurnDp ?: moveTurnDp,
    movePieMargin = o.movePieMargin ?: movePieMargin,
    holdStopsMove = o.holdStopsMove ?: holdStopsMove,
    swipePieX = o.swipePieX ?: swipePieX,
    swipePieY = o.swipePieY ?: swipePieY,
    swipeSampleDp = o.swipeSampleDp ?: swipeSampleDp,
    swipeDp = o.swipeDp ?: swipeDp,
    swipeLock = o.swipeLock ?: swipeLock,
    swipeTurnDp = o.swipeTurnDp ?: swipeTurnDp,
    holdLock = o.holdLock ?: holdLock,
    holdTurnDp = o.holdTurnDp ?: holdTurnDp,
    holdPieX = o.holdPieX ?: holdPieX,
    holdPieY = o.holdPieY ?: holdPieY,
    holdSampleDp = o.holdSampleDp ?: holdSampleDp,
    holdDp = o.holdDp ?: holdDp,
    holdMode = o.holdMode ?: holdMode,
    dragStart = o.dragStart ?: dragStart,
    releaseDp = o.releaseDp ?: releaseDp,
    latch = o.latch ?: latch,
    latchReleaseMs = o.latchReleaseMs ?: latchReleaseMs,
    holdZones = o.holdZones.orEmpty(),
    dirHoldZones = o.dirHoldZones,
    // A direction keeps the parent's own value unless this sets its own, or the shared one.
    dirs = DirSettings.merge(
        // Only the entries this build knows: a newer build's extra ones have no direction here.
        dirs?.take(Direction.entries.size)?.mapIndexed { i, it ->
            val x = Direction.entries[i].x
            DirSettings(
                swipePie = it.swipePie.takeIf { (if (x) o.swipePieX else o.swipePieY) == null },
                swipeDp = it.swipeDp.takeIf { o.swipeDp == null },
                holdPie = it.holdPie.takeIf { (if (x) o.holdPieX else o.holdPieY) == null },
                holdDp = it.holdDp.takeIf { o.holdDp == null },
                latch = it.latch.takeIf { o.latch == null },
                swipeSample = it.swipeSample.takeIf { o.swipeSampleDp == null },
                holdSample = it.holdSample.takeIf { o.holdSampleDp == null },
                swipeLock = it.swipeLock.takeIf { o.swipeLock == null },
                swipeTurn = it.swipeTurn.takeIf { o.swipeTurnDp == null },
                holdLock = it.holdLock.takeIf { o.holdLock == null },
                holdTurn = it.holdTurn.takeIf { o.holdTurnDp == null },
            )
        },
        o.dirs,
    ),
    // A Move X / Y keeps the parent's own value unless this sets its own, or the shared one.
    moves = MoveSettings.merge(
        moves?.take(MoveSlot.entries.size)?.mapIndexed { i, m ->
            val x = MoveSlot.entries[i].x
            MoveSettings(
                sensitivity = m.sensitivity.takeIf { o.sensitivity == null },
                scale = m.scale.takeIf { o.sensitivity == null },
                link = m.link.takeIf { o.sensitivity == null },
                acceleration = m.acceleration.takeIf { o.acceleration == null },
                scrollSpeed = m.scrollSpeed.takeIf { o.scrollSpeed == null },
                naturalScroll = m.naturalScroll.takeIf { o.naturalScroll == null },
                mode = m.mode.takeIf { o.moveMode == null },
                pie = m.pie.takeIf { (if (x) o.movePieX else o.movePieY) == null },
                sample = m.sample.takeIf { o.moveSampleDp == null },
                lock = m.lock.takeIf { o.moveLock == null },
                turnDp = m.turnDp.takeIf { o.moveTurnDp == null },
                margin = m.margin.takeIf { o.movePieMargin == null },
                holdStops = m.holdStops.takeIf { o.holdStopsMove == null },
                cursorDeadzoneDp = m.cursorDeadzoneDp.takeIf { o.cursorDeadzoneDp == null },
                catchUpMs = m.catchUpMs.takeIf { o.catchUpMs == null },
                deadzoneRearmMs = m.deadzoneRearmMs.takeIf { o.deadzoneRearmMs == null },
                deadzoneStillDp = m.deadzoneStillDp.takeIf { o.deadzoneStillDp == null },
                inertia = m.inertia.takeIf { o.inertia == null },
                glideMs = m.glideMs.takeIf { o.inertiaGlideMs == null },
                curve = m.curve.takeIf { o.inertiaCurve == null },
            )
        },
        o.moves,
    ),
    enabled = o.enabled ?: enabled,
    inertiaGlideMs = o.inertiaGlideMs ?: inertiaGlideMs,
    inertiaCurve = o.inertiaCurve ?: inertiaCurve,
)

/**
 * Move X ([x]) or Move Y of [fingers] fingers: one of the touch surface's motion actions, whose
 * own settings ([MoveSettings]) are [TouchpadSettings.moves] at its ordinal.
 */
enum class MoveSlot(val fingers: Int, val x: Boolean) {
    X1(1, true), Y1(1, false), X2(2, true), Y2(2, false), X3(3, true), Y3(3, false), X4(4, true), Y4(4, false);

    val label: String get() = (if (fingers == 1) "" else "$fingers-finger ") + if (x) "Move X" else "Move Y"

    companion object {
        /** Move X or Y of [fingers] fingers (1..4). */
        fun of(fingers: Int, x: Boolean): MoveSlot = entries[(fingers.coerceIn(1, 4) - 1) * 2 + if (x) 0 else 1]
    }
}

/**
 * When a Move X / Y moves: [FREE] always, [PIE] only while it heads within its pie
 * ([TouchpadSettings.movePieX]). [LARGER_AXIS] (no longer offered: two 90° pies do the same) only
 * while the travel is more its way than the other.
 */
@Serializable
enum class MoveMode(val label: String) { FREE("Free"), LARGER_AXIS("Larger axis"), PIE("Pie") }

/**
 * How a glide slows down over its glide time T: [SMOOTH] fades exponentially (T is the time
 * constant: fast at first, a long soft tail), [LINEAR] slows evenly and stops after 2·T, so both
 * travel the same distance.
 */
@Serializable
enum class InertiaCurve(val label: String) { SMOOTH("Smooth"), LINEAR("Linear") }

/**
 * One Move X / Y's own settings ([MoveSlot]) over the shared ones of its surface (null = the
 * shared value). [mode] and [pie]: when it moves ([MoveMode]). [inertia], [glideMs] and [curve]:
 * whether and how it glides after the lift ([InertiaCurve]). The cursor deadzone with its
 * catch-up and re-arm, the move sample, lock, turn, pie margin and whether a swipe hold
 * stops the Moves go for the whole motion of a finger count:
 * its Move X holds them ([MoveField.whole]).
 */
@Serializable
data class MoveSettings(
    val sensitivity: Float? = null,
    val acceleration: Float? = null,
    val scrollSpeed: Float? = null,
    val naturalScroll: Boolean? = null,
    val mode: MoveMode? = null,
    val pie: Float? = null,
    val cursorDeadzoneDp: Float? = null,
    val catchUpMs: Int? = null,
    val deadzoneRearmMs: Int? = null,
    val deadzoneStillDp: Float? = null,
    val inertia: Boolean? = null,
    val sample: Float? = null,
    val lock: Boolean? = null,
    val turnDp: Float? = null,
    val margin: Float? = null,
    val holdStops: Boolean? = null,
    val glideMs: Float? = null,
    val curve: InertiaCurve? = null,
    /** The old Scale parent factor, only read: as a link to the shared Sensitivity ([SensLink.legacy]). */
    val scale: Float? = null,
    /**
     * Its sensitivity following another one ([SensLink]: the same finger count's other Move, the
     * shared Sensitivity or a named Touch sens), instead of an exact [sensitivity]; it wins over it.
     */
    val link: SensLink? = null,
) {
    /** Its link (an old factor read as one), or null. */
    val linkOf: SensLink? get() = link ?: SensLink.legacy(scale)

    /** These with [over]'s own values in place of theirs; an exact sensitivity of [over] ends the link below. */
    fun under(over: MoveSettings?): MoveSettings = if (over == null) this else MoveSettings(
        over.sensitivity ?: sensitivity, over.acceleration ?: acceleration, over.scrollSpeed ?: scrollSpeed,
        over.naturalScroll ?: naturalScroll, over.mode ?: mode, over.pie ?: pie, over.cursorDeadzoneDp ?: cursorDeadzoneDp,
        over.catchUpMs ?: catchUpMs, over.deadzoneRearmMs ?: deadzoneRearmMs, over.deadzoneStillDp ?: deadzoneStillDp,
        over.inertia ?: inertia, over.sample ?: sample, over.lock ?: lock, over.turnDp ?: turnDp,
        over.margin ?: margin, over.holdStops ?: holdStops, over.glideMs ?: glideMs, over.curve ?: curve,
        scale = null,
        link = if (over.sensitivity != null) null else over.linkOf ?: linkOf,
    )

    val isEmpty: Boolean get() = this == NONE

    companion object {
        val NONE = MoveSettings()

        /** [base] with [over] on top, per slot; null when neither has any. */
        fun merge(base: List<MoveSettings>?, over: List<MoveSettings>?): List<MoveSettings>? =
            if (base == null && over == null) null
            else List(MoveSlot.entries.size) { (base?.getOrNull(it) ?: NONE).under(over?.getOrNull(it)) }.takeUnless { l -> l.all { it.isEmpty } }
    }
}

/**
 * How the motion of one finger count works ([TouchpadSettings.feel]): the shared settings with
 * its Move X's and Move Y's own over them.
 */
data class MotionFeel(
    val sensitivityX: Float, val sensitivityY: Float,
    val accelerationX: Float, val accelerationY: Float,
    val scrollSpeedX: Float, val scrollSpeedY: Float,
    val naturalScrollX: Boolean, val naturalScrollY: Boolean,
    val modeX: MoveMode, val modeY: MoveMode,
    val pieX: Float, val pieY: Float,
    val cursorDeadzoneDp: Float, val catchUpMs: Int, val deadzoneRearmMs: Int, val deadzoneStillDp: Float,
    val inertiaX: Boolean, val inertiaY: Boolean,
    val glideMsX: Float, val glideMsY: Float,
    val curveX: InertiaCurve, val curveY: InertiaCurve,
    val moveSampleDp: Float,
    val moveLock: Boolean, val moveTurnDp: Float, val movePieMargin: Float,
    val holdStopsMove: Boolean,
) {
    /** Every Move moves freely: nothing to judge. */
    val free: Boolean get() = modeX == MoveMode.FREE && modeY == MoveMode.FREE
}

/** A swipe button's own settings: [TouchControl.surface], or what its old swipe settings were. */
val TouchControl.ownSurface: SurfaceSettings
    get() = surface ?: SurfaceSettings(
        sensitivity = swipeSensX,
        acceleration = 0f,
        inertia = false
    )

/** How a swipe button's surface works: the workspace touchpad [pad] with the button's own settings. */
fun TouchControl.surfaceSettings(pad: TouchpadSettings): TouchpadSettings =
    pad.copy(enabled = true, mapped = true).with(ownSurface)

/** Height / width as drawn: [TouchControl.aspect] for a square button, else 1. */
val TouchControl.heightRatio: Float
    get() = if (shape.rect && (kind == TouchKind.BUTTON || kind == TouchKind.DISPLAY || kind == TouchKind.CURVE)) aspect else 1f

/** Resolved placement (allocates; editor use). */
fun TouchControl.placement(inPortrait: Boolean): Placement =
    Placement(placeX(inPortrait), placeY(inPortrait), placeSize(inPortrait))

/**
 * Copy with the given orientation's placement replaced. Editing landscape first pins the
 * current (possibly derived) portrait placement, so the portrait layout does not move.
 */
fun TouchControl.withPlacement(inPortrait: Boolean, x: Float, y: Float, size: Float): TouchControl =
    if (inPortrait) copy(portrait = Placement(x, y, size))
    else copy(x = x, y = y, size = size, portrait = portrait ?: placement(true))

/** Hit test in pixels of the pad area; [slop] enlarges the hit area relative to the drawn shape. */
fun TouchControl.contains(
    px: Float, py: Float, screenW: Float, screenH: Float,
    slop: Float = 1.15f, inPortrait: Boolean = false,
): Boolean {
    val dx = px - placeX(inPortrait) * screenW
    val dy = py - placeY(inPortrait) * screenH
    val half = placeSize(inPortrait) * min(screenW, screenH) / 2f
    if (shape == TouchShape.CIRCLE) return dx * dx + dy * dy <= half * half * slop * slop
    // Slop as a margin from the shorter side, so a long strip is not enlarged a lot along its length.
    val halfH = half * heightRatio
    val margin = min(half, halfH) * (slop - 1f)
    return abs(dx) <= half + margin && abs(dy) <= halfH + margin &&
        (shape == TouchShape.SQUARE || ShapeOutline.contains(shape, turn, dx, dy, half, halfH, margin))
}

/**
 * [controls] front first, as touches see them: FRONT ones, then AUTO ones by size, then BACK
 * ones. Size is the shortest side (a circle's diameter, a rectangle's narrower side), so a long
 * thin strip counts as small; smaller is in front, then smaller area, then the one added later.
 */
fun hitOrder(controls: List<TouchControl>, inPortrait: Boolean): List<TouchControl> =
    controls.withIndex().sortedWith(
        compareBy<IndexedValue<TouchControl>> { it.value.layer.ordinal.let { l -> if (l == 0) 1 else if (l == 1) 0 else 2 } }
            .thenBy { it.value.shortSide(inPortrait) }
            .thenBy { it.value.area(inPortrait) }
            .thenByDescending { it.index },
    ).map { it.value }

/** Shortest side as drawn, in fractions of the pad area's shorter side. */
fun TouchControl.shortSide(inPortrait: Boolean): Float = placeSize(inPortrait) * min(1f, heightRatio)

/** Area as drawn, in squared fractions of the pad area's shorter side. */
fun TouchControl.area(inPortrait: Boolean): Float {
    val s = placeSize(inPortrait)
    return if (shape == TouchShape.CIRCLE) s * s * 0.7854f else s * s * heightRatio
}

/**
 * The controls a finger landing at [px], [py] works: the front one under it, plus every
 * [TouchControl.sharesTouches] one behind it. [ordered] comes from [hitOrder].
 */
fun touchedControls(
    ordered: List<TouchControl>, px: Float, py: Float, screenW: Float, screenH: Float, inPortrait: Boolean,
): List<TouchControl> {
    val under = ordered.filter { it.contains(px, py, screenW, screenH, inPortrait = inPortrait) }
    if (under.size <= 1) return under
    return listOf(under[0]) + under.drop(1).filter { it.sharesTouches }
}

/**
 * When gyro moves the mouse. ALWAYS = on, a held ratchet ([OutputTarget.GyroPause]) pauses it; OFF = off, a held ratchet engages it;
 * each gyro axis may have its own of the two ([GyroSettings.modeOf]). [OutputTarget.GyroToggle] swaps them. SENSOR_OFF = gyro off completely (the sensor is not
 * read, saving battery; ratchets and toggle do nothing). HOLD_OR_TOGGLE is only read from old
 * files and loads as OFF ([ProfileJson.normalize]).
 */
/**
 * Which axes gyro yaw, pitch and roll are measured about ([GyroSettings.gyroSpace]).
 * - [LOCAL]: the phone's own axes (turning a tilted phone left and right leaks into roll).
 * - [WORLD]: against gravity: yaw is turning around the vertical, pitch tilting around the
 *   horizontal axis to the right, roll turning around the horizontal way the phone faces.
 * - [PLAYER]: yaw blends the phone's yaw and roll by how it is tilted (forgiving when leaning
 *   or lying down); pitch and roll stay the phone's.
 */
@Serializable
enum class GyroSpace(val label: String) {
    LOCAL("Local"),
    WORLD("World"),
    PLAYER("Player");

    /** The card title of gyro axis [a] ([MotionAxis.label]) measured in this space: "World yaw", "Local pitch" (Player off yaw is Local: it changes nothing there). */
    fun title(a: MotionAxis): String =
        (if (this == PLAYER && a != MotionAxis.ROLL) LOCAL else this).label + " " + a.label.lowercase()

    companion object {
        /** The spaces axis [a] can be measured in: Player only changes yaw (stored [MotionAxis.ROLL]). */
        fun choicesFor(a: MotionAxis): List<GyroSpace> = if (a == MotionAxis.ROLL) entries else listOf(LOCAL, WORLD)
    }
}

/**
 * Which screen axis the gyro takes as yaw ([GyroSettings.yawAxis]): the phone's base orientation,
 * the frame the gyro sees, for every use of the phone's own axes (the gyro mouse in Local space,
 * the PC controller's gyro and accelerometer, the gyro displays in Local space and the PC overlays).
 * - [SCREEN_Z]: yaw through the screen (held flat, screen up), pitch across, roll along it.
 * - [SCREEN_Y]: yaw along the screen's vertical axis (held upright, screen facing you), roll through
 *   the screen, pitch across it: the frame tilted back 90°.
 * - [SCREEN_X]: yaw along the screen's horizontal axis (held on its side, right edge up), pitch
 *   through the screen, roll along its vertical axis: the frame turned 90° about that axis.
 * - The [flipped] ones: the same axis the other way up (screen down, upside down, left edge up).
 * - [CUSTOM]: tilted back by [GyroSettings.gripPitch] (0° = Screen Z, 90° = Screen Y), from a
 *   granular Set orientation.
 */
@Serializable
enum class YawAxis(val label: String, val flipped: Boolean = false) {
    SCREEN_Z("Screen Z"),
    SCREEN_Y("Screen Y"),
    SCREEN_X("Screen X"),
    SCREEN_Z_FLIPPED("Screen Z flipped", true),
    SCREEN_Y_FLIPPED("Screen Y flipped", true),
    SCREEN_X_FLIPPED("Screen X flipped", true),
    CUSTOM("Custom"),
    ;

    /** The axis either way up ([SCREEN_Z], [SCREEN_Y] or [SCREEN_X]; [CUSTOM] stays). */
    val axis: YawAxis get() = when (this) {
        SCREEN_Z_FLIPPED -> SCREEN_Z
        SCREEN_Y_FLIPPED -> SCREEN_Y
        SCREEN_X_FLIPPED -> SCREEN_X
        else -> this
    }

    /** [axis] the way up [flip] says. */
    fun withFlip(flip: Boolean): YawAxis = when (axis) {
        SCREEN_Z -> if (flip) SCREEN_Z_FLIPPED else SCREEN_Z
        SCREEN_Y -> if (flip) SCREEN_Y_FLIPPED else SCREEN_Y
        SCREEN_X -> if (flip) SCREEN_X_FLIPPED else SCREEN_X
        else -> this
    }

    companion object {
        /** The screen axis, either way up, that points most nearly up, from [up] (right, up, toward the player): Set orientation. */
        fun nearest(up: FloatArray): YawAxis {
            val x = kotlin.math.abs(up[0]); val y = kotlin.math.abs(up[1]); val z = kotlin.math.abs(up[2])
            return when {
                z >= x && z >= y -> SCREEN_Z.withFlip(up[2] < 0f)
                y >= x -> SCREEN_Y.withFlip(up[1] < 0f)
                else -> SCREEN_X.withFlip(up[0] < 0f)
            }
        }

        /**
         * A granular Set orientation's tilt back (degrees, -180..180, 0 = flat screen up, 90 =
         * upright) from [up] (right, up, toward the player): how far the phone leans about the
         * screen's horizontal axis; leaning sideways is left out.
         */
        fun pitchOf(up: FloatArray): Float =
            Math.toDegrees(kotlin.math.atan2(up[1].toDouble(), up[2].toDouble())).toFloat()
    }
}

@Serializable
enum class GyroMode(val label: String) {
    OFF("Ratchet enables"),
    ALWAYS("Ratchet disables"),
    SENSOR_OFF("Gyro off"),
    HOLD_OR_TOGGLE("Ratchet enables"),
}


/**
 * A button's own gyro sensitivities in mapping set [set] ([TouchControl.gyro]), null = not its
 * own: [sensitivity] for every axis, or an axis's own. While the button is held (the last pressed
 * of several) they are the gyro's, over the workspace's, whatever the button maps.
 */
@Serializable
data class ButtonGyro(
    val set: Int = MappingSet.BASE,
    val sensitivity: Float? = null,
    val yaw: Float? = null,
    val pitch: Float? = null,
    val roll: Float? = null,
    /** Yaw's, pitch's and roll's ratchet mode while held ([GyroSettings.yawMode]); null = the workspace's. */
    val yawMode: GyroMode? = null,
    val pitchMode: GyroMode? = null,
    val rollMode: GyroMode? = null,
    /** Yaw's, pitch's and roll's inertia, glide and curve while held ([GyroSettings.ownGlide]); null = the workspace's. */
    val yawGlide: AxisGlide? = null,
    val pitchGlide: AxisGlide? = null,
    val rollGlide: AxisGlide? = null,
    /** Acceleration while held, for every axis without its own ([GyroCurve.OFF]: none); null = the workspace's. */
    val accel: GyroCurve? = null,
    /** Yaw's, pitch's and roll's own acceleration while held; null = [accel], else the workspace's. */
    val yawAccel: GyroCurve? = null,
    val pitchAccel: GyroCurve? = null,
    val rollAccel: GyroCurve? = null,
    /** The touchpad cursor's sensitivity and acceleration while held, over every finger count's; null = the workspace's. */
    val touchSensitivity: Float? = null,
    val touchAcceleration: Float? = null,
    /**
     * Yaw's, pitch's and roll's own factor while held (× parent), instead of an exact [yaw]: it
     * multiplies the nearest exact value above, [sensitivity] or else the workspace axis's
     * exact one ([GyroSettings.exactOf]), never a factor of theirs. null = none.
     */
    val yawScale: Float? = null,
    val pitchScale: Float? = null,
    val rollScale: Float? = null,
    /** The old Scale parent factor of the touchpad cursor, only read: as a link to the shared touchpad Sensitivity ([SensLink.legacy]). */
    val touchScale: Float? = null,
    /** Yaw's, pitch's and roll's space while held ([GyroSettings.spaceOf]); null = the workspace's. */
    val yawSpace: GyroSpace? = null,
    val pitchSpace: GyroSpace? = null,
    val rollSpace: GyroSpace? = null,
    /**
     * Yaw's, pitch's and roll's sensitivity while held following another one ([SensLink]: a
     * sibling axis in effect while held, the shared Sensitivity, or a named Gyro sens), instead of
     * an exact [yaw]. It wins over an exact value below it.
     */
    val yawLink: SensLink? = null,
    val pitchLink: SensLink? = null,
    val rollLink: SensLink? = null,
    /** The touchpad cursor's speed while held following a named Touch sens ([SensLink]), instead of [touchSensitivity]. */
    val touchLink: SensLink? = null,
) {
    /** It sets something. */
    val any: Boolean get() = anyGyro || anyTouch

    /** It sets something of the gyro's. */
    val anyGyro: Boolean get() = sensitivity != null || yaw != null || pitch != null || roll != null ||
        yawScale != null || pitchScale != null || rollScale != null || yawLink != null || pitchLink != null || rollLink != null ||
        yawMode != null || pitchMode != null || rollMode != null || yawGlide != null || pitchGlide != null || rollGlide != null ||
        accel != null || yawAccel != null || pitchAccel != null || rollAccel != null ||
        yawSpace != null || pitchSpace != null || rollSpace != null

    /** Axis [a]'s own space while held. */
    fun ownSpace(a: MotionAxis): GyroSpace? = when (a) {
        MotionAxis.YAW -> yawSpace
        MotionAxis.PITCH -> pitchSpace
        MotionAxis.ROLL -> rollSpace
        MotionAxis.NONE -> null
    }

    /** Copy with axis [a]'s own space [s] while held (null: the workspace's). */
    fun withSpace(a: MotionAxis, s: GyroSpace?): ButtonGyro = when (a) {
        MotionAxis.YAW -> copy(yawSpace = s)
        MotionAxis.PITCH -> copy(pitchSpace = s)
        MotionAxis.ROLL -> copy(rollSpace = s)
        MotionAxis.NONE -> this
    }

    /** It sets something of the touchpad's. */
    val anyTouch: Boolean get() = touchSensitivity != null || touchAcceleration != null || touchScale != null || touchLink != null

    /** Axis [a]'s own acceleration. */
    fun ownAccel(a: MotionAxis): GyroCurve? = when (a) {
        MotionAxis.YAW -> yawAccel
        MotionAxis.PITCH -> pitchAccel
        MotionAxis.ROLL -> rollAccel
        MotionAxis.NONE -> null
    }

    /** Copy with axis [a]'s own acceleration [c]. */
    fun withAccel(a: MotionAxis, c: GyroCurve?): ButtonGyro = when (a) {
        MotionAxis.YAW -> copy(yawAccel = c)
        MotionAxis.PITCH -> copy(pitchAccel = c)
        MotionAxis.ROLL -> copy(rollAccel = c)
        MotionAxis.NONE -> this
    }

    /** Axis [a]'s acceleration with these over [g]: its own, these' shared, then [g]'s. */
    fun accelOf(a: MotionAxis, g: GyroSettings): GyroCurve = ownAccel(a) ?: accel ?: g.accelOf(a)

    /** The touchpad cursor's link while held ([touchLink], an old factor read as one), or null. */
    val touchLinkOf: SensLink? get() = touchLink ?: SensLink.legacy(touchScale)

    /**
     * The touchpad cursor's speed while held over [t], or null when it has none: its link worked
     * out (a named Touch sens from [named], null = [t]'s shared Sensitivity, times its scale), else
     * its own value.
     */
    fun touchSensOver(t: TouchpadSettings, named: (Int) -> Float? = SensLink.NO_NAMED): Float? {
        val l = touchLinkOf ?: return touchSensitivity
        val base = if (l.named > 0) named(l.named) ?: t.sensitivity else t.sensitivity
        return base * l.scale
    }

    /**
     * [t] with the touchpad cursor's sensitivity and acceleration of these over it, every finger
     * count's own included; a named Touch sens it follows comes from [named].
     */
    fun over(t: TouchpadSettings, named: (Int) -> Float? = SensLink.NO_NAMED): TouchpadSettings {
        if (!anyTouch) return t
        val s = touchSensOver(t, named)
        val a = touchAcceleration
        return t.copy(
            sensitivity = s ?: t.sensitivity,
            acceleration = a ?: t.acceleration,
            moves = t.moves?.map { m ->
                m.copy(
                    sensitivity = if (s != null) null else m.sensitivity,
                    scale = if (s != null) null else m.scale,
                    link = if (s != null) null else m.link,
                    acceleration = if (a != null) null else m.acceleration,
                )
            }?.takeUnless { l -> l.all { it.isEmpty } },
        )
    }

    /** Axis [a]'s link with these over [g]: its own; none under its own value or these' shared one; else [g]'s. */
    private fun linkOver(a: MotionAxis, g: GyroSettings): SensLink? =
        ownLink(a) ?: if (own(a) != null || sensitivity != null) null else g.ownLink(a)

    /** Axis [a]'s own inertia, glide and curve. */
    fun ownGlide(a: MotionAxis): AxisGlide = when (a) {
        MotionAxis.YAW -> yawGlide
        MotionAxis.PITCH -> pitchGlide
        MotionAxis.ROLL -> rollGlide
        MotionAxis.NONE -> null
    } ?: AxisGlide()

    /** Copy with axis [a]'s own inertia, glide and curve [g]. */
    fun withGlide(a: MotionAxis, g: AxisGlide): ButtonGyro {
        val v = g.takeUnless { it.isEmpty }
        return when (a) {
            MotionAxis.YAW -> copy(yawGlide = v)
            MotionAxis.PITCH -> copy(pitchGlide = v)
            MotionAxis.ROLL -> copy(rollGlide = v)
            MotionAxis.NONE -> this
        }
    }

    /** Axis [a]'s own ratchet mode. */
    fun ownMode(a: MotionAxis): GyroMode? = when (a) {
        MotionAxis.YAW -> yawMode
        MotionAxis.PITCH -> pitchMode
        MotionAxis.ROLL -> rollMode
        MotionAxis.NONE -> null
    }

    /** Copy with axis [a]'s own ratchet mode [m]. */
    fun withMode(a: MotionAxis, m: GyroMode?): ButtonGyro = when (a) {
        MotionAxis.YAW -> copy(yawMode = m)
        MotionAxis.PITCH -> copy(pitchMode = m)
        MotionAxis.ROLL -> copy(rollMode = m)
        MotionAxis.NONE -> this
    }

    /** Axis [a]'s own sensitivity. */
    fun own(a: MotionAxis): Float? = when (a) {
        MotionAxis.YAW -> yaw
        MotionAxis.PITCH -> pitch
        MotionAxis.ROLL -> roll
        MotionAxis.NONE -> null
    }

    /** Copy with the touchpad cursor's own sensitivity [v] while held, ending its link. */
    fun withTouch(v: Float?): ButtonGyro = copy(touchSensitivity = v, touchScale = null, touchLink = null)

    /** Copy with the touchpad cursor's link [l] while held, in place of its own value. */
    fun withTouchLink(l: SensLink?): ButtonGyro = copy(touchLink = l, touchScale = null, touchSensitivity = if (l != null) null else touchSensitivity)

    /** Copy with axis [a]'s own sensitivity [v]: an exact value, which ends its link. */
    fun with(a: MotionAxis, v: Float?): ButtonGyro = when (a) {
        MotionAxis.YAW -> copy(yaw = v, yawScale = null, yawLink = null)
        MotionAxis.PITCH -> copy(pitch = v, pitchScale = null, pitchLink = null)
        MotionAxis.ROLL -> copy(roll = v, rollScale = null, rollLink = null)
        MotionAxis.NONE -> this
    }

    /** Axis [a]'s link while held (an old factor read as one), or null. */
    fun ownLink(a: MotionAxis): SensLink? = when (a) {
        MotionAxis.YAW -> yawLink ?: SensLink.legacy(yawScale)
        MotionAxis.PITCH -> pitchLink ?: SensLink.legacy(pitchScale)
        MotionAxis.ROLL -> rollLink ?: SensLink.legacy(rollScale)
        MotionAxis.NONE -> null
    }

    /** Copy with axis [a]'s link [l] in place of its exact value. */
    fun withLink(a: MotionAxis, l: SensLink?): ButtonGyro = when (a) {
        MotionAxis.YAW -> copy(yawLink = l, yawScale = null, yaw = if (l != null) null else yaw)
        MotionAxis.PITCH -> copy(pitchLink = l, pitchScale = null, pitch = if (l != null) null else pitch)
        MotionAxis.ROLL -> copy(rollLink = l, rollScale = null, roll = if (l != null) null else roll)
        MotionAxis.NONE -> this
    }

    /**
     * [o]'s values over these (a layer over the ones below). An axis's exact value of [o] ends
     * the link below; a link of [o] replaces the value below.
     */
    fun under(o: ButtonGyro): ButtonGyro {
        fun exact(mine: Float?, theirs: Float?, theirLink: SensLink?) = if (theirLink != null) null else theirs ?: mine
        fun link(mine: SensLink?, theirs: SensLink?, theirExact: Float?) = if (theirExact != null) null else theirs ?: mine
        val oy = o.ownLink(MotionAxis.YAW)
        val op = o.ownLink(MotionAxis.PITCH)
        val or = o.ownLink(MotionAxis.ROLL)
        val ot = o.touchLinkOf
        return ButtonGyro(
            set, o.sensitivity ?: sensitivity, exact(yaw, o.yaw, oy), exact(pitch, o.pitch, op), exact(roll, o.roll, or),
            o.yawMode ?: yawMode, o.pitchMode ?: pitchMode, o.rollMode ?: rollMode,
            AxisGlide.merge(yawGlide, o.yawGlide), AxisGlide.merge(pitchGlide, o.pitchGlide), AxisGlide.merge(rollGlide, o.rollGlide),
            o.accel ?: accel, o.yawAccel ?: yawAccel, o.pitchAccel ?: pitchAccel, o.rollAccel ?: rollAccel,
            exact(touchSensitivity, o.touchSensitivity, ot),
            o.touchAcceleration ?: touchAcceleration,
            yawSpace = o.yawSpace ?: yawSpace, pitchSpace = o.pitchSpace ?: pitchSpace, rollSpace = o.rollSpace ?: rollSpace,
            yawLink = link(ownLink(MotionAxis.YAW), oy, o.yaw), pitchLink = link(ownLink(MotionAxis.PITCH), op, o.pitch),
            rollLink = link(ownLink(MotionAxis.ROLL), or, o.roll),
            touchLink = link(touchLinkOf, ot, o.touchSensitivity),
        )
    }

    /**
     * Axis [a]'s sensitivity with these over [g]: its link, own value, these' shared, then [g]'s;
     * a named Gyro sens from [named].
     */
    fun sensitivityOf(a: MotionAxis, g: GyroSettings, named: (Int) -> Float? = SensLink.NO_NAMED): Float =
        over(g).sensitivityOf(a, named)

    /**
     * [g] with these over it. Links stay links (worked out by [GyroSettings.resolved]), so an
     * axis following a sibling follows that sibling as it is while held.
     */
    fun over(g: GyroSettings): GyroSettings = if (!anyGyro) g else g.copy(
        sensitivity = sensitivity ?: g.sensitivity,
        yawSensitivity = own(MotionAxis.YAW) ?: sensitivity ?: g.yawSensitivity,
        pitchSensitivity = own(MotionAxis.PITCH) ?: sensitivity ?: g.pitchSensitivity,
        rollSensitivity = own(MotionAxis.ROLL) ?: sensitivity ?: g.rollSensitivity,
        yawScale = null, pitchScale = null, rollScale = null,
        yawLink = linkOver(MotionAxis.YAW, g), pitchLink = linkOver(MotionAxis.PITCH, g), rollLink = linkOver(MotionAxis.ROLL, g),
        yawMode = yawMode ?: g.yawMode, pitchMode = pitchMode ?: g.pitchMode, rollMode = rollMode ?: g.rollMode,
        accel = accel ?: g.accel,
        yawAccel = accelOf(MotionAxis.YAW, g), pitchAccel = accelOf(MotionAxis.PITCH, g), rollAccel = accelOf(MotionAxis.ROLL, g),
        yawSpace = yawSpace ?: g.yawSpace, pitchSpace = pitchSpace ?: g.pitchSpace, rollSpace = rollSpace ?: g.rollSpace,
    ).let { r ->
        listOf(MotionAxis.YAW, MotionAxis.PITCH, MotionAxis.ROLL).fold(r) { acc, a -> acc.withGlide(a, g.ownGlide(a).under(ownGlide(a))) }
    }
}

/**
 * Gyro acceleration: how sensitivity grows with turning speed. Each point is a turning speed
 * (deg/s) and a gain the sensitivity in effect (a slider's kept value included) is multiplied by
 * there, never below 1 ([MIN_GAIN]: acceleration only adds); between points the gain changes in a
 * straight line, below the first and past the last it stays at theirs. No points = no
 * acceleration (gain 1), also over a parent's curve. [axisSpeed]: the speed is the axis's own
 * turning speed; off, the whole phone's (all three axes together), so a diagonal flick speeds up
 * both directions alike.
 */
@Serializable
data class GyroCurve(
    val points: List<CurvePoint> = emptyList(),
    val axisSpeed: Boolean = false,
    /** Through the points in a smooth bend (monotone, no overshoot, flat at both ends) instead of straight lines. */
    val smooth: Boolean = false,
    /** How far the editor's graph reaches (deg/s); 0 = to fit the points. Only for showing. */
    val range: Float = 0f,
) {
    val isOff: Boolean get() = points.isEmpty()

    /** The points sorted, at most [MAX_POINTS], each on the wire's grid ([CurvePoint.quantized]), speeds at least [MIN_GAP] apart. */
    fun tidy(): GyroCurve {
        val out = ArrayList<CurvePoint>()
        for (p in points.map { it.quantized() }.sortedBy { it.speed }) {
            if (out.size == MAX_POINTS) break
            if (out.isNotEmpty() && p.speed - out.last().speed < MIN_GAP) continue
            out.add(p)
        }
        return copy(points = out)
    }

    /** The gain at [speed] deg/s. */
    fun gainAt(speed: Float): Float = GyroCurves.gain(flat(), speed, smooth)

    /** Speeds and gains, interleaved, as [com.oleroma.gyrophone.core.engine.GyroMath] takes them. */
    fun flat(): FloatArray {
        val t = tidy().points
        return FloatArray(t.size * 2) { if (it % 2 == 0) t[it / 2].speed else t[it / 2].gain }
    }

    companion object {
        const val MAX_POINTS = 6
        const val MIN_GAP = 1f
        const val MAX_SPEED = 2000f
        /** Acceleration only adds to the sensitivity; a point saved lower (older builds allowed 0.1) works as 1. */
        const val MIN_GAIN = 1f
        const val MAX_GAIN = 10f
        const val MIN_RANGE = 100f

        /** A curve that is off: over a parent's, it turns that off. */
        val OFF = GyroCurve()
        val LIGHT = GyroCurve(listOf(CurvePoint(20f, 1f), CurvePoint(150f, 1.5f)))
        val STRONG = GyroCurve(listOf(CurvePoint(10f, 1f), CurvePoint(100f, 2f), CurvePoint(250f, 3f)))
    }
}

/** One point of a [GyroCurve]: at [speed] deg/s the sensitivity times [gain]. */
@Serializable
data class CurvePoint(val speed: Float, val gain: Float) {
    /** On the wire's grid: speed in 0.1 deg/s, gain in 0.001, both clamped to what the wire carries. */
    fun quantized(): CurvePoint = CurvePoint(
        GyroCurves.speedQ(speed) / 10f,
        GyroCurves.gainQ(gain) / 1000f,
    )
}

object GyroCurves {
    fun speedQ(v: Float): Int = if (v.isNaN()) 0 else (v.coerceIn(0f, GyroCurve.MAX_SPEED) * 10f).roundToInt()
    fun gainQ(v: Float): Int = if (v.isNaN()) 1000 else (v.coerceIn(GyroCurve.MIN_GAIN, GyroCurve.MAX_GAIN) * 1000f).roundToInt()

    /**
     * The gain of curve [c] (speeds and gains interleaved, speeds rising) at [speed]: 1 with no
     * points; flat before the first and after the last; between them straight, or with [smooth] a
     * monotone cubic (Fritsch–Butland slopes, zero at both ends so it meets the flat parts without
     * a kink). The PC runs the same (companion GyroMath.Gain): Float math in the same order.
     */
    fun gain(c: FloatArray, speed: Float, smooth: Boolean): Float {
        val n = c.size / 2
        if (n == 0) return 1f
        if (speed <= c[0]) return c[1]
        for (j in 1 until n) {
            val s1 = c[2 * j]
            if (speed <= s1) {
                val s0 = c[2 * j - 2]
                val g0 = c[2 * j - 1]
                val g1 = c[2 * j + 1]
                val h = s1 - s0
                val t = (speed - s0) / h
                if (!smooth) return g0 + (g1 - g0) * t
                val m0 = slope(c, n, j - 1)
                val m1 = slope(c, n, j)
                val u = 1f - t
                val h00 = (1f + 2f * t) * u * u
                val h10 = t * u * u
                val h01 = t * t * (3f - 2f * t)
                val h11 = t * t * (t - 1f)
                return h00 * g0 + h10 * h * m0 + h01 * g1 + h11 * h * m1
            }
        }
        return c[2 * n - 1]
    }

    /** The smooth curve's slope at point [k] of [n]: 0 at the ends and where the gain turns, else the harmonic mean of the two sides. */
    private fun slope(c: FloatArray, n: Int, k: Int): Float {
        if (k == 0 || k == n - 1) return 0f
        val d0 = (c[2 * k + 1] - c[2 * k - 1]) / (c[2 * k] - c[2 * k - 2])
        val d1 = (c[2 * k + 3] - c[2 * k + 1]) / (c[2 * k + 2] - c[2 * k])
        if (d0 * d1 <= 0f) return 0f
        return 2f * d0 * d1 / (d0 + d1)
    }
}

/** One gyro axis's own inertia, glide (ms) and curve ([GyroSettings.inertia]); null = the parent's. */
@Serializable
data class AxisGlide(
    val inertia: Boolean? = null,
    val glideMs: Float? = null,
    val curve: InertiaCurve? = null,
) {
    val isEmpty: Boolean get() = inertia == null && glideMs == null && curve == null

    /** These with [o]'s own values in place of theirs. */
    fun under(o: AxisGlide?): AxisGlide = if (o == null) this else AxisGlide(o.inertia ?: inertia, o.glideMs ?: glideMs, o.curve ?: curve)

    companion object {
        /** [base] with [over] on top; null when neither sets anything. */
        fun merge(base: AxisGlide?, over: AxisGlide?): AxisGlide? =
            (base ?: AxisGlide()).under(over).takeUnless { it.isEmpty }
    }
}

/**
 * Rotation of the phone, about the screen's axes as it is turned (portrait or landscape). Shown
 * names ([label]) follow the screen: yaw turns around the axis through the screen, pitch around
 * the screen's horizontal axis, roll around its vertical axis. The stored names are older and
 * kept so saved configs and other builds read the same: [YAW] is shown as roll and [ROLL] as yaw.
 */
@Serializable
enum class MotionAxis(val label: String) {
    /** Around the screen's vertical axis: shown as roll. */
    YAW("Roll"),

    /** Around the screen's horizontal axis: tilting the top edge toward or away. */
    PITCH("Pitch"),

    /** Around the axis through the screen (a steering wheel held facing you; a flat phone turning left and right): shown as yaw. */
    ROLL("Yaw"),
    NONE("None");

    companion object {
        /** The axes in the order they are shown: yaw, pitch, roll. */
        val shown: List<MotionAxis> = listOf(ROLL, PITCH, YAW)
    }
}

@Serializable
data class GyroSettings(
    val mode: GyroMode = GyroMode.OFF,
    /**
     * Mouse counts per degree of rotation, for every gyro axis without its own: also how strongly
     * gyro scrolls and moves sticks, relative to [DEFAULT_SENSITIVITY].
     */
    val sensitivity: Float = DEFAULT_SENSITIVITY,
    /** Yaw's, pitch's and roll's own sensitivity; null = [sensitivity]. */
    val yawSensitivity: Float? = null,
    val pitchSensitivity: Float? = null,
    val rollSensitivity: Float? = null,
    /**
     * The old Scale parent factors, only read: one still saved counts as that share of
     * [sensitivity] ([SensLink.legacy]); [yawLink] and an exact value both replace it.
     */
    val yawScale: Float? = null,
    val pitchScale: Float? = null,
    val rollScale: Float? = null,
    /**
     * Yaw's, pitch's and roll's sensitivity following another one ([SensLink]: a sibling axis, the
     * shared [sensitivity] or a named one), instead of an exact value; it wins over [yawSensitivity].
     * A level's own exact value hides a link above ([WorkspaceDefaults]). null = none.
     */
    val yawLink: SensLink? = null,
    val pitchLink: SensLink? = null,
    val rollLink: SensLink? = null,
    /** Below this speed (deg/s) motion is scaled down, killing hand jitter. 0 (default, raw gyro) disables. */
    val tighteningThreshold: Float = 0f,
    /** Below this speed (deg/s) motion is averaged over a short window. 0 (default, raw gyro) disables. */
    val smoothingThreshold: Float = 0f,
    /**
     * Yaw's, pitch's and roll's own ratchet mode ([GyroMode.ALWAYS]: a ratchet disables it,
     * [GyroMode.OFF]: enables it); null = [mode]'s. [GyroMode.SENSOR_OFF] is the whole gyro's only.
     */
    val yawMode: GyroMode? = null,
    val pitchMode: GyroMode? = null,
    val rollMode: GyroMode? = null,
    /** Tilt for a full deflection, degrees, for both tilt axes without their own. */
    val tiltRangeDeg: Float = DEFAULT_TILT_RANGE_DEG,
    /** Tilt that still counts as level, degrees, for both tilt axes without their own. */
    val tiltDeadzoneDeg: Float = 0f,
    /** Sideways ([tiltRangeOf] x) and forward and back tilt's own range and deadzone; null = the shared one. */
    val tiltXRangeDeg: Float? = null,
    val tiltYRangeDeg: Float? = null,
    val tiltXDeadzoneDeg: Float? = null,
    val tiltYDeadzoneDeg: Float? = null,
    /**
     * Lying flat, the compass holds sideways tilt's straight ([com.oleroma.gyrophone.core.engine.TiltShake]);
     * off, the gyro alone carries it there. Magnets and metal nearby can bend the compass.
     */
    val tiltCompass: Boolean = false,
    /** How hard a jolt (m/s² off gravity) counts as a shake. */
    val shakeStrength: Float = DEFAULT_SHAKE_STRENGTH,
    /**
     * The game's mouse counts for one full camera turn ([GameSens]); 0 = unknown. Set, gyro
     * sensitivities are shown as real world sensitivity (RWS); they are stored as counts per degree either way.
     */
    val gameCountsPer360: Float = 0f,
    /** Where [gameCountsPer360] came from, shown beside it ("CS2, sens 1.5", "Measured"). */
    val gameName: String = "",
    /** Which axes yaw, pitch and roll are measured about ([GyroSpace]); the workspace's (and Defaults') only. */
    val gyroSpace: GyroSpace = GyroSpace.LOCAL,
    /**
     * Yaw's, pitch's and roll's own space for the gyro's mappings (their cards' Space); null =
     * [gyroSpace]. The gyro displays and the PC overlays keep [gyroSpace].
     */
    val yawSpace: GyroSpace? = null,
    val pitchSpace: GyroSpace? = null,
    val rollSpace: GyroSpace? = null,
    /** Which screen axis is yaw ([YawAxis]): the phone's frame for everything gyro; the workspace's (and Defaults') only. */
    val yawAxis: YawAxis = YawAxis.SCREEN_Z,
    /** [YawAxis.CUSTOM]'s tilt back (degrees, 0 = Screen Z, 90 = Screen Y), from a granular Set orientation; the workspace's (and Defaults') only. */
    val gripPitch: Float = 0f,
    /**
     * Inertia: when a ratchet turns a gyro axis off, its mouse and wheel motion glides on and slows
     * down over [glideMs] ([InertiaCurve]); it stops at once when the axis is on again. Sticks never glide.
     */
    val inertia: Boolean = false,
    val glideMs: Float = DEFAULT_GLIDE_MS,
    val inertiaCurve: InertiaCurve = InertiaCurve.SMOOTH,
    /** Yaw's, pitch's and roll's own inertia, glide and curve; null = the shared one. */
    val yawInertia: Boolean? = null,
    val pitchInertia: Boolean? = null,
    val rollInertia: Boolean? = null,
    val yawGlideMs: Float? = null,
    val pitchGlideMs: Float? = null,
    val rollGlideMs: Float? = null,
    val yawCurve: InertiaCurve? = null,
    val pitchCurve: InertiaCurve? = null,
    val rollCurve: InertiaCurve? = null,
    /** Acceleration ([GyroCurve]) of every axis without its own; null = none. */
    val accel: GyroCurve? = null,
    /** Yaw's, pitch's and roll's own acceleration; null = [accel]. */
    val yawAccel: GyroCurve? = null,
    val pitchAccel: GyroCurve? = null,
    val rollAccel: GyroCurve? = null,
    /**
     * The PC's DualShock 4 gyro ([PadGyro]): which of the phone's axes its yaw, pitch and roll
     * follow ([MotionAxis.NONE]: that pad axis stays still), each optionally inverted. The
     * default treats the screen as the pad's face: yaw through the screen. The accelerometer
     * follows the same mapping. The workspace's (and Defaults') only.
     */
    val padYaw: MotionAxis = MotionAxis.ROLL,
    val padPitch: MotionAxis = MotionAxis.PITCH,
    val padRoll: MotionAxis = MotionAxis.YAW,
    val padYawInvert: Boolean = false,
    val padPitchInvert: Boolean = false,
    val padRollInvert: Boolean = false,
) {
    /** Axis [a]'s own acceleration, null when it follows [accel]. */
    fun ownAccel(a: MotionAxis): GyroCurve? = when (a) {
        MotionAxis.YAW -> yawAccel
        MotionAxis.PITCH -> pitchAccel
        MotionAxis.ROLL -> rollAccel
        MotionAxis.NONE -> null
    }

    /** Axis [a]'s acceleration in effect ([GyroCurve.OFF] for none). */
    fun accelOf(a: MotionAxis): GyroCurve = ownAccel(a) ?: accel ?: GyroCurve.OFF

    /** Axis [a]'s own space for its mappings, null when it follows [gyroSpace]. */
    fun ownSpace(a: MotionAxis): GyroSpace? = when (a) {
        MotionAxis.YAW -> yawSpace
        MotionAxis.PITCH -> pitchSpace
        MotionAxis.ROLL -> rollSpace
        MotionAxis.NONE -> null
    }

    /** Axis [a]'s space in effect for its mappings. */
    fun spaceOf(a: MotionAxis): GyroSpace = ownSpace(a) ?: gyroSpace

    /** Copy with axis [a]'s own space [s] (null: it follows [gyroSpace]). */
    fun withSpace(a: MotionAxis, s: GyroSpace?): GyroSettings = when (a) {
        MotionAxis.YAW -> copy(yawSpace = s)
        MotionAxis.PITCH -> copy(pitchSpace = s)
        MotionAxis.ROLL -> copy(rollSpace = s)
        MotionAxis.NONE -> this
    }

    /** Some axis's mappings are measured against gravity (World or Player): the accelerometer is needed. */
    val anySpaced: Boolean get() = MotionAxis.shown.any { spaceOf(it) != GyroSpace.LOCAL }

    /** Copy with axis [a]'s own acceleration [c] (null: it follows [accel]). */
    fun withAccel(a: MotionAxis, c: GyroCurve?): GyroSettings = when (a) {
        MotionAxis.YAW -> copy(yawAccel = c)
        MotionAxis.PITCH -> copy(pitchAccel = c)
        MotionAxis.ROLL -> copy(rollAccel = c)
        MotionAxis.NONE -> this
    }

    /** Axis [a]'s own inertia, glide and curve ([AxisGlide]: null = the shared one). */
    fun ownGlide(a: MotionAxis): AxisGlide = when (a) {
        MotionAxis.YAW -> AxisGlide(yawInertia, yawGlideMs, yawCurve)
        MotionAxis.PITCH -> AxisGlide(pitchInertia, pitchGlideMs, pitchCurve)
        MotionAxis.ROLL -> AxisGlide(rollInertia, rollGlideMs, rollCurve)
        MotionAxis.NONE -> AxisGlide()
    }

    /** Copy with axis [a]'s own inertia, glide and curve [g]. */
    fun withGlide(a: MotionAxis, g: AxisGlide): GyroSettings = when (a) {
        MotionAxis.YAW -> copy(yawInertia = g.inertia, yawGlideMs = g.glideMs, yawCurve = g.curve)
        MotionAxis.PITCH -> copy(pitchInertia = g.inertia, pitchGlideMs = g.glideMs, pitchCurve = g.curve)
        MotionAxis.ROLL -> copy(rollInertia = g.inertia, rollGlideMs = g.glideMs, rollCurve = g.curve)
        MotionAxis.NONE -> this
    }

    fun inertiaOf(a: MotionAxis): Boolean = ownGlide(a).inertia ?: inertia
    fun glideMsOf(a: MotionAxis): Float = ownGlide(a).glideMs ?: glideMs
    fun curveOf(a: MotionAxis): InertiaCurve = ownGlide(a).curve ?: inertiaCurve

    /** Sensitivity [sens] (counts per degree) as real world sensitivity, or null with [gameCountsPer360] unknown. */
    fun rwsOf(sens: Float): Float? = if (gameCountsPer360 > 0f) GameSens.rws(sens, gameCountsPer360) else null

    /** Sideways ([x]) or forward and back tilt's range in effect. */
    fun tiltRangeOf(x: Boolean): Float = (if (x) tiltXRangeDeg else tiltYRangeDeg) ?: tiltRangeDeg

    /** Sideways ([x]) or forward and back tilt's deadzone in effect. */
    fun tiltDeadzoneOf(x: Boolean): Float = (if (x) tiltXDeadzoneDeg else tiltYDeadzoneDeg) ?: tiltDeadzoneDeg

    /** Axis [a]'s own ratchet mode, null when it follows [mode]. */
    fun ownMode(a: MotionAxis): GyroMode? = when (a) {
        MotionAxis.YAW -> yawMode
        MotionAxis.PITCH -> pitchMode
        MotionAxis.ROLL -> rollMode
        MotionAxis.NONE -> null
    }

    /** Axis [a]'s ratchet mode in effect: [GyroMode.SENSOR_OFF] whenever the whole gyro is off. */
    fun modeOf(a: MotionAxis): GyroMode = if (mode == GyroMode.SENSOR_OFF) mode else ownMode(a) ?: mode

    /** Copy with axis [a]'s own ratchet mode [m] (null: it follows [mode]). */
    fun withMode(a: MotionAxis, m: GyroMode?): GyroSettings = when (a) {
        MotionAxis.YAW -> copy(yawMode = m)
        MotionAxis.PITCH -> copy(pitchMode = m)
        MotionAxis.ROLL -> copy(rollMode = m)
        MotionAxis.NONE -> this
    }

    /** Axis [a]'s own sensitivity, null when it uses [sensitivity]. */
    fun ownSensitivity(a: MotionAxis): Float? = when (a) {
        MotionAxis.YAW -> yawSensitivity
        MotionAxis.PITCH -> pitchSensitivity
        MotionAxis.ROLL -> rollSensitivity
        MotionAxis.NONE -> null
    }

    /** Axis [a]'s link ([SensLink]), an old Scale parent factor read as one; null when it has none. */
    fun ownLink(a: MotionAxis): SensLink? = when (a) {
        MotionAxis.YAW -> yawLink ?: SensLink.legacy(yawScale)
        MotionAxis.PITCH -> pitchLink ?: SensLink.legacy(pitchScale)
        MotionAxis.ROLL -> rollLink ?: SensLink.legacy(rollScale)
        MotionAxis.NONE -> null
    }

    /** Axis [a]'s exact sensitivity, its link left out. */
    fun exactOf(a: MotionAxis): Float = ownSensitivity(a) ?: sensitivity

    /**
     * Axis [a]'s sensitivity in effect: its link worked out (the sibling axis, the shared one or
     * named one [named] gives, null = the shared one, times its scale), else [exactOf]. A loop of
     * links ends at the exact value.
     */
    fun sensitivityOf(a: MotionAxis, named: (Int) -> Float? = SensLink.NO_NAMED): Float = sensOf(a, named, 0)

    private fun sensOf(a: MotionAxis, named: (Int) -> Float?, depth: Int): Float {
        val l = ownLink(a) ?: return exactOf(a)
        if (depth > 3) return exactOf(a)
        val sib = l.axis
        val base = when {
            sib != null -> if (sib == a) exactOf(a) else sensOf(sib, named, depth + 1)
            l.named > 0 -> named(l.named) ?: sensitivity
            else -> sensitivity
        }
        return base * l.scale
    }

    /** Copy with axis [a]'s own sensitivity [v] (null: it uses [sensitivity]); an exact value ends its link. */
    fun withSensitivity(a: MotionAxis, v: Float?): GyroSettings = when (a) {
        MotionAxis.YAW -> copy(yawSensitivity = v, yawScale = null, yawLink = null)
        MotionAxis.PITCH -> copy(pitchSensitivity = v, pitchScale = null, pitchLink = null)
        MotionAxis.ROLL -> copy(rollSensitivity = v, rollScale = null, rollLink = null)
        MotionAxis.NONE -> this
    }

    /** Copy with axis [a]'s link [l] (null: none); its exact value stays, unused while linked. */
    fun withLink(a: MotionAxis, l: SensLink?): GyroSettings = when (a) {
        MotionAxis.YAW -> copy(yawLink = l, yawScale = null)
        MotionAxis.PITCH -> copy(pitchLink = l, pitchScale = null)
        MotionAxis.ROLL -> copy(rollLink = l, rollScale = null)
        MotionAxis.NONE -> this
    }

    /** No axis follows another one: every axis's own sensitivity as plain numbers already. */
    val unlinked: Boolean get() = yawLink == null && pitchLink == null && rollLink == null &&
        yawScale == null && pitchScale == null && rollScale == null

    /** These with every axis's link worked into its own sensitivity ([sensitivityOf] with [named]): no links left. */
    fun resolved(named: (Int) -> Float? = SensLink.NO_NAMED): GyroSettings = if (unlinked) this else copy(
        yawSensitivity = if (ownLink(MotionAxis.YAW) != null) sensitivityOf(MotionAxis.YAW, named) else yawSensitivity,
        pitchSensitivity = if (ownLink(MotionAxis.PITCH) != null) sensitivityOf(MotionAxis.PITCH, named) else pitchSensitivity,
        rollSensitivity = if (ownLink(MotionAxis.ROLL) != null) sensitivityOf(MotionAxis.ROLL, named) else rollSensitivity,
        yawScale = null, pitchScale = null, rollScale = null, yawLink = null, pitchLink = null, rollLink = null,
    )

    companion object {
        const val DEFAULT_SENSITIVITY = 16f
        const val DEFAULT_GLIDE_MS = 325f
        const val MIN_GLIDE_MS = 100f
        const val MAX_GLIDE_MS = 1000f
        const val DEFAULT_TILT_RANGE_DEG = 30f
        const val MIN_TILT_RANGE_DEG = 5f
        const val MAX_TILT_RANGE_DEG = 90f
        const val MAX_TILT_DEADZONE_DEG = 30f
        const val DEFAULT_SHAKE_STRENGTH = 14f
        const val MIN_SHAKE_STRENGTH = 5f
        const val MAX_SHAKE_STRENGTH = 40f

        /** The properties of axis [a]'s own inertia, glide and curve ([WorkspaceDefaults.gyroKey]). */
        fun glideProps(a: MotionAxis): List<String> =
            if (a == MotionAxis.NONE) emptyList() else a.name.lowercase().let { listOf(it + "Inertia", it + "GlideMs", it + "Curve") }

        /** The property of axis [a]'s own sensitivity ([WorkspaceDefaults.gyroKey]). */
        fun sensitivityProp(a: MotionAxis): String? = when (a) {
            MotionAxis.YAW -> "yawSensitivity"
            MotionAxis.PITCH -> "pitchSensitivity"
            MotionAxis.ROLL -> "rollSensitivity"
            MotionAxis.NONE -> null
        }

        /** The property of axis [a]'s own factor ([WorkspaceDefaults.gyroKey]). */
        fun scaleProp(a: MotionAxis): String? = when (a) {
            MotionAxis.YAW -> "yawScale"
            MotionAxis.PITCH -> "pitchScale"
            MotionAxis.ROLL -> "rollScale"
            MotionAxis.NONE -> null
        }

        /** The property of axis [a]'s link ([WorkspaceDefaults.gyroKey]). */
        fun linkProp(a: MotionAxis): String? = when (a) {
            MotionAxis.YAW -> "yawLink"
            MotionAxis.PITCH -> "pitchLink"
            MotionAxis.ROLL -> "rollLink"
            MotionAxis.NONE -> null
        }

        /** The property of axis [a]'s own ratchet mode ([WorkspaceDefaults.gyroKey]). */
        fun modeProp(a: MotionAxis): String? = when (a) {
            MotionAxis.YAW -> "yawMode"
            MotionAxis.PITCH -> "pitchMode"
            MotionAxis.ROLL -> "rollMode"
            MotionAxis.NONE -> null
        }

        /** The property of axis [a]'s own acceleration ([WorkspaceDefaults.gyroKey]). */
        fun accelProp(a: MotionAxis): String? = when (a) {
            MotionAxis.YAW -> "yawAccel"
            MotionAxis.PITCH -> "pitchAccel"
            MotionAxis.ROLL -> "rollAccel"
            MotionAxis.NONE -> null
        }

        /** The property of axis [a]'s own space ([WorkspaceDefaults.gyroKey]). */
        fun spaceProp(a: MotionAxis): String? = when (a) {
            MotionAxis.YAW -> "yawSpace"
            MotionAxis.PITCH -> "pitchSpace"
            MotionAxis.ROLL -> "rollSpace"
            MotionAxis.NONE -> null
        }
    }
}

/** The pad screen's empty background as a laptop touchpad. */
@Serializable
data class TouchpadSettings(
    val enabled: Boolean = true,
    /** Horizontal mouse counts per dp of finger travel at low speed (0 = no sideways motion). */
    val sensitivity: Float = 1.5f,
    /** Extra gain for fast swipes: up to 1 + this. 0 = linear. */
    val acceleration: Float = 1f,
    val tapToClick: Boolean = true,
    /** Tap then touch and move drags with the left button held. */
    val tapDrag: Boolean = true,
    val twoFingerScroll: Boolean = true,
    /** Wheel notches per Touchpad.SCROLL_DP_PER_NOTCH dp of two-finger travel. */
    val scrollSpeed: Float = 1f,
    /** Content follows the fingers (finger down scrolls up), like a phone or Windows touchpad. */
    val naturalScroll: Boolean = true,
    /** Two-finger scrolling also moves sideways. */
    val horizontalScroll: Boolean = true,
    /**
     * A Move X / Y that lifts while moving keeps gliding and slows down ([inertiaCurve]), every
     * Move without its own; by default ([DEFAULT_MOVES]) not the one-finger cursor's.
     */
    val inertia: Boolean = true,
    /** How long a glide keeps going after the fingers lift (ms, [InertiaCurve]). */
    val inertiaGlideMs: Float = 325f,
    val inertiaCurve: InertiaCurve = InertiaCurve.SMOOTH,
    /** Two fingers spreading or closing zoom (Ctrl + wheel). */
    val pinchZoom: Boolean = true,
    /** Three- and four-finger swipes and taps run [gestures3] / [gestures4]. */
    val gestures: Boolean = true,
    val gestures3: FingerGestures = FingerGestures.WINDOWS_3,
    val gestures4: FingerGestures = FingerGestures.WINDOWS_4,
    /**
     * The touchpad's taps and gestures come from the workspace's touchpad mappings
     * ([InputSource.Surface], put in by [WorkspaceMappings.resolve]). Off (a workspace not
     * resolved): from [tapToClick], [tapDrag], [twoFingerScroll], [horizontalScroll], [pinchZoom]
     * and [gestures], which are otherwise only read for a mapping profile saved before touchpad
     * mappings ([Bindings.defaultTouchpadMappings]).
     */
    val mapped: Boolean = false,
    /**
     * Before releases fired on every lift: release mappings fired only after a touch shorter than
     * this (ms). Only read by [ButtonActivators.upgrade], which turns them into tap mappings.
     */
    val releaseTapMs: Int = 0,
    /**
     * One-finger cursor: travel from the touch-down point (along the one axis when only one is
     * mapped to the cursor) before the cursor moves, in dp; 0 = off. Past it, the cursor makes up
     * the travel it held back over [catchUpMs].
     */
    val cursorDeadzoneDp: Float = 0f,
    /** How long the cursor takes to make up the deadzone's travel, in ms; 0 = in one jump. */
    val catchUpMs: Int = 80,
    /**
     * The cursor deadzone arms again once the finger has stood still this long (ms), measured
     * from where it stopped; 0 = once per touch.
     */
    val deadzoneRearmMs: Int = 0,
    /** Movement (dp) that still counts as standing still for [deadzoneRearmMs]. */
    val deadzoneStillDp: Float = 2f,
    /** When Move X and Y move ([MoveMode]): every Move without its own. */
    val moveMode: MoveMode = MoveMode.FREE,
    /** With [MoveMode.PIE]: Move X's pie (degrees), left and right alike, and Move Y's, up and down. */
    val movePieX: Float = DEFAULT_MOVE_PIE_DEG,
    val movePieY: Float = DEFAULT_MOVE_PIE_DEG,
    /** A Move's heading is that of about the last this many dp of travel; a motion's first this many wait for it. */
    val moveSampleDp: Float = DEFAULT_MOVE_SAMPLE_DP,
    /**
     * With pies: a stroke keeps the Moves it heads for ([moveLock]) until it heads elsewhere for
     * [moveTurnDp] on end; that travel then goes to the Moves it turned to, so none is lost.
     */
    val moveLock: Boolean = true,
    val moveTurnDp: Float = DEFAULT_MOVE_TURN_DP,
    /** A Move moving now stays on until the finger heads this many degrees past its pie (0 = off). */
    val movePieMargin: Float = DEFAULT_MOVE_PIE_MARGIN,
    /** Once a mapped swipe hold presses, the stroke's Move X and Y stop until the fingers lift. */
    val holdStopsMove: Boolean = true,
    /**
     * Swipes: the pie (degrees) of Left and Right alike ([swipePieX]) and of Up and Down: a swipe
     * counts while the finger heads within its pie. Wider pies overlap (both count there),
     * narrower ones leave gaps; 90° = the way of the larger axis.
     */
    val swipePieX: Float = LARGER_AXIS_PIE_DEG,
    val swipePieY: Float = LARGER_AXIS_PIE_DEG,
    /** A swipe's heading is that of about the last this many dp of travel; there is none before it. */
    val swipeSampleDp: Float = DEFAULT_SAMPLE_DP,
    /** A swipe fires once the travel along its direction since the direction last changed reaches this (dp). */
    val swipeDp: Float = DEFAULT_SWIPE_DP,
    /**
     * Swipes keep the heading they locked into ([swipeLock]) until the finger heads elsewhere for
     * [swipeTurnDp] on end; that travel then goes to the new heading, so none is lost.
     */
    val swipeLock: Boolean = false,
    val swipeTurnDp: Float = DEFAULT_LOCK_TURN_DP,
    /** Held directions' pies, as [swipePieX]; 180° = per axis (from the start point, diagonals hold both). */
    val holdPieX: Float = PER_AXIS_PIE_DEG,
    val holdPieY: Float = PER_AXIS_PIE_DEG,
    /** A held direction's heading is that of about the last this many dp of travel. */
    val holdSampleDp: Float = DEFAULT_SAMPLE_DP,
    /** Held directions: the travel that presses one (see [holdMode]), in dp. */
    val holdDp: Float = DEFAULT_HOLD_DP,
    /**
     * Held directions keep the heading they locked into ([holdLock]) until the finger heads
     * elsewhere for [holdTurnDp] on end. From start point, an axis the heading is not on has its
     * start point follow the finger, so drift on it never adds up: its directions count from where
     * the heading locked onto it. Pies of 180° count as 90° for the heading.
     */
    val holdLock: Boolean = false,
    val holdTurnDp: Float = DEFAULT_LOCK_TURN_DP,
    val holdMode: HoldMode = HoldMode.FROM_START,
    /**
     * [HoldMode.FROM_START]: the start point is dragged along so it never trails the finger by
     * more than [holdDp] + [releaseDp]. Sliding back [releaseDp] lets go and re-centres the start
     * point on the finger, so the opposite direction presses [holdDp] further on.
     */
    val dragStart: Boolean = false,
    val releaseDp: Float = DEFAULT_RELEASE_DP,
    /** Held directions stay held after the fingers lift, until a tap or another direction. */
    val latch: Boolean = false,
    /** A latch lets go by itself this long after the lift (ms); 0 = never. */
    val latchReleaseMs: Int = 0,
    /**
     * Length zones of held directions, from the first (see [holdZone]); the same for every
     * direction unless [dirHoldZones] (by [Direction.ordinal]) gives each its own.
     */
    val holdZones: List<HoldZone> = emptyList(),
    val dirHoldZones: List<List<HoldZone>>? = null,
    /** Per direction ([Direction.ordinal]), its own settings over the shared ones above ([DirSettings]). */
    val dirs: List<DirSettings>? = null,
    /** Per Move X / Y of each finger count ([MoveSlot.ordinal]), its own settings over the shared ones ([MoveSettings]). */
    val moves: List<MoveSettings>? = DEFAULT_MOVES,
) {
    /** [m]'s own settings (empty: all shared). */
    fun move(m: MoveSlot): MoveSettings = moves?.getOrNull(m.ordinal) ?: MoveSettings.NONE

    /** These with [m]'s own settings [change]d. */
    fun withMove(m: MoveSlot, change: (MoveSettings) -> MoveSettings): TouchpadSettings = copy(
        moves = List(MoveSlot.entries.size) { if (it == m.ordinal) change(move(m)) else move(MoveSlot.entries[it]) }
            .takeUnless { l -> l.all { it.isEmpty } },
    )

    /**
     * [m]'s sensitivity in effect: its link worked out (the other Move of its finger count, the
     * shared [sensitivity] or a named Touch sens from [named], null = the shared one, times its
     * scale), else its own value, else the shared one.
     */
    fun sensOf(m: MoveSlot, named: (Int) -> Float? = SensLink.NO_NAMED): Float = sensOf(m, named, 0)

    private fun sensOf(m: MoveSlot, named: (Int) -> Float?, depth: Int): Float {
        val own = move(m)
        val l = own.linkOf ?: return own.sensitivity ?: sensitivity
        if (depth > 2) return own.sensitivity ?: sensitivity
        val base = when {
            l.from == SensLink.X || l.from == SensLink.Y -> {
                val other = MoveSlot.of(m.fingers, l.from == SensLink.X)
                if (other == m) own.sensitivity ?: sensitivity else sensOf(other, named, depth + 1)
            }
            l.named > 0 -> named(l.named) ?: sensitivity
            else -> sensitivity
        }
        return base * l.scale
    }

    /** No Move follows another sensitivity. */
    val unlinked: Boolean get() = moves?.none { it.linkOf != null } ?: true

    /** These with every Move's link worked into its own sensitivity ([sensOf] with [named]): no links left. */
    fun resolved(named: (Int) -> Float? = SensLink.NO_NAMED): TouchpadSettings = if (unlinked) this else copy(
        moves = List(MoveSlot.entries.size) { i ->
            val slot = MoveSlot.entries[i]
            val m = move(slot)
            if (m.linkOf == null) m else m.copy(sensitivity = sensOf(slot, named), scale = null, link = null)
        },
    )

    /** How the motion of [fingers] fingers works: the shared settings with its Move X's and Y's own. */
    fun feel(fingers: Int): MotionFeel {
        val x = move(MoveSlot.of(fingers, true))
        val y = move(MoveSlot.of(fingers, false))
        return MotionFeel(
            sensOf(MoveSlot.of(fingers, true)), sensOf(MoveSlot.of(fingers, false)),
            x.acceleration ?: acceleration, y.acceleration ?: acceleration,
            x.scrollSpeed ?: scrollSpeed, y.scrollSpeed ?: scrollSpeed,
            x.naturalScroll ?: naturalScroll, y.naturalScroll ?: naturalScroll,
            x.mode ?: moveMode, y.mode ?: moveMode,
            x.pie ?: movePieX, y.pie ?: movePieY,
            x.cursorDeadzoneDp ?: cursorDeadzoneDp, x.catchUpMs ?: catchUpMs,
            x.deadzoneRearmMs ?: deadzoneRearmMs, x.deadzoneStillDp ?: deadzoneStillDp,
            x.inertia ?: inertia, y.inertia ?: inertia,
            x.glideMs ?: inertiaGlideMs, y.glideMs ?: inertiaGlideMs,
            x.curve ?: inertiaCurve, y.curve ?: inertiaCurve,
            x.sample ?: moveSampleDp,
            x.lock ?: moveLock, x.turnDp ?: moveTurnDp, x.margin ?: movePieMargin,
            x.holdStops ?: holdStopsMove,
        )
    }

    /** [d]'s own settings (empty: all shared). */
    fun dir(d: Direction): DirSettings = dirs?.getOrNull(d.ordinal) ?: DirSettings.NONE

    /** These with [d]'s own settings [change]d. */
    fun withDir(d: Direction, change: (DirSettings) -> DirSettings): TouchpadSettings =
        copy(dirs = List(4) { if (it == d.ordinal) change(dir(d)) else dir(Direction.entries[it]) }.takeUnless { l -> l.all { it.isEmpty } })

    /** How far a swipe of [d] travels before it fires (dp). */
    fun swipeDpOf(d: Direction): Float = dir(d).swipeDp ?: swipeDp

    /** How far a held [d] travels before it is held (dp). */
    fun holdDpOf(d: Direction): Float = dir(d).holdDp ?: holdDp

    /** Whether a swipe ([hold] false) or held direction [d] locks the heading as it turns to it ([swipeLock], [holdLock]). */
    fun lockOf(d: Direction, hold: Boolean): Boolean = dir(d).let { if (hold) it.holdLock else it.swipeLock } ?: if (hold) holdLock else swipeLock

    /** The Turn after (dp) of a swipe ([hold] false) or held direction [d]. */
    fun turnDpOf(d: Direction, hold: Boolean): Float =
        (dir(d).let { if (hold) it.holdTurn else it.swipeTurn } ?: if (hold) holdTurnDp else swipeTurnDp).coerceIn(0f, MAX_MOVE_TURN_DP)

    /** Some held direction locks its heading: of the X axis ([x]) or the Y axis. */
    fun holdLocks(x: Boolean): Boolean {
        // By index: runs on every touch step, so no iterator.
        for (i in 0 until 4) {
            val d = Direction.entries[i]
            if (d.x == x && lockOf(d, true)) return true
        }
        return false
    }

    /** Some held direction locks its heading. */
    val anyHoldLock: Boolean get() = holdLocks(true) || holdLocks(false)

    /** Whether a held [d] stays held after the lift. */
    fun latchOf(d: Direction): Boolean = dir(d).latch ?: latch

    /**
     * Zone [i] (from 0) of held direction [d]. A held direction's mappings are split into up to
     * [MAX_HOLD_ZONES] zones by how far the finger travelled: the first starts at the hold
     * distance, each next one where the one before it ends ([HoldZone.lengthDp]); the last goes
     * on to the edge. Not with [dragStart] (the start point never trails far enough).
     */
    fun holdZone(d: Direction, i: Int): HoldZone =
        (dirHoldZones?.getOrNull(d.ordinal) ?: holdZones).getOrNull(i) ?: HoldZone.DEFAULT

    /** How long zone [i] of [d] is (dp): its own length, else the first zone's, else the hold distance. */
    fun holdZoneDp(d: Direction, i: Int): Float =
        (holdZone(d, i).lengthDp ?: holdZone(d, 0).lengthDp ?: holdDpOf(d)).coerceIn(MIN_ZONE_DP, MAX_ZONE_DP)

    /** How far held swipe slot [slot] ([holdSlot]; any way: the shared hold distance) travels before it is held (dp). */
    fun holdDpAt(slot: Int): Float = if (slot in 0..3) holdDpOf(Direction.entries[slot]) else holdDp

    /** Zone [i] of held swipe slot [slot] ([holdZone]; any way: the shared zones). */
    fun holdZoneAt(slot: Int, i: Int): HoldZone =
        if (slot in 0..3) holdZone(Direction.entries[slot], i) else holdZones.getOrNull(i) ?: HoldZone.DEFAULT

    /** How long zone [i] of slot [slot] is (dp), as [holdZoneDp]. */
    fun holdZoneDpAt(slot: Int, i: Int): Float =
        (holdZoneAt(slot, i).lengthDp ?: holdZoneAt(slot, 0).lengthDp ?: holdDpAt(slot)).coerceIn(MIN_ZONE_DP, MAX_ZONE_DP)

    /** The shared pie width of [d]'s swipes ([hold] false) or held directions: its axis's. */
    fun sharedPieDeg(d: Direction, hold: Boolean): Float =
        if (hold) (if (d.x) holdPieX else holdPieY) else if (d.x) swipePieX else swipePieY

    /** The pie width of [d]'s swipe ([hold] false) or held direction, its own or the shared one. */
    fun pieDeg(d: Direction, hold: Boolean): Float =
        (dir(d).let { if (hold) it.holdPie else it.swipePie } ?: sharedPieDeg(d, hold)).coerceIn(MIN_PIE_DEG, MAX_PIE_DEG)

    /** The sample of [d]'s swipe ([hold] false) or held direction, its own or the shared one (dp). */
    fun sampleDp(d: Direction, hold: Boolean): Float =
        (dir(d).let { if (hold) it.holdSample else it.swipeSample } ?: if (hold) holdSampleDp else swipeSampleDp)
            .coerceIn(MIN_SAMPLE_DP, MAX_SAMPLE_DP)

    fun gesturesFor(fingers: Int): FingerGestures = if (fingers >= 4) gestures4 else gestures3

    companion object {
        const val MIN_GLIDE_MS = 100f
        const val MAX_GLIDE_MS = 1000f

        /** The built-in Moves' own settings: one finger (the cursor) does not glide. */
        val DEFAULT_MOVES: List<MoveSettings> =
            MoveSlot.entries.map { if (it.fingers == 1) MoveSettings(inertia = false) else MoveSettings.NONE }
        const val MAX_RELEASE_TAP_MS = 1000
        const val MAX_CURSOR_DEADZONE_DP = 80f
        const val MAX_CATCH_UP_MS = 500
        const val MAX_REARM_MS = 1000
        const val MAX_STILL_DP = 10f
        const val DEFAULT_MOVE_PIE_DEG = 120f
        const val DEFAULT_MOVE_SAMPLE_DP = 2f
        const val DEFAULT_MOVE_TURN_DP = 6f
        const val MAX_MOVE_TURN_DP = 40f

        /** Swipes' and held directions' Turn after ([swipeTurnDp], [holdTurnDp]). */
        const val DEFAULT_LOCK_TURN_DP = 16f
        const val DEFAULT_MOVE_PIE_MARGIN = 15f
        const val MAX_MOVE_PIE_MARGIN = 45f
        const val DEFAULT_SAMPLE_DP = 4f
        const val MIN_SAMPLE_DP = 0.5f
        const val MAX_SAMPLE_DP = 20f
        const val DEFAULT_SWIPE_DP = 40f
        const val DEFAULT_HOLD_DP = 20f
        const val MIN_ACTIVATE_DP = 2f
        const val MAX_ACTIVATE_DP = 600f
        const val DEFAULT_RELEASE_DP = 10f
        const val MAX_RELEASE_DP = 60f
        /** Two 90° pies per axis: the way of the larger axis. */
        const val LARGER_AXIS_PIE_DEG = 90f
        /** 180° pies: each direction counts on its whole side, so diagonals count both. */
        const val PER_AXIS_PIE_DEG = 180f
        const val MIN_PIE_DEG = 10f
        const val MAX_PIE_DEG = 180f
        const val MAX_LATCH_RELEASE_MS = 10_000
        const val MAX_HOLD_ZONES = 4
        const val MIN_ZONE_DP = 4f
        const val MAX_ZONE_DP = 200f
    }
}

/**
 * One length zone of a held direction ([TouchpadSettings.holdZone]). [lengthDp]: how far it goes
 * before the next zone starts (null = the first zone's length, or for the first the hold
 * distance). Its mappings are held while the finger is in it ([keep]: whether they stay held
 * once the finger leaves it, [ZoneKeep]); a mapping whose When is Release fires as the finger
 * lifts in it instead ([InputSource.Surface.on]). [onRelease]: from before that, no longer read.
 */
@Serializable
data class HoldZone(
    val lengthDp: Float? = null,
    val onRelease: Boolean = false,
    val keep: ZoneKeep = ZoneKeep.OFF,
) {
    companion object {
        /** A zone with no settings of its own, shared so the touch path allocates none. */
        val DEFAULT = HoldZone()
    }
}

/**
 * How long a reached zone stays held ([HoldZone.keep]). OFF: while the finger is in it. GOING_ON:
 * also while it is in the zones after it (sliding back below it lets go). UNTIL_LIFT: from the
 * moment it is reached until the fingers lift, wherever they go.
 */
@Serializable
enum class ZoneKeep(val label: String) { OFF("Only in zone"), GOING_ON("Only forward"), UNTIL_LIFT("Always") }

/** A swipe direction, clockwise from up; [deg] is its centre, clockwise from straight up. */
@Serializable
enum class Direction(val deg: Float, val label: String) {
    UP(0f, "Up"), RIGHT(90f, "Right"), DOWN(180f, "Down"), LEFT(270f, "Left");

    /** Left or right: on the X axis. */
    val x: Boolean get() = this == RIGHT || this == LEFT
}

/**
 * The direction pies (of swipes, or with [hold] of held directions) vector ([x], [y]) (screen
 * axes, y down) points into, as a mask of 1 shl [Direction.ordinal].
 */
fun TouchpadSettings.directionsAt(x: Float, y: Float, hold: Boolean = false): Int {
    if (x == 0f && y == 0f) return 0
    var mask = 0
    for (i in 0 until 4) if (inPie(x, y, Direction.entries[i], hold)) mask = mask or (1 shl i)
    return mask
}

/** Whether vector ([x], [y]) (screen axes, y down) lies inside [d]'s pie. */
fun TouchpadSettings.inPie(x: Float, y: Float, d: Direction, hold: Boolean = false): Boolean {
    val deg = Math.toDegrees(atan2(x.toDouble(), (-y).toDouble())).toFloat()
    val off = abs(((deg - d.deg) % 360f + 540f) % 360f - 180f)
    // Never square across or behind its way: a 180° pie is its open half.
    return off <= pieDeg(d, hold) / 2f && off < 90f
}

/**
 * How held directions (Hold ←→↑↓) work. FROM_START: held while the finger is past the hold
 * distance from where the motion started (a floating stick; sliding back lets go). DIRECTION_CHANGE:
 * one is held once the finger has travelled the hold distance since turning that way, until another
 * direction takes over or the fingers lift.
 */
@Serializable
enum class HoldMode(val label: String) {
    FROM_START("From start point"), DIRECTION_CHANGE("Direction change"),
}

/** Swipe directions and tap of a three- or four-finger touchpad gesture. */
@Serializable
enum class TouchpadGesture(val label: String) {
    SWIPE_UP("Swipe up"),
    SWIPE_DOWN("Swipe down"),
    SWIPE_LEFT("Swipe left"),
    SWIPE_RIGHT("Swipe right"),
    TAP("Tap"),
}

/** What each [TouchpadGesture] does for one finger count. */
@Serializable
data class FingerGestures(
    val swipeUp: GestureAction = GestureAction.None,
    val swipeDown: GestureAction = GestureAction.None,
    val swipeLeft: GestureAction = GestureAction.None,
    val swipeRight: GestureAction = GestureAction.None,
    val tap: GestureAction = GestureAction.None,
) {
    fun action(g: TouchpadGesture): GestureAction = when (g) {
        TouchpadGesture.SWIPE_UP -> swipeUp
        TouchpadGesture.SWIPE_DOWN -> swipeDown
        TouchpadGesture.SWIPE_LEFT -> swipeLeft
        TouchpadGesture.SWIPE_RIGHT -> swipeRight
        TouchpadGesture.TAP -> tap
    }

    fun with(g: TouchpadGesture, a: GestureAction): FingerGestures = when (g) {
        TouchpadGesture.SWIPE_UP -> copy(swipeUp = a)
        TouchpadGesture.SWIPE_DOWN -> copy(swipeDown = a)
        TouchpadGesture.SWIPE_LEFT -> copy(swipeLeft = a)
        TouchpadGesture.SWIPE_RIGHT -> copy(swipeRight = a)
        TouchpadGesture.TAP -> copy(tap = a)
    }

    companion object {
        /** Windows precision touchpad defaults. */
        val WINDOWS_3 = FingerGestures(
            swipeUp = GestureActions.TASK_VIEW,
            swipeDown = GestureActions.SHOW_DESKTOP,
            swipeLeft = GestureAction.SwitchApps,
            swipeRight = GestureAction.SwitchApps,
            tap = GestureAction.Mouse(MouseButton.MIDDLE),
        )
        val WINDOWS_4 = FingerGestures(
            swipeUp = GestureActions.TASK_VIEW,
            swipeDown = GestureActions.SHOW_DESKTOP,
            swipeLeft = GestureActions.DESKTOP_LEFT,
            swipeRight = GestureActions.DESKTOP_RIGHT,
            tap = GestureActions.NOTIFICATIONS,
        )
    }
}

/** What a touchpad gesture sends to the PC. */
@Serializable
sealed interface GestureAction {
    @Serializable
    @SerialName("none")
    data object None : GestureAction

    /**
     * Presses and releases a key combo. [modifiers] uses the HID modifier byte bits (LCtrl = 1,
     * LShift = 2, LAlt = 4, LWin = 8, ...); [key] is a HID usage, or 0 for modifiers alone.
     */
    @Serializable
    @SerialName("keys")
    data class Keys(val modifiers: Int, val key: Int = 0) : GestureAction

    /** Clicks a mouse button. */
    @Serializable
    @SerialName("mouse")
    data class Mouse(val button: MouseButton) : GestureAction

    /**
     * Windows app switching: Alt is held while the fingers stay down and Tab (moving right) or
     * Shift+Tab (moving left) is sent per step of travel. On an up/down swipe it is one Alt+Tab.
     */
    @Serializable
    @SerialName("switch_apps")
    data object SwitchApps : GestureAction
}

/** Matches an Android InputDevice. Null fields match anything. */
@Serializable
data class DeviceMatch(
    val vendorId: Int? = null,
    val productId: Int? = null,
    val nameContains: String? = null,
) {
    fun matches(vendor: Int, product: Int, name: String): Boolean =
        (vendorId == null || vendorId == vendor) &&
                (productId == null || productId == product) &&
                (nameContains == null || name.contains(nameContains, ignoreCase = true))
}

/**
 * A game profile: an ordered list of [workspaces], each a complete setup (on-screen layout,
 * touchpad, gyro and the physical game pads attached to it). The [corners] are shared by all
 * workspaces: tap left = previous workspace, tap right = next, both together = fullscreen, and the
 * gyro corner switches the current workspace's gyro between always on and always off.
 * Files saved before workspaces existed are read by [ProfileJson], which migrates them.
 */
@Serializable
data class Profile(
    val id: String,
    val name: String,
    /** Never empty (see [ProfileJson.normalize]). */
    val workspaces: List<Workspace>,
    /** Stepping past the last workspace goes to the first (and back). */
    val wrapWorkspaces: Boolean = false,
    /** Windows executables this profile belongs to (used by the companion for auto-switching). */
    val games: List<String> = emptyList(),
    /** Auto-select this profile when a matching controller is attached to the phone. */
    val controllers: List<DeviceMatch> = emptyList(),
    /**
     * The previous / next workspace corners ([NavCorners]), kind [TouchKind.FULLSCREEN]. A gyro
     * corner from before Toggle gyro buttons may be here until [NavCorners.gyroCornerToButtons].
     */
    val corners: List<TouchControl> = NavCorners.defaults(),
    /** Whether the old gyro corner ([NavCorners.GYRO]) was shown; read once to convert it. */
    val gyroCorner: Boolean = true,
    /** Opacity of the corners in play; they ignore the workspaces' control opacity. */
    val cornerOpacity: Float = 0.5f,
    /** Resizing one corner resizes the other too. */
    val cornerSameSize: Boolean = true,
    /**
     * The corners became ← / → buttons in every workspace ([NavCorners.toButtons]); [corners] is
     * then empty and no longer read.
     */
    val navButtons: Boolean = false,
    /** What physical devices do, pinned by workspaces ([Workspace.devicePreset]). */
    val devicePresets: List<DevicePreset> = emptyList(),
    /**
     * The workspace defaults: every workspace's settings ([WorkspaceDefaults.keys]) unless it sets
     * them itself. Only those settings of it are used.
     */
    val defaults: Workspace = WorkspaceDefaults.builtin,
    /** The person's own game presets ([GameSens]), typed or measured, beside [GameSens.builtin]. */
    val gamePresets: List<GamePreset> = emptyList(),
) {
    /** The corners shown on the pad: ← and →. */
    val shownCorners: List<TouchControl>
        get() = corners.filter { it.id != NavCorners.GYRO }

    /** The workspace at [index], clamped into range. */
    fun workspace(index: Int): Workspace = workspaces[index.coerceIn(0, workspaces.lastIndex)]

    fun indexOfWorkspace(id: String): Int = workspaces.indexOfFirst { it.id == id }

    /** Copy with the workspace at [index] replaced by [change] of it. */
    fun updateWorkspace(index: Int, change: (Workspace) -> Workspace): Profile {
        val i = index.coerceIn(0, workspaces.lastIndex)
        return copy(workspaces = workspaces.mapIndexed { k, w -> if (k == i) change(w) else w })
    }

    /**
     * What the pad's touch handler in play reads of workspace [index]: its controls that take touches
     * (gyro displays only draw), its mappings, the ← / → corners and where they lead. Equal keys keep
     * the handler, and so every held stick and button: a slider's saved value, the gyro or Set
     * orientation (a display's level) changes none of it.
     */
    fun playTouchKey(index: Int): List<Any?> {
        val w = workspace(index)
        return listOf(
            // A curve frame's curve changes as it is edited in play: only its place counts.
            w.touchControls.filter { it.kind != TouchKind.DISPLAY }.map { if (it.display == null && it.curveFrame == null) it else it.copy(display = null, curveFrame = null) },
            w.mappings,
            shownCorners.map { if (it.display == null) it else it.copy(display = null) },
            wrapWorkspaces,
            workspaces.size,
        )
    }

    /** Where ← / → from [index] lead; null at an end without wrap-around. */
    fun previousWorkspace(index: Int): Int? = when {
        index > 0 -> index - 1
        wrapWorkspaces && workspaces.size > 1 -> workspaces.lastIndex
        else -> null
    }

    fun nextWorkspace(index: Int): Int? = when {
        index < workspaces.lastIndex -> index + 1
        wrapWorkspaces && workspaces.size > 1 -> 0
        else -> null
    }

    companion object {
        const val MIN_CONTROL_OPACITY = 0.1f
    }
}

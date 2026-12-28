package com.oleroma.gyrophone.core.model

import com.oleroma.gyrophone.core.hid.HidUsage

/** One remappable input as the editor shows it: a label and the phone-side sources it stands for. */
data class BindableInput(
    val label: String,
    /** sources[0] is canonical; edits write mappings for every source (e.g. LT = LTRIGGER axis, BRAKE axis, L2 key). */
    val sources: List<InputSource>,
    /** True for a full analog stick axis: only PadAxis targets make sense. */
    val analog: Boolean = false,
    /** A swipe axis: mouse motion and scrolling make sense too ([Describe.swipeTargets]). */
    val swipe: Boolean = false,
    /** Targets offered only for this input (switching apps, zoom), on top of the usual ones. */
    val extra: List<OutputTarget> = emptyList(),
    /** A mouse's movement: only mouse motion and scrolling make sense. */
    val mouseMotion: Boolean = false,
) {
    /** A stick or tilt axis: the mouse moves as fast as it is pushed. */
    val mouseSpeed: Boolean get() = analog && !swipe && sources.any { it.movesMouseAtSpeed }
}

/**
 * Editing helpers that read and rewrite a mapping list per [BindableInput]: a workspace's touch
 * mappings ([Workspace.mappings]) or an attached pad's ([AttachedPad.mappings]).
 */
object Bindings {
    private val triggerAxes = setOf(AndroidAxis.LTRIGGER, AndroidAxis.RTRIGGER, AndroidAxis.GAS, AndroidAxis.BRAKE)

    /** Equality of sources, treating FULL and POSITIVE of a trigger axis (at one stage) as the same source. */
    fun sameSource(a: InputSource, b: InputSource): Boolean {
        if (a == b) return true
        if (a !is InputSource.Axis || b !is InputSource.Axis) return false
        return a.axis == b.axis && a.stage == b.stage && a.axis in triggerAxes &&
                a.half != AxisHalf.NEGATIVE && b.half != AxisHalf.NEGATIVE
    }

    /** Whether [mapping] belongs to [input] in Base (other sets are edited through [inSet]). */
    fun belongs(mapping: Mapping, input: BindableInput): Boolean =
        mapping.set == MappingSet.BASE && input.sources.any { sameSource(it, mapping.source) }

    /**
     * Edits set [set] of [mappings] with the Base-only helpers: [edit] sees that set's mappings as
     * Base (and Base's as set [set]), and gets them back in their own sets, new ones in [set].
     */
    fun inSet(mappings: List<Mapping>, set: Int, edit: (List<Mapping>) -> List<Mapping>): List<Mapping> =
        viewSet(edit(viewSet(mappings, set)), set)

    /** [mappings] with sets [set] and Base swapped: applied twice, the list as it was. */
    fun viewSet(mappings: List<Mapping>, set: Int): List<Mapping> =
        if (set == MappingSet.BASE) mappings else mappings.map {
            when (it.set) {
                set -> it.copy(set = MappingSet.BASE)
                MappingSet.BASE -> it.copy(set = set)
                else -> it
            }
        }

    /**
     * The outer zone of stick direction [s] (a controller stick's or a touch stick's direction or
     * diagonal): the same way, pushed past the stick's outer ring. Null for anything else.
     */
    fun outerSource(s: InputSource): InputSource? = when (s) {
        is InputSource.Axis ->
            if (s.half != AxisHalf.FULL && s.stage == AxisStage.NONE && PhysicalSticks.isStickAxis(s.axis)) s.copy(stage = AxisStage.OUTER) else null
        is InputSource.TouchStick -> if (s.half != AxisHalf.FULL && !s.outer) s.copy(outer = true) else null
        is InputSource.TouchStickDiagonal -> if (!s.outer) s.copy(outer = true) else null
        else -> null
    }

    /** [s] in a stick direction's outer zone ([outerSource]). */
    fun isOuter(s: InputSource): Boolean = when (s) {
        is InputSource.Axis -> s.stage == AxisStage.OUTER && s.half != AxisHalf.FULL
        is InputSource.TouchStick -> s.outer
        is InputSource.TouchStickDiagonal -> s.outer
        else -> false
    }

    /** [s] without its outer zone ([isOuter]): the direction itself; any other source as it is. */
    fun innerSource(s: InputSource): InputSource = when {
        !isOuter(s) -> s
        s is InputSource.Axis -> s.copy(stage = AxisStage.NONE)
        s is InputSource.TouchStick -> s.copy(outer = false)
        s is InputSource.TouchStickDiagonal -> s.copy(outer = false)
        else -> s
    }

    /** Stick direction card [input]'s outer zone ([outerSource]), or null when it is no stick direction. */
    fun stickOuter(input: BindableInput): BindableInput? {
        if (input.sources.isEmpty()) return null
        return input.copy(sources = input.sources.map { outerSource(it) ?: return null })
    }

    /** [input] (a held direction of a surface) in length zone [zone] ([InputSource.Surface.zone]). */
    fun zoneInput(input: BindableInput, zone: Int): BindableInput =
        input.copy(sources = input.sources.map { s -> if (s is InputSource.Surface) s.copy(zone = zone) else s })

    /**
     * How many length zones each held direction of surface [id] has mapped ([Direction.ordinal];
     * at least 1), with any finger count, in any set.
     */
    fun holdZoneCounts(mappings: List<Mapping>, id: String): IntArray {
        val n = IntArray(SWIPE_SLOTS) { 1 }
        for (m in mappings) {
            val s = m.source as? InputSource.Surface ?: continue
            if (s.id != id) continue
            val d = s.input.holdSlot
            if (d < 0) continue
            n[d] = maxOf(n[d], (s.zone + 1).coerceAtMost(TouchpadSettings.MAX_HOLD_ZONES))
        }
        return n
    }

    /**
     * [mappings] with no empty length zone before a used one: per surface, finger count and held
     * direction, the zones mapped in any set and with any trigger are numbered again from 0 in order.
     * Quick and Double swipes are the first zone's: with one of them it isn't empty.
     */
    fun compactZones(mappings: List<Mapping>): List<Mapping> {
        // A direction's triggers (On swipe, Long hold, Release) share its zones.
        fun key(s: InputSource.Surface) = s.copy(zone = 0, on = Trigger.HOLD)
        val used = HashMap<InputSource.Surface, java.util.TreeSet<Int>>()
        for (m in mappings) {
            val s = Triggers.base(m.source) as? InputSource.Surface ?: continue
            if (!s.input.heldSwipe) continue
            used.getOrPut(key(s)) { java.util.TreeSet() }.add(s.zone)
        }
        if (used.values.all { it.last() == it.size - 1 }) return mappings
        return mappings.map { m ->
            val s = m.source as? InputSource.Surface ?: return@map m
            val zones = used[key(s)] ?: return@map m
            val z = zones.headSet(s.zone).size
            if (z == s.zone) m else m.copy(source = s.copy(zone = z))
        }
    }

    /** [mappings] without set [set]'s, and without the layer actions that use it. */
    fun dropSet(mappings: List<Mapping>, set: Int): List<Mapping> =
        mappings.filterNot { it.set == set || (it.target as? OutputTarget.Layer)?.set == set }

    /** Distinct targets mapped from any of input.sources, in list order. */
    fun targets(mappings: List<Mapping>, input: BindableInput): List<OutputTarget> =
        mappings.filter { belongs(it, input) }.map { it.target }.distinct()

    /** The options [input] maps [target] with (null = none). */
    fun options(mappings: List<Mapping>, input: BindableInput, target: OutputTarget): MapOptions? =
        mappings.firstOrNull { belongs(it, input) && it.target == target }?.options

    /** [input] (a held one, see [Triggers.supports]) firing on [t]: its sources' trigger sources; null when it has no such trigger. */
    fun triggerInput(input: BindableInput, t: Trigger): BindableInput? {
        if (t == Trigger.HOLD) return input
        val sources = input.sources.map { Triggers.with(it, t) ?: return null }
        return input.copy(label = Triggers.label(input.sources.first(), t), sources = sources)
    }

    /** The triggers [input] offers ([Triggers.offered]): those all its sources offer, else Hold only. */
    fun triggersOf(input: BindableInput): List<Trigger> =
        if (input.sources.isEmpty()) listOf(Trigger.HOLD)
        else input.sources.map { Triggers.offered(it) }.reduce { a, b -> a.filter { it in b } }

    /** An input that is another one's trigger (its tap, long press...): shown on that one's card, not its own. */
    fun isTriggerOf(input: BindableInput): Boolean =
        input.sources.firstOrNull()?.let { Triggers.of(it) != Trigger.HOLD } == true

    /** [inputs] (a card's) have chips that do something, and every one of them buzzes ([Mapping.buzz]). */
    fun buzzes(mappings: List<Mapping>, inputs: List<BindableInput>): Boolean {
        val own = mappings.filter { m -> !m.target.nothing && !Describe.isHaptic(m.target) && inputs.any { belongs(m, it) } }
        return own.isNotEmpty() && own.all { it.buzz }
    }

    /** [mappings] with every chip of [inputs] (a card's) buzzing or not ([Mapping.buzz]). */
    fun setBuzz(mappings: List<Mapping>, inputs: List<BindableInput>, on: Boolean): List<Mapping> =
        mappings.map { m ->
            val fits = !m.target.nothing && !Describe.isHaptic(m.target) && inputs.any { belongs(m, it) }
            if (fits && m.buzz != on) m.copy(buzz = on) else m
        }

    /**
     * Replaces every mapping whose source is one of input.sources with sources x targets. Keeps
     * other mappings and their order; new ones go where the first removed one was, else at the end.
     */
    fun setTargets(
        mappings: List<Mapping>,
        input: BindableInput,
        targets: List<OutputTarget>,
        /** The options of a target kept or added; by default those it had here. */
        options: (OutputTarget) -> MapOptions? = { t -> mappings.firstOrNull { belongs(it, input) && it.target == t }?.options },
    ): List<Mapping> {
        val first = mappings.indexOfFirst { belongs(it, input) }
        val kept = mappings.filterNot { belongs(it, input) }
        val ranges = mappings.filter { belongs(it, input) && it.range != null }.associate { it.target to it.range }
        val sets = mappings.filter { belongs(it, input) && it.perDp != null }.associate { it.target to it }
        val buzzes = mappings.filter { belongs(it, input) && it.buzz }.mapTo(HashSet()) { it.target }
        val added = input.sources.flatMap { s ->
            targets.distinct().map { Mapping(s, it, options = options(it), range = ranges[it], perDp = sets[it]?.perDp, buzz = it in buzzes) }
        }
        val at = if (first < 0) kept.size else first
        return kept.subList(0, at) + added + kept.subList(at, kept.size)
    }

    /**
     * One chip of an input: a target with its options. The same target may be there more than once
     * with another How ([MapOptions.shape]: Held and Repeat ×2 on one Double tap); never twice alike.
     */
    data class Entry(
        val target: OutputTarget,
        val options: MapOptions?,
        val range: AxisRange? = null,
        val perDp: Float? = null,
        val buzz: Boolean = false,
    ) {
        val shape: Pair<How, Int> get() = (options ?: MapOptions()).shape
    }

    /** [input]'s chips in order, an exact duplicate (same target and How) left out. */
    fun entries(mappings: List<Mapping>, input: BindableInput): List<Entry> =
        mappings.filter { belongs(it, input) }.map { Entry(it.target, it.options, it.range, it.perDp, it.buzz) }.distinctBy { it.target to it.shape }

    /** The [n]th (from 0) of [input]'s chips of [target]; null = none. */
    fun entry(mappings: List<Mapping>, input: BindableInput, target: OutputTarget, n: Int): Entry? =
        if (n < 0) null else entries(mappings, input).filter { it.target == target }.getOrNull(n)

    /** Like [setTargets], with each chip's own options; exact duplicates are kept once. */
    fun setEntries(mappings: List<Mapping>, input: BindableInput, entries: List<Entry>): List<Mapping> {
        val first = mappings.indexOfFirst { belongs(it, input) }
        val kept = mappings.filterNot { belongs(it, input) }
        val list = entries.distinctBy { it.target to it.shape }
        val added = input.sources.flatMap { s -> list.map { Mapping(s, it.target, options = it.options, range = it.range, perDp = it.perDp, buzz = it.buzz) } }
        val at = if (first < 0) kept.size else first
        return kept.subList(0, at) + added + kept.subList(at, kept.size)
    }

    /** [mappings] without the [n]th of [input]'s chips of [target]. */
    fun removeEntry(mappings: List<Mapping>, input: BindableInput, target: OutputTarget, n: Int): List<Mapping> {
        var k = -1
        val es = entries(mappings, input).filterNot { e -> e.target == target && ++k == n }
        return setEntries(mappings, input, es)
    }

    /** Adds [target] as a new chip of [input] (none if it has it already); its other chips stay as they are. */
    fun addTarget(mappings: List<Mapping>, input: BindableInput, target: OutputTarget): List<Mapping> {
        if (target in targets(mappings, input)) return mappings
        return setEntries(mappings, input, entries(mappings, input) + Entry(target, null))
    }

    fun removeTarget(mappings: List<Mapping>, input: BindableInput, target: OutputTarget): List<Mapping> =
        setTargets(mappings, input, targets(mappings, input) - target)

    /**
     * Inputs a touch control exposes: BUTTON -> [Touch(id)] (its press), tap, double tap, long
     * press, release, outside and zone; in swipe mode its press, outside and zone, then its
     * surface's inputs for 1–4 fingers, one finger's hold being the press ([swipeInputs]), then
     * its action wheel's slots or its dial's two ways ([TouchControl.slide]);
     * STICK -> X axis, Y axis (analog), Left, Right, Up, Down (halves), with 8 zones the four
     * diagonals, then on touch, outside and zone; FULLSCREEN, DISPLAY -> none.
     */
    fun touchInputs(control: TouchControl): List<BindableInput> = when (control.kind) {
        TouchKind.BUTTON -> {
            val press = BindableInput(control.label.ifBlank { control.id }, listOf(InputSource.Touch(control.id)))
            val events = listOf(
                press,
                BindableInput("Tap", listOf(InputSource.TouchTap(control.id))),
                BindableInput("Double tap", listOf(InputSource.TouchDoubleTap(control.id))),
                BindableInput("Long press", listOf(InputSource.TouchLongPress(control.id))),
                BindableInput("Release", listOf(InputSource.TouchRelease(control.id))),
                area(control, TouchAreaKind.OUTSIDE),
                area(control, TouchAreaKind.ZONE),
            )
            // Swipe mode: a touch surface, with the touchpad's inputs per finger count.
            (if (!control.swipes) events else listOf(press) + events.filter { it.sources.first() is InputSource.TouchArea } +
                    (1..4).flatMap { n ->
                        surfaceInputs(n, control.id).filterNot { n == 1 && isOneFingerHold(it) }
                            .map { it.copy(label = "${n}f " + it.label) }
                    } + gyroInputs(control.id) + motionInputs(control.id)) + slideInputs(control)
        }

        TouchKind.STICK -> {
            fun s(axis: StickAxis, half: AxisHalf = AxisHalf.FULL) =
                listOf(InputSource.TouchStick(control.id, axis, half))
            listOf(
                BindableInput("X axis", s(StickAxis.X), analog = true),
                BindableInput("Y axis", s(StickAxis.Y), analog = true),
                BindableInput("Left", s(StickAxis.X, AxisHalf.NEGATIVE)),
                BindableInput("Right", s(StickAxis.X, AxisHalf.POSITIVE)),
                BindableInput("Up", s(StickAxis.Y, AxisHalf.NEGATIVE)),
                BindableInput("Down", s(StickAxis.Y, AxisHalf.POSITIVE)),
            ) + (if (control.zones != StickZones.EIGHT) emptyList() else StickDiagonal.entries.map {
                BindableInput(it.label, listOf(InputSource.TouchStickDiagonal(control.id, it)))
            }) + TouchAreaKind.entries.map { area(control, it) }
        }

        TouchKind.FULLSCREEN, TouchKind.DISPLAY, TouchKind.CURVE -> emptyList()
    }

    /**
     * A swipe button's inputs with [fingers] down: its surface's, one finger's hold being the
     * button's press ([InputSource.Touch], labelled Hold). The touchpad ([id] "") keeps its own hold.
     */
    /**
     * The gyro axes of touch control [id] ("" = the workspace's): what yaw, pitch and roll do (a
     * button's only while it is pressed). Mouse motion, scrolling and game pad axes make sense.
     */
    fun gyroInputs(id: String = ""): List<BindableInput> = MotionAxis.shown.map { a ->
        BindableInput("Gyro " + a.label.lowercase(), listOf(InputSource.Gyro(a, id)), swipe = true)
    }

    /** The "Gyro mouse" preset of touch control [id] ("" = the workspace's): yaw (around the axis through the screen) moves the mouse left and right, pitch up and down. */
    fun gyroMouseMappings(id: String = ""): List<Mapping> = listOf(
        Mapping(InputSource.Gyro(MotionAxis.ROLL, id), OutputTarget.MouseAxis(MouseMotion.MOVE_X)),
        Mapping(InputSource.Gyro(MotionAxis.PITCH, id), OutputTarget.MouseAxis(MouseMotion.MOVE_Y)),
    )

    /**
     * The "Steering wheel" preset of touch control [id] ("" = the workspace's): turning the phone
     * like a wheel (sideways tilt, [com.oleroma.gyrophone.core.engine.TiltShake]) steers the left stick.
     */
    fun steeringWheelMappings(id: String = ""): List<Mapping> = listOf(
        Mapping(InputSource.Tilt(StickAxis.X, AxisHalf.FULL, id), OutputTarget.PadAxis(GamepadAxis.LX)),
    )

    /**
     * The phone's tilt and shake for touch control [id] ("" = the workspace's): a full tilt axis
     * drives a game pad axis, each direction and a shake press anything.
     */
    fun motionInputs(id: String = ""): List<BindableInput> = listOf(
        BindableInput("Tilt sideways", listOf(InputSource.Tilt(StickAxis.X, AxisHalf.FULL, id)), analog = true),
        BindableInput("Tilt forward and back", listOf(InputSource.Tilt(StickAxis.Y, AxisHalf.FULL, id)), analog = true),
        BindableInput("Tilt left", listOf(InputSource.Tilt(StickAxis.X, AxisHalf.NEGATIVE, id))),
        BindableInput("Tilt right", listOf(InputSource.Tilt(StickAxis.X, AxisHalf.POSITIVE, id))),
        BindableInput("Tilt forward", listOf(InputSource.Tilt(StickAxis.Y, AxisHalf.NEGATIVE, id))),
        BindableInput("Tilt back", listOf(InputSource.Tilt(StickAxis.Y, AxisHalf.POSITIVE, id))),
        BindableInput("Shake", listOf(InputSource.Shake(id))),
    )

    fun swipeInputs(control: TouchControl, fingers: Int): List<BindableInput> {
        val surface = surfaceInputs(fingers, control.id)
        if (fingers != 1) return surface
        val finger = fingerInputs(control.id, round = control.id.isNotEmpty() && control.shape == TouchShape.CIRCLE)
        if (control.id.isEmpty()) return surface + finger
        val press = BindableInput(SurfaceInput.HOLD.label, listOf(InputSource.Touch(control.id)))
        return surface.map { if (isOneFingerHold(it)) press else it } + finger
    }

    /**
     * Where the finger is on touch button [id] ("" = the touchpad): X and Y, and on a [round]
     * button its distance from the centre and its angle ([InputSource.Finger]).
     */
    fun fingerInputs(id: String, round: Boolean): List<BindableInput> =
        FingerAxis.entries.filter { round || !it.roundOnly }.map { a ->
            BindableInput(a.label, listOf(InputSource.Finger(id, a)), analog = true)
        }

    private fun isOneFingerHold(input: BindableInput): Boolean =
        (input.sources.first() as? InputSource.Surface)?.let { it.fingers == 1 && it.input == SurfaceInput.HOLD } == true

    /** A touch button's gestures and its surface's one-finger ones, which do their job in swipe mode. */
    private val gesturePairs: List<Pair<(String) -> InputSource, SurfaceInput>> = listOf(
        { id: String -> InputSource.TouchTap(id) } to SurfaceInput.TAP,
        { id: String -> InputSource.TouchDoubleTap(id) } to SurfaceInput.DOUBLE_TAP,
        { id: String -> InputSource.TouchLongPress(id) } to SurfaceInput.LONG_PRESS,
        { id: String -> InputSource.TouchRelease(id) } to SurfaceInput.RELEASE,
    )

    /**
     * [a] and [b] are the same to [matchSwipeModes]: the same mappings and touch controls by id,
     * kind (a button swipes) and "press only on a tap". An edit that keeps them (a control moved or
     * resized) has nothing new to match: [matchSwipeModes] of it changes nothing [a]'s didn't.
     */
    fun sameSwipeInputs(a: Workspace, b: Workspace): Boolean {
        if (a.mappings !== b.mappings && a.mappings != b.mappings) return false
        val ca = a.touchControls
        val cb = b.touchControls
        if (ca === cb) return true
        if (ca.size != cb.size) return false
        for (i in ca.indices) {
            val x = ca[i]
            val y = cb[i]
            if (x === y) continue
            if (x.id != y.id || x.kind != y.kind || x.swipeTapOnRelease != y.swipeTapOnRelease) return false
        }
        return true
    }

    /**
     * [w] with each touch button's mappings where its mode reads them, so a button has one tap,
     * double tap, long press, release and hold. In swipe mode those are its surface's one-finger
     * ones (a swipe is never a tap there) and its press is the hold: its own gestures move to the
     * surface, the surface's one-finger hold to the press, and with "press only on a tap" (then
     * cleared) the press to a one-finger tap. Out of swipe mode the one-finger gestures move back,
     * each unless the button has its own of that kind. The same instance when nothing changes.
     */
    fun matchSwipeModes(w: Workspace): Workspace {
        val buttons = w.touchControls.filter { it.kind == TouchKind.BUTTON }.associateBy { it.id }
        if (buttons.isEmpty()) return w
        val own = w.mappings.mapTo(HashSet()) { it.source }
        fun moved(s: InputSource): InputSource? {
            when (s) {
                is InputSource.Touch -> {
                    val c = buttons[s.id] ?: return null
                    return if (c.swipes && c.swipeTapOnRelease) InputSource.Surface(1, SurfaceInput.TAP, s.id) else null
                }

                is InputSource.Surface -> {
                    val c = buttons[s.id] ?: return null
                    if (s.id.isEmpty() || s.fingers != 1 || s.zone != 0) return null
                    if (c.swipes) return if (s.input == SurfaceInput.HOLD) InputSource.Touch(s.id) else null
                    val back = gesturePairs.firstOrNull { it.second == s.input }?.first?.invoke(s.id) ?: return null
                    return back.takeIf { it !in own }
                }

                else -> {
                    val id = MappingProfiles.touchId(s) ?: return null
                    if (buttons[id]?.swipes != true) return null
                    val pair = gesturePairs.firstOrNull { it.first(id) == s } ?: return null
                    return InputSource.Surface(1, pair.second, id)
                }
            }
        }
        var changed = false
        val mappings = w.mappings.map { m ->
            val to = moved(m.source)
            if (to == null) m else m.copy(source = to).also { changed = true }
        }.distinct()
        val controls = w.touchControls.map { c ->
            if (c.swipes && c.swipeTapOnRelease) c.copy(swipeTapOnRelease = false).also { changed = true } else c
        }
        return if (changed) w.copy(touchControls = controls, mappings = mappings) else w
    }

    /**
     * The gesture inputs (tap, double tap, long press, release) of a key-based [input] (a
     * controller button or keyboard key: its first source a [InputSource.Key]), labelled by the
     * gesture; none for sticks, triggers and other axes.
     */
    fun gestureInputs(input: BindableInput): List<BindableInput> {
        val key = input.sources.firstOrNull() as? InputSource.Key ?: return emptyList()
        return ButtonGesture.entries.map { g ->
            BindableInput(g.label, listOf(InputSource.KeyGesture(key.keyCode, g)))
        }
    }

    private fun area(control: TouchControl, kind: TouchAreaKind) =
        BindableInput(kind.label, listOf(InputSource.TouchArea(control.id, kind)))

    /**
     * The surface inputs offered with [fingers] down: taps, moves, swipes, pinch with two. No
     * Tap-drag: the Touch card's Double tap, held, does that ([Triggers.tapDrags]).
     */
    fun surfaceInputs(fingers: Int, id: String = ""): List<BindableInput> = SURFACE_ORDER.filter { i ->
        when (i) {
            SurfaceInput.TAP_DRAG -> false
            SurfaceInput.PINCH, SurfaceInput.PINCH_IN, SurfaceInput.PINCH_OUT -> fingers == 2
            else -> true
        }
    }.map { i ->
        val extra = when (i) {
            SurfaceInput.MOTION_X -> listOf(OutputTarget.SwitchApps)
            SurfaceInput.PINCH -> listOf(OutputTarget.Zoom)
            else -> emptyList()
        }
        BindableInput(
            i.label,
            listOf(InputSource.Surface(fingers, i, id)),
            analog = i.motion,
            swipe = i.motion && i != SurfaceInput.PINCH,
            extra = extra
        )
    }

    /** The surface inputs in the editor's order: the Swipe row (any way) before the directions its chips also pick. */
    private val SURFACE_ORDER: List<SurfaceInput> = SurfaceInput.entries.filter { it != SurfaceInput.HOLD_ANY && it != SurfaceInput.SWIPE_ANY }
        .flatMap { if (it == SurfaceInput.SWIPE_LEFT) listOf(SurfaceInput.HOLD_ANY, SurfaceInput.SWIPE_ANY, it) else listOf(it) }

    /**
     * The held swipe inputs of [fingers] on surface [id], by slot ([holdSlot]): Swipe any way,
     * then ↑ → ↓ ←. They share one Swipe row in the editor, each chip picking its direction.
     */
    fun swipeSlots(fingers: Int, id: String = ""): List<BindableInput> = listOf(ANY_SLOT, 0, 1, 2, 3).map { slot ->
        BindableInput(slotLabel(slot), listOf(InputSource.Surface(fingers, holdInputOf(slot), id)))
    }

    /** A swipe slot's name on its chips and in its chip's settings: Any, ↑, →, ↓, ←. */
    fun slotLabel(slot: Int): String = when (slot) {
        0 -> "↑"
        1 -> "→"
        2 -> "↓"
        3 -> "←"
        else -> "Any"
    }

    /**
     * The touchpad mappings that do what [s]'s switches and 3 / 4 finger gestures did before
     * touchpad mappings: tap = left click (with tap and drag a double tap double-clicks, or drags when held), one finger
     * moves the cursor, two-finger tap = right click, two fingers scroll, pinch zooms.
     */
    fun defaultTouchpadMappings(s: TouchpadSettings): List<Mapping> = buildList {
        fun add(n: Int, i: SurfaceInput, t: OutputTarget) = add(Mapping(InputSource.Surface(n, i), t))
        val left = OutputTarget.Mouse(MouseButton.LEFT)
        if (s.tapToClick) {
            // Tap and drag: a tap clicks; on a double tap a quick second tap double-clicks (Repeat ×2) and a
            // second touch that stays down or moves holds the button, so it drags.
            add(1, SurfaceInput.TAP, left)
            if (s.tapDrag) {
                add(Mapping(InputSource.Surface(1, SurfaceInput.DOUBLE_TAP), left, options = MapOptions(how = How.REPEAT, repeat = 2)))
                add(1, SurfaceInput.DOUBLE_TAP, left)
            }
            add(2, SurfaceInput.TAP, OutputTarget.Mouse(MouseButton.RIGHT))
        }
        add(1, SurfaceInput.MOTION_X, OutputTarget.MouseAxis(MouseMotion.MOVE_X))
        add(1, SurfaceInput.MOTION_Y, OutputTarget.MouseAxis(MouseMotion.MOVE_Y))
        if (s.twoFingerScroll) {
            add(2, SurfaceInput.MOTION_Y, OutputTarget.MouseAxis(MouseMotion.WHEEL))
            if (s.horizontalScroll) add(2, SurfaceInput.MOTION_X, OutputTarget.MouseAxis(MouseMotion.HWHEEL))
        }
        if (s.pinchZoom) add(2, SurfaceInput.PINCH, OutputTarget.Zoom)
        if (!s.gestures) {
            // Without gestures, three and four fingers tapped a middle click.
            if (s.tapToClick) for (n in 3..4) add(n, SurfaceInput.TAP, OutputTarget.Mouse(MouseButton.MIDDLE))
            return@buildList
        }
        for (n in 3..4) {
            val g = s.gesturesFor(n)
            if (s.tapToClick) for (t in gestureTargets(g.tap)) add(n, SurfaceInput.TAP, t)
            val switches = g.swipeLeft == GestureAction.SwitchApps || g.swipeRight == GestureAction.SwitchApps
            if (switches) add(n, SurfaceInput.MOTION_X, OutputTarget.SwitchApps)
            for ((input, action) in listOf(
                SurfaceInput.SWIPE_UP to g.swipeUp, SurfaceInput.SWIPE_DOWN to g.swipeDown,
                SurfaceInput.SWIPE_LEFT to g.swipeLeft, SurfaceInput.SWIPE_RIGHT to g.swipeRight,
            )) {
                val sideways = input == SurfaceInput.SWIPE_LEFT || input == SurfaceInput.SWIPE_RIGHT
                if (sideways && action == GestureAction.SwitchApps) continue
                for (t in gestureTargets(action)) add(n, input, t)
            }
        }
    }

    /**
     * [m] with a swipe-button source from before touch surfaces ([InputSource.TouchSwipe]) as
     * the surface input that does its job: an axis is Move X / Y, a half the held direction.
     */
    fun upgradeSwipe(m: Mapping): Mapping {
        val s = m.source as? InputSource.TouchSwipe ?: return m
        val input = when (s.half) {
            AxisHalf.FULL -> if (s.axis == StickAxis.X) SurfaceInput.MOTION_X else SurfaceInput.MOTION_Y
            AxisHalf.NEGATIVE -> if (s.axis == StickAxis.X) SurfaceInput.HOLD_LEFT else SurfaceInput.HOLD_UP
            AxisHalf.POSITIVE -> if (s.axis == StickAxis.X) SurfaceInput.HOLD_RIGHT else SurfaceInput.HOLD_DOWN
        }
        return m.copy(source = InputSource.Surface(1, input, s.id))
    }

    /** [ms] with every old swipe source upgraded ([upgradeSwipe]), each mapping once. */
    fun upgradeSwipes(ms: List<Mapping>): List<Mapping> =
        if (ms.none { it.source is InputSource.TouchSwipe }) ms else ms.map(::upgradeSwipe).distinct()

    /** What a 3 / 4 finger [GestureAction] pressed: its keys (modifiers first) or mouse button. */
    fun gestureTargets(a: GestureAction): List<OutputTarget> = when (a) {
        GestureAction.None -> emptyList()
        is GestureAction.Mouse -> listOf(OutputTarget.Mouse(a.button))
        is GestureAction.Keys -> (0 until 8).filter { a.modifiers and (1 shl it) != 0 }
            .map { OutputTarget.Key(HidUsage.LEFT_CTRL + it) } + listOfNotNull(a.key.takeIf { it != 0 }
            ?.let { OutputTarget.Key(it) })
        // An up / down swipe set to switch apps was one Alt+Tab.
        GestureAction.SwitchApps -> listOf(OutputTarget.Key(HidUsage.LEFT_CTRL + 2), OutputTarget.Key(0x2B))
    }

    /** Drops a touch control and all of its mappings (on delete); a group left with one member ends. */
    fun removeTouchControl(workspace: Workspace, id: String): Workspace = ControlGroups.tidy(
        workspace.copy(
            touchControls = workspace.touchControls.filterNot { it.id == id },
            mappings = workspace.mappings.filterNot { MappingProfiles.touchId(it.source) == id },
        ),
    )

    /** Fresh id not used by any control: prefix + n. */
    fun newTouchId(controls: List<TouchControl>, prefix: String): String {
        val used = controls.mapTo(HashSet()) { it.id }
        var n = 1
        while ("$prefix$n" in used) n++
        return "$prefix$n"
    }

    enum class StickPreset(val label: String) {
        LEFT_STICK("Left stick"), RIGHT_STICK("Right stick"), WASD("WASD"), ARROWS("Arrow keys"), DPAD("D-pad"), MOUSE("Mouse"), SCROLL("Scroll"), NONE("None"),
    }

    /**
     * Rewrites the six stick inputs (X axis, Y axis, Left, Right, Up, Down, as returned by
     * [touchInputs] or a physical stick's inputs) for a preset. Diagonals are cleared, so they
     * press both neighbours; other extra inputs (a stick's click) are left alone.
     */
    fun applyStickPreset(
        mappings: List<Mapping>,
        stickInputs: List<BindableInput>,
        preset: StickPreset
    ): List<Mapping> {
        require(stickInputs.size >= 6) { "Expected X, Y, Left, Right, Up, Down inputs" }
        fun axes(x: GamepadAxis, y: GamepadAxis) = listOf(
            listOf(OutputTarget.PadAxis(x)), listOf(OutputTarget.PadAxis(y)),
            emptyList(), emptyList(), emptyList(), emptyList(),
        )

        fun halves(left: OutputTarget, right: OutputTarget, up: OutputTarget, down: OutputTarget) = listOf(
            emptyList(), emptyList(), listOf(left), listOf(right), listOf(up), listOf(down),
        )

        fun mouse(x: MouseMotion, y: MouseMotion) = listOf(
            listOf(OutputTarget.MouseAxis(x)), listOf(OutputTarget.MouseAxis(y)),
            emptyList(), emptyList(), emptyList(), emptyList(),
        )

        fun key(usage: Int) = OutputTarget.Key(usage)
        fun pad(b: GamepadButton) = OutputTarget.Pad(b)
        val plan: List<List<OutputTarget>> = when (preset) {
            StickPreset.LEFT_STICK -> axes(GamepadAxis.LX, GamepadAxis.LY)
            StickPreset.RIGHT_STICK -> axes(GamepadAxis.RX, GamepadAxis.RY)
            StickPreset.WASD -> halves(key(0x04), key(0x07), key(0x1A), key(0x16))
            StickPreset.ARROWS -> halves(key(0x50), key(0x4F), key(0x52), key(0x51))
            StickPreset.DPAD -> halves(
                pad(GamepadButton.DPAD_LEFT), pad(GamepadButton.DPAD_RIGHT),
                pad(GamepadButton.DPAD_UP), pad(GamepadButton.DPAD_DOWN),
            )

            StickPreset.MOUSE -> mouse(MouseMotion.MOVE_X, MouseMotion.MOVE_Y)
            StickPreset.SCROLL -> mouse(MouseMotion.HWHEEL, MouseMotion.WHEEL)
            StickPreset.NONE -> List(6) { emptyList() }
        }
        var m = mappings
        for (i in 0 until 6) m = setTargets(m, stickInputs[i], plan[i])
        for (input in stickInputs.drop(6)) {
            if (input.sources.all { it is InputSource.TouchStickDiagonal }) m = setTargets(m, input, emptyList())
        }
        return m
    }
}

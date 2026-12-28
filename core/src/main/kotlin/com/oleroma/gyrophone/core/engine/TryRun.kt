package com.oleroma.gyrophone.core.engine

import com.oleroma.gyrophone.core.hid.GamepadState
import com.oleroma.gyrophone.core.hid.Hat
import com.oleroma.gyrophone.core.hid.HidState
import com.oleroma.gyrophone.core.hid.HidUsage
import com.oleroma.gyrophone.core.hid.MouseState
import com.oleroma.gyrophone.core.model.AttachedPad
import com.oleroma.gyrophone.core.model.AxisHalf
import com.oleroma.gyrophone.core.model.Describe
import com.oleroma.gyrophone.core.model.GamepadAxis
import com.oleroma.gyrophone.core.model.GamepadButton
import com.oleroma.gyrophone.core.model.InputSource
import com.oleroma.gyrophone.core.model.Mapping
import com.oleroma.gyrophone.core.model.MappingProfiles
import com.oleroma.gyrophone.core.model.MappingSet
import com.oleroma.gyrophone.core.model.MouseButton
import com.oleroma.gyrophone.core.model.MouseMotion
import com.oleroma.gyrophone.core.model.OutputTarget
import com.oleroma.gyrophone.core.model.Profile
import com.oleroma.gyrophone.core.model.TouchControl
import com.oleroma.gyrophone.core.model.Trigger
import com.oleroma.gyrophone.core.model.Triggers
import com.oleroma.gyrophone.core.model.Workspace
import com.oleroma.gyrophone.core.model.WorkspaceDefaults
import com.oleroma.gyrophone.core.model.nothing
import kotlin.math.abs

/** One stretch an output (or the finger) was on: from [start] to [end] (Long.MAX_VALUE = still on), in the run's clock. */
class TryBar(val target: OutputTarget?, val start: Long) {
    var end: Long = Long.MAX_VALUE
        internal set

    /** How far it is pushed now, 0..1 (1 for a key or button), for display. */
    var level: Float = 1f
        internal set

    /** When it was last seen on: a motion between two counts is still one bar ([TryRun.MOTION_GAP_NS]). */
    internal var seen: Long = start
}

/** A trigger that fired at [at] ("Tap", "Long press", "Swipe ↑"). */
class TryMark(val label: String, val at: Long)

/**
 * "Try it" in the mapping editor: a [MappingEngine] of its own over the edited workspace, holding only the
 * control being edited, so touching a copy of it shows exactly what it would send. Its output goes nowhere: it
 * has no link and no sinks, and the app's engine never sees it. It exists only while Try it is open.
 *
 * Fingers go in through [touches] (the pad's own [PadTouches], so zones, sticks and sliding off work the same);
 * [step] is called once per frame while [active] and keeps the history [bars], [fingers] and [marks].
 * Not thread-safe: the screen's thread only.
 */
class TryRun private constructor(
    workspace: Workspace,
    defaults: Workspace,
    private val control: TouchControl?,
    /** The mappings whose triggers are marked and whose outputs without a HID state are watched. */
    private val watched: List<Mapping>,
    private val side: Float,
    pxPerDp: Float,
    private val slop: Float,
    private val clock: () -> Long,
) {
    private val engine = MappingEngine(Profile("try", "Try", listOf(workspace), defaults = defaults), clock).also {
        it.setPadArea(side, side, portrait = false)
        it.touchpadPxPerDp = pxPerDp
    }

    /** Outputs that went by, newest last ([MAX_BARS] kept). */
    val bars = ArrayList<TryBar>()

    /** When fingers were down (any of them), newest last; their [TryBar.target] is null. */
    val fingers = ArrayList<TryBar>()
    val marks = ArrayList<TryMark>()

    /** Mouse travel and wheel turned since the last touch-down from rest: counts right, down, and notches up and right. */
    val travel = IntArray(4)

    /** What is on now, with how far (0..1). */
    var now: Map<OutputTarget, Float> = emptyMap()
        private set

    /** The layer in use ([MappingSet.BASE] when none): the topmost override, else the one switched to. */
    var layer: Int = MappingSet.BASE
        private set

    /** Phone-side actions that fired since the last [step] (Black screen, Next workspace...): they only show here. */
    private val fired = ArrayList<OutputTarget>()

    init {
        engine.onBlackScreen = Runnable { fired.add(OutputTarget.BlackScreen) }
        engine.onPadAction = { fired.add(it) }
        engine.onSetOrientation = { fired.add(OutputTarget.SetOrientation(it)) }
        engine.onCalibrate = { c, m -> fired.add(OutputTarget.Calibrate(c, m)) }
        engine.onClearDisplays = Runnable { fired.add(OutputTarget.ClearDisplays) }
    }

    private val buttonFingers = HashSet<Long>()
    private val down = HashSet<Long>()
    private val touches = PadTouches(workspace, emptyList(), side, side, slop, engine.touchTarget(), NoUi, buttonFingers) { false }

    /** The stick's position now (unit circle), for its drawing. */
    var stickX = 0f
        private set
    var stickY = 0f
        private set

    /** The control is held by a finger, or latched on. */
    fun pressed(): Boolean = control != null && (control.id in engine.pressedTouches() || held)
    fun latched(): Boolean = control != null && control.id in engine.latchedTouches()

    private var held = false
    private val sourcesOn = HashSet<InputSource>()
    private var changedAt = clock()

    fun time(): Long = clock()

    /** Starts in layer [set], as if its action had just been pressed. */
    private fun enter(set: Int) {
        if (set == MappingSet.BASE) return
        engine.setKey(ENTRY_KEY, true)
        engine.setKey(ENTRY_KEY, false)
        step()
        bars.clear()
    }

    /** A finger is down, something is on, or a timer runs: [step] is due every frame. */
    fun active(): Boolean = down.isNotEmpty() || held || now.isNotEmpty() || clock() - changedAt < TAIL_NS ||
        engine.touchpadDeadlineNanos() != Long.MAX_VALUE

    private fun fingerDown(pointer: Long) {
        val t = clock()
        if (down.isEmpty() && now.isEmpty()) travel.fill(0)
        down.add(pointer)
        if (fingers.lastOrNull()?.end != Long.MAX_VALUE) fingers.add(TryBar(null, t))
        changedAt = t
    }

    private fun fingerUp(pointer: Long) {
        down.remove(pointer)
        if (down.isEmpty()) fingers.lastOrNull()?.takeIf { it.end == Long.MAX_VALUE }?.end = clock()
        changedAt = clock()
    }

    /** A finger landed at [x], [y] of the square [side] the control sits in the middle of. */
    fun down(pointer: Long, x: Float, y: Float) {
        fingerDown(pointer)
        touches.down(pointer, x, y, clock())
        follow(x, y)
        step()
    }

    fun move(pointer: Long, x: Float, y: Float) {
        touches.change(pointer, x, y, TouchStep.MOVED, clock())
        follow(x, y)
    }

    /** Finger [pointer] lifted; [cancelled]: the system took it, so it is no tap. */
    fun up(pointer: Long, x: Float, y: Float, cancelled: Boolean = false) {
        touches.change(pointer, x, y, if (cancelled) TouchStep.PALM else TouchStep.LIFTED, clock())
        fingerUp(pointer)
        if (down.isEmpty()) { stickX = 0f; stickY = 0f }
        step()
    }

    private fun follow(x: Float, y: Float) {
        val c = control ?: return
        val half = c.size * side / 2f
        val dx = (x - side / 2) / half
        val dy = (y - side / 2) / half
        val len = kotlin.math.hypot(dx, dy).coerceAtLeast(1f)
        stickX = dx / len; stickY = dy / len
    }

    /** A physical control's button is pressed or let go: [source] is its key or its axis's direction. */
    fun press(source: InputSource, on: Boolean) {
        held = on
        if (on) fingerDown(PHYSICAL_FINGER) else fingerUp(PHYSICAL_FINGER)
        when (source) {
            is InputSource.Key -> engine.setKey(source.keyCode, on)
            is InputSource.Axis -> engine.setAxis(source.axis, if (!on) 0f else if (source.half == AxisHalf.NEGATIVE) -1f else 1f)
            else -> Unit
        }
        step()
    }

    /** A physical stick, its axes [axisX] and [axisY], is held at [x], [y] (unit circle); both 0 and [on] false: let go. */
    fun push(axisX: Int, axisY: Int, x: Float, y: Float, on: Boolean) {
        if (on != held) if (on) fingerDown(PHYSICAL_FINGER) else fingerUp(PHYSICAL_FINGER)
        held = on
        stickX = x; stickY = y
        engine.setAxis(axisX, x)
        engine.setAxis(axisY, y)
    }

    /** One frame: takes the output as the link would, and notes what came on or went off. */
    fun step() {
        val s = engine.snapshot()
        val t = clock()
        val on = LinkedHashMap<OutputTarget, Float>()
        read(s, on)
        travel[0] += s.mouse.dx; travel[1] += s.mouse.dy
        travel[2] += s.mouse.wheel; travel[3] += s.mouse.hwheel
        unseen(on)
        for (a in fired) on[a] = 1f
        val layers = engine.layers
        layer = layers.overrides.lastOrNull() ?: layers.set
        for (b in bars) if (b.end == Long.MAX_VALUE) {
            val v = on[b.target]
            when {
                v != null -> { b.level = v; b.seen = t }
                b.target is OutputTarget.MouseAxis && t - b.seen < MOTION_GAP_NS -> on[b.target] = b.level
                else -> b.end = t
            }
        }
        for ((target, v) in on) if (bars.none { it.end == Long.MAX_VALUE && it.target == target }) {
            // A phone action or a wheel notch is over as it fires: shown a moment, one bar per firing.
            bars.add(TryBar(target, t).also { it.level = v; if (target in fired) it.end = t + FLASH_NS })
        }
        fired.clear()
        mark(t)
        if (on.isNotEmpty() || now.isNotEmpty()) changedAt = t
        now = on
        while (bars.size > MAX_BARS) bars.removeAt(0)
        while (fingers.size > MAX_BARS) fingers.removeAt(0)
        while (marks.size > MAX_BARS) marks.removeAt(0)
    }

    /** Notes each watched trigger as it starts. */
    private fun mark(t: Long) {
        for (m in watched) {
            val s = m.source
            val isOn = abs(engine.sourceValue(s)) >= ON
            if (!isOn) { sourcesOn.remove(s); continue }
            if (!sourcesOn.add(s)) continue
            val trigger = Triggers.of(s)
            val base = Triggers.base(s)
            val label = when {
                base is InputSource.Surface && base.input.label.startsWith("Swipe") ->
                    Triggers.label(base, trigger).takeIf { trigger != Trigger.HOLD }?.let { it + base.input.label.removePrefix("Swipe") } ?: base.input.label
                trigger != Trigger.HOLD -> trigger.label
                base is InputSource.TouchArea -> base.kind.label
                else -> continue
            }
            if (marks.none { it.at == t && it.label == label }) marks.add(TryMark(label, t))
        }
    }

    /** Watched outputs the PC's state doesn't show (a buzz, a ratchet, a sensitivity): on while their input or Toggle is. */
    private fun unseen(on: MutableMap<OutputTarget, Float>) {
        if (hidden.isEmpty()) return
        engine.togglesOn(hidden, toggles)
        for (m in hidden) {
            val v = toggles[m]?.let { if (it) 1f else 0f } ?: abs(engine.sourceValue(m.source))
            if (v >= ON || (m.target.let { it is OutputTarget.PadAxis } && v > 0f)) on[m.target] = v.coerceAtMost(1f)
        }
    }

    private val toggles = HashMap<Mapping, Boolean>()
    private val hidden = watched.filter { m -> !m.target.nothing && !inHidState(m.target) && !firesOnce(m.target) }

    companion object {
        /** Bars and marks kept, more than a full window shows. */
        const val MAX_BARS = 60

        /** How long the picture runs on after the last change. */
        const val TAIL_NS = 900_000_000L

        /** How long something that is over as it fires shows. */
        const val FLASH_NS = 160_000_000L

        /** A motion this long without a count has stopped. */
        const val MOTION_GAP_NS = 90_000_000L
        private const val ON = 0.5f
        private const val PHYSICAL_FINGER = -1L

        /** A key no device has: it switches the edited layer on at the start ([entry]). */
        private const val ENTRY_KEY = 0x7FFF

        /** The control's copy in the middle of its square. */
        private fun centred(c: TouchControl, size: Float) =
            c.copy(x = 0.5f, y = 0.5f, size = size, portrait = null, group = null, sizeSync = null, toggleSync = null, global = false)

        /**
         * A run of touch control [c] of [w] (with the edit in it) in the middle of a square [side] px, [sizePx]
         * wide; [c] null: the touchpad, the whole square. [watched]: its mappings as edited. It starts in layer [set].
         */
        fun touch(
            w: Workspace, defaults: Workspace, c: TouchControl?, watched: List<Mapping>, side: Float, sizePx: Float,
            pxPerDp: Float, slop: Float, set: Int = MappingSet.BASE, clock: () -> Long = System::nanoTime,
        ): TryRun {
            val trial = c?.let { centred(it, sizePx / side) }
            // A finger beside the button would move the cursor as the touchpad: only where the button takes its actions.
            val ms = if (c == null) w.mappings.filter { MappingProfiles.touchId(it.source) == null }
            else w.mappings.filter { MappingProfiles.touchId(it.source) == c.id || (c.inherit.isNotEmpty() && MappingProfiles.touchId(it.source) == null) }
            val alone = w.copy(
                touchControls = listOfNotNull(trial), mappings = ms, pads = listOf(AttachedPad("try", mappings = entry(w, set))), keyboard = emptyList(), mouse = emptyList(),
                phone = emptyList(), heldButtons = emptyList(),
            )
            val under = if (c == null || c.inherit.isNotEmpty()) defaults else defaults.copy(mappings = emptyList())
            return TryRun(alone, under, trial, watched, side, pxPerDp, slop, clock).also { it.enter(set) }
        }

        /** What switches layer [set] of [w] on at the start, the way the workspace's own actions do: over the others or instead of them. */
        private fun entry(w: Workspace, set: Int): List<Mapping> {
            if (set == MappingSet.BASE) return emptyList()
            val everything = w.mappings + w.pads.flatMap { it.mappings } + w.keyboard + w.mouse + w.phone
            val over = everything.any { m -> (m.target as? OutputTarget.Layer)?.let { it.set == set && it.override } == true }
            return listOf(Mapping(InputSource.Key(ENTRY_KEY), OutputTarget.Layer(set, override = over)))
        }

        /** A run of a physical control: [mappings] of its device, over [w]'s settings, starting in layer [set]. */
        fun physical(w: Workspace, mappings: List<Mapping>, watched: List<Mapping>, set: Int = MappingSet.BASE, clock: () -> Long = System::nanoTime): TryRun {
            val alone = w.copy(
                touchControls = emptyList(), mappings = emptyList(), pads = listOf(AttachedPad("try", mappings = mappings + entry(w, set))),
                keyboard = emptyList(), mouse = emptyList(), phone = emptyList(), heldButtons = emptyList(),
            )
            return TryRun(alone, WorkspaceDefaults.builtin, null, watched, 1f, 1f, 0f, clock).also { it.enter(set) }
        }

        /** [t] fires as an event, reported by the engine's callbacks or the wheel. */
        private fun firesOnce(t: OutputTarget): Boolean = when (t) {
            is OutputTarget.Wheel, OutputTarget.BlackScreen, OutputTarget.PreviousWorkspace, OutputTarget.NextWorkspace,
            OutputTarget.Fullscreen, is OutputTarget.SetOrientation, OutputTarget.ClearDisplays, is OutputTarget.Calibrate -> true
            else -> false
        }

        /** [t] shows in what the PC gets ([read]). */
        private fun inHidState(t: OutputTarget): Boolean = when (t) {
            is OutputTarget.Pad, is OutputTarget.PadAxis, is OutputTarget.Key, is OutputTarget.Mouse, is OutputTarget.MouseAxis,
            is OutputTarget.Wheel, OutputTarget.SwitchApps, OutputTarget.Zoom -> true
            else -> false
        }

        /** What [s] holds, as outputs by the names the editor gives them, with how far each is pushed. */
        fun read(s: HidState, out: MutableMap<OutputTarget, Float>) {
            val g = s.gamepad
            for (b in GamepadButton.entries) if (b.bit >= 0 && g.buttons and (1 shl b.bit) != 0) out[OutputTarget.Pad(b)] = 1f
            fun hat(b: GamepadButton, vararg at: Int) { if (g.hat in at) out[OutputTarget.Pad(b)] = 1f }
            hat(GamepadButton.DPAD_UP, Hat.UP, Hat.UP_LEFT, Hat.UP_RIGHT)
            hat(GamepadButton.DPAD_DOWN, Hat.DOWN, Hat.DOWN_LEFT, Hat.DOWN_RIGHT)
            hat(GamepadButton.DPAD_LEFT, Hat.LEFT, Hat.UP_LEFT, Hat.DOWN_LEFT)
            hat(GamepadButton.DPAD_RIGHT, Hat.RIGHT, Hat.UP_RIGHT, Hat.DOWN_RIGHT)
            fun axis(a: GamepadAxis, v: Int, max: Int) {
                if (v != 0) out[OutputTarget.PadAxis(a, if (v < 0) -1f else 1f)] = abs(v).toFloat() / max
            }
            axis(GamepadAxis.LX, g.lx, GamepadState.STICK_MAX); axis(GamepadAxis.LY, g.ly, GamepadState.STICK_MAX)
            axis(GamepadAxis.RX, g.rx, GamepadState.STICK_MAX); axis(GamepadAxis.RY, g.ry, GamepadState.STICK_MAX)
            axis(GamepadAxis.LT, g.lt, GamepadState.TRIGGER_MAX); axis(GamepadAxis.RT, g.rt, GamepadState.TRIGGER_MAX)
            for (u in HidUsage.LEFT_CTRL..HidUsage.RIGHT_GUI) if (s.keyboard.modifiers and HidUsage.modifierBit(u) != 0) out[OutputTarget.Key(u)] = 1f
            for (u in s.allKeys) out[OutputTarget.Key(u)] = 1f
            for (b in MouseButton.entries) if (s.mouse.buttons and (1 shl b.bit) != 0) out[OutputTarget.Mouse(b)] = 1f
            if (s.mouse.dx != 0) out[OutputTarget.MouseAxis(MouseMotion.MOVE_X)] = 1f
            if (s.mouse.dy != 0) out[OutputTarget.MouseAxis(MouseMotion.MOVE_Y)] = 1f
            val wheel = s.mouse.wheel
            if (wheel != 0) out[if (wheel % MouseState.WHEEL_UNIT == 0) OutputTarget.Wheel(if (wheel > 0) 1 else -1) else OutputTarget.MouseAxis(MouseMotion.WHEEL)] = 1f
            if (s.mouse.hwheel != 0) out[OutputTarget.MouseAxis(MouseMotion.HWHEEL)] = 1f
        }

        /** An output's name on the picture: as its chip says it, a stick by the way it is pushed. */
        fun name(t: OutputTarget): String = when {
            t is OutputTarget.PadAxis && !t.axis.isTrigger -> (if (t.axis == GamepadAxis.LX || t.axis == GamepadAxis.LY) "LS " else "RS ") +
                (if (t.axis == GamepadAxis.LX || t.axis == GamepadAxis.RX) (if (t.scale < 0) "←" else "→") else if (t.scale < 0) "↑" else "↓")
            else -> Describe.shortTarget(t).removePrefix("Key ")
        }
    }

    /** The pad's own displays of a finger: none here. */
    private object NoUi : PadTouchUi {
        override fun swipeDown(pointer: Long, control: TouchControl, x: Float, y: Float) = Unit
        override fun swipeMove(pointer: Long, x: Float, y: Float) = Unit
        override fun swipeUp(pointer: Long) = Unit
        override fun swipesClear() = Unit
        override fun stickHeld(id: String) = Unit
        override fun stickMoved(id: String, x: Float, y: Float) = Unit
        override fun stickReleased(id: String) = Unit
        override fun curveDown(pointer: Long, control: TouchControl, left: Float, top: Float, right: Float, bottom: Float, x: Float, y: Float, at: Long) = Unit
        override fun curveMove(pointer: Long, x: Float, y: Float) = Unit
        override fun curveUp(pointer: Long, at: Long, cancelled: Boolean) = Unit
        override fun curvesCancelAll() = Unit
        override fun padFingers(count: Int) = Unit
        override fun systemTookTouch() = Unit
        override fun zonesChanged() = Unit
        override fun cornerTapped(id: String) = Unit
    }
}

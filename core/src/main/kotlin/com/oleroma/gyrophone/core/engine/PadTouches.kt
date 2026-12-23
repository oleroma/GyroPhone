package com.oleroma.gyrophone.core.engine

import com.oleroma.gyrophone.core.model.InputSource
import com.oleroma.gyrophone.core.model.MappingProfiles
import com.oleroma.gyrophone.core.model.TouchAreaKind
import com.oleroma.gyrophone.core.model.TouchControl
import com.oleroma.gyrophone.core.model.TouchKind
import com.oleroma.gyrophone.core.model.Trigger
import com.oleroma.gyrophone.core.model.Workspace
import com.oleroma.gyrophone.core.model.contains
import com.oleroma.gyrophone.core.model.heightRatio
import com.oleroma.gyrophone.core.model.placeSize
import com.oleroma.gyrophone.core.model.placeX
import com.oleroma.gyrophone.core.model.placeY
import com.oleroma.gyrophone.core.model.hitOrder
import com.oleroma.gyrophone.core.model.touchedControls
import kotlin.math.hypot

/** The engine's touch side, as the pad's fingers drive it ([MappingEngine.touchTarget]). */
interface TouchTarget {
    fun touchpadDown(pointer: Long, x: Float, y: Float, eventNanos: Long)
    fun touchpadMove(pointer: Long, x: Float, y: Float, eventNanos: Long)
    fun touchpadUp(pointer: Long)
    fun touchpadCancel(pointer: Long)
    fun touchpadCancelAll()
    fun buttonDown(pointer: Long, id: String, x: Float, y: Float, eventNanos: Long)
    fun buttonMove(pointer: Long, x: Float, y: Float, eventNanos: Long)
    fun buttonUp(pointer: Long)
    fun buttonCancel(pointer: Long)
    fun setTouchStick(id: String, x: Float, y: Float)
    fun setTouchArea(id: String, kind: TouchAreaKind, held: Boolean)
    fun touchAreaCancel(id: String, kind: TouchAreaKind)
}

/** [MappingEngine] as the pad's fingers drive it. */
fun MappingEngine.touchTarget(): TouchTarget = object : TouchTarget {
    private val e = this@touchTarget
    override fun touchpadDown(pointer: Long, x: Float, y: Float, eventNanos: Long) = e.touchpadDown(pointer, x, y, eventNanos)
    override fun touchpadMove(pointer: Long, x: Float, y: Float, eventNanos: Long) = e.touchpadMove(pointer, x, y, eventNanos)
    override fun touchpadUp(pointer: Long) = e.touchpadUp(pointer)
    override fun touchpadCancel(pointer: Long) = e.touchpadCancel(pointer)
    override fun touchpadCancelAll() = e.touchpadCancel()
    override fun buttonDown(pointer: Long, id: String, x: Float, y: Float, eventNanos: Long) = e.buttonDown(pointer, id, x, y, eventNanos)
    override fun buttonMove(pointer: Long, x: Float, y: Float, eventNanos: Long) = e.buttonMove(pointer, x, y, eventNanos)
    override fun buttonUp(pointer: Long) = e.buttonUp(pointer)
    override fun buttonCancel(pointer: Long) = e.buttonCancel(pointer)
    override fun setTouchStick(id: String, x: Float, y: Float) = e.setTouchStick(id, x, y)
    override fun setTouchArea(id: String, kind: TouchAreaKind, held: Boolean) = e.setTouchArea(id, kind, held)
    override fun touchAreaCancel(id: String, kind: TouchAreaKind) = e.touchAreaCancel(id, kind)
}

/** What the pad shows of its fingers (swipe lines, sticks, curve frames, highlights): the screen's side of [PadTouches]. */
interface PadTouchUi {
    /** A finger landed on swipe button [control] at [x], [y]: its swipe line and Move rulers, where shown. */
    fun swipeDown(pointer: Long, control: TouchControl, x: Float, y: Float)
    fun swipeMove(pointer: Long, x: Float, y: Float)
    fun swipeUp(pointer: Long)
    fun swipesClear()

    /** Stick [id] is held by a finger (shown pressed). */
    fun stickHeld(id: String)

    /** Stick [id] is deflected to [x], [y] (unit circle). */
    fun stickMoved(id: String, x: Float, y: Float)

    /** Stick [id] was let go: back to centre, not held. */
    fun stickReleased(id: String)

    /** A finger landed on curve frame [control] (its box [left], [top], [right], [bottom]) at [x], [y]. */
    fun curveDown(pointer: Long, control: TouchControl, left: Float, top: Float, right: Float, bottom: Float, x: Float, y: Float, at: Long)
    fun curveMove(pointer: Long, x: Float, y: Float)
    fun curveUp(pointer: Long, at: Long, cancelled: Boolean)
    fun curvesCancelAll()

    /** The number of touchpad fingers changed outside a touch-down or lift (a zone took or gave one back). */
    fun padFingers(count: Int)

    /** The system took two or more touchpad fingers (a screenshot gesture). */
    fun systemTookTouch()

    /** A zone was entered or left: the highlights follow. */
    fun zonesChanged()

    /** Corner [id] was tapped on its own. */
    fun cornerTapped(id: String)
}

/**
 * Where each play-mode finger on the pad goes: the first control under it (a stick it holds, a button the
 * engine gets), the touchpad when it lands on nothing, a corner, or a curve frame; controls behind that share
 * touches; the zones it is in and whether it left its control (Outside); and the job an interrupting zone
 * stops and gives back. Plain numbers in, engine calls out, so it is tested without a screen.
 *
 * Sizes are pixels of the pad area [w] x [h]; [touchSlop] is the system's, for a corner tap that drifted.
 * [buttonFingers] is shared with the screen, which lets them go when the pad hides. [chordFired]: both corners
 * held fired the fullscreen chord, so no corner lift is a tap until every finger is up.
 */
class PadTouches(
    workspace: Workspace,
    private val corners: List<TouchControl>,
    private val w: Float,
    private val h: Float,
    private val touchSlop: Float,
    private val engine: TouchTarget,
    private val ui: PadTouchUi,
    private val buttonFingers: MutableSet<Long>,
    private val chordFired: () -> Boolean,
) {
    private val portrait = h > w
    private val unit = minOf(w, h)

    // Gyro displays are only drawn: they take no touches.
    private val controls = workspace.touchControls.filterNot { it.kind == TouchKind.DISPLAY }

    // On touch, Outside and Zone mappings (TouchArea sources).
    // Any trigger of one (Long press, Tap...) needs its on / off: kept by its plain source.
    private val areaMapped = workspace.mappings.mapNotNullTo(HashSet()) { (it.source as? InputSource.TouchArea)?.copy(on = Trigger.HOLD) }
    private val zoneControls = controls.filter { mapped(it.id, TouchAreaKind.ZONE) }

    // A button with only a Zone mapping holds nothing itself: a finger landing on it acts as if it landed on
    // what is under it (the touchpad or another control).
    private val zoneOnly = zoneControls.filter { c ->
        c.kind == TouchKind.BUTTON && workspace.mappings.all { m ->
            MappingProfiles.touchId(m.source) != c.id ||
                (m.source as? InputSource.TouchArea)?.let { it.id == c.id && it.kind == TouchAreaKind.ZONE } == true
        }
    }.mapTo(HashSet()) { it.id }

    // Front first, as touches see them (size, layer); see hitOrder.
    private val landControls = hitOrder(controls.filter { it.id !in zoneOnly }, portrait)

    /** Controls behind the front one that a finger also works (TouchControl.sharesTouches), each with an engine finger of its own. */
    private class Extra(val control: TouchControl, val pointer: Long)

    private val stickOwner = HashMap<Long, String>()
    private val stickCenterX = HashMap<String, Float>()
    private val stickCenterY = HashMap<String, Float>()
    private val padOwner = HashSet<Long>()
    private val cornerOwner = HashMap<Long, String>()

    // Fingers on a curve frame: its own, nothing else sees them.
    private val curveOwner = HashSet<Long>()
    private val extras = HashMap<Long, List<Extra>>()
    private val extraSticks = HashSet<String>()
    private val fingers = HashMap<Long, FingerAreas>()
    private val zoneCount = HashMap<String, Int>()
    private val outsideCount = HashMap<String, Int>()

    /** Fingers driving the touchpad. */
    val padFingerCount: Int get() = padOwner.size

    /** The corners a finger holds. */
    fun cornersHeld(): Set<String> = cornerOwner.values.toSet()

    private fun mapped(id: String, kind: TouchAreaKind) = InputSource.TouchArea(id, kind) in areaMapped

    private fun centerX(c: TouchControl) = c.placeX(portrait) * w
    private fun centerY(c: TouchControl) = c.placeY(portrait) * h
    private fun half(c: TouchControl) = c.placeSize(portrait) * unit / 2f
    private fun halfH(c: TouchControl) = half(c) * c.heightRatio
    private fun inside(c: TouchControl, x: Float, y: Float) = c.contains(x, y, w, h, inPortrait = portrait)

    /** The system took every finger (a three-finger screenshot gesture): all of them let go, none a tap. */
    fun systemCancel() {
        if (padOwner.isNotEmpty()) {
            if (padOwner.size >= 2) ui.systemTookTouch()
            padOwner.clear()
            engine.touchpadCancelAll()
        }
        for (p in buttonFingers) engine.buttonCancel(p)
        buttonFingers.clear()
        ui.swipesClear()
        cornerOwner.clear()
        curveOwner.clear()
        ui.curvesCancelAll()
    }

    /** Finger [pointer] landed at [x], [y] at [at] (event nanos). */
    fun down(pointer: Long, x: Float, y: Float, at: Long) {
        val corner = corners.lastOrNull { inside(it, x, y) }
        val touched = if (corner == null) touchedControls(landControls, x, y, w, h, portrait) else emptyList()
        val c = touched.firstOrNull()
        if (c != null && c.kind == TouchKind.CURVE) {
            // A curve frame keeps its fingers: no control behind it, no zones.
            curveOwner.add(pointer)
            val cx = centerX(c)
            val cy = centerY(c)
            ui.curveDown(pointer, c, cx - half(c), cy - halfH(c), cx + half(c), cy + halfH(c), x, y, at)
            return
        }
        if (touched.size > 1) landBehind(pointer, touched, x, y, at)
        val origin = when {
            // A corner belongs to the first finger on it until that finger lifts.
            corner != null -> {
                if (corner.id !in cornerOwner.values) cornerOwner[pointer] = corner.id
                null
            }
            // A finger that lands on empty background is a touchpad finger until it lifts
            // (with the touchpad off it moves nothing, but can still be a gyro ratchet).
            c == null -> {
                padOwner.add(pointer)
                engine.touchpadDown(pointer, x, y, at)
                null
            }
            c.kind == TouchKind.STICK -> if (stickFree(c.id)) c.also { grabStick(pointer, it, x, y) } else null
            // Every finger on a button goes to the engine (touchpad over buttons, sticky modifiers).
            c.kind == TouchKind.BUTTON -> c.also { pressButton(pointer, it, x, y, at) }
            else -> null
        }
        val f = FingerAreas(origin)
        fingers[pointer] = f
        track(pointer, f, x, y, at, landing = true)
    }

    /** The sharing controls behind the front one in [touched]: each with an engine finger of its own. */
    private fun landBehind(pointer: Long, touched: List<TouchControl>, x: Float, y: Float, at: Long) {
        val list = ArrayList<Extra>()
        for ((k, b) in touched.drop(1).withIndex()) {
            val sp = pointer + ((k + 1).toLong() shl 40)
            if (b.kind == TouchKind.BUTTON) {
                buttonFingers.add(sp)
                engine.buttonDown(sp, b.id, x, y, at)
                list.add(Extra(b, sp))
            } else if (b.kind == TouchKind.STICK && stickFree(b.id)) {
                extraSticks.add(b.id)
                holdStick(b, x, y)
                list.add(Extra(b, sp))
            }
        }
        if (list.isNotEmpty()) extras[pointer] = list
    }

    private fun stickFree(id: String) = id !in stickOwner.values && id !in extraSticks

    private fun pressButton(pointer: Long, c: TouchControl, x: Float, y: Float, at: Long) {
        buttonFingers.add(pointer)
        engine.buttonDown(pointer, c.id, x, y, at)
        if (c.swipes) ui.swipeDown(pointer, c, x, y)
    }

    /** Finger [pointer], already down, made [step] at [x], [y]. */
    fun change(pointer: Long, x: Float, y: Float, step: TouchStep, at: Long) {
        extras[pointer]?.let { list ->
            for (e in list) changeBehind(e, x, y, step, at)
            if (!step.down) extras.remove(pointer)
        }
        if (pointer in curveOwner) {
            when (step) {
                TouchStep.MOVED -> ui.curveMove(pointer, x, y)
                TouchStep.STILL -> {}
                TouchStep.LIFTED, TouchStep.PALM, TouchStep.TAKEN -> {
                    curveOwner.remove(pointer)
                    ui.curveUp(pointer, at, cancelled = step != TouchStep.LIFTED)
                }
            }
            return
        }
        when {
            pointer in padOwner -> changePad(pointer, x, y, step, at)
            pointer in buttonFingers -> changeButton(pointer, x, y, step, at)
            pointer in cornerOwner -> if (!step.down) liftCorner(pointer, x, y, tap = step == TouchStep.LIFTED)
            else -> changeStick(pointer, x, y, step)
        }
        when (step) {
            TouchStep.MOVED -> fingers[pointer]?.let { track(pointer, it, x, y, at, landing = false) }
            TouchStep.STILL -> {}
            TouchStep.LIFTED, TouchStep.PALM, TouchStep.TAKEN -> untrack(pointer, step)
        }
    }

    /** A control behind the front one moves with the finger, or lets go with it. */
    private fun changeBehind(e: Extra, x: Float, y: Float, step: TouchStep, at: Long) {
        if (e.control.kind == TouchKind.BUTTON) {
            if (e.pointer !in buttonFingers) return
            when (step) {
                TouchStep.MOVED -> engine.buttonMove(e.pointer, x, y, at)
                TouchStep.STILL -> {}
                TouchStep.LIFTED -> { buttonFingers.remove(e.pointer); engine.buttonUp(e.pointer) }
                TouchStep.PALM, TouchStep.TAKEN -> { buttonFingers.remove(e.pointer); engine.buttonCancel(e.pointer) }
            }
            return
        }
        when (step) {
            TouchStep.MOVED -> deflect(e.control, x, y)
            TouchStep.STILL -> {}
            TouchStep.LIFTED, TouchStep.PALM, TouchStep.TAKEN -> {
                extraSticks.remove(e.control.id)
                releaseStick(e.control.id, step)
            }
        }
    }

    private fun changePad(pointer: Long, x: Float, y: Float, step: TouchStep, at: Long) {
        when (step) {
            TouchStep.MOVED -> engine.touchpadMove(pointer, x, y, at)
            TouchStep.STILL -> {}
            TouchStep.LIFTED -> { padOwner.remove(pointer); engine.touchpadUp(pointer) }
            TouchStep.PALM, TouchStep.TAKEN -> { padOwner.remove(pointer); engine.touchpadCancel(pointer) }
        }
    }

    private fun changeButton(pointer: Long, x: Float, y: Float, step: TouchStep, at: Long) {
        when (step) {
            TouchStep.MOVED -> {
                engine.buttonMove(pointer, x, y, at)
                ui.swipeMove(pointer, x, y)
            }
            TouchStep.STILL -> {}
            TouchStep.LIFTED, TouchStep.PALM, TouchStep.TAKEN -> {
                buttonFingers.remove(pointer)
                ui.swipeUp(pointer)
                if (step == TouchStep.LIFTED) engine.buttonUp(pointer) else engine.buttonCancel(pointer)
            }
        }
    }

    /** A [tap]: pressed and released on the corner without the other corner (no chord), and no chord fired since. */
    private fun liftCorner(pointer: Long, x: Float, y: Float, tap: Boolean) {
        val id = cornerOwner.remove(pointer) ?: return
        if (tap && !chordFired() && cornerOwner.isEmpty() && onCorner(id, x, y)) ui.cornerTapped(id)
    }

    private fun changeStick(pointer: Long, x: Float, y: Float, step: TouchStep) {
        val stickId = stickOwner[pointer] ?: return
        when (step) {
            TouchStep.MOVED -> controls.firstOrNull { it.id == stickId }?.let { deflect(it, x, y) }
            TouchStep.STILL -> {}
            TouchStep.LIFTED, TouchStep.PALM, TouchStep.TAKEN -> dropStick(pointer, step)
        }
    }

    /** Still on corner [id]: its hit area plus the touch slop, so a slight drift still counts as a tap. */
    private fun onCorner(id: String, x: Float, y: Float): Boolean {
        val c = corners.firstOrNull { it.id == id } ?: return false
        return c.contains(x, y, w, h, slop = 1.15f + touchSlop / half(c), inPortrait = portrait)
    }

    /** Sends and shows the deflection of a finger at [x], [y] on stick [c] (clamped to the unit circle). */
    private fun deflect(c: TouchControl, x: Float, y: Float) {
        var dx = (x - stickCenterX.getValue(c.id)) / half(c)
        var dy = (y - stickCenterY.getValue(c.id)) / half(c)
        val len = hypot(dx, dy)
        if (len > 1f) {
            dx /= len
            dy /= len
        }
        engine.setTouchStick(c.id, dx, dy)
        ui.stickMoved(c.id, dx, dy)
    }

    /** Stick [c] is held from here: its centre kept, its On touch held, deflected at once (a still thumb sends no MOVE). */
    private fun holdStick(c: TouchControl, x: Float, y: Float) {
        stickCenterX[c.id] = centerX(c)
        stickCenterY[c.id] = centerY(c)
        ui.stickHeld(c.id)
        if (mapped(c.id, TouchAreaKind.HELD)) engine.setTouchArea(c.id, TouchAreaKind.HELD, true)
        deflect(c, x, y)
    }

    /** Finger [pointer] takes stick [c] at [x], [y]: its On touch is held until [dropStick]. */
    private fun grabStick(pointer: Long, c: TouchControl, x: Float, y: Float) {
        stickOwner[pointer] = c.id
        holdStick(c, x, y)
    }

    /** Finger [pointer] lets go of its stick by [step] (lifted, or cancelled by the system). */
    private fun dropStick(pointer: Long, step: TouchStep) {
        val id = stickOwner.remove(pointer) ?: return
        releaseStick(id, step)
    }

    private fun releaseStick(id: String, step: TouchStep) {
        engine.setTouchStick(id, 0f, 0f)
        ui.stickReleased(id)
        if (mapped(id, TouchAreaKind.HELD)) endArea(id, TouchAreaKind.HELD, step)
    }

    /** Area [id], [kind] is let go by [step]: only a lift taps or releases, not a touch the system cancelled. */
    private fun endArea(id: String, kind: TouchAreaKind, step: TouchStep) = when (step) {
        TouchStep.PALM, TouchStep.TAKEN -> engine.touchAreaCancel(id, kind)
        TouchStep.MOVED, TouchStep.STILL, TouchStep.LIFTED -> engine.setTouchArea(id, kind, false)
    }

    /** Counts fingers in a zone / outside their control; the area is held while there is one. A finger leaves by [step]. */
    private fun count(counts: HashMap<String, Int>, id: String, kind: TouchAreaKind, by: Int, step: TouchStep = TouchStep.MOVED) {
        val n = (counts[id] ?: 0) + by
        if (n <= 0) counts.remove(id) else counts[id] = n
        if (n == 1 && by > 0) engine.setTouchArea(id, kind, true)
        if (n <= 0) endArea(id, kind, step)
        // A finger sliding in or out changes no ownership, so the zone's highlight follows here.
        if (kind == TouchAreaKind.ZONE && (n <= 0 || (n == 1 && by > 0))) ui.zonesChanged()
    }

    /** Stops what finger [pointer] does (an interrupting zone). False if it does nothing to stop. */
    private fun stopJob(pointer: Long, f: FingerAreas): Boolean {
        f.stopped = when {
            pointer in padOwner -> {
                padOwner.remove(pointer)
                engine.touchpadCancel(pointer)
                // A zone takes or gives back the finger on a move, not a touch-down or lift.
                ui.padFingers(padOwner.size)
                FingerJob.PAD
            }

            pointer in buttonFingers -> {
                buttonFingers.remove(pointer)
                ui.swipeUp(pointer)
                engine.buttonCancel(pointer)
                FingerJob.BUTTON
            }

            pointer in stickOwner -> {
                dropStick(pointer, TouchStep.LIFTED)
                FingerJob.STICK
            }

            else -> return false
        }
        if (f.outside) {
            f.outside = false
            count(outsideCount, f.origin!!.id, TouchAreaKind.OUTSIDE, -1)
        }
        return true
    }

    /** Restarts the job a zone stopped, at [x], [y], as a new touch-down there. */
    private fun resumeJob(pointer: Long, f: FingerAreas, x: Float, y: Float, at: Long) {
        val origin = f.origin
        when (f.stopped) {
            FingerJob.PAD -> {
                padOwner.add(pointer)
                engine.touchpadDown(pointer, x, y, at)
                ui.padFingers(padOwner.size)
            }

            FingerJob.BUTTON -> if (origin != null) pressButton(pointer, origin, x, y, at)
            // Another finger took the stick meanwhile: this one stays stopped.
            FingerJob.STICK -> if (origin == null || !stickFree(origin.id)) return else grabStick(pointer, origin, x, y)
            FingerJob.NONE -> return
        }
        f.stopped = FingerJob.NONE
    }

    /**
     * Finger [pointer] is at [x], [y]: updates its zones, the Outside of the control it took, and
     * interrupting zones. At touch-down ([landing]) a zone stops only a cursor finger, so a
     * button or stick under a zone still works.
     */
    private fun track(pointer: Long, f: FingerAreas, x: Float, y: Float, at: Long, landing: Boolean) {
        var interrupt = false
        var resume = true
        for (z in zoneControls) {
            if (inside(z, x, y)) {
                if (f.zones.add(z.id)) count(zoneCount, z.id, TouchAreaKind.ZONE, 1)
                if (z.zoneInterrupt && z.id != f.origin?.id) {
                    interrupt = true
                    resume = resume && z.zoneResume
                }
            } else if (f.zones.remove(z.id)) {
                count(zoneCount, z.id, TouchAreaKind.ZONE, -1)
            }
        }
        when {
            !interrupt -> if (f.stopped != FingerJob.NONE && f.resume) resumeJob(pointer, f, x, y, at)
            f.stopped != FingerJob.NONE -> f.resume = f.resume && resume
            (!landing || pointer in padOwner) && stopJob(pointer, f) -> f.resume = resume
        }
        trackOutside(f, x, y)
    }

    /** The Outside of the control the finger took: held while it is off that control. */
    private fun trackOutside(f: FingerAreas, x: Float, y: Float) {
        val o = f.origin ?: return
        if (f.stopped != FingerJob.NONE || !mapped(o.id, TouchAreaKind.OUTSIDE)) return
        val out = !inside(o, x, y)
        if (out == f.outside) return
        f.outside = out
        count(outsideCount, o.id, TouchAreaKind.OUTSIDE, if (out) 1 else -1)
    }

    /** Finger [pointer] ended by [step]: it leaves its zones and its control's outside. */
    private fun untrack(pointer: Long, step: TouchStep) {
        val f = fingers.remove(pointer) ?: return
        for (z in f.zones) count(zoneCount, z, TouchAreaKind.ZONE, -1, step)
        if (f.outside) count(outsideCount, f.origin!!.id, TouchAreaKind.OUTSIDE, -1, step)
    }

    /** What a finger was doing before an interrupting zone stopped it. */
    private enum class FingerJob { NONE, PAD, BUTTON, STICK }

    /**
     * A finger's place relative to the controls' areas: the zones it is in, the control it took on touch-down
     * ([origin], for Outside) and whether it is outside it, and a job an interrupting zone stopped ([stopped]),
     * resumed on leaving when [resume].
     */
    private class FingerAreas(val origin: TouchControl?) {
        val zones = HashSet<String>()
        var outside = false
        var stopped = FingerJob.NONE
        var resume = false
    }

}

/** What a finger already down did in one touch event ([PadTouches.change]). */
enum class TouchStep {
    /** Still down, and moved since the last event. */
    MOVED,

    /** Still down where it was. */
    STILL,

    /** Lifted: a tap where it lands on a tap target. */
    LIFTED,

    /** Lifted, but Android judged it unintended (a palm): no tap. */
    PALM,

    /** The system took every finger (a three-finger screenshot gesture): no tap. */
    TAKEN,
    ;

    /** The finger is still on the screen. */
    val down get() = this == MOVED || this == STILL

    companion object {
        /** The step of a finger [pressed] (and [moved]) or lifted, the lift a [palm] or [taken] by the system. */
        fun of(pressed: Boolean, moved: Boolean, palm: Boolean, taken: Boolean) = when {
            pressed -> if (moved) MOVED else STILL
            taken -> TAKEN
            palm -> PALM
            else -> LIFTED
        }
    }
}

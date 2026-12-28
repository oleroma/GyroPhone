package com.oleroma.gyrophone.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Checkbox
import androidx.compose.ui.Alignment
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.oleroma.gyrophone.core.engine.GyroMouse
import com.oleroma.gyrophone.core.model.layered
import com.oleroma.gyrophone.core.model.SliderOverrides
import com.oleroma.gyrophone.core.model.SensLink
import com.oleroma.gyrophone.core.model.AxisGlide
import com.oleroma.gyrophone.core.model.BindableInput
import com.oleroma.gyrophone.core.model.ButtonGyro
import com.oleroma.gyrophone.core.model.GyroMode
import com.oleroma.gyrophone.core.model.GyroSpace
import com.oleroma.gyrophone.core.model.How
import com.oleroma.gyrophone.core.model.MapOptions
import com.oleroma.gyrophone.core.model.ButtonHow
import com.oleroma.gyrophone.core.model.GyroCurve
import com.oleroma.gyrophone.core.model.GyroSettings
import com.oleroma.gyrophone.core.model.TouchpadSettings
import com.oleroma.gyrophone.core.model.MappingSet
import com.oleroma.gyrophone.core.model.Bindings
import com.oleroma.gyrophone.core.model.ButtonGesture
import com.oleroma.gyrophone.core.model.DevicePreset
import com.oleroma.gyrophone.core.model.PhysicalSticks
import com.oleroma.gyrophone.core.model.StickCurve
import com.oleroma.gyrophone.core.model.StickTuning
import com.oleroma.gyrophone.core.model.TriggerTuning
import com.oleroma.gyrophone.core.model.InputSource
import com.oleroma.gyrophone.core.model.MotionAxis
import com.oleroma.gyrophone.core.model.MoveSlot
import com.oleroma.gyrophone.core.model.StickAxis
import com.oleroma.gyrophone.core.model.AxisHalf
import com.oleroma.gyrophone.core.model.Direction
import com.oleroma.gyrophone.core.model.SurfaceInput
import com.oleroma.gyrophone.core.model.TouchAreaKind
import com.oleroma.gyrophone.core.model.Trigger
import com.oleroma.gyrophone.core.model.TouchControl
import com.oleroma.gyrophone.core.model.TouchKind
import com.oleroma.gyrophone.core.model.heldSwipe
import com.oleroma.gyrophone.core.model.holdDirection
import com.oleroma.gyrophone.core.model.quickSlot
import com.oleroma.gyrophone.core.model.swipeDirection
import com.oleroma.gyrophone.runtime.GamepadRuntime
import com.oleroma.gyrophone.core.model.Workspace
import com.oleroma.gyrophone.core.model.WorkspaceDefaults
import com.oleroma.gyrophone.core.model.FingerAxis
import com.oleroma.gyrophone.core.model.FingerAxisSettings
import com.oleroma.gyrophone.core.model.fingerOf
import com.oleroma.gyrophone.core.model.withFinger
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlin.math.roundToInt

/**
 * What the mapping editor's ⚙ and Settings open for a control: [action] gives an action's own
 * settings (its ⚙, before its name), or null when it has none; [shared] the settings its actions
 * share (the top bar's Settings), null = none, so Settings opens the control's settings instead.
 */
internal class MappingSettings(
    val action: (BindableInput) -> (@Composable () -> Unit)?,
    val shared: (@Composable () -> Unit)?,
    /** Fixed above [shared] on its page (it doesn't scroll): the workspace's rename, duplicate, delete. */
    val sharedTop: (@Composable () -> Unit)? = null,
    /** A touch control's shared settings as categories, for its one settings page; [itemsHeader] goes above them (its Reset all). */
    val items: List<SectionItem> = emptyList(),
    val itemsHeader: (@Composable () -> Unit)? = null,
    /** A gyro axis card's Sensitivity line; null = none (any other card). */
    val sens: (BindableInput) -> SensRow? = { null },
    /** A stick direction card's outer zone settings, opened by its separator; null = none. */
    val outer: (BindableInput) -> (@Composable () -> Unit)? = { null },
)

/**
 * A gyro axis card's Sensitivity line: the sensitivity the axis follows at this level ([link], its
 * own chip), else the one it follows from the level above ([inherited], a faded chip).
 */
internal class SensRow(
    val link: SensLink?,
    val inherited: SensLink?,
    /** What a link comes to now, for showing. */
    val show: (SensLink) -> String,
    /** Sets the link; null = follow the level above again. */
    val set: (SensLink?) -> Unit,
)

/** Gyro [axis]'s Sensitivity line at [level] (the workspace, a layer or the Defaults). */
private fun gyroSensRow(level: WorkspaceLevel, axis: MotionAxis): SensRow {
    val g = level.ws.gyro
    fun k(prop: String) = WorkspaceDefaults.gyroKey(axis.name.lowercase() + prop)
    val l = g.ownLink(axis)
    val own = level.isOwn(k("Link")) || level.isOwn(k("Scale"))
    val named: (Int) -> Float? = { n -> SliderOverrides.named(level.ws.sliders, false, n) }
    return SensRow(l.takeIf { own }, l.takeIf { !own }, { x -> gyroShow(g)(g.withLink(axis, x).sensitivityOf(axis, named)) }) { x ->
        if (x == null) {
            level.reset(k("Link"))
            level.reset(k("Scale"))
        } else level.edit { it.copy(gyro = it.gyro.withLink(axis, x)) }
    }
}

/** A button's gyro [axis] Sensitivity line while held. */
private fun buttonSensRow(g: ButtonGyroLevel, axis: MotionAxis): SensRow {
    val own = g.own.ownLink(axis)
    // Not its own: what it follows while held, from Base (in a layer), else the workspace's or
    // layer's link (unless the button's own value or own Gyro sensitivity hides it).
    val faded = if (own != null) null else g.inUse.ownLink(axis)
        ?: g.parent.ownLink(axis).takeIf { g.inUse.own(axis) == null && g.inUse.sensitivity == null }
    return SensRow(own, faded, { x -> gyroShow(g.parent)(g.inUse.withLink(axis, x).sensitivityOf(axis, g.parent, g.named)) }) { x ->
        g.edit { if (x == null) it.with(axis, null) else it.withLink(axis, x) }
    }
}

/** [content] as a composable value (a branch of a `when` gives it no expected type to infer that from). */
private fun ui(content: @Composable () -> Unit): @Composable () -> Unit = content

/**
 * Which gesture timing an action has: the one Tap time, shared by taps (a longer press is no
 * tap), long presses and double taps (the longest gap between the taps).
 */
private enum class Timing { LONG_PRESS }

private fun timingOf(input: BindableInput): Timing? = when (val s = input.sources.firstOrNull()) {
    is InputSource.TouchTap, is InputSource.TouchLongPress -> Timing.LONG_PRESS
    is InputSource.TouchDoubleTap -> Timing.LONG_PRESS
    // Area and Outside: the button's own times.
    is InputSource.TouchArea -> when (s.on) {
        Trigger.TAP, Trigger.LONG_PRESS, Trigger.DOUBLE_TAP -> Timing.LONG_PRESS
        else -> null
    }
    // A swipe's Long hold and Double swipe: the surface's long press and double tap times.
    is InputSource.Surface -> when {
        s.on == Trigger.LONG_PRESS || s.on == Trigger.DOUBLE_TAP -> Timing.LONG_PRESS
        s.input == SurfaceInput.TAP || s.input == SurfaceInput.LONG_PRESS || s.input == SurfaceInput.DOUBLE_TAP -> Timing.LONG_PRESS
        else -> null
    }
    else -> null
}

/** [input] is a swipe direction's Long hold or Double swipe (its timing settings are named for swipes). */
private fun isSwipeTiming(input: BindableInput): Boolean {
    val s = input.sources.firstOrNull() as? InputSource.Surface ?: return false
    return s.on != Trigger.HOLD && (s.input.quickSlot >= 0 || s.input.heldSwipe)
}

/** The long press time's name and hint for [input] ([swipe]: a Long hold); [whose]: whose time it is. */
private fun longLabel(@Suppress("UNUSED_PARAMETER") swipe: Boolean) = "Tap time"

private fun longHint(swipe: Boolean, whose: String) =
    if (swipe) "A held direction held longer is a Long hold; two quick swipes this close are a Double swipe. It is $whose Tap time."
    else "$LONG_HINT It is $whose."

/**
 * The ⚙ of a Swipe or Swipe hold [input] of a surface at [level] ([zones]: as mapped), or of a
 * Move X / Y ([touchpad]: the workspace's), else null.
 */
private fun directionGear(level: SurfaceLevel, key: String, input: BindableInput, zones: IntArray, touchpad: Boolean = false): (@Composable () -> Unit)? {
    val src = input.sources.firstOrNull() as? InputSource.Surface ?: return null
    // A Long hold or Double swipe: its timing instead ([timingOf]).
    if (src.on != Trigger.HOLD) return null
    val s = src.input
    if (s == SurfaceInput.MOTION_X || s == SurfaceInput.MOTION_Y) {
        val m = MoveSlot.of(src.fingers, s == SurfaceInput.MOTION_X)
        return ui { MoveGearSettings(level, key, m, touchpad) }
    }
    // The Swipe card's lines: Any the shared settings, each arrow its own held and quick swipe ones.
    if (s == SurfaceInput.HOLD_ANY) return ui { AnySwipeSettings(level, key, zones) }
    s.swipeDirection?.let { d -> return ui { DirectionSettings(level, key, d, hold = false, zones) } }
    s.holdDirection?.let { d -> return ui { ArrowSettings(level, key, d, zones) } }
    return null
}

/** How a gyro sensitivity of [g]'s workspace reads: as RWS when the game's turn is known, else counts per degree. */
internal fun gyroShow(g: GyroSettings): (Float) -> String = { s ->
    g.rwsOf(s)?.let { "%.2f RWS".format(it) } ?: "%.1f".format(s).removeSuffix(".0").removeSuffix(",0")
}

private const val LONG_HINT = "A shorter press is a tap, a longer one a long press, and a second touch this soon after a lift a double tap."

/**
 * A button's gyro sensitivities in mapping set [set] of [ws] ([TouchControl.gyro]): the ones it
 * uses there (its own in [set] over its Base ones) and the workspace's gyro below them.
 */
private class ButtonGyroLevel(
    ws: Workspace,
    val set: Int,
    all: List<ButtonGyro>,
    val edit: ((ButtonGyro) -> ButtonGyro) -> Unit,
) {
    private val sets = if (set == MappingSet.BASE) listOf(MappingSet.BASE) else listOf(MappingSet.BASE, set)
    private val layered = WorkspaceDefaults.layered(ws, MappingSet.BASE, sets.drop(1))
    val parent: GyroSettings = layered.gyro
    val touchpad: TouchpadSettings = layered.touchpad
    val inUse: ButtonGyro = sets.fold(ButtonGyro()) { r, s -> all.firstOrNull { it.set == s }?.let { r.under(it) } ?: r }
    val own: ButtonGyro = all.firstOrNull { it.set == set } ?: ButtonGyro(set)
    val where = if (set == MappingSet.BASE) "" else " in this layer"
    val sliders = ws.sliders

    /** The workspace's named Gyro sens as its sliders keep them (null: the shared Sensitivity). */
    val named: (Int) -> Float? = { n -> SliderOverrides.named(sliders, false, n) }

    /** [parent] with the workspace's slider overrides over it: what a gyro sensitivity this button doesn't set is now. */
    val inEffect: GyroSettings = if (sliders.isEmpty()) parent else SliderOverrides.overGyro(parent, sliders)

    companion object {
        fun of(control: TouchControl, ws: Workspace, set: Int, update: ((TouchControl) -> TouchControl) -> Unit) =
            ButtonGyroLevel(ws, set, control.gyro) { change -> update { it.withGyro(set, change) } }
    }
}

/**
 * The button's gyro while it is held: Sensitivity and Acceleration (every gyro axis's unless the
 * axis has its own). Its Gyro tab.
 */
@Composable
private fun ButtonGyroSensitivity(g: ButtonGyroLevel, key: String) {
    Hint("While this is held.")
    GyroSensSlider(
        key + "gyro" + g.set, "Gyro sensitivity", g.inUse.sensitivity ?: g.parent.sensitivity, g.parent,
        overridden = g.own.sensitivity != null,
        onReset = { g.edit { it.copy(sensitivity = null) } },
        hint = "While this is held (the last pressed of several), the gyro turns at this sensitivity${g.where}, whatever this button maps: " +
            "a lower one aims finer. Yaw, pitch and roll follow it unless their ⚙ sets their own. Unset, the workspace's.",
    ) { v -> g.edit { it.copy(sensitivity = v) } }
    AccelCurveSetting(
        key + "gyroAccel" + g.set, "Gyro acceleration", g.inUse.accel ?: g.parent.accel ?: GyroCurve.OFF,
        g.inUse.sensitivity ?: g.inEffect.sensitivity, g.parent,
        overridden = g.own.accel != null,
        onReset = { g.edit { it.copy(accel = null) } },
        slider = g.inUse.sensitivity == null && g.inEffect.sensitivity != g.parent.sensitivity,
        hint = "While this is held${g.where}: Off aims without acceleration (for example while aiming down sights). " +
            "Unset, the workspace's. $ACCEL_HINT",
    ) { c -> g.edit { it.copy(accel = c) } }
}

/** The touchpad cursor's sensitivity and acceleration while the button is held. Its Touchpad tab. */
@Composable
private fun ButtonTouchpadSpeed(g: ButtonGyroLevel, key: String) {
    Hint("While this is held.")
    val touchHint = "While this is held${g.where}, the touchpad cursor moves at this speed, for every finger count. Unset, the workspace's."
    val touchOwn = g.own.touchSensitivity != null || g.own.touchLinkOf != null
    val touchReset = { g.edit { it.withTouch(null) } }
    val namedTouch: (Int) -> Float? = { n -> SliderOverrides.named(g.sliders, true, n) }
    LinkedSens(
        key + "touchLink" + g.set, "Touchpad sensitivity", g.inUse.touchLinkOf, touchLinkChoices(), touch = true,
        valueOf = { l -> g.inUse.withTouchLink(l).touchSensOver(g.touchpad, namedTouch) ?: g.touchpad.sensitivity },
        show = { "%.1f".format(it) },
        overridden = touchOwn, onReset = touchReset, hint = touchHint,
        onLink = { l ->
            val now = g.inUse.touchSensOver(g.touchpad, namedTouch) ?: g.touchpad.sensitivity
            g.edit { if (l == null) it.withTouch(now) else it.withTouchLink(l) }
        },
    ) {
        OverrideSlider(
            key + "touchSens" + g.set, "Touchpad sensitivity %.1f", g.inUse.touchSensitivity ?: g.touchpad.sensitivity,
            0f..MAX_SURFACE_SENS, 0.1f,
            overridden = touchOwn, onReset = touchReset, hint = touchHint,
        ) { v -> g.edit { it.withTouch(v) } }
    }
    OverrideSlider(
        key + "touchAcc" + g.set, "Touchpad acceleration %.1f", g.inUse.touchAcceleration ?: g.touchpad.acceleration,
        0f..2f, 0.1f,
        overridden = g.own.touchAcceleration != null,
        onReset = { g.edit { it.copy(touchAcceleration = null) } },
        hint = "While this is held${g.where}: the touchpad cursor's extra speed for fast swipes (0 = none). Unset, the workspace's.",
    ) { v -> g.edit { it.copy(touchAcceleration = v) } }
}

/** The ⚙ of gyro [axis] of a button: its ratchet mode and sensitivity while held, its own or else the workspace's. */
private fun buttonGyroGear(g: ButtonGyroLevel, key: String, axis: MotionAxis): @Composable () -> Unit = ui {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        RatchetModeRow(
            axis, g.inUse.ownMode(axis) ?: g.parent.ownMode(axis) ?: g.parent.mode, g.own.ownMode(axis) != null,
            onReset = { g.edit { it.withMode(axis, null) } },
            hint = "While this is held${g.where}. Unset, the workspace's.",
        ) { m -> g.edit { it.withMode(axis, m) } }
        GyroSpaceRow(
            axis, g.inUse.ownSpace(axis) ?: g.parent.spaceOf(axis), g.own.ownSpace(axis) != null,
            onReset = { g.edit { it.withSpace(axis, null) } },
            hint = "While this is held${g.where}. Unset, the workspace's.",
        ) { sp -> g.edit { it.withSpace(axis, sp) } }
        val hint = "While this is held: how fast ${axis.label.lowercase()} turns${g.where}. Unset, it follows this button's " +
            "Gyro sensitivity (in Settings), else the workspace's."
        val own = g.own.own(axis) != null || g.own.ownLink(axis) != null
        val reset = { g.edit { it.with(axis, null) } }
        LinkedSens(
            key + "gyroLink" + g.set + axis.name, "${axis.label} sensitivity", g.inUse.ownLink(axis), gyroLinkChoices(axis),
            touch = false,
            valueOf = { l -> g.inUse.withLink(axis, l).sensitivityOf(axis, g.parent, g.named) }, show = gyroShow(g.parent),
            overridden = own, onReset = reset, hint = hint,
            onLink = { l ->
                val now = g.inUse.sensitivityOf(axis, g.parent, g.named)
                g.edit { if (l == null) it.with(axis, now) else it.withLink(axis, l) }
            },
        ) {
            GyroSensSlider(
                key + "gyro" + g.set + axis.name, "${axis.label} sensitivity", g.inUse.sensitivityOf(axis, g.parent, g.named), g.parent,
                overridden = own, onReset = reset, hint = hint,
            ) { v -> g.edit { it.with(axis, v) } }
        }
        AccelCurveSetting(
            key + "gyroAccel" + g.set + axis.name, "${axis.label} acceleration", g.inUse.accelOf(axis, g.parent),
            g.inUse.sensitivityOf(axis, g.inEffect), g.parent,
            overridden = g.own.ownAccel(axis) != null,
            slider = g.inUse.sensitivityOf(axis, g.inEffect) != g.inUse.sensitivityOf(axis, g.parent),
            onReset = { g.edit { it.withAccel(axis, null) } },
            hint = "While this is held${g.where}. Unset, it follows this button's Gyro acceleration (in Settings), else the workspace's.",
            perAxis = true,
            axis = axis,
        ) { c -> g.edit { it.withAccel(axis, c) } }
        val eff = g.inUse.over(g.parent)
        AxisGlideSettings(
            key + "gyro" + g.set, axis, eff, g.own.ownGlide(axis),
            unset = "While this is held${g.where}. Unset, the workspace's.",
        ) { a -> g.edit { it.withGlide(axis, a) } }
    }
}

/**
 * Gyro [axis]'s inertia, glide curve and glide time in effect ([eff]), each highlighted with a ↺
 * where [own] sets it; [onSet] changes [own]. [unset]: what an unset one follows.
 */
@Composable
private fun AxisGlideSettings(key: String, axis: MotionAxis, eff: GyroSettings, own: AxisGlide, unset: String, onSet: (AxisGlide) -> Unit) {
    val name = axis.label
    val on = eff.inertiaOf(axis)
    OverrideSwitch(
        "$name inertia",
        (if (on) "When a ratchet turns $name off, its mouse and scrolling motion glides on and slows down." else "$name stops as soon as a ratchet turns it off.") +
            " $unset",
        on, own.inertia != null, { onSet(own.copy(inertia = null)) },
    ) { v -> onSet(own.copy(inertia = v)) }
    if (on) {
        InertiaCurveRow(eff.curveOf(axis), own.curve != null, { onSet(own.copy(curve = null)) }) { c -> onSet(own.copy(curve = c)) }
        OverrideSlider(
            key + "glide" + axis.name, "$name glide %.0f ms", eff.glideMsOf(axis), GyroMouse.MIN_GLIDE_MS..GyroMouse.MAX_GLIDE_MS, 5f,
            own.glideMs != null, { onSet(own.copy(glideMs = null)) }, hint = GLIDE_HINT,
        ) { v -> onSet(own.copy(glideMs = v)) }
    }
}

/**
 * The ⚙ and Settings of touch control [control] of [ws]: its long press and double tap timings
 * (over the workspace's), its area's options, its gyro sensitivities in mapping set [set], a
 * touchpad button's direction settings and shared settings (over the workspace defaults), or a
 * stick's. [update] changes the control.
 */
internal fun touchControlSettings(
    runtime: GamepadRuntime,
    control: TouchControl,
    ws: Workspace,
    set: Int,
    update: ((TouchControl) -> TouchControl) -> Unit,
): MappingSettings {
    val key = ws.id + control.id
    val surface = if (control.swipes) buttonSurfaceLevel(control, ws.touchpad, update) else null
    val zones = Bindings.holdZoneCounts(ws.mappings, control.id)
    val gyro = if (control.kind == TouchKind.BUTTON) ButtonGyroLevel.of(control, ws, set, update) else null
    // The settings its actions share, as categories: its gyro, a touchpad button's surface, a stick's own.
    val heldCategories = gyro?.let { g ->
        listOf(
            category(runtime, "buttonHow", "Press", "How its chips press: Held, Once, Toggle or Repeat", prefKey = "button.How") {
                ButtonHowRow(control.how, control.repeat) { h, n -> update { it.copy(how = h, repeat = n) } }
                if (control.how == How.TOGGLE) ButtonToggleRows(control, key, update)
            },
            category(runtime, "buttonGyro", "Gyro", "Gyro sensitivity and acceleration while held", prefKey = "button.Gyro") {
                ButtonGyroSensitivity(g, key)
            },
            category(runtime, "buttonTouchpad", "Touchpad", "Touchpad cursor speed while held", prefKey = "button.Touchpad") {
                ButtonTouchpadSpeed(g, key)
            },
            category(runtime, "buttonSlide", "Wheel and dial", "Hold and slide to a slot, or turn step by step", prefKey = "button.Slide") {
                WheelDialSettings(control, key, update)
            },
        )
    }
    // Its own haptic feel and edge, over the workspace's: for its haptic chips and Buzz cards.
    val hapticCategory = if (control.kind == TouchKind.BUTTON || control.kind == TouchKind.STICK) listOf(
        category(runtime, "buttonHaptics", "Haptics", "How its buzzes feel and when they play", prefKey = "button.Haptics") {
            ButtonHaptics(runtime, control, ws, update)
        },
    ) else emptyList()
    val items = heldCategories.orEmpty() + hapticCategory + when {
        surface != null -> listOf(surfaceCategory(runtime, "Swipes", surface, key, zones, touchpad = false))
        control.kind == TouchKind.STICK -> listOf(
            category(runtime, "stick", "Stick", "Deadzone and directions", defaultOpen = true) { StickSettings(control, ws.gyro.gameCountsPer360 > 0f) { c -> update { c } } },
        )
        else -> emptyList()
    }
    val header: (@Composable () -> Unit)? = surface?.let { sl ->
        ui { NotSearching { ResetAllButton(sl.parentName, sl.anyOwn) { sl.resetAll() } } }
    }
    return MappingSettings(
        action = { input ->
            val src = input.sources.firstOrNull()
            when {
                gyro != null && src is InputSource.Gyro -> buttonGyroGear(gyro, key, src.axis)

                surface != null && directionGear(surface, key, input, zones) != null -> directionGear(surface, key, input, zones)

                timingOf(input) == Timing.LONG_PRESS -> ui {
                    MsOverride(
                        key + "long", longLabel(isSwipeTiming(input)), control.longPress(ws),
                        Workspace.MIN_LONG_PRESS_MS..Workspace.MAX_LONG_PRESS_MS,
                        overridden = control.longPressMs != null,
                        onReset = { update { it.copy(longPressMs = null) } },
                        hint = if (isSwipeTiming(input)) longHint(true, "this button's") else LONG_HINT,
                        picture = { TapTimeline(it) },
                    ) { ms -> update { it.copy(longPressMs = ms) } }
                }

                src is InputSource.TouchArea && src.kind == TouchAreaKind.ZONE -> ui { AreaOptions(control, update) }

                src is InputSource.Finger -> fingerGear(key, control.fingerOf(src.axis)) { s ->
                    update { it.copy(fingers = it.fingers.withFinger(s)) }
                }

                src is InputSource.WheelSlot -> ui {
                    SlotSettings(control, src.slot, slotMaps(control, src.slot, layered(ws.mappings, set, emptyList())), update)
                }

                else -> null
            }
        },
        shared = if (items.isEmpty()) null else ui {
            header?.invoke()
            ReorderableSections(runtime, "control", items)
        },
        items = items,
        itemsHeader = header,
        sens = { input -> (input.sources.firstOrNull() as? InputSource.Gyro)?.let { s -> gyro?.let { buttonSensRow(it, s.axis) } } },
        outer = { input ->
            if (control.kind == TouchKind.STICK && Bindings.stickOuter(input) != null) ui { TouchStickOuterSettings(control, key, update) } else null
        },
    )
}

/** A button's or stick's own haptic Feel and Ticks play, each over the workspace's until reset. */
@Composable
private fun ButtonHaptics(runtime: GamepadRuntime, control: TouchControl, ws: Workspace, update: ((TouchControl) -> TouchControl) -> Unit) {
    val feel = control.haptics ?: ws.haptics
    OverrideRow(
        "Feel", control.haptics != null, { update { it.copy(haptics = null) } },
        hint = "How this control's haptic chips and Buzz cards feel. Unset, it follows the workspace's Haptics feel. " +
            "They only play while a PC is connected.",
    ) {
        HapticFeelEditor(
            feel,
            held = false,
            onChange = { f -> update { it.copy(haptics = f) } },
            onTry = { runtime.previewHaptic(feel, false) },
        )
    }
    OverrideRow(
        "Ticks play", control.hapticEdge != null, { update { it.copy(hapticEdge = null) } },
        hint = "When its ticks and Buzz cards play: as a chip presses, lets go, or both. Unset, it follows the workspace (" +
            ws.hapticEdge.label + ").",
    ) {
        HapticEdgeChips(control.hapticEdge ?: ws.hapticEdge, onSelect = { e -> if (e != null) update { it.copy(hapticEdge = e) } })
    }
}

/** A touch stick's outer zone: how far it is pushed for its directions' chips after the separator. */
@Composable
private fun TouchStickOuterSettings(control: TouchControl, key: String, update: ((TouchControl) -> TouchControl) -> Unit) {
    val d = TouchControl.DEFAULT_OUTER_RING
    OverrideSlider(
        key + "ring", "Outer ring %.0f%%", control.outerRing * 100, TouchControl.MIN_OUTER_RING * 100..100f, 1f, control.outerRing != d,
        { update { it.copy(outerRing = d) } },
        OUTER_HINT + " Counted past the deadzone. The whole stick: every direction's outer zone uses it.",
    ) { v -> update { it.copy(outerRing = v / 100) } }
}

internal const val FLICK_HINT =
    "Push the stick out and the camera turns at once to face that way (up is straight ahead, down behind); " +
        "turn the stick round while it stays out and the camera turns with it. Let go and nothing moves, so the gyro keeps the fine aim. " +
        "Its own mappings do nothing while it is on."

private const val OUTER_HINT =
    "Chips after a direction's separator fire while that direction is pressed and the stick is pushed past this, " +
        "on top of the ones before it: W before it and Shift after it sprints."

/**
 * The ⚙ and Settings of the workspace touchpad: its settings are the workspace's own
 * ([level]), so Settings shows those, and an action's ⚙ edits them (gesture times, a direction's
 * own settings), each over the defaults.
 */
internal fun touchpadSettings(runtime: GamepadRuntime, level: WorkspaceLevel): MappingSettings {
    val ws = level.ws
    val key = level.key + "touchpad"
    val surface = workspaceSurfaceLevel(level)
    val zones = Bindings.holdZoneCounts(ws.mappings, "")
    return MappingSettings(
        action = { input ->
            when (val src = input.sources.firstOrNull()) {
                is InputSource.Gyro -> gyroGear(level, key, src.axis)
                is InputSource.Tilt -> tiltGear(level, key, src.axis == StickAxis.X)
                is InputSource.Shake -> shakeGear(level, key)
                is InputSource.Finger -> fingerGear(key, ws.padFingers.fingerOf(src.axis), level.isOwn(WorkspaceDefaults.PAD_FINGERS)) { s ->
                    level.edit { it.copy(padFingers = it.padFingers.withFinger(s)) }
                }
                else -> null
            } ?: directionGear(surface, key, input, zones, touchpad = true) ?: when (timingOf(input)) {
                Timing.LONG_PRESS -> ui {
                    MsOverride(
                        key + "long", longLabel(isSwipeTiming(input)), ws.longPressMs,
                        Workspace.MIN_LONG_PRESS_MS..Workspace.MAX_LONG_PRESS_MS,
                        overridden = level.isOwn(WorkspaceDefaults.LONG_PRESS),
                        onReset = { level.reset(WorkspaceDefaults.LONG_PRESS) },
                        children = level.kids(WorkspaceDefaults.LONG_PRESS),
                        hint = longHint(isSwipeTiming(input), "the workspace's: every button and key without a time of its own uses it"),
                        picture = { TapTimeline(it) },
                    ) { ms -> level.edit { it.copy(longPressMs = ms) } }
                }

                null -> null
            }
        },
        shared = { WorkspaceSettings(runtime, level, key) },
        sens = { input -> (input.sources.firstOrNull() as? InputSource.Gyro)?.takeIf { it.id.isEmpty() }?.let { gyroSensRow(level, it.axis) } },
    )
}

/**
 * The ⚙ of gyro [axis] at [level]: its sensitivity, its own or the level's shared Sensitivity
 * (↺ follows that again).
 */
private fun gyroGear(level: WorkspaceLevel, key: String, axis: MotionAxis): @Composable () -> Unit = ui {
    val g = level.ws.gyro
    // The sensitivity in effect, a slider's kept value included: what the acceleration graph shows it at.
    val sliderG = if (level.ws.sliders.isEmpty()) g else SliderOverrides.overGyro(g, level.ws.sliders)
    // level.ws has the parent's values filled in, so what this level sets comes from its own keys.
    fun k(prop: String) = WorkspaceDefaults.gyroKey(axis.name.lowercase() + prop)
    val ownGlide = g.ownGlide(axis).let { a ->
        AxisGlide(
            a.inertia.takeIf { level.isOwn(k("Inertia")) },
            a.glideMs.takeIf { level.isOwn(k("GlideMs")) },
            a.curve.takeIf { level.isOwn(k("Curve")) },
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        RatchetModeRow(
            axis, g.ownMode(axis) ?: g.mode, level.isOwn(k("Mode")),
            onReset = { level.reset(k("Mode")) },
            children = level.kids(k("Mode")),
            hint = "Unset, it follows the gyro mode in Settings." + if (g.mode == GyroMode.SENSOR_OFF) " Gyro is off there now." else "",
        ) { m -> level.edit { it.copy(gyro = it.gyro.withMode(axis, m)) } }
        GyroSpaceRow(
            axis, g.spaceOf(axis), level.isOwn(k("Space")),
            onReset = { level.reset(k("Space")) },
            children = level.kids(k("Space")),
            hint = "Unset, it follows the Gyro space in Settings (${g.gyroSpace.label}).",
        ) { sp -> level.edit { it.copy(gyro = it.gyro.withSpace(axis, sp)) } }
        val sensHint = "How fast ${axis.label.lowercase()} turns; scrolling and sticks go faster or slower with it too. " +
            "Unset, it follows the shared Sensitivity (${gyroShow(g)(g.sensitivity)}) in Settings."
        val sensOwn = level.isOwn(k("Sensitivity")) || level.isOwn(k("Scale")) || level.isOwn(k("Link"))
        val resetSens = { level.reset(k("Link")); level.reset(k("Scale")); level.reset(k("Sensitivity")) }
        val named: (Int) -> Float? = { n -> SliderOverrides.named(level.ws.sliders, false, n) }
        LinkedSens(
            key + "link" + axis.name, "${axis.label} sensitivity", g.ownLink(axis), gyroLinkChoices(axis), touch = false,
            valueOf = { l -> g.withLink(axis, l).sensitivityOf(axis, named) }, show = gyroShow(g),
            overridden = sensOwn, onReset = resetSens, hint = sensHint,
            onLink = { l ->
                val now = g.sensitivityOf(axis, named)
                level.edit { it.copy(gyro = if (l == null) it.gyro.withSensitivity(axis, now) else it.gyro.withLink(axis, l)) }
            },
        ) {
            GyroSensSlider(
                key + "sens" + axis.name, "${axis.label} sensitivity", g.sensitivityOf(axis, named), g,
                overridden = sensOwn, onReset = resetSens, hint = sensHint,
                children = level.kids(k("Sensitivity"), k("Scale"), k("Link")),
            ) { v -> level.edit { it.copy(gyro = it.gyro.withSensitivity(axis, v)) } }
        }
        AccelCurveSetting(
            key + "accel" + axis.name, "${axis.label} acceleration", g.accelOf(axis), sliderG.sensitivityOf(axis), g,
            overridden = level.isOwn(k("Accel")),
            slider = sliderG.sensitivityOf(axis) != g.sensitivityOf(axis),
            onReset = { level.reset(k("Accel")) },
            children = level.kids(k("Accel")),
            hint = "Unset, it follows the shared Acceleration in Settings. $ACCEL_HINT",
            perAxis = true,
            axis = axis,
        ) { c -> level.edit { it.copy(gyro = it.gyro.withAccel(axis, c)) } }
        AxisGlideSettings(
            key, axis, g, ownGlide, unset = "Unset, it follows the shared Inertia in Settings.",
        ) { a ->
            when {
                a.inertia == null && ownGlide.inertia != null -> level.reset(k("Inertia"))
                a.curve == null && ownGlide.curve != null -> level.reset(k("Curve"))
                a.glideMs == null && ownGlide.glideMs != null -> level.reset(k("GlideMs"))
                // Only the field set changes; the ones this level doesn't set keep the parent's.
                else -> level.edit { it.copy(gyro = it.gyro.withGlide(axis, it.gyro.ownGlide(axis).under(a))) }
            }
        }
    }
}

/** The ⚙ of sideways ([x]) or forward and back tilt at [level]: its range and deadzone (and sideways, the compass lying flat), its own or the shared ones. */
private fun tiltGear(level: WorkspaceLevel, key: String, x: Boolean): @Composable () -> Unit = ui {
    val g = level.ws.gyro
    val what = if (x) "Sideways tilt" else "Forward and back tilt"
    val rangeKey = WorkspaceDefaults.gyroKey(if (x) "tiltXRangeDeg" else "tiltYRangeDeg")
    val dzKey = WorkspaceDefaults.gyroKey(if (x) "tiltXDeadzoneDeg" else "tiltYDeadzoneDeg")
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OverrideSlider(
            key + "tiltRange" + x, "$what: full at %.0f°", g.tiltRangeOf(x),
            GyroSettings.MIN_TILT_RANGE_DEG..GyroSettings.MAX_TILT_RANGE_DEG, 1f,
            overridden = level.isOwn(rangeKey),
            onReset = { level.reset(rangeKey) },
            children = level.kids(rangeKey),
            hint = "How far it leans for a full push. Unset, the shared Tilt range in Settings (%.0f°).".format(g.tiltRangeDeg),
        ) { v -> level.edit { it.copy(gyro = if (x) it.gyro.copy(tiltXRangeDeg = v) else it.gyro.copy(tiltYRangeDeg = v)) } }
        val dz = g.tiltDeadzoneOf(x)
        OverrideSlider(
            key + "tiltDz" + x, if (dz < 0.5f) "$what deadzone: off" else "$what deadzone %.0f°", dz,
            0f..GyroSettings.MAX_TILT_DEADZONE_DEG, 1f,
            overridden = level.isOwn(dzKey),
            onReset = { level.reset(dzKey) },
            children = level.kids(dzKey),
            hint = "Leaning less than this counts as level. Unset, the shared Tilt deadzone in Settings.",
        ) { v -> level.edit { it.copy(gyro = if (x) it.gyro.copy(tiltXDeadzoneDeg = v) else it.gyro.copy(tiltYDeadzoneDeg = v)) } }
        if (x) {
            val ck = WorkspaceDefaults.gyroKey("tiltCompass")
            OverrideSwitch(
                "Use compass when flat", "Lying flat, sideways tilt (a steering wheel) has no gravity to say where straight is. On, the compass holds straight where the phone went flat; off, the gyro alone carries it, drifting very slowly (Set orientation makes the way it points straight). Laptops, speakers, metal and magnetic cases can bend the compass, so straight may wander.",
                g.tiltCompass, overridden = level.isOwn(ck), onReset = { level.reset(ck) }, children = level.kids(ck),
            ) { v -> level.edit { it.copy(gyro = it.gyro.copy(tiltCompass = v)) } }
        }
    }
}

/** The ⚙ of Shake at [level]: how hard a shake must be (the level's, over its parent's). */
private fun shakeGear(level: WorkspaceLevel, key: String): @Composable () -> Unit = ui {
    val k = WorkspaceDefaults.gyroKey("shakeStrength")
    OverrideSlider(
        key + "shake", "Shake at %.0f m/s²", level.ws.gyro.shakeStrength,
        GyroSettings.MIN_SHAKE_STRENGTH..GyroSettings.MAX_SHAKE_STRENGTH, 1f,
        overridden = level.isOwn(k), onReset = { level.reset(k) }, children = level.kids(k),
        hint = "How hard a jolt counts as a shake: higher needs a harder shake.",
    ) { v -> level.edit { it.copy(gyro = it.gyro.copy(shakeStrength = v)) } }
}

/** Whether a ratchet disables or enables gyro [axis] ([mode]), with ↺ ([onReset]) when [overridden]. */
@Composable
private fun RatchetModeRow(
    axis: MotionAxis,
    mode: GyroMode,
    overridden: Boolean,
    onReset: () -> Unit,
    hint: String,
    children: ChildInfo? = null,
    onSet: (GyroMode) -> Unit,
) {
    OverrideRow("${axis.label}: a ratchet", overridden, onReset, hint, children = children) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (m in listOf(GyroMode.ALWAYS, GyroMode.OFF)) {
                FilterChip(selected = mode == m, onClick = { onSet(m) }, label = { Text(if (m == GyroMode.ALWAYS) "Disables it" else "Enables it") })
            }
        }
    }
}

/**
 * Gyro [axis]'s space for its mappings ([GyroSpace]): Local, World, and for yaw Player. [space]: the
 * one in effect (Player off yaw shows as Local: it changes nothing there).
 */
@Composable
private fun GyroSpaceRow(
    axis: MotionAxis,
    space: GyroSpace,
    overridden: Boolean,
    onReset: () -> Unit,
    hint: String,
    children: ChildInfo? = null,
    onSet: (GyroSpace) -> Unit,
) {
    val choices = GyroSpace.choicesFor(axis)
    val shown = if (space in choices) space else GyroSpace.LOCAL
    val what = when (shown) {
        GyroSpace.LOCAL -> "Local: ${axis.label.lowercase()} about the phone's own axis."
        GyroSpace.WORLD -> "World: ${axis.label.lowercase()} measured against gravity, however the phone is held."
        GyroSpace.PLAYER -> "Player: yaw blends the phone's yaw and roll by how it leans, so turning stays level when you tilt or lie down."
    }
    OverrideRow("${axis.label}: space", overridden, onReset, "$what $hint", children = children) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (sp in choices) FilterChip(selected = shown == sp, onClick = { onSet(sp) }, label = { Text(sp.label) })
        }
    }
}

/**
 * The ⚙ of a physical control's actions in [preset]: a key's long press and double tap timings,
 * its own over the workspace [ws]'s. [update] changes the preset.
 */
internal fun physicalSettings(
    runtime: GamepadRuntime,
    preset: DevicePreset,
    ws: Workspace,
    held: PhysicalHeld?,
    set: Int,
    update: ((DevicePreset) -> DevicePreset) -> Unit,
): MappingSettings {
    val level = held?.let { h ->
        ButtonGyroLevel(ws, set, preset.held(h.id)?.gyro.orEmpty()) { change -> update { p -> p.withHeld(h.id, h.sources, set, change) } }
    }
    val key = preset.id + ":" + held?.id
    val keyCode = held?.sources?.firstNotNullOfOrNull { ButtonHow.keyOf(it) }
    val howItem = keyCode?.let { k ->
        category(runtime, "heldHow", "Press", "How its chips press: Held, Once, Toggle or Repeat", prefKey = "physical.How") {
            val t = preset.timing(k)
            ButtonHowRow(t?.how, t?.repeat ?: 2) { h, n -> update { p -> p.withTiming(k) { it.copy(how = h, repeat = n) } } }
        }
    }
    val items = listOfNotNull(howItem) + if (level == null) emptyList() else listOf(
        category(runtime, "heldGyro", "Gyro", "Gyro sensitivity and acceleration while held", prefKey = "physical.Held", defaultOpen = true) {
            ButtonGyroSensitivity(level, key)
        },
        category(runtime, "heldTouchpad", "Touchpad", "Touchpad cursor speed while held", prefKey = "physical.HeldTouchpad") {
            ButtonTouchpadSpeed(level, key)
        },
    )
    return physicalActionSettings(runtime, preset, ws, update).let { a ->
        MappingSettings(
            // A gyro axis of its Motion tab: its ratchet, sensitivity (or factor), acceleration and glide while held.
            action = { input ->
                val src = input.sources.firstOrNull()
                if (level != null && src is InputSource.Gyro) buttonGyroGear(level, key, src.axis) else a.action(input)
            },
            shared = if (items.isEmpty()) null else ui { ReorderableSections(runtime, "physical", items) },
            items = items,
            sens = { input -> (input.sources.firstOrNull() as? InputSource.Gyro)?.let { s -> level?.let { buttonSensRow(it, s.axis) } } },
            outer = a.outer,
        )
    }
}

/**
 * A button's How ([TouchControl.how], [KeyTiming.how]): what its chips do when they don't set their
 * own. [onSet] gets the new How (null = Held) and Repeat count.
 */
@Composable
private fun ButtonHowRow(how: How?, repeat: Int, onSet: (How?, Int) -> Unit) {
    val shown = how ?: How.HELD
    OverrideRow(
        "How", how != null && how != How.HELD, { onSet(null, 2) },
        "Every chip of this button that doesn't set its own How follows this one (a chip's own How shows ↺ to follow again). " +
            "Toggle also keeps this button's own gyro cards and gyro settings on from one touch to the next. " +
            "Chips that move something (a stick, the mouse, a sensitivity) stay Held, except Toggle on Position and Move.",
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (h in How.entries) FilterChip(
                selected = shown == h, onClick = { onSet(h.takeUnless { it == How.HELD }, repeat) }, label = { Text(h.label) },
            )
        }
        if (shown == How.REPEAT) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (n in MapOptions.MIN_REPEAT..MapOptions.MAX_REPEAT) FilterChip(
                selected = repeat == n, onClick = { onSet(How.REPEAT, n) }, label = { Text("×$n") },
            )
        }
    }
}

/**
 * A Toggle button's Initial state (On / Off, what it is when the workspace opens and goes back
 * to) and "Also ends on" (what turns it back besides a touch).
 */
@Composable
private fun ButtonToggleRows(control: TouchControl, key: String, update: ((TouchControl) -> TouchControl) -> Unit) {
    OverrideRow(
        "Initial state", control.initialOn, { update { it.copy(initialOn = false) } },
        "On or Off when the workspace opens. Each touch turns it to the other state; an ending below turns it back to this one. " +
            "While it is On, its chips on its press press and its gyro cards and gyro settings are on.",
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = !control.initialOn, onClick = { update { it.copy(initialOn = false) } }, label = { Text("Off") })
            FilterChip(selected = control.initialOn, onClick = { update { it.copy(initialOn = true) } }, label = { Text("On") })
        }
    }
    val any = control.endsOnLetGo || control.endsOnNextInput || control.endsOnSame || control.endsAfterMs > 0
    OverrideRow(
        "Also ends on", any,
        { update { it.copy(endsOnLetGo = false, endsOnNextInput = false, endsOnSame = false, endsAfterMs = 0) } },
        "Besides a touch, what turns the button back to its Initial state. Chips that follow its Toggle go back with it.",
    ) {
        @Composable
        fun check(label: String, on: Boolean, set: (TouchControl, Boolean) -> TouchControl) =
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = on, onCheckedChange = { v -> update { set(it, v) } })
                Text(label, style = MaterialTheme.typography.bodyMedium)
            }
        check("\"Let go\" mapping (any button mapped to (Let go))", control.endsOnLetGo) { c, v -> c.copy(endsOnLetGo = v) }
        check("Next input (another key or button pressed and let go)", control.endsOnNextInput) { c, v -> c.copy(endsOnNextInput = v) }
        check("Same keystroke (one of its keys pressed by another mapping)", control.endsOnSame) { c, v -> c.copy(endsOnSame = v) }
        var timer by remember(key, control.endsAfterMs) { mutableStateOf(control.endsAfterMs / 1000f) }
        SliderHeader("Timer", if (timer <= 0f) "off" else "%.1f s".format(timer))
        Slider(
            value = timer,
            onValueChange = { timer = (it * 10f).roundToInt() / 10f },
            valueRange = 0f..MapOptions.MAX_TOGGLE_MS / 1000f,
            onValueChangeFinished = { update { it.copy(endsAfterMs = (timer * 1000f).roundToInt()) } },
            typedTitle = "Timer (s)",
        )
    }
}

/** A physical key or button that can have settings while held: its preset id ("CONTROLLER:lt") and the inputs that press it. */
internal class PhysicalHeld(val id: String, val sources: List<InputSource>)

private fun physicalActionSettings(
    runtime: GamepadRuntime,
    preset: DevicePreset,
    ws: Workspace,
    update: ((DevicePreset) -> DevicePreset) -> Unit,
) = MappingSettings(
    action = { input ->
        val axis = input.sources.firstOrNull() as? InputSource.Axis
        val stickId = axis?.let { a -> PhysicalSticks.sticks.entries.firstOrNull { a.axis == it.value.first || a.axis == it.value.second }?.key }
        val triggerId = axis?.let { a -> PhysicalSticks.triggers.entries.firstOrNull { a.axis == it.value.first || a.axis == it.value.second }?.key }
        val src = input.sources.firstOrNull() as? InputSource.KeyGesture
        val own = src?.let { preset.timing(it.keyCode) }
        val key = preset.id + ":" + src?.keyCode
        when {
            stickId != null -> {
                // The card's own direction, bright in the picture (a whole axis: none).
                val x = axis?.axis == PhysicalSticks.sticks.getValue(stickId).first
                val only = when (axis?.half) {
                    null -> null
                    AxisHalf.FULL -> null
                    AxisHalf.POSITIVE -> if (x) Direction.RIGHT else Direction.DOWN
                    AxisHalf.NEGATIVE -> if (x) Direction.LEFT else Direction.UP
                }
                ui { StickTuningSettings(runtime, preset, stickId, only, update) }
            }
            triggerId != null -> ui { TriggerTuningSettings(runtime, preset, triggerId, update) }
            else -> when (src?.gesture) {
                ButtonGesture.TAP, ButtonGesture.LONG_PRESS, ButtonGesture.DOUBLE_TAP -> ui {
                    MsOverride(
                        key + "long", "Tap time", own?.longPressMs ?: ws.longPressMs,
                        Workspace.MIN_LONG_PRESS_MS..Workspace.MAX_LONG_PRESS_MS,
                        overridden = own?.longPressMs != null,
                        onReset = { update { p -> p.withTiming(src.keyCode) { it.copy(longPressMs = null) } } },
                        hint = "$LONG_HINT Kept in the preset. Without a time of its own it uses the workspace's.",
                        picture = { TapTimeline(it) },
                    ) { ms -> update { p -> p.withTiming(src.keyCode) { it.copy(longPressMs = ms) } } }
                }

                else -> null
            }
        }
    },
    shared = null,
    outer = { input ->
        val axis = input.sources.firstOrNull() as? InputSource.Axis
        val stickId = axis?.takeIf { Bindings.stickOuter(input) != null }
            ?.let { a -> PhysicalSticks.sticks.entries.firstOrNull { a.axis == it.value.first || a.axis == it.value.second }?.key }
        if (axis == null || stickId == null) null else {
            val x = axis.axis == PhysicalSticks.sticks.getValue(stickId).first
            val only = when (axis.half) {
                AxisHalf.POSITIVE -> if (x) Direction.RIGHT else Direction.DOWN
                else -> if (x) Direction.LEFT else Direction.UP
            }
            ui { StickOuterSettings(runtime, preset, stickId, only, update) }
        }
    },
)

/**
 * A physical stick's outer zone in [preset] (stick [id]): the picture, [only] (the direction whose
 * separator opened it) bright, and its Outer ring.
 */
@Composable
private fun StickOuterSettings(
    runtime: GamepadRuntime,
    preset: DevicePreset,
    id: String,
    only: Direction,
    update: ((DevicePreset) -> DevicePreset) -> Unit,
) {
    val t = preset.stick(id)
    val d = StickTuning()
    val key = preset.id + ":" + id + ":"
    var live by remember(key) { mutableStateOf<StickTuning?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        NotSearching { StickPiePicture(live ?: t, runtime.stickWatch, right = id == "rs", only) }
        OverrideSlider(
            key + "ring", "Outer ring %.0f%%", t.outerRing * 100, 30f..100f, 1f, t.outerRing != d.outerRing,
            { update { p -> p.withStick(id, p.stick(id).copy(outerRing = d.outerRing)) } },
            "$OUTER_HINT The whole stick: every direction's outer zone uses it, kept in the preset.",
            onLive = { v -> live = v?.let { t.copy(outerRing = it / 100) } },
        ) { v -> update { p -> p.withStick(id, p.stick(id).copy(outerRing = v / 100)) } }
    }
}

/**
 * A physical stick's tuning in [preset] (stick [id]): its picture ([StickPiePicture], [only]: the
 * direction whose card opened it), deadzones, curve, sensitivity, Outer ring and direction pies.
 */
@Composable
private fun StickTuningSettings(
    runtime: GamepadRuntime,
    preset: DevicePreset,
    id: String,
    only: Direction?,
    update: ((DevicePreset) -> DevicePreset) -> Unit,
) {
    val t = preset.stick(id)
    val d = StickTuning()
    fun set(f: (StickTuning) -> StickTuning) = update { p -> p.withStick(id, f(p.stick(id))) }
    val key = preset.id + ":" + id + ":"
    // What a slider being dragged would set, shown in the picture before it is let go.
    var live by remember(key) { mutableStateOf<StickTuning?>(null) }
    fun liveOf(f: (StickTuning, Float) -> StickTuning): (Float?) -> Unit = { v -> live = v?.let { f(t, it) } }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            "The whole stick's feel, kept in the preset. Every mapping of this stick follows it.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        NotSearching { StickPiePicture(live ?: t, runtime.stickWatch, right = id == "rs", only) }
        OverrideSwitch(
            "Flick stick", FLICK_HINT + " Uses the full turn of the game set in the workspace's Gyro settings; without it the stick does nothing.",
            t.flick, t.flick != d.flick, { set { it.copy(flick = d.flick) } },
        ) { on -> set { it.copy(flick = on) } }
        OverrideSlider(
            key + "inner", "Inner deadzone %.0f%%", t.inner * 100, 0f..40f, 1f, t.inner != d.inner,
            { set { it.copy(inner = d.inner) } },
            "Nothing happens until the stick is pushed this far, the same in every direction.",
            onLive = liveOf { s, v -> s.copy(inner = v / 100) },
        ) { v -> set { it.copy(inner = v / 100) } }
        OverrideSlider(
            key + "outer", "Outer deadzone %.0f%%", t.outer * 100, 60f..100f, 1f, t.outer != d.outer,
            { set { it.copy(outer = d.outer) } },
            "From this far on the stick counts as pushed all the way.",
            onLive = liveOf { s, v -> s.copy(outer = (v / 100).coerceAtLeast(s.inner + 0.05f)) },
        ) { v -> set { it.copy(outer = (v / 100).coerceAtLeast(t.inner + 0.05f)) } }
        OverrideRow(
            "Curve", t.curve != d.curve, { set { it.copy(curve = d.curve) } },
            "Soft: finer aim near the centre. Aggressive: quicker off the centre.",
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (c in StickCurve.entries) {
                    FilterChip(selected = t.curve == c, onClick = { set { it.copy(curve = c) } }, label = { Text(c.label) })
                }
            }
        }
        OverrideSlider(
            key + "sens", "Sensitivity %.0f%%", t.sensitivity * 100, 25f..200f, 5f, t.sensitivity != d.sensitivity,
            { set { it.copy(sensitivity = d.sensitivity) } },
            "Above 100% the stick reaches full output before it is pushed all the way.",
        ) { v -> set { it.copy(sensitivity = v / 100) } }
        OverrideSlider(
            key + "ring", "Outer ring %.0f%%", t.outerRing * 100, 30f..100f, 1f, t.outerRing != d.outerRing,
            { set { it.copy(outerRing = d.outerRing) } },
            "Chips after a direction's separator fire while the stick is pushed past this, for example Shift to sprint.",
            onLive = liveOf { s, v -> s.copy(outerRing = v / 100) },
        ) { v -> set { it.copy(outerRing = v / 100) } }
        OverrideSlider(
            key + "pieX", "Left and right pies %.0f°", t.pieX, StickTuning.MIN_PIE..StickTuning.MAX_PIE, 5f, t.pieX != d.pieX,
            { set { it.copy(pieX = d.pieX) } },
            "How wide Left and Right are. Wider than 90° overlaps Up and Down, so a diagonal presses both.",
            onLive = liveOf { s, v -> s.copy(pieX = v) },
        ) { v -> set { it.copy(pieX = v) } }
        OverrideSlider(
            key + "pieY", "Up and down pies %.0f°", t.pieY, StickTuning.MIN_PIE..StickTuning.MAX_PIE, 5f, t.pieY != d.pieY,
            { set { it.copy(pieY = d.pieY) } },
            "How wide Up and Down are.",
            onLive = liveOf { s, v -> s.copy(pieY = v) },
        ) { v -> set { it.copy(pieY = v) } }
    }
}

/** A physical trigger's tuning in [preset] (trigger [id]): where Press and Full pull fire. */
@Composable
private fun TriggerTuningSettings(runtime: GamepadRuntime, preset: DevicePreset, id: String, update: ((DevicePreset) -> DevicePreset) -> Unit) {
    val t = preset.trigger(id)
    val d = TriggerTuning()
    fun set(f: (TriggerTuning) -> TriggerTuning) = update { p -> p.withTrigger(id, f(p.trigger(id))) }
    // Press stays at or below Full pull: setting one past the other moves the other along.
    fun pressAt(s: TriggerTuning, v: Float) = s.copy(press = v, full = s.full.coerceIn(v.coerceAtLeast(0.5f), 1f))
    fun fullAt(s: TriggerTuning, v: Float) = s.copy(full = v, press = s.press.coerceAtMost(v))
    fun press(v: Float) = set { pressAt(it, v) }
    fun full(v: Float) = set { fullAt(it, v) }
    val key = preset.id + ":" + id + ":"
    // What a slider being dragged would set, shown in the bar before it is let go.
    var live by remember(key) { mutableStateOf<TriggerTuning?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        NotSearching { TriggerBar(live ?: t) { runtime.triggerPull(id) } }
        OverrideSlider(
            key + "press", "Press at %.0f%%", t.press * 100, 1f..100f, 1f, t.press != d.press,
            { press(d.press) },
            "The Press card fires once the trigger is pulled this far.",
            onLive = { v -> live = v?.let { pressAt(t, it / 100) } },
        ) { v -> press(v / 100) }
        OverrideSlider(
            key + "full", "Full pull at %.0f%%", t.full * 100, 50f..100f, 1f, t.full != d.full,
            { full(d.full) },
            "The Full pull card fires from here, on top of Press.",
            onLive = { v -> live = v?.let { fullAt(t, it / 100) } },
        ) { v -> full(v / 100) }
    }
}

/** An area's options: whether it interrupts what a finger sliding in was doing, and resumes it. */
@Composable
private fun AreaOptions(control: TouchControl, update: ((TouchControl) -> TouchControl) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OverrideSwitch(
            "Inside interrupts",
            "A finger that slides inside stops what it was doing (cursor, stick, " +
                    "another button). One landing inside but on no other control moves no cursor.",
            control.zoneInterrupt, overridden = false, onReset = null,
        ) { v -> update { it.copy(zoneInterrupt = v) } }
        if (control.zoneInterrupt) {
            OverrideSwitch(
                "Resume on exit",
                "Leaving, the finger goes back to what it was doing. Off: it does " +
                        "nothing more until it lifts.",
                control.zoneResume, overridden = false, onReset = null,
            ) { v -> update { it.copy(zoneResume = v) } }
        }
        Text(
            "Inside acts while any finger is inside the control, wherever it touched down.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * The ⚙ of a finger position input ([InputSource.Finger]): Live or Locked, and its deadzones
 * ([FingerAxisSettings]) as one slider with two handles. [own]: set at this level ([s] differs
 * from the defaults, for a button).
 */
private fun fingerGear(key: String, s: FingerAxisSettings, own: Boolean = !s.none, onSet: (FingerAxisSettings) -> Unit): @Composable () -> Unit = ui {
    FingerAxisOptions(key, s, own, onSet)
}

@Composable
private fun FingerAxisOptions(key: String, s: FingerAxisSettings, own: Boolean, onSet: (FingerAxisSettings) -> Unit) {
    val along = when (s.axis) {
        FingerAxis.X -> "from the left edge (0 %) to the right edge (100 %)"
        FingerAxis.Y -> "from the bottom edge (0 %) to the top edge (100 %)"
        FingerAxis.DISTANCE -> "from the centre (0 %) to the rim (100 %)"
        FingerAxis.ANGLE -> "around from the top (0 %), clockwise, back to the top (100 %)"
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OverrideRow(
            "Value", s.locked, if (s.locked) ({ onSet(s.copy(locked = false)) }) else null,
            hint = if (s.locked) "Locked: the value is where the finger landed, until it lifts; sliding changes nothing."
            else "Live: the value follows the finger as it slides.",
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !s.locked, onClick = { onSet(s.copy(locked = false)) }, label = { Text("Live") })
                FilterChip(selected = s.locked, onClick = { onSet(s.copy(locked = true)) }, label = { Text("Locked") })
            }
        }
        var a by remember(key, s.axis, s.start) { mutableStateOf(s.start) }
        var b by remember(key, s.axis, s.end) { mutableStateOf(s.end) }
        val deadzoned = s.start != 0f || s.end != 1f
        OverrideRow(
            "Deadzones %.0f %% – %.0f %%".format(a * 100, b * 100), own && deadzoned,
            if (deadzoned) ({ onSet(s.copy(start = 0f, end = 1f)) }) else null,
            hint = "0 before the first handle, full past the second, measured $along. Tap near a handle to type its value.",
        ) {
            TwoHandleSlider(
                a * 100f, b * 100f, 0f..100f, 1f,
                onChange = { x, y -> a = x / 100f; b = y / 100f },
                onDone = { x, y ->
                    // The handles in order: the start is the lower one.
                    val lo = minOf(x, y) / 100f
                    val hi = maxOf(x, y) / 100f
                    a = lo; b = hi
                    onSet(s.copy(start = lo, end = hi))
                },
                fromTitle = "Start (%)", toTitle = "End (%)",
            )
        }
        // The value (up) by where the finger is (across), as the handles and Snap shape it.
        var liveSnap by remember(key, s.axis, s.snap) { mutableStateOf(s.snap) }
        NotSearching { TravelPicture(minOf(a, b), maxOf(a, b), liveSnap) }
        var sn by remember(key, s.axis, s.snap) { mutableStateOf(s.snap * 100f) }
        OverrideRow(
            if (sn <= 0f) "Snap off" else "Snap %.0f %%".format(sn), own && s.snap > 0f,
            if (s.snap > 0f) ({ onSet(s.copy(snap = 0f)) }) else null,
            hint = "The value goes in steps this large (25 %: 0, 25, 50, 75, 100 %), marked on the button's ruler. Off: smooth.",
        ) {
            Slider(
                value = sn.coerceIn(0f, MAX_SNAP_PCT),
                onValueChange = { sn = it.roundToInt().toFloat(); liveSnap = sn / 100f },
                valueRange = 0f..MAX_SNAP_PCT,
                onValueChangeFinished = { onSet(s.copy(snap = sn / 100f)) },
                typedRange = 0f..100f,
                typedTitle = "Snap (%)",
            )
        }
    }
}

/** The Snap slider's top (%): a larger step is typed. */
private const val MAX_SNAP_PCT = 50f

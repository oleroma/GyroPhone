package com.oleroma.gyrophone.ui

import com.oleroma.gyrophone.core.model.slideInputs
import com.oleroma.gyrophone.core.model.ButtonLook
import com.oleroma.gyrophone.core.model.NamedSens
import android.content.res.Configuration
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import com.oleroma.gyrophone.core.model.AxisRange
import com.oleroma.gyrophone.core.model.MotionAxis
import com.oleroma.gyrophone.core.model.SensLink
import com.oleroma.gyrophone.core.model.FingerAxis
import com.oleroma.gyrophone.core.model.slides
import com.oleroma.gyrophone.core.model.valueTarget
import com.oleroma.gyrophone.core.model.SetValue
import com.oleroma.gyrophone.core.model.GyroSettings
import com.oleroma.gyrophone.runtime
import com.oleroma.gyrophone.core.model.GameSens
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.unit.toSize
import com.oleroma.gyrophone.core.hid.HidUsage
import com.oleroma.gyrophone.core.model.BindableInput
import com.oleroma.gyrophone.core.model.ActionColors
import com.oleroma.gyrophone.core.model.ActionUses
import com.oleroma.gyrophone.core.model.ButtonLibrary
import com.oleroma.gyrophone.core.model.CheckKind
import com.oleroma.gyrophone.core.model.ChipSpread
import com.oleroma.gyrophone.core.model.MappingCheck
import com.oleroma.gyrophone.core.model.LibraryButton
import com.oleroma.gyrophone.core.model.MappingPreset
import com.oleroma.gyrophone.core.model.MappingPresets
import com.oleroma.gyrophone.core.model.BroughtPreset
import com.oleroma.gyrophone.core.model.ChipEdit
import com.oleroma.gyrophone.core.model.EditHistory
import com.oleroma.gyrophone.core.model.PresetChip
import com.oleroma.gyrophone.core.model.PresetLevel
import com.oleroma.gyrophone.core.model.Profile
import com.oleroma.gyrophone.core.model.SliderOverride
import com.oleroma.gyrophone.core.model.Workspace
import com.oleroma.gyrophone.core.model.WorkspaceDefaults
import com.oleroma.gyrophone.core.model.ButtonGyro
import com.oleroma.gyrophone.core.model.ButtonHow
import com.oleroma.gyrophone.core.model.KeyTiming
import com.oleroma.gyrophone.core.model.Bindings
import com.oleroma.gyrophone.core.model.Describe
import com.oleroma.gyrophone.core.model.HoldMode
import com.oleroma.gyrophone.core.model.HoldZone
import com.oleroma.gyrophone.core.model.InheritCard
import com.oleroma.gyrophone.core.model.Inheritance
import com.oleroma.gyrophone.core.model.InputSource
import com.oleroma.gyrophone.core.model.Mapping
import com.oleroma.gyrophone.core.model.How
import com.oleroma.gyrophone.core.model.MapOptions
import com.oleroma.gyrophone.core.model.MappingSet
import com.oleroma.gyrophone.core.model.MouseButton
import com.oleroma.gyrophone.core.model.MouseMotion
import com.oleroma.gyrophone.core.model.OutputTarget
import com.oleroma.gyrophone.core.model.nothing
import com.oleroma.gyrophone.core.model.PhysicalDevice
import com.oleroma.gyrophone.core.model.SurfaceInput
import com.oleroma.gyrophone.core.model.TouchAreaKind
import com.oleroma.gyrophone.core.model.TouchControl
import com.oleroma.gyrophone.core.model.TouchKind
import com.oleroma.gyrophone.core.model.TouchpadSettings
import com.oleroma.gyrophone.core.model.Trigger
import com.oleroma.gyrophone.core.model.Triggers
import com.oleroma.gyrophone.core.model.ANY_SLOT
import com.oleroma.gyrophone.core.model.heldSwipe
import com.oleroma.gyrophone.core.model.holdDirection
import com.oleroma.gyrophone.runtime.GamepadRuntime
import kotlin.math.roundToInt
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

private const val MAX_RECENT = 12

/** A change that is no step by itself (a label typed, a setting's slider dragged) is one once it has been still this long. */
private const val UNDO_SETTLE_MS = 400L

/**
 * What the mapping editor edits, for its Undo: the profile it is in ([shown] as drawn, [read] as it is right
 * now), the workspace's [index] in it, and [restore], which puts an earlier one back.
 */
internal class EditedProfile(val shown: Profile, val index: Int, val read: () -> Profile, val restore: (Profile) -> Unit)

private const val MIN_SPLIT = 0.25f
private const val MAX_SPLIT = 0.75f
/** A button's list of its action wheel's slots or its dial's two ways, beside those by finger count. */
private const val SLIDE_LIST = 5
private const val PREF_SPLIT = "map.split"

/** The library's view last used ([LibraryView]); Try it is not kept: the editor opens ready to map. */
private const val PREF_VIEW = "map.view"
private const val PREF_RECENT = "map.recent"
internal const val PREF_ORDER = "map.order."
/**
 * The card order last arranged by hand, per control kind: Sort > Custom brings it back. A touch
 * button keeps its own orders ([TouchControl.cardOrder]); these are the touchpad's and the
 * physical controls', and what buttons took over once ([GamepadRuntime.moveCardOrders]).
 */
internal const val PREF_CUSTOM = "map.custom."
private val recentSerializer = ListSerializer(OutputTarget.serializer())
private val prefJson = Json { ignoreUnknownKeys = true }

/** Something being dragged on the mapping screen. */
private sealed interface Dragged {
    /**
     * A target from the library ([from] null) or a chip of action [from]; [inherited]: one of the
     * level above's faded chips on card [from] (taken away, the card overrides it).
     */
    data class Target(
        val target: OutputTarget,
        val from: BindableInput?,
        val inherited: Boolean = false,
        val n: Int = 0,
        /** A chip preset's chip (its How, options and range), which the new chip takes, and that preset. */
        val entry: Bindings.Entry? = null,
        val preset: MapPreset? = null,
        /** A gyro card whose Sensitivity line's own chip this is: onto the library it unmaps, onto another card's line it moves. */
        val sensFrom: BindableInput? = null,
    ) : Dragged
    data class Preset(val preset: MapPreset) : Dragged

    /** An action card moved within its [group] (the one list: the control's actions, a swipe button's with the chosen fingers). */
    data class Card(val input: BindableInput, val group: Int) : Dragged

    /** Zone divider [k] of held-direction card [card] (zone 0's input), moved within its row. */
    data class Divider(val card: BindableInput, val k: Int) : Dragged
}

/**
 * One item in an action card's row, in reading order: a [Chip] of the edited set in its length
 * [Chip.zone], a [Divider] ending zone k - 1 (before zone k), the [End] divider after the last
 * zone (a held direction with mappings), and while dragging the [Landing] spot where the drag goes.
 */
private sealed interface RowItem {
    /**
     * A mapping: [target] in length zone [zone], fired on [trigger] (zone 0 only; Hold elsewhere).
     * On a button's touch card, [where] says where the finger is: on it (0), in its Area (1) or
     * Outside it (2). [n] tells chips of the same target on one When apart (another How, as
     * Double tap Left Repeat ×2 and Left Held): its place among them ([Bindings.entry]). A chip
     * just dropped there, or fired another way by what was dropped, brings its [entry].
     */
    data class Chip(
        val zone: Int,
        val target: OutputTarget,
        val trigger: Trigger = Trigger.HOLD,
        val where: Int = 0,
        val n: Int = 0,
        val entry: Bindings.Entry? = null,
    ) : RowItem
    data class Divider(val k: Int) : RowItem
    data object End : RowItem
    data object Landing : RowItem
}

/** A faded chip: what the level above maps a card's Where [where] to on [trigger]. */
private data class Faded(val trigger: Trigger, val target: OutputTarget, val where: Int = 0, val zone: Int = 0)

/**
 * A preset of the library, built in or the user's ([user]: its [MappingPreset] or [LibraryButton]).
 * A CHIP adds its one chip to any card that takes it; a CARD fits cards of [kind]; a BUTTON fills
 * the whole control. [chips] on their slots ([MappingPresets.slot]; a button's keep their finger
 * counts and physical places). [control]: the touch control whose settings it can bring.
 * [stick]: a built-in stick preset (lit while the stick does just that).
 */
private class MapPreset(
    val label: String,
    val level: PresetLevel,
    val chips: List<PresetChip>,
    val kind: InputSource? = null,
    val control: TouchControl? = null,
    val user: Any? = null,
    val stick: Bindings.StickPreset? = null,
    /** The named sensitivities it uses, by the ids it uses them by, and their kept values. */
    val namedSens: List<NamedSens> = emptyList(),
    val sensValues: List<SliderOverride> = emptyList(),
)

private enum class LibraryTab(val label: String) {
    RECENT("Recent"), PRESETS("Presets"), KEYBOARD("Keyboard"), MOUSE("Mouse"), GAMEPAD("Gamepad"),
    MACROS(Describe.MACROS), GYRO("Gyro"), SENSITIVITY("Sensitivity"), TOUCH("Touch"), PHONE("Phone"), LAYERS("Layers"), OTHER("Other"),
}

private fun group(name: String): List<OutputTarget> =
    Describe.targetGroups.firstOrNull { it.first == name }?.second.orEmpty()

private fun tabTargets(tab: LibraryTab, extras: List<OutputTarget>): List<OutputTarget> = when (tab) {
    LibraryTab.KEYBOARD -> group("Keyboard")
    LibraryTab.MOUSE -> group("Mouse") + group("Mouse motion")
    LibraryTab.GAMEPAD -> group("Gamepad buttons") + group("Gamepad sticks & triggers")
    LibraryTab.MACROS -> group(Describe.MACROS)
    LibraryTab.GYRO -> group("Gyro")
    LibraryTab.PHONE -> group("Phone")
    LibraryTab.TOUCH -> group("Touch")
    LibraryTab.SENSITIVITY -> group("Sensitivity")
    LibraryTab.LAYERS -> Describe.layerTargets
    LibraryTab.OTHER -> Describe.otherTargets
    // Switching apps and zoom, where the input offers them, go with the presets.
    LibraryTab.PRESETS -> extras
    LibraryTab.RECENT -> emptyList()
}

/** What [Describe.pickerGroups] reads of an input: inputs alike in these are offered the same targets. */
private data class PickerKind(val analog: Boolean, val swipe: Boolean, val extra: List<OutputTarget>, val mouseMotion: Boolean, val mouseSpeed: Boolean)

/**
 * [allowedTargets] by [PickerKind] (main thread): a drag asks for it on every move, frame and
 * card, and the targets offered never change, so each kind's set is built once.
 */
private val allowedByKind = HashMap<PickerKind, Set<OutputTarget>>()

/** The targets [input]'s picker offers ([Describe.pickerGroups]). */
private fun allowedTargets(input: BindableInput): Set<OutputTarget> =
    allowedByKind.getOrPut(PickerKind(input.analog, input.swipe, input.extra, input.mouseMotion, input.mouseSpeed)) {
        Describe.pickerGroups(input.analog, input.swipe, input.extra, input.mouseMotion, input.mouseSpeed).flatMapTo(HashSet()) { it.second }
    }

/** Whether [t] may be mapped to an input offering [allowed]: haptics always, variants of an offered kind too. */
private fun allows(allowed: Set<OutputTarget>, t: OutputTarget): Boolean {
    if (Describe.isHaptic(t) || t in allowed) return true
    return when (t) {
        is OutputTarget.PadAxis -> allowed.any { it is OutputTarget.PadAxis && it.axis == t.axis }
        is OutputTarget.MouseAxis -> allowed.any { it is OutputTarget.MouseAxis && it.motion == t.motion }
        is OutputTarget.Key -> allowed.any { it is OutputTarget.Key }
        // A named sensitivity goes where its plain one does.
        is OutputTarget.GyroSens -> allowed.any { it is OutputTarget.GyroSens && it.axis == t.axis }
        is OutputTarget.TouchSens -> allowed.any { it is OutputTarget.TouchSens && it.axis == t.axis }
        OutputTarget.GyroHold -> OutputTarget.GyroPause in allowed
        // Layer actions, (Let go), Black screen, Set orientation, Clear displays, workspace switches,
        // Fullscreen, Nothing, sequences, typed text and camera turns go where button outputs do.
        is OutputTarget.Layer, OutputTarget.LayerBack, OutputTarget.LetGo, OutputTarget.BlackScreen,
        is OutputTarget.SetOrientation, OutputTarget.ClearDisplays, is OutputTarget.Calibrate, OutputTarget.NoOutput,
        OutputTarget.PreviousWorkspace, OutputTarget.NextWorkspace, OutputTarget.Fullscreen,
        is OutputTarget.Sequence, is OutputTarget.TypeText, is OutputTarget.Turn ->
            allowed.any { it is OutputTarget.Key }
        else -> false
    }
}

private fun isSurface(input: BindableInput) = input.sources.firstOrNull() is InputSource.Surface

/**
 * A chip's text: its trigger's badge unless On touch ("Tap · Q"), its target, then marks for its
 * How and options: ¹ once, ×2 repeat; with [marks] also ⟲ toggle, ↻ cycle and ⏱ delays, which a chip draws ([ChipMarks]).
 */
private fun chipText(badge: String, target: OutputTarget, o: MapOptions?, range: String? = null, marks: Boolean = true): String = buildString {
    if (badge.isNotEmpty()) append(badge).append(" · ")
    append(Describe.shortTarget(target))
    if (range != null) append(" ").append(range)
    if (o != null) {
        if (o.mode.mark.isNotEmpty() && (marks || o.mode != How.TOGGLE)) append(" ").append(o.mode.mark)
        if (o.mode == How.REPEAT) append(o.repeat.coerceIn(MapOptions.MIN_REPEAT, MapOptions.MAX_REPEAT))
        if (marks && o.cycle) append(" ↻")
        if (marks && o.timed) append(" ⏱")
    }
}

/** It starts or ends later, or lasts longer, than its input. */
private val MapOptions.timed: Boolean get() = startDelayMs > 0 || endDelayMs > 0 || minHoldMs != MapOptions.DEFAULT_MIN_HOLD_MS

/** The drawn marks after a chip's text: toggle, cycle, delays. */
@Composable
private fun ChipMarks(o: MapOptions?, tint: Color) {
    if (o == null) return
    if (o.mode == How.TOGGLE) GpIcon(GpIcons.Toggle, Modifier.padding(end = 5.dp), 15.dp, tint, "Toggle")
    if (o.cycle) GpIcon(GpIcons.Cycle, Modifier.padding(end = 5.dp), 14.dp, tint, "Cycle")
    if (o.timed) GpIcon(GpIcons.Clock, Modifier.padding(end = 5.dp), 14.dp, tint, "Delays")
}

/** Card title in messages: surface actions carry their finger count. */
private fun actionTitle(control: TouchControl, input: BindableInput): String {
    val s = input.sources.firstOrNull()
    if (s !is InputSource.Surface) return actionLabel(control, input)
    // A direction of the Swipe card ("↑"): "Swipe ↑".
    val d = s.input.holdDirection
    return s.fingers.toString() + "f " + if (d != null) "Swipe " + Bindings.slotLabel(d.ordinal) else input.label
}

/** Remembered card orders of controls with no order of their own are per control kind. */
internal fun kindKey(c: TouchControl) = when {
    c.isTouchpadStandIn -> "touchpad"
    c.physicalDevice != null -> "device." + if (c.kind == TouchKind.STICK) "stick" else "button"
    c.kind == TouchKind.STICK -> "stick"
    c.swipes -> "swipe"
    else -> "button"
}

/** A card's key in the remembered order: its label, surface ones (and a swipe button's hold) without the finger count. */
internal fun orderKey(control: TouchControl, input: BindableInput): String =
    when {
        // The same place whatever the wheel's slot count or labels.
        input.sources.first() is InputSource.WheelSlot -> "w:" + (input.sources.first() as InputSource.WheelSlot).slot
        isSurface(input) -> "f:" + input.label.replace(FINGERS_PREFIX, "")
        control.swipes && input.sources.first() is InputSource.Touch -> "f:" + SurfaceInput.HOLD.label
        else -> actionLabel(control, input)
    }

private val FINGERS_PREFIX = Regex("^[0-9]f ")

/** [c]'s actions ([Bindings.touchInputs]) in its own card order ([TouchControl.cardOrder]): its first card first. */
internal fun cardsInOrder(c: TouchControl): List<BindableInput> =
    Bindings.touchInputs(c).let { if (c.cardOrder.isEmpty()) it else sorted(c, it, c.cardOrder) }

/** [inputs] in the remembered [order]; unknown ones last, in their own order. */
internal fun sorted(control: TouchControl, inputs: List<BindableInput>, order: List<String>): List<BindableInput> =
    inputs.sortedBy { order.indexOf(orderKey(control, it)).let { i -> if (i < 0) Int.MAX_VALUE else i } }

private fun loadRecent(runtime: GamepadRuntime): List<OutputTarget> =
    runtime.uiPref(PREF_RECENT)?.let { runCatching { prefJson.decodeFromString(recentSerializer, it) }.getOrNull() }
        .orEmpty()

/**
 * The built-in presets of [control]: whole-stick set-ups for a stick; common outputs as chips for
 * anything with a press; touchpad and gyro set-ups for a touch button or the touchpad. [toChips]
 * turns mappings the control would have (from nothing) into a button preset's chips.
 */
private fun presetsFor(
    control: TouchControl,
    inputs: List<BindableInput>,
    physical: Boolean,
    toChips: (List<Mapping>) -> List<PresetChip>,
): List<MapPreset> = buildList {
    if (control.kind == TouchKind.STICK) {
        for (p in Bindings.StickPreset.entries) {
            add(MapPreset(p.label, PresetLevel.BUTTON, toChips(Bindings.applyStickPreset(emptyList(), inputs, p)), stick = p))
        }
        return@buildList
    }
    // A press to put chips on: the touchpad has none (its first other input is a finger's position).
    val press = inputs.firstOrNull { !isSurface(it) && !it.analog && !it.swipe && !it.mouseMotion }
    if (press != null && !control.isTouchpadStandIn) {
        fun chip(label: String, t: OutputTarget) = add(MapPreset(label, PresetLevel.CHIP, listOf(PresetChip(press.sources.first(), t))))
        chip("Mouse left", OutputTarget.Mouse(MouseButton.LEFT))
        chip("Mouse right", OutputTarget.Mouse(MouseButton.RIGHT))
        chip("Space", OutputTarget.Key(0x2C))
        chip("Shift", OutputTarget.Key(HidUsage.LEFT_SHIFT))
        chip("Ctrl", OutputTarget.Key(HidUsage.LEFT_CTRL))
        chip("Esc", OutputTarget.Key(0x29))
        chip("Tab", OutputTarget.Key(0x2B))
        chip("Enter", OutputTarget.Key(0x28))
        chip("Ratchet", OutputTarget.GyroPause)
    }
    if (control.swipes && !physical) {
        add(MapPreset("Windows touchpad", PresetLevel.BUTTON, toChips(
            Bindings.defaultTouchpadMappings(TouchpadSettings()).map { d ->
                val s = d.source
                if (s is InputSource.Surface) d.copy(source = s.copy(id = control.id)) else d
            },
        )))
        fun move(i: SurfaceInput) =
            BindableInput(i.label, listOf(InputSource.Surface(1, i, control.id)), analog = true, swipe = true)
        val x = Bindings.setTargets(emptyList(), move(SurfaceInput.MOTION_X), listOf(OutputTarget.MouseAxis(MouseMotion.MOVE_X)))
        add(MapPreset("Mouse cursor", PresetLevel.BUTTON, toChips(
            Bindings.setTargets(x, move(SurfaceInput.MOTION_Y), listOf(OutputTarget.MouseAxis(MouseMotion.MOVE_Y))),
        )))
    }
    // Roll and pitch move the mouse. A physical control has no gyro of its own here.
    if (!physical) add(MapPreset("Gyro mouse", PresetLevel.BUTTON, toChips(Bindings.gyroMouseMappings(control.id))))
    // Turning the phone like a wheel steers the left stick.
    if (!physical) add(MapPreset("Steering wheel", PresetLevel.BUTTON, toChips(Bindings.steeringWheelMappings(control.id))))
}

/**
 * Starts a drag on this element, after a long press or, for a handle ([longPress] false), at once;
 * [onStart] gets the root position. The screen follows the finger from there, so the drag goes on
 * when this element scrolls out of its list or moves under the finger.
 */
internal fun Modifier.dragSource(
    key: Any?,
    coords: Array<LayoutCoordinates?>,
    longPress: Boolean = true,
    onStart: (Offset) -> Unit,
): Modifier = this
    .onGloballyPositioned { coords[0] = it }
    .pointerInput(key, longPress) {
        val begin = { p: Offset -> coords[0]?.let { onStart(it.localToRoot(p)) }; Unit }
        if (longPress) {
            detectDragGesturesAfterLongPress(onDragStart = begin) { change, _ -> change.consume() }
        } else {
            detectDragGestures(onDragStart = begin) { change, _ -> change.consume() }
        }
    }

/**
 * Stands for the workspace touchpad in the control screens: a tap or long press on empty space
 * in edit mode opens them with it. Its surface inputs have the touchpad's id ("").
 */
internal val TOUCHPAD_STAND_IN = TouchControl("", TouchKind.BUTTON, "Workspace", 0f, 0f, swipe = true)

internal val TouchControl.isTouchpadStandIn: Boolean get() = id.isEmpty()

private const val PHYSICAL_PREFIX = "dev:"

/**
 * Stands for control [id] of a physical [device] in the control screens (a tap on it in the device
 * screens), named [label]; its inputs are given to [ControlMappingScreen] as they are.
 */
internal fun physicalStandIn(device: PhysicalDevice, id: String, label: String, stick: Boolean) =
    TouchControl(PHYSICAL_PREFIX + device.name + ":" + id, if (stick) TouchKind.STICK else TouchKind.BUTTON, label, 0f, 0f)

/** The physical device a [physicalStandIn] stands in for; null for touch controls. */
internal val TouchControl.physicalDevice: PhysicalDevice?
    get() = if (!id.startsWith(PHYSICAL_PREFIX)) null
    else PhysicalDevice.entries.firstOrNull { it.name == id.removePrefix(PHYSICAL_PREFIX).substringBefore(':') }

/** "Stick", "Touchpad button", "Button", "Workspace" (the touchpad), or a physical device's "Controller", "Keyboard", "Mouse". */
internal fun controlKindName(c: TouchControl): String = when {
    c.isTouchpadStandIn -> "Workspace"
    c.physicalDevice != null -> c.physicalDevice!!.label
    c.kind == TouchKind.STICK -> "Stick"
    c.swipes -> "Touchpad button"
    else -> "Button"
}

/**
 * Full-screen mapping editor of a touch control (a tap on it in edit mode), or of the touchpad
 * ([TOUCHPAD_STAND_IN], a tap on empty space). Its actions (cards
 * with their targets as chips) and a library of targets share the screen, split by a draggable
 * divider: tap a card to select it and a target to add it there, or long-press and drag a target
 * onto a card, or a chip to another card (or back onto the library to remove it). A card is
 * reordered by its handle. Near the pane's top or bottom edge a drag scrolls the cards.
 * Every change goes to [onMappingsChange] and can be undone.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ControlMappingScreen(
    control: TouchControl,
    mappings: List<Mapping>,
    runtime: GamepadRuntime,
    onMappingsChange: (List<Mapping>) -> Unit,
    /** The control's settings; null = none (a physical control). */
    onSettings: (() -> Unit)?,
    onClose: () -> Unit,
    /** The workspace's mapping sets, shown in the top bar. */
    sets: List<MappingSet> = emptyList(),
    /** The set being edited (0 = Base): new mappings go into it, other sets' show greyed. */
    editSet: Int = MappingSet.BASE,
    onEditSet: (Int) -> Unit = {},
    /** The sets changed: added, renamed, or [removed] (with its mappings and the actions using it). */
    onSetsChange: ((sets: List<MappingSet>, removed: Int?) -> Unit)? = null,
    /** The surface's settings in effect, for the length zones of its held directions; null = no zones. */
    zoneSettings: TouchpadSettings? = null,
    /** Its zones changed (shared, per direction or null), from a zone divider's settings. */
    onZoneSettings: ((List<HoldZone>, List<List<HoldZone>>?) -> Unit)? = null,
    /** A physical control's inputs ([physicalStandIn]): its cards, instead of the touch control's. */
    physicalInputs: List<BindableInput>? = null,
    /**
     * A physical key or button that can be held: its gyro owner id ([HeldButton.GYRO_ID] + its preset
     * id). Its Motion tab then maps gyro axes while it is held; null = no Motion tab.
     */
    physicalMotionId: String? = null,
    /** The workspace's named sensitivities ([NamedSens]): their chips join the library's Sensitivity tab. */
    namedSens: List<NamedSens> = emptyList(),
    /** Changes the workspace (adding, renaming, deleting named sensitivities); null = they can't be managed here. */
    onNamedSens: (((Workspace) -> Workspace) -> Unit)? = null,
    /** That physical key's or button's own gyro settings while held ([HeldButton.gyro]), for its gyro cards' space. */
    physicalGyro: List<ButtonGyro>? = null,
    /** A physical device's keys' own settings ([KeyTiming]): their How, which their chips follow; null = not a physical control. */
    physicalTimings: List<KeyTiming>? = null,
    /** The actions' own settings (their gear) and the shared ones (Settings); null = none. */
    settings: MappingSettings? = null,
    /**
     * What the level above maps each of the control's actions to in the edited set (in the control's
     * own sources): an action mapped in neither the edited set nor Base does that, shown faded.
     */
    inherited: List<Mapping> = emptyList(),
    /** The level above, as the faded chips name it ("Workspace", "Defaults"). */
    parentName: String = "",
    /** An action's long-press time and double-tap window (ms), for the timing line under its card; null = none shown. */
    timing: (BindableInput) -> Pair<Int, Int>? = { null },
    /** The workspace a touch control is in: presets bring only the settings that change what it does there. */
    workspace: Workspace? = null,
    /**
     * The level edited (a workspace, edit mode's draft or the Defaults): its gyro and touchpad settings
     * convert and centre sensitivity chips. Null = [workspace], else the running workspace.
     */
    level: Workspace? = null,
    /** Changes the touch control (a preset's settings); null = presets bring mappings only. */
    onControlChange: (((TouchControl) -> TouchControl) -> Unit)? = null,
    /** Its label, edited in the title ([LabelField]); null = the title is not editable. */
    label: String? = null,
    onLabel: ((String) -> Unit)? = null,
    /** The touchpad: its label and presses show on the pad ([Workspace.touchpadLabelShown]); null = no such switch. */
    labelShown: Boolean? = null,
    onLabelShown: ((Boolean) -> Unit)? = null,
    /** Edit mode's draft; null = the active profile, saved as it changes. */
    draft: EditedProfile? = null,
) {
    // The edited set seen as Base, so the Base-only Bindings helpers edit it.
    val view = remember(mappings, editSet) { Bindings.viewSet(mappings, editSet) }

    /** The workspace whose game and sensitivities the sensitivity chips are worked out with. */
    fun sensLevel(): Workspace = level ?: workspace ?: runtime.engine.workspace

    /** The How (null = Held) and Repeat count of the button or key [src] belongs to, or null when it is no button's. */
    fun buttonHowOf(src: InputSource): Pair<How?, Int>? {
        ButtonHow.keyOf(src)?.let { k -> if (physicalTimings != null) return ButtonHow.timingOf(physicalTimings, k).let { it?.how to (it?.repeat ?: 2) } }
        return if (control.kind == TouchKind.BUTTON && ButtonHow.ownerOf(src) == control.id) control.how to control.repeat else null
    }

    /** The How chip [target] on [src] follows from its button (Held where it can't take the button's), or null when it is no button's. */
    fun chipButtonHow(src: InputSource, target: OutputTarget): How? {
        val h = (buttonHowOf(src) ?: return null).first ?: How.HELD
        return if (h == How.HELD || ButtonHow.takes(target, src, h)) h else How.HELD
    }

    /**
     * Gyro card [src]'s title: "Local pitch", "World yaw" or "Player yaw", by the space it measures in
     * (its button's own while held, else the layer's or workspace's).
     */
    fun gyroCardTitle(input: BindableInput, src: InputSource.Gyro): String {
        val ws = workspace ?: runtime.engine.workspace
        val sets = if (editSet == MappingSet.BASE) listOf(MappingSet.BASE) else listOf(MappingSet.BASE, editSet)
        val parent = WorkspaceDefaults.layered(ws, MappingSet.BASE, sets.drop(1)).gyro
        val own = when {
            src.id.isEmpty() -> null
            physicalGyro != null -> sets.fold(ButtonGyro()) { r, s -> physicalGyro.firstOrNull { it.set == s }?.let { r.under(it) } ?: r }
            src.id == control.id -> control.gyroIn(sets)
            else -> null
        }
        val space = own?.ownSpace(src.axis) ?: parent.spaceOf(src.axis)
        return space.title(src.axis)
    }
    // A touch button has an Inherit switch per card ([TouchControl.inherit]): it takes the
    // workspace's touch chips only on the cards whose switch is on (gyro axes always).
    val inheritSwitches = control.kind == TouchKind.BUTTON && physicalInputs == null && !control.isTouchpadStandIn
    val inheritable = remember(inherited) { inherited.map { it.copy(set = MappingSet.BASE) }.distinct() }
    val parentView = remember(inheritable, inheritSwitches, control.inherit) {
        if (!inheritSwitches) inheritable
        else inheritable.filter { m -> Inheritance.inheritCardOf(m.source).let { it == null || it in control.inherit } }
    }

    /** [input] firing on [t] (itself for Hold). */
    fun trig(input: BindableInput, t: Trigger): BindableInput = Bindings.triggerInput(input, t) ?: input

    /** [input]'s inputs: one per trigger it offers, Hold first. */
    fun trigInputs(input: BindableInput): List<Pair<Trigger, BindableInput>> =
        Bindings.triggersOf(input).map { it to trig(input, it) }

    /** A stick's direction (or diagonal): its row has one separator, its outer zone's chips after it ([Bindings.stickOuter]). */
    fun stickDir(input: BindableInput?): Boolean = input != null && Bindings.stickOuter(input) != null

    /** [input]'s zone [z] (itself for 0): a held direction's length zone, a stick direction's outer zone. */
    fun zin(input: BindableInput, z: Int): BindableInput =
        if (z == 0) input else Bindings.stickOuter(input) ?: Bindings.zoneInput(input, z)

    /** The zone source [s] is in: a length zone, 1 for a stick direction's outer zone, else 0. */
    fun zoneOfSource(s: InputSource): Int = (s as? InputSource.Surface)?.zone ?: if (Bindings.isOuter(s)) 1 else 0

    /** [s] in its first zone: a held direction's zone 0, a stick direction without its outer zone. */
    fun firstZone(s: InputSource): InputSource = if (s is InputSource.Surface) s.copy(zone = 0) else Bindings.innerSource(s)

    /** What [input]'s chips call trigger [t] ("Quick swipe"...). */
    fun trigLabel(input: BindableInput, t: Trigger): String = Triggers.label(input.sources.first(), t)

    // Drag callbacks outlive a composition: everything they read goes through state.
    val currentMappings by rememberUpdatedState(view)

    /**
     * What the level above maps [input] itself to, with their triggers, that [over] (the edited
     * mappings) still takes: chip by chip, unless it maps that chip itself, stops it
     * ([OutputTarget.Off]) or clears the whole action ([OutputTarget.NoOutput]) ([Inheritance]).
     */
    fun parentOfInput(input: BindableInput, over: List<Mapping> = currentMappings): List<Pair<Trigger, OutputTarget>> {
        if (OutputTarget.NoOutput in Bindings.targets(over, input)) return emptyList()
        // A held control's gyro axis takes the whole axis over while held: none of the level above's then.
        val g = input.sources.first() as? InputSource.Gyro
        if (g != null && g.id.isNotEmpty() && trigInputs(input).any { (_, ti) -> Bindings.targets(over, ti).isNotEmpty() }) return emptyList()
        return trigInputs(input).flatMap { (t, ti) ->
            val own = Bindings.targets(over, ti)
            Bindings.targets(parentView, ti).filter { x -> !x.nothing && x !in own && OutputTarget.Off(x) !in own }.map { t to it }
        }.distinct()
    }

    /** [m] with each of [chips] (faded ones) stopped: an [OutputTarget.Off] of it on its input (Override). */
    fun withOffs(m: List<Mapping>, chips: List<Pair<BindableInput, OutputTarget>>): List<Mapping> = chips.fold(m) { acc, (ti, x) ->
        Bindings.setEntries(acc, ti, Bindings.entries(acc, ti) + Bindings.Entry(OutputTarget.Off(x), null))
    }

    /** [m] with faded chip [x] on [ti] made its own: the same output, with the level above's options (Replace). */
    fun withCopy(m: List<Mapping>, ti: BindableInput, x: OutputTarget): List<Mapping> {
        val e = Bindings.entries(parentView, ti).firstOrNull { it.target == x } ?: Bindings.Entry(x, null)
        return Bindings.setEntries(m, ti, Bindings.entries(m, ti).filter { it.target != OutputTarget.Off(x) } + e)
    }
    val allMappings by rememberUpdatedState(mappings)
    val currentSet by rememberUpdatedState(editSet)
    val currentControl by rememberUpdatedState(control)
    val emit by rememberUpdatedState(onMappingsChange)
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val inputs = remember(control, physicalInputs) {
        when {
            physicalInputs != null -> physicalInputs
            control.isTouchpadStandIn -> (1..4).flatMap { Bindings.surfaceInputs(it) } + Bindings.fingerInputs("", round = false) + Bindings.gyroInputs() + Bindings.motionInputs()
            else -> Bindings.touchInputs(control)
        }
    }
    // A physical button or stick: only its own inputs, none of a touch button's (touch, moves, swipes).
    val physical = physicalInputs != null
    val surfaceCards = control.swipes && !physical

    /** [input]'s place among the control's inputs (its own input's, for a When of it): a physical slot ([MappingPresets.slot]). */
    fun placeOf(input: BindableInput): Int {
        val b = firstZone(Triggers.base(input.sources.first()))
        return inputs.indexOfFirst { top -> top.sources.any { Bindings.sameSource(it, b) } }.coerceAtLeast(0)
    }
    /** Every input of the whole control a button preset may map (a physical button's Motion gyro too). */
    val controlInputs = remember(inputs, physicalMotionId) {
        MappingPresets.allInputs(inputs + physicalMotionId?.let { Bindings.gyroInputs(it) }.orEmpty())
    }
    fun buttonChips(m: List<Mapping>) = MappingPresets.chipsOf(m, controlInputs, ::placeOf, keepFingers = true)
    val presetKind = remember(control) { ButtonLibrary.kindOf(control) }
    val userPresets by runtime.mappingPresets.collectAsStateWithLifecycle()
    // Opened outside the pad's edit mode (a controller's buttons, Defaults): the active workspace's.
    val liveProfile by runtime.activeProfile.collectAsStateWithLifecycle()
    val liveIndex by runtime.workspaceIndex.collectAsStateWithLifecycle()
    val namedSens = if (onNamedSens != null) namedSens else liveProfile.workspace(liveIndex).namedSens
    val namedTargets = namedSens.map { if (it.touch) OutputTarget.TouchSens(named = it.id) else OutputTarget.GyroSens(named = it.id) }
    // Chips and links name them from here while the workspace is edited.
    SideEffect { if (NamedSens.active != namedSens) NamedSens.active = namedSens }

    /** The workspace changed by [change] (its named sensitivities). */
    fun editWorkspace(change: (Workspace) -> Workspace) {
        if (onNamedSens != null) onNamedSens(change)
        else runtime.editActiveProfile { p -> p.updateWorkspace(runtime.workspaceIndex.value, change) }
    }
    val edited by rememberUpdatedState(
        draft ?: EditedProfile(liveProfile, liveIndex, { runtime.activeProfile.value }, runtime::restoreProfile),
    )

    /** The workspace that names this editor's sensitivities, as it is right now. */
    fun namingWorkspace(): Workspace = edited.read().workspace(edited.index)

    /** [p]'s chips and settings as this workspace names its sensitivities; [editWorkspace] with [bringSens] adds the ones it lacks. */
    fun brought(p: MapPreset): BroughtPreset = MappingPresets.bring(namingWorkspace(), p.chips, p.control, p.namedSens, p.sensValues)

    fun bringSens(p: MapPreset?) {
        if (p == null || p.namedSens.isEmpty()) return
        editWorkspace { w -> MappingPresets.bring(w, p.chips, p.control, p.namedSens, p.sensValues).workspace }
    }
    val library by runtime.buttonLibrary.collectAsStateWithLifecycle()
    val builtins = remember(control, inputs) { presetsFor(control, inputs, physical, ::buttonChips) }
    // Button presets: library buttons of this kind (a touch one's Base mappings as chips).
    val libraryPresets = remember(library, presetKind) {
        library.filter { !ButtonLibrary.isGroup(it) && ButtonLibrary.kindOf(it.control) == presetKind }.map { b ->
            val chips = b.chips.ifEmpty {
                MappingPresets.chipsOf(
                    b.mappings.filter { it.set == MappingSet.BASE },
                    MappingPresets.allInputs(Bindings.touchInputs(b.control)), keepFingers = true,
                )
            }
            MapPreset(ButtonLibrary.name(b), PresetLevel.BUTTON, chips, control = b.control.takeUnless { ButtonLibrary.presetOnly(b) }, user = b,
                namedSens = b.namedSens, sensValues = b.sensValues)
        }
    }
    val ownPresets = remember(userPresets) { 
        userPresets.map { MapPreset(it.name, it.level, it.chips, it.kind, it.control, it, namedSens = it.namedSens, sensValues = it.sensValues) }
    }
    val presets = builtins + ownPresets + libraryPresets
    val extras = remember(inputs) { inputs.flatMap { it.extra }.distinct() }

    // Which list shows: a finger count, 0 = gyro, [SLIDE_LIST] = its wheel or dial.
    var fingers by remember(control.id) { mutableIntStateOf(1) }
    // A touch button (or stick) keeps its own card order; the touchpad and physical controls one per kind.
    val ownOrder = onControlChange != null && !control.isTouchpadStandIn && control.physicalDevice == null && physicalInputs == null
    var order by remember(control.id) {
        mutableStateOf(if (ownOrder) control.cardOrder else runtime.uiPref(PREF_ORDER + kindKey(control))?.split("\n").orEmpty())
    }
    var custom by remember(control.id) {
        mutableStateOf(if (ownOrder) control.customOrder else runtime.uiPref(PREF_CUSTOM + kindKey(control))?.split("\n").orEmpty())
    }
    var sortMenu by remember { mutableStateOf(false) }
    var confirmDefault by remember { mutableStateOf(false) }

    /** Saves [next] as the card order of this control (or its kind, [ownOrder]) and, [byHand], as its custom order. */
    fun saveOrder(next: List<String>, byHand: Boolean = false) {
        order = next
        if (byHand) custom = next
        if (ownOrder) {
            onControlChange?.invoke { c -> c.copy(cardOrder = next, customOrder = if (byHand) next else c.customOrder) }
            return
        }
        runtime.setUiPref(PREF_ORDER + kindKey(control), next.joinToString("\n"))
        if (byHand) runtime.setUiPref(PREF_CUSTOM + kindKey(control), next.joinToString("\n"))
    }
    /** The card of touching the button (or stick) itself: its Area and Outside chips show on it. */
    fun isTouchCard(s: InputSource) = s == InputSource.Touch(control.id) ||
            s == InputSource.TouchArea(control.id, TouchAreaKind.HELD) ||
            (s is InputSource.Surface && s.id == control.id && s.fingers == 1 && s.input == SurfaceInput.HOLD && s.zone == 0)
    // The button's Area and Outside (null where it has none): chips of its touch card, not cards.
    val areaInputs = remember(inputs, control.id) {
        listOf(TouchAreaKind.ZONE, TouchAreaKind.OUTSIDE).map { k ->
            inputs.firstOrNull { it.sources.first() == InputSource.TouchArea(control.id, k) }
        }
    }
    fun isAreaCard(s: InputSource) = s is InputSource.TouchArea && s.kind != TouchAreaKind.HELD

    /** The one Swipe card (any way, zone 0): every swipe direction's chips are on it, each with its own ([wheresOf]). */
    fun isSwipeCard(s: InputSource) = s is InputSource.Surface && s.input == SurfaceInput.HOLD_ANY && s.zone == 0 && s.on == Trigger.HOLD

    /** A swipe direction's own card (↑ → ↓ ←): not shown, its chips are the Swipe card's. */
    fun isDirectionCard(s: InputSource) = s is InputSource.Surface && s.input.holdDirection != null && s.zone == 0 && s.on == Trigger.HOLD

    /** The one Position card (X, its first line) or Move card (Move X): its other axes are lines of it ([linesOf]). */
    fun isAxisCard(s: InputSource) = (s is InputSource.Finger && s.axis == FingerAxis.X) ||
            (s is InputSource.Surface && s.input == SurfaceInput.MOTION_X && s.zone == 0 && s.on == Trigger.HOLD)

    /** Another axis of a Position or Move card (Position Y, distance, angle; Move Y): not a card, a line of it. */
    fun isAxisLine(s: InputSource) = (s is InputSource.Finger && s.axis != FingerAxis.X) ||
            (s is InputSource.Surface && s.input == SurfaceInput.MOTION_Y && s.zone == 0 && s.on == Trigger.HOLD)

    // Every card of the list shown (the finger count's on a swipe button), before folding.
    val cardsAll = (if (!surfaceCards) (if (physicalMotionId != null && fingers == 0) Bindings.gyroInputs(physicalMotionId) else inputs)
    else if (fingers == 0) Bindings.gyroInputs(control.id) + Bindings.motionInputs(control.id)
    else if (fingers == SLIDE_LIST) slideInputs(control)
    else Bindings.swipeInputs(control, fingers)).filterNot(Bindings::isTriggerOf)

    // A swipe button: one list per finger count (hold, taps, moves, swipes...); the button's own
    // outside and area (any fingers) go with one finger's hold, as its chips.
    val groups = listOf(
        sorted(
            control,
            cardsAll
                .let { l -> if (l.any { isTouchCard(it.sources.first()) }) l.filterNot { isAreaCard(it.sources.first()) } else l }
                .let { l -> if (l.any { isSwipeCard(it.sources.first()) }) l.filterNot { isDirectionCard(it.sources.first()) } else l }
                .let { l -> if (l.any { isAxisCard(it.sources.first()) }) l.filterNot { isAxisLine(it.sources.first()) } else l },
            order,
        ),
    )

    /** [card]'s inputs by Where (see [RowItem.Chip.where]): itself, then for its touch card its Area and Outside. */
    fun wheresOf(card: BindableInput): List<BindableInput?> {
        val s = card.sources.first()
        return if (isTouchCard(s) && areaInputs.any { it != null }) listOf(card) + areaInputs else listOf(card)
    }

    /**
     * The lines of [card]: the Swipe card has one per direction (Any, ↑ → ↓ ←), each a row of its
     * own with its own zones, whose chips map that direction; any other card is its one line.
     */
    fun linesOf(card: BindableInput): List<BindableInput> {
        val s = card.sources.first()
        if (isAxisCard(s)) {
            // Position: X, Y, then a round button's distance and angle; Move: X, Y.
            val rest = if (s is InputSource.Finger) FingerAxis.entries.drop(1).map { InputSource.Finger(s.id, it) }
            else listOf((s as InputSource.Surface).copy(input = SurfaceInput.MOTION_Y))
            return listOf(card) + rest.mapNotNull { r -> cardsAll.firstOrNull { it.sources.first() == r } }
        }
        if (!isSwipeCard(s)) return listOf(card)
        return listOf(card) + Bindings.swipeSlots((s as InputSource.Surface).fingers, s.id).drop(1)
    }

    /** Line [i]'s label on [card]: the Swipe card's direction (Any, ↑ → ↓ ←), a Position or Move card's axis. */
    fun lineLabel(card: BindableInput, i: Int): String {
        val s = card.sources.first()
        return when {
            s is InputSource.Finger -> when (FingerAxis.entries.getOrNull(i)) {
                FingerAxis.X -> "X"
                FingerAxis.Y -> "Y"
                FingerAxis.DISTANCE -> "Distance"
                FingerAxis.ANGLE -> "Angle"
                null -> ""
            }
            isAxisCard(s) -> if (i == 0) "X" else "Y"
            else -> Bindings.slotLabel(if (i == 0) ANY_SLOT else i - 1)
        }
    }

    /** The lines that are one action with [line] for inheritance: the Swipe card's all (see [Inheritance.cardOf]), else itself. */
    fun groupOf(line: BindableInput): List<BindableInput> {
        val ls = line.sources.first()
        if (isAxisCard(ls) || isAxisLine(ls)) {
            val first = when (ls) {
                is InputSource.Finger -> InputSource.Finger(ls.id, FingerAxis.X)
                is InputSource.Surface -> ls.copy(input = SurfaceInput.MOTION_X)
                else -> ls
            }
            val card = cardsAll.firstOrNull { it.sources.first() == first } ?: return listOf(line)
            return linesOf(card)
        }
        val s = line.sources.first() as? InputSource.Surface ?: return listOf(line)
        if (!s.input.heldSwipe || s.zone != 0 || s.on != Trigger.HOLD) return listOf(line)
        val card = inputs.firstOrNull { isSwipeCard(it.sources.first()) && (it.sources.first() as InputSource.Surface).let { c -> c.fingers == s.fingers && c.id == s.id } }
            ?: BindableInput(SurfaceInput.HOLD_ANY.label, listOf(s.copy(input = SurfaceInput.HOLD_ANY)))
        return linesOf(card)
    }

    /** A Where of [card] that has zones (a swipe direction, a stick direction): its chips go in any zone; the others only in the first. */
    fun zoned(wi: BindableInput?): Boolean = (wi?.sources?.first() as? InputSource.Surface)?.input?.heldSwipe == true || stickDir(wi)

    /** [card]'s Wheres in zone [z]: each as that zone's input, null where it has none. */
    fun wheresIn(card: BindableInput, z: Int): List<BindableInput?> =
        if (z == 0) wheresOf(card) else wheresOf(card).map { wi -> if (zoned(wi)) zin(wi!!, z) else null }

    /** The input [chip] of [card]'s row maps (its trigger aside): its Where in its zone. */
    fun chipInput(card: BindableInput, chip: RowItem.Chip): BindableInput {
        val wi = wheresOf(card).getOrNull(chip.where) ?: card
        return if (chip.zone > 0) zin(wi, chip.zone) else wi
    }

    /** What the level above maps line [line] to (cleared ones left out), with their triggers. */
    fun parentOf(line: BindableInput): List<Faded> = parentOfInput(line).map { (t, x) -> Faded(t, x) } +
        Bindings.stickOuter(line)?.let { o -> parentOfInput(o).map { (t, x) -> Faded(t, x, zone = 1) } }.orEmpty()

    /** [line] and, for a stick direction, its outer zone: the inputs whose level-above chips it shows. */
    fun withOuter(line: BindableInput): List<BindableInput> = listOf(line) + listOfNotNull(Bindings.stickOuter(line))

    /** Every chip the level above maps on [card]'s lines that [over] still takes, by the input it fires on. */
    fun fadedOf(card: BindableInput, over: List<Mapping> = currentMappings): List<Pair<BindableInput, OutputTarget>> =
        groupOf(card).flatMap(::withOuter).flatMap { line -> parentOfInput(line, over).map { (t, x) -> trig(line, t) to x } }

    /** Where [from] (a mapped input, any trigger) is on [card]'s row, or null when it is not on it. */
    fun whereOn(card: BindableInput, from: InputSource): Int? {
        val base = firstZone(Triggers.base(from))
        return wheresOf(card).indexOfFirst { it?.sources?.first() == base }.takeIf { it >= 0 }
    }
    var dragged by remember { mutableStateOf<Dragged?>(null) }
    var dragPos by remember { mutableStateOf(Offset.Zero) }
    var liveOrder by remember { mutableStateOf<List<BindableInput>>(emptyList()) }
    val cardDrag = dragged as? Dragged.Card
    val shownGroups = groups.mapIndexed { g, list -> if (cardDrag?.group == g) liveOrder else list }
    val shown = shownGroups.flatten()
    val groupsNow by rememberUpdatedState(shownGroups)
    val shownNow by rememberUpdatedState(shown)
    var selectedSrc by remember(control.id) { mutableStateOf<InputSource?>(null) }
    // A line of a card can be selected (the Swipe card's ↑...): taps on the library add to it.
    val selected = shown.flatMap(::linesOf).firstOrNull { it.sources.first() == selectedSrc } ?: shown.firstOrNull()
    val selectedAllowed = remember(selected) { selected?.let(::allowedTargets).orEmpty() }

    var history by remember(control.id) { mutableStateOf(EditHistory(edited.read())) }
    var recent by remember { mutableStateOf(loadRecent(runtime)) }
    // The buzz chip being set up: its input, target and which of that target's chips (n).
    var hapticDraft by remember { mutableStateOf<Triple<BindableInput, OutputTarget, Int>?>(null) }
    var layerDraft by remember { mutableStateOf<Pair<BindableInput, OutputTarget.Layer>?>(null) }
    // An output that does nothing until it is set up (a sequence, typed text), and where it goes.
    var actionDraft by remember { mutableStateOf<Pair<BindableInput, OutputTarget>?>(null) }
    var setMenu by remember { mutableStateOf<MappingSet?>(null) }
    var capturing by remember { mutableStateOf(false) }
    var split by remember {
        mutableFloatStateOf(runtime.uiPref(PREF_SPLIT)?.toFloatOrNull()?.coerceIn(MIN_SPLIT, MAX_SPLIT) ?: 0.5f)
    }

    /** Makes what changed since the last step, if anything, a step of its own. */
    fun record() {
        history = history.record(edited.read())
    }

    // Whatever else is edited here (the label, a card's settings) is a step too, once it has been still for a moment.
    LaunchedEffect(edited.shown) {
        delay(UNDO_SETTLE_MS)
        record()
    }

    /** Shows [to], a step back or forward. */
    fun show(to: EditHistory?) {
        if (to == null) return
        // Its snackbar's Undo would undo the change before it.
        snackbar.currentSnackbarData?.dismiss()
        edited.restore(EditHistory.restored(to.now, edited.read()))
        history = to.copy(now = edited.read())
    }

    fun undoLast() {
        record()
        show(history.back())
    }

    fun redoLast() {
        record()
        show(history.forward())
    }

    /** Everything [edit] changes, wherever it is, as one Undo step, with [message] and its Undo in a snackbar. */
    fun step(message: String, edit: () -> Unit) {
        record()
        val before = history
        edit()
        record()
        if (history === before) return
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar(message, actionLabel = "Undo", duration = SnackbarDuration.Short)
            if (result == SnackbarResult.ActionPerformed) undoLast()
        }
    }

    // Each shown card's inputs ([cardInputs], set once it exists below), so [change] keeps a Buzz card buzzing.
    var cardGroups: () -> List<List<BindableInput>> = { emptyList() }

    /**
     * [next] is the edited set's view; undo keeps every set as it was. [alongside]: what else changes in the
     * same step, before the mappings do (a preset's settings).
     */
    fun change(next: List<Mapping>, message: String, keepBuzz: Boolean = true, alongside: () -> Unit = {}) {
        // A card with Buzz on keeps it for the chips added to it ([toggleBuzz] turns it off).
        val buzzed = if (!keepBuzz) next else cardGroups().filter { Bindings.buzzes(currentMappings, it) }
            .fold(next) { m, c -> Bindings.setBuzz(m, c, true) }
        // A zone left empty closes up: the ones after it move down.
        // Mapping something to a cleared action replaces the clear.
        val all = Inheritance.tidy(Bindings.compactZones(Bindings.viewSet(buzzed, currentSet)))
        step(message) {
            val prev = allMappings
            alongside()
            if (all != prev) emit(all)
        }
    }

    fun addRecent(t: OutputTarget) {
        recent = (listOf(t) + recent.filter { it != t }).take(MAX_RECENT)
        runtime.setUiPref(PREF_RECENT, prefJson.encodeToString(recentSerializer, recent))
    }

    /** The range a new chip of [t] starts with; null = none. */
    fun startRange(t: OutputTarget): AxisRange? = ChipEdit.startRange(t, sensLevel().gyro, sensLevel().touchpad.sensitivity)

    fun assign(input: BindableInput, t: OutputTarget) {
        if (!allows(allowedTargets(input), t)) return
        addRecent(t)
        var next = Bindings.addTarget(currentMappings, input, t)
        val start = startRange(t)
        if (start != null) {
            next = next.map { if (Bindings.belongs(it, input) && it.target == t && it.range == null) it.copy(range = start) else it }
        }
        change(
            next,
            "Mapped " + Describe.shortTarget(t) + " to " + actionTitle(currentControl, input),
        )
    }

    /** Adds [ts] (pressed together, "Press a key") to [input] in one step, in their order. */
    fun assignAll(input: BindableInput, ts: List<OutputTarget>) {
        val ok = ts.filter { allows(allowedTargets(input), it) }
        if (ok.isEmpty()) return
        if (ok.size == 1) return assign(input, ok[0])
        ok.forEach(::addRecent)
        val next = ok.fold(currentMappings) { m, t -> Bindings.addTarget(m, input, t) }
        change(next, "Mapped " + ok.joinToString(" + ") { Describe.shortTarget(it) } + " to " + actionTitle(currentControl, input))
    }

    /** Adds [t] to [input]; a layer action, an empty sequence and an empty text are set up first (a buzz is added as it is, its chip opens its settings). */
    fun pick(input: BindableInput, t: OutputTarget) {
        when {
            t is OutputTarget.Layer && t.set < 0 -> layerDraft = input to t
            ChipEdit.needsSetup(t) && allows(allowedTargets(input), t) -> actionDraft = input to t
            else -> assign(input, t)
        }
    }

    fun remove(input: BindableInput, t: OutputTarget, n: Int = 0) = change(
        Bindings.removeEntry(currentMappings, input, t, n),
        "Removed " + Describe.shortTarget(t) + " from " + actionTitle(currentControl, input),
    )


    // Drag & drop geometry, in root coordinates.
    val cardBounds = remember { mutableStateMapOf<InputSource, Rect>() }
    // Each card's row items (chips and dividers), by the card's source; read only by drag code.
    val itemBounds = remember { HashMap<Pair<InputSource, RowItem>, Rect>() }
    // Each card's sideways scrolling row and where it is, for scrolling it while dragging.
    val rowScrolls = remember { HashMap<InputSource, ScrollState>() }
    val rowBounds = remember { HashMap<InputSource, Rect>() }
    val zonesWork = zoneSettings != null && !(zoneSettings.dragStart && zoneSettings.holdMode == HoldMode.FROM_START)
    val zonesNow by rememberUpdatedState(zonesWork)
    var actionsBounds by remember { mutableStateOf(Rect.Zero) }
    var libraryBounds by remember { mutableStateOf(Rect.Zero) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val listState = rememberLazyListState()
    val density = LocalDensity.current

    // The Swipe card's lines, by source: a drag lands on the line under the finger.
    val lineBounds = remember { mutableStateMapOf<InputSource, Rect>() }
    // Each gyro axis card's Sensitivity line, by its source: a sensitivity chip dropped there makes the axis follow it.
    val sensBounds = remember { mutableStateMapOf<InputSource, Rect>() }
    // The gyro axis card whose Sensitivity line a dragged sensitivity chip is over.
    var sensHover by remember { mutableStateOf<BindableInput?>(null) }
    // The gyro axis card whose Sensitivity chip's Scale is being set.
    var sensDialog by remember { mutableStateOf<BindableInput?>(null) }

    /** [input]'s Sensitivity line (a gyro axis card's), or null. */
    fun sensRow(input: BindableInput): SensRow? {
        val g = input.sources.first() as? InputSource.Gyro ?: return null
        if (g.axis !in MotionAxis.shown) return null
        return settings?.sens?.invoke(input)
    }

    /** The gyro axis card whose Sensitivity line is under [p] and can follow [t], or null. */
    fun sensCardAt(p: Offset, t: OutputTarget): BindableInput? = shownNow.firstOrNull { c ->
        val g = c.sources.first() as? InputSource.Gyro
        g != null && sensBounds[g]?.contains(p) == true && sensLinkOf(t, g.axis) != null && sensRow(c) != null
    }


    /** The held swipe sources of [input]'s zoned Wheres (zone 0, Hold): their mappings make its zones. */
    fun zoneKeys(input: BindableInput): List<InputSource> =
        wheresOf(input).filter(::zoned).map { it!!.sources.first() }

    /** Something of [keys] is mapped, in any set and zone, with any trigger. */
    fun mapsAny(keys: List<InputSource>): Boolean =
        keys.isNotEmpty() && allMappings.any { m ->
            val b = (m.source as? InputSource.Surface)?.let { Triggers.base(it) } as? InputSource.Surface
            b != null && keys.contains(b.copy(zone = 0))
        }

    /** How many zones [input] (a held direction, or the Swipe card's directions) has, in any set (a stick direction 2, anything else 1). */
    fun zonesOf(input: BindableInput): Int {
        if (stickDir(input)) return 2
        val keys = zoneKeys(input)
        if (keys.isEmpty()) return 1
        return 1 + (allMappings.maxOfOrNull { m ->
            val s = m.source as? InputSource.Surface
            if (s != null && s.copy(zone = 0, on = Trigger.HOLD) in keys) s.zone else 0
        } ?: 0)
    }

    /** A held direction offers a next zone: something is mapped and there is room. */
    fun addsZone(input: BindableInput): Boolean =
        zonesNow && zonesOf(input) < TouchpadSettings.MAX_HOLD_ZONES && mapsAny(zoneKeys(input))

    /** A held direction with something mapped (any set): its row ends in a divider that opens the last zone's settings. */
    fun hasEnd(input: BindableInput): Boolean = zoneSettings != null && mapsAny(zoneKeys(input))

    /** Every input [card] shows chips of: its Wheres and zones, on each trigger (mapping any of them overrides the level above). */
    fun lineInputs(line: BindableInput): List<BindableInput> =
        (0 until zonesOf(line)).flatMap { z -> wheresIn(line, z).filterNotNull() }
            .flatMap { trigInputs(it).map { (_, ti) -> ti } }.distinctBy { it.sources }

    /** Every input [card] shows chips of, on all its lines (the Swipe card's directions are one action). */
    fun cardInputs(card: BindableInput): List<BindableInput> =
        groupOf(card).flatMap(::lineInputs).distinctBy { it.sources }

    cardGroups = { shownNow.map(::cardInputs) }

    /** The card Buzz switch: every chip of [input]'s card ticks the phone as it presses ([Mapping.buzz]), or none does. */
    fun toggleBuzz(input: BindableInput) {
        val ins = cardInputs(input)
        val on = !Bindings.buzzes(currentMappings, ins)
        change(
            Bindings.setBuzz(currentMappings, ins, on),
            (if (on) "Buzz on for " else "Buzz off for ") + actionTitle(currentControl, input),
            keepBuzz = false,
        )
    }

    /** The workspace's actions [card] shows (the Move card's X and Y), as its Inherit switch names them. */
    fun inheritCards(card: BindableInput): Set<InheritCard> =
        linesOf(card).flatMap(::withOuter).mapNotNullTo(HashSet()) { Inheritance.inheritCardOf(it.sources.first()) }

    /**
     * Whether [card] takes the workspace's chips (its Inherit switch), or null when it has none: not
     * a touch button's, in a layer (which shows only its own), or the workspace maps nothing on it.
     */
    fun inheritOf(card: BindableInput): Boolean? {
        if (!inheritSwitches || editSet != MappingSet.BASE) return null
        val keys = inheritCards(card)
        if (inheritable.none { Inheritance.inheritCardOf(it.source) in keys }) return null
        return currentControl.inherit.containsAll(keys)
    }

    /** Turns [card]'s Inherit switch over, as one Undo step. */
    fun toggleInherit(card: BindableInput) {
        val keys = inheritCards(card)
        val before = currentControl
        val on = !before.inherit.containsAll(keys)
        step((if (on) "Inherits the workspace: " else "Stopped inheriting: ") + actionTitle(before, card)) {
            onControlChange?.invoke { c -> c.copy(inherit = if (on) c.inherit + keys else c.inherit - keys) }
        }
    }

    /** Every input the cards show chips of, a physical button's gyro cards too: each card's Wheres and zones, on each trigger. */
    fun bulkInputs(): List<BindableInput> = (inputs + physicalMotionId?.let { Bindings.gyroInputs(it) }.orEmpty()).filterNot(Bindings::isTriggerOf).flatMap(::lineInputs).distinctBy { it.sources }

    /** [input] maps nothing here, so it does not do what the level above maps it to (a clear on its Hold overrides it all). */
    fun clear(input: BindableInput) {
        // Its own chips go, and each of the level above's gets an Off (Override): it does nothing,
        // and what the level above adds later still shows.
        val bare = cardInputs(input).fold(currentMappings) { m, ti -> Bindings.setTargets(m, ti, emptyList()) }
        change(withOffs(bare, fadedOf(input, bare)), "Cleared " + actionTitle(currentControl, input))
    }

    /** [input] follows the level above again: its own mappings here go. */
    fun follow(input: BindableInput) = change(
        cardInputs(input).fold(currentMappings) { m, ti -> Bindings.setTargets(m, ti, emptyList()) },
        actionTitle(currentControl, input) + " follows " + parentName,
    )

    /** The card [line] belongs to: the Swipe card for one of its lines, else itself. */
    fun cardOf(line: BindableInput): BindableInput =
        shownNow.firstOrNull { c -> linesOf(c).any { it.sources == line.sources } } ?: line

    /** Every input [card] may map: its lines', Wheres', zones' and Whens'. */
    fun cardSlots(card: BindableInput): List<BindableInput> =
        MappingPresets.allInputs(groupOf(card).flatMap { wheresOf(it).filterNotNull() })

    /** [p] may go onto [card] (a button preset onto the control, whatever card). */
    fun presetFits(p: MapPreset, card: BindableInput?): Boolean = when (p.level) {
        PresetLevel.CHIP -> card != null && allows(allowedTargets(card), p.chips.single().target)
        PresetLevel.CARD -> card != null && MappingPresets.kindOf(cardOf(card)) == p.kind
        PresetLevel.BUTTON -> true
    }

    /**
     * [m] with the own chips of [cards] that only repeat what the level above maps there taken
     * away: those cards follow it again instead of showing an override that changes nothing.
     */
    fun followSame(m: List<Mapping>, cards: List<BindableInput>): List<Mapping> {
        if (currentSet != MappingSet.BASE) return m
        return cards.fold(m) { acc, card ->
            val all = cardInputs(card)
            val own = all.map { Bindings.entries(acc, it) }
            if (own.all { it.isEmpty() } || own != all.map { Bindings.entries(parentView, it) }) acc
            else all.fold(acc) { a, ti -> Bindings.setTargets(a, ti, emptyList()) }
        }
    }

    /** The settings [p] can bring to this control (its card's, or all for a button preset); empty = none. */
    fun presetSettings(p: MapPreset): Set<String> {
        val from = p.control ?: return emptySet()
        if (physical || control.isTouchpadStandIn || onControlChange == null || workspace == null) return emptySet()
        val keys = when (p.level) {
            PresetLevel.CARD -> p.kind?.let(MappingPresets::cardSettings).orEmpty()
            PresetLevel.BUTTON -> MappingPresets.BUTTON_SETTINGS
            PresetLevel.CHIP -> emptySet()
        }
        return if (from.kind == control.kind) keys else emptySet()
    }

    /**
     * Applies [p] to [card] (a chip or card preset) or the whole control (a button preset): added
     * beside what is there, or [replace]-ing it; [withSettings]: with the settings it brings,
     * written only where they change something. Chips that just repeat the level above follow it.
     */
    fun applyPreset(p: MapPreset, card: BindableInput?, replace: Boolean, withSettings: Boolean) {
        val brought = brought(p)
        val next = when (p.level) {
            PresetLevel.CHIP -> {
                val c = card ?: return
                val ch = brought.chips.single()
                val base = if (!replace) currentMappings
                else cardInputs(cardOf(c)).fold(currentMappings) { m, ti -> Bindings.setTargets(m, ti, emptyList()) }
                val now = Bindings.entries(base, c)
                val e = Bindings.Entry(ch.target, ch.options, ch.range, ch.perDp)
                if (now.any { it.target == e.target && it.shape == e.shape }) base else Bindings.setEntries(base, c, now + e)
            }
            PresetLevel.CARD -> MappingPresets.place(currentMappings, brought.chips, cardSlots(cardOf(card ?: return)), replace)
            PresetLevel.BUTTON -> MappingPresets.place(currentMappings, brought.chips, controlInputs, replace, ::placeOf, keepFingers = true)
        }
        val cards = if (p.level == PresetLevel.BUTTON || card == null) inputs.filterNot(Bindings::isTriggerOf) else listOf(cardOf(card))
        val keys = if (withSettings) presetSettings(p) else emptySet()
        val from = brought.control
        val ws = workspace?.copy(namedSens = brought.workspace.namedSens, sliders = brought.workspace.sliders)
        val before = currentControl
        val changed = from != null && ws != null && keys.isNotEmpty() && MappingPresets.applySettings(before, from, keys, ws) != before
        change(
            followSame(next, cards),
            (if (replace) "Replaced with " else "Added ") + p.label + if (changed) " and its settings" else "",
        ) {
            bringSens(p)
            if (changed) onControlChange?.invoke { MappingPresets.applySettings(it, from!!, keys, ws!!) }
        }
    }

    /** A preset asking Add or Replace, for a card (null: the whole control). */
    var presetAsk by remember { mutableStateOf<Pair<MapPreset, BindableInput?>?>(null) }

    /** A preset being named before it is saved: its title, the name offered, and what saves it. */
    var naming by remember { mutableStateOf<Triple<String, String, (String) -> Unit>?>(null) }

    /** Asks for a preset's name ([title], [initial] offered), then [save]s it. */
    fun askName(title: String, initial: String, save: (String) -> Unit) {
        naming = Triple(title, initial, save)
    }

    /** The card whose faded chip maps [from] (one of a card's Wheres on one of its triggers). */
    fun inheritedCard(from: BindableInput): BindableInput? =
        shownNow.flatMap(::linesOf).firstOrNull { line -> trigInputs(line).any { (_, ti) -> ti.sources == from.sources } }

    /** Every action the level above maps follows it again. */
    fun followAll() {
        val overridden = bulkInputs().filter { Bindings.targets(parentView, it).isNotEmpty() && Bindings.targets(currentMappings, it).isNotEmpty() }
        change(
            overridden.fold(currentMappings) { m, input -> Bindings.setTargets(m, input, emptyList()) },
            "Every action follows " + parentName,
        )
    }

    /** Every action does nothing: its own mappings gone, each of the level above's chips stopped (Off). */
    fun clearAll() = change(
        bulkInputs().fold(currentMappings) { m, input ->
            val bare = Bindings.setTargets(m, input, emptyList())
            withOffs(bare, parentOfInput(input, bare).map { (t, x) -> trig(input, t) to x })
        },
        "Cleared every action",
    )

    /** Each of [ti]'s chips in the edited set: its target and its place among those of that target. */
    fun chipsOf(ti: BindableInput, each: (OutputTarget, Int) -> Unit) {
        val seen = HashMap<OutputTarget, Int>()
        for (e in Bindings.entries(currentMappings, ti)) {
            val n = seen[e.target] ?: 0
            seen[e.target] = n + 1
            each(e.target, n)
        }
    }

    /** The options of [chip] of [card] in [m], with its button's How where it follows it; null = none, or not there. */
    fun chipOptions(m: List<Mapping>, card: BindableInput, chip: RowItem.Chip): MapOptions? {
        val ti = trig(chipInput(card, chip), chip.trigger)
        val o = Bindings.entry(m, ti, chip.target, chip.n)?.options
        val src = ti.sources.firstOrNull() ?: return o
        val (h, n) = buttonHowOf(src) ?: return o
        return ButtonHow.options(o, chip.target, src, h, n)
    }

    /** A chip's range as its text shows it ("10–85 %"), or null. */
    fun chipRangeText(m: List<Mapping>, card: BindableInput, chip: RowItem.Chip): String? {
        val e = Bindings.entry(m, trig(chipInput(card, chip), chip.trigger), chip.target, chip.n) ?: return null
        val r = e.range ?: return null
        return when (chip.target) {
            is OutputTarget.PadAxis -> "%.0f–%.0f %%".format(r.from * 100, r.to * 100)
            is OutputTarget.GyroSens -> {
                val c = sensLevel().gyro.gameCountsPer360
                if (c > 0f) "%.2f–%.2f".format(GameSens.rws(r.from, c), GameSens.rws(r.to, c)) else "%.1f–%.1f".format(r.from, r.to)
            }
            is OutputTarget.TouchSens -> "%.2f–%.2f".format(r.from, r.to)
            OutputTarget.TapTime, is OutputTarget.GyroGlide -> "%.0f–%.0f ms".format(r.from, r.to)
            is OutputTarget.TiltRange -> "%.0f–%.0f°".format(r.from, r.to)
            else -> null
        }
    }

    /** [input]'s row as mapped: each zone's chips of the edited set, divided, then the end divider. */
    fun rowOf(input: BindableInput): List<RowItem> = buildList {
        for (z in 0 until zonesOf(input)) {
            if (z > 0) add(RowItem.Divider(z))
            // Its own chips, then its other Wheres' (Area and Outside in zone 1; the Swipe card's directions in every zone).
            wheresIn(input, z).forEachIndexed { w, wi ->
                if (wi != null) for ((tr, ti) in trigInputs(wi)) chipsOf(ti) { t, n -> add(RowItem.Chip(z, t, tr, w, n)) }
            }
        }
        if (hasEnd(input)) add(RowItem.End)
    }

    /** The dragged chip or divider, if it is in [input]'s row: left out of it while carried. */
    fun carried(input: BindableInput): RowItem? = when (val d = dragged) {
        is Dragged.Target -> d.from?.takeIf { !d.inherited }?.let { f ->
            val s0 = f.sources.first()
            val zone = zoneOfSource(s0)
            val tr = Triggers.of(s0)
            whereOn(input, s0)?.let { w -> RowItem.Chip(if (w == 0 || zoned(wheresOf(input).getOrNull(w))) zone else 0, d.target, tr, w, d.n) }
        }

        is Dragged.Divider -> if (d.card.sources.first() == input.sources.first()) RowItem.Divider(d.k) else null
        else -> null
    }

    /** [card]'s lines map something themselves, here or (in a layer) in Base: the level above's are then not shown. */
    fun groupOwns(card: BindableInput): Boolean {
        val all = groupOf(card).flatMap(::lineInputs)
        return all.any { ti -> Bindings.targets(view, ti).isNotEmpty() } ||
            (editSet != MappingSet.BASE && all.any { ti -> Bindings.targets(mappings, ti).isNotEmpty() })
    }

    /** Line [line] of the Swipe card shows: it has chips or dividers, or the level above's faded chips. */
    fun lineShown(line: BindableInput, @Suppress("UNUSED_PARAMETER") owns: Boolean): Boolean =
        rowOf(line).isNotEmpty() || (editSet == MappingSet.BASE && parentOf(line).isNotEmpty())

    /**
     * The Swipe card's new line, shown under its lines while a target is dragged: the first direction
     * that shows no line yet (↑ → ↓ ←, then Any); a target dropped there opens its settings to pick the
     * direction. Null for any other card, or when every direction already has its line.
     */
    fun newLineOf(card: BindableInput): BindableInput? {
        val lines = linesOf(card)
        if (lines.size == 1) return null
        val owns = groupOwns(card)
        val order = if (isAxisCard(card.sources.first())) lines else lines.drop(1) + lines.first()
        return order.firstOrNull { !lineShown(it, owns) }
    }

    /** The card (or the line of the Swipe card) under [p]: the line it is on, else the Swipe card's new line. */
    fun cardAt(p: Offset): BindableInput? {
        if (!actionsBounds.contains(p)) return null
        val card = shownNow.firstOrNull { cardBounds[it.sources.first()]?.contains(p) == true } ?: return null
        val lines = linesOf(card)
        if (lines.size == 1) return card
        val placed = lines.filter { lineBounds[it.sources.first()] != null }
        return placed.firstOrNull { lineBounds[it.sources.first()]!!.contains(p) }
            ?: newLineOf(card)?.takeIf { dragged is Dragged.Target }
            ?: placed.minByOrNull { abs(lineBounds[it.sources.first()]!!.center.y - p.y) } ?: card
    }

    /** Where a chip or divider being dragged lands: a card and the index in its row (without the carried item). */
    var landing by remember { mutableStateOf<Pair<BindableInput, Int>?>(null) }

    /** Zone of index [at] in [row]: how many dividers come before it. */
    fun zoneIn(row: List<RowItem>, at: Int) = row.take(at).count { it is RowItem.Divider || it is RowItem.End }

    /**
     * Updates [landing] from the finger: in the card under it, after every row item whose centre
     * is left of it (scrolled away ones too). Past
     * the end divider is a new zone, while there is room for one.
     */
    fun place() {
        val d = dragged
        // Over a gyro card's Sensitivity line, a sensitivity chip lands there, not among its chips.
        val sh = (d as? Dragged.Target)?.let { sensCardAt(dragPos, it.target) }
        if (sh != sensHover) {
            if (sh != null) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            sensHover = sh
        }
        if (sh != null) {
            landing = null
            return
        }
        val card = when (d) {
            is Dragged.Target -> cardAt(dragPos)?.takeIf { allows(allowedTargets(it), d.target) }
            is Dragged.Divider -> cardAt(dragPos)?.takeIf { it.sources.first() == d.card.sources.first() }
            else -> null
        }
        if (card == null) {
            landing = null
            return
        }
        val src = card.sources.first()
        val c = carried(card)
        val row = rowOf(card).filter { it != c }
        val p = dragPos
        var at = row.count { item ->
            val r = itemBounds[src to item] ?: return@count false
            r.center.x < p.x
        }
        val end = row.indexOf(RowItem.End)
        if (end >= 0) at = at.coerceAtMost(if (d is Dragged.Target && addsZone(card)) end + 1 else end)
        val next = card to at
        if (next != landing) {
            if (landing != null) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            landing = next
        }
    }

    /** [card]'s row as it shows now: without the carried item, with the landing spot. */
    fun liveRow(card: BindableInput): List<RowItem> {
        val c = carried(card)
        val row = rowOf(card).filter { it != c }
        val l = landing
        if (l == null || l.first.sources.first() != card.sources.first()) return row
        return row.toMutableList().apply { add(l.second.coerceIn(0, size), RowItem.Landing) }
    }

    /**
     * [m] (the edited set's view) with [card]'s chips as [row] has them: each in the zone of the
     * dividers before it, in its order. Zones left empty close up in [change]. A chip stays as it
     * is where [m] maps it ([RowItem.Chip.zone] is where it came from), one with no How of its own still
     * following its button's; one with an entry of its own is mapped as that. Exact duplicates (same target and How on
     * one When) are kept once.
     */
    fun withRow(m: List<Mapping>, card: BindableInput, row: List<RowItem>): List<Mapping> {
        val lists = mutableListOf(mutableListOf<RowItem.Chip>())
        for (item in row) when (item) {
            is RowItem.Chip -> lists.last().add(item)
            is RowItem.Divider, RowItem.End -> lists.add(mutableListOf())
            RowItem.Landing -> {}
        }
        var out = m
        for (z in 0 until maxOf(lists.size, zonesOf(card)).coerceAtMost(TouchpadSettings.MAX_HOLD_ZONES)) {
            val chips = lists.getOrNull(z).orEmpty()
            // Each trigger's chips keep their options; a chip moved within the card keeps its trigger.
            val wheres = wheresIn(card, z)
            for ((w, wi) in wheres.withIndex()) for ((tr, ti) in trigInputs(wi ?: continue)) {
                val here = chips.filter { it.trigger == tr && it.where == w }
                // Moved here from another zone or Where: as it was there.
                out = Bindings.setEntries(out, ti, here.map { c ->
                    c.entry ?: Bindings.entry(m, trig(chipInput(card, c), c.trigger), c.target, c.n) ?: Bindings.Entry(c.target, null)
                })
            }
        }
        return out
    }

    /** The chip whose settings are open, with its card. */
    var chipDialog by remember { mutableStateOf<Pair<BindableInput, RowItem.Chip>?>(null) }

    /** A faded chip tapped or dragged out (the input it fires on, its output): Override or Replace? */
    var fadedAsk by remember { mutableStateOf<Pair<BindableInput, OutputTarget>?>(null) }

    /**
     * When [input]'s triggers fire, for those it maps (Hold left out): "Tap: at lift before 400 ms ·
     * Long press: from 400 ms"; null when it maps none or has no timings.
     */
    fun timingLine(input: BindableInput): String? {
        // The Swipe card: its directions' too, each trigger once.
        val all = groupOf(input).flatMap { trigInputs(it) }
        val tis = all.filter { (t, ti) ->
            t != Trigger.HOLD && Bindings.targets(view, ti).any { it != OutputTarget.NoOutput }
        }.distinctBy { it.first }
        if (tis.isEmpty()) return null
        val (long, double) = timing(input) ?: return null
        val doubleTargets = Bindings.targets(view, trig(input, Trigger.DOUBLE_TAP)).toSet()
        val waits = !Triggers.isSwipe(input.sources.first()) && doubleTargets.isNotEmpty() && doubleTargets != Bindings.targets(view, trig(input, Trigger.TAP)).toSet()
        val swipe = Triggers.isSwipe(input.sources.first())
        return tis.joinToString(" · ") { (t, _) ->
            trigLabel(input, t) + ": " + when (t) {
                Trigger.HOLD, Trigger.PRESS -> ""
                Trigger.TAP -> if (swipe) "as you swipe" else "at lift before $long ms" + if (waits) ", after a $double ms wait" else ""
                Trigger.LONG_PRESS -> "from $long ms"
                Trigger.RELEASE -> "every lift"
                Trigger.DOUBLE_TAP -> (if (swipe) "2nd swipe" else "2nd touch") + " within $double ms"
            }
        }
    }

    val hovered by remember { derivedStateOf { if (dragged is Dragged.Target || dragged is Dragged.Preset) cardAt(dragPos) else null } }
    var zoneDialog by remember { mutableStateOf<Pair<BindableInput, Int?>?>(null) }
    var actionDialog by remember { mutableStateOf<BindableInput?>(null) }

    /** The settings of [card]'s Area and Outside while they map something: on its gear. */
    fun areaGears(card: BindableInput): List<@Composable () -> Unit> =
        wheresOf(card).drop(1).filterNotNull().filter { wi ->
            trigInputs(wi).any { (_, ti) -> Bindings.targets(view, ti).isNotEmpty() }
        }.mapNotNull { settings?.action?.invoke(it) }
    var sharedOpen by remember { mutableStateOf(false) }

    /** What [input]'s gear opens: its own settings, or a held direction's zones; null = no gear. */
    fun gearOf(input: BindableInput): (() -> Unit)? {
        if (settings?.action?.invoke(input) != null) return { actionDialog = input }
        if (areaGears(input).isNotEmpty()) return { actionDialog = input }
        if (wheresOf(input).filterNotNull().flatMap { trigInputs(it) }.any { (t, ti) ->
                Bindings.targets(view, ti).any { it is OutputTarget.Key } ||
                    (t != Trigger.HOLD && Bindings.targets(view, ti).isNotEmpty() && settings?.action?.invoke(ti) != null)
            }) return { actionDialog = input }
        if (onZoneSettings != null && zonesNow && mapsAny(zoneKeys(input))) {
            return { zoneDialog = input to null }
        }
        return null
    }

    fun startDrag(d: Dragged, at: Offset) {
        dragged = d
        dragPos = at
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    /** The handle of a card: drags the card within its group. */
    fun startCardDrag(input: BindableInput, at: Offset) {
        val src = input.sources.first()
        val g = groupsNow.indexOfFirst { list -> list.any { it.sources.first() == src } }
        if (g < 0) return
        liveOrder = groupsNow[g]
        // The card being moved is the selected one.
        selectedSrc = src
        startDrag(Dragged.Card(input, g), at)
    }

    /**
     * Puts the dragged card after every card of its group whose centre is above the finger. Only
     * cards on screen count: one scrolled away stays on its side until auto-scroll brings it back.
     */
    fun reorder() {
        val d = dragged as? Dragged.Card ?: return
        val at = liveOrder.indexOf(d.input)
        if (at < 0) return
        val others = liveOrder.filter { it != d.input }
        val to = others.withIndex().count { (i, o) ->
            val c = cardBounds[o.sources.first()]?.takeIf { b -> b.overlaps(actionsBounds) }?.center?.y
            if (c == null) i < at else c < dragPos.y
        }
        if (to == at) return
        // Keeps the list where it is: by default it follows a moved first visible card.
        listState.requestScrollToItem(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
        liveOrder = others.toMutableList().apply { add(to, d.input) }
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    fun moveDrag(to: Offset) {
        dragPos = to
        reorder()
        place()
    }

    fun cancelDrag() {
        dragged = null
        landing = null
        sensHover = null
        liveOrder = emptyList()
    }

    fun endDrag() {
        val d = dragged ?: return
        place()
        // A sensitivity chip dropped on a gyro card's Sensitivity line: the axis follows it (Scale 1).
        val sh = sensHover
        // A Sensitivity line's own chip: onto another card's line it moves there (its Scale kept),
        // onto the library it is unmapped (the axis follows the level above again), elsewhere it stays.
        val sf = (d as? Dragged.Target)?.sensFrom
        if (sf != null) {
            val from = sensRow(sf)
            val own = from?.link
            if (from != null && own != null) {
                if (sh != null && sh.sources.first() != sf.sources.first()) {
                    val g = sh.sources.first() as InputSource.Gyro
                    val to = sensRow(sh)
                    val link = sensLinkOf(d.target, g.axis)
                    if (to != null && link != null) {
                        step("Moved " + Describe.shortTarget(d.target)) {
                            from.set(null)
                            to.set(link.copy(scale = own.scale))
                        }
                        selectedSrc = sh.sources.first()
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    }
                } else if (libraryBounds.contains(dragPos)) {
                    step("Removed " + Describe.shortTarget(d.target)) { from.set(null) }
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                }
            }
            cancelDrag()
            return
        }
        if (d is Dragged.Target && sh != null) {
            val g = sh.sources.first() as InputSource.Gyro
            val link = sensLinkOf(d.target, g.axis)
            val row = sensRow(sh)
            if (link != null && row != null) {
                // One Undo step: the axis following it, and the chip leaving the card it came from.
                val moved = d.from?.takeIf { !d.inherited }
                step("Mapped " + Describe.shortTarget(d.target)) {
                    bringSens(d.preset)
                    row.set(link)
                    if (moved != null) {
                        val next = Bindings.removeEntry(currentMappings, moved, d.target, d.n)
                        emit(Inheritance.tidy(Bindings.compactZones(Bindings.viewSet(next, currentSet))))
                    }
                }
                if (d.from == null) addRecent(d.target)
                selectedSrc = sh.sources.first()
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            }
            cancelDrag()
            return
        }
        val l = landing
        var done = false
        when (d) {
            is Dragged.Target -> {
                val from = d.from
                if (l != null) {
                    val (card, at) = l
                    // Dropped on the Swipe card's new line: its settings open, to pick its direction.
                    val onNewLine = groupOf(card).size > 1 && newLineOf(groupOf(card).first())?.sources?.first() == card.sources.first()
                    // Where something lands is the selected card from then on.
                    selectedSrc = card.sources.first()
                    val c = carried(card)
                    val row = rowOf(card).filter { it != c }.toMutableList()
                    val i = at.coerceIn(0, row.size)
                    val zone = zoneIn(row, i)
                    // A chip keeps its Where on its own card (Area and Outside in zone 1 only); anything else
                    // lands on the line itself.
                    val w0 = (c as? RowItem.Chip)?.where ?: from?.let { whereOn(card, it.sources.first()) } ?: 0
                    val w = if (zone > 0 && !zoned(wheresOf(card).getOrNull(w0))) 0 else w0
                    val zi = wheresIn(card, zone).getOrNull(w) ?: zin(card, zone)
                    if (from == null && ((d.target as? OutputTarget.Layer)?.set?.let { it < 0 } == true || ChipEdit.needsSetup(d.target))) {
                        pick(zi, d.target)
                    } else {
                        if (from == null) addRecent(d.target)
                        // A chip keeps its trigger where the card offers it; a new one is Hold.
                        val tr0 = when {
                            c != null -> (c as? RowItem.Chip)?.trigger ?: Trigger.HOLD
                            from != null -> Triggers.of(from.sources.first())
                            else -> Trigger.HOLD
                        }.takeIf { it in Bindings.triggersOf(zi) } ?: Trigger.HOLD
                        // A new one already mapped there goes to the next When that does not map it yet
                        // (On touch Crouch, then Long press Crouch), its settings opened to pick When and How.
                        // A moved chip stays as it is, its range too; a chip preset's comes as saved; a new one
                        // starts as a tap on the library adds it.
                        val kept = from?.let { f ->
                            (if (d.inherited) null else Bindings.entry(currentMappings, f, d.target, d.n))
                                ?: Bindings.entries(parentView, f).firstOrNull { it.target == d.target }
                        } ?: d.entry
                        val entry = kept?.copy(buzz = c != null && kept.buzz) ?: Bindings.Entry(d.target, null, startRange(d.target))
                        // Alike: the same How, whether a chip's own or its button's.
                        fun shapeOn(e: Bindings.Entry, t: Trigger): Pair<How, Int> {
                            val s = trig(zi, t).sources.first()
                            val (how, repeat) = buttonHowOf(s) ?: (null to 1)
                            return ChipEdit.shapeOn(e, s, how, repeat)
                        }
                        fun maps(t: Trigger) = Bindings.entries(currentMappings, trig(zi, t)).any { it.target == d.target && shapeOn(it, t) == shapeOn(entry, t) }
                        val fresh = if (from == null && maps(tr0)) Bindings.triggersOf(zi).firstOrNull { !maps(it) } else null
                        val tr = fresh ?: tr0
                        val base = if (from == null || c != null || d.inherited) currentMappings else Bindings.removeEntry(currentMappings, from, d.target, d.n)
                        // Already there alike (same When and How): just moved there, not twice.
                        val twin = row.indexOfFirst {
                            it is RowItem.Chip && it.target == d.target && it.trigger == tr && it.where == w &&
                                (chipOptions(base, card, it) ?: MapOptions()).shape == shapeOn(entry, tr)
                        }
                        var to = i
                        if (c == null && twin >= 0 && zoneIn(row, twin) == zone) {
                            row.removeAt(twin)
                            if (twin < i) to--
                        }
                        row.add(to.coerceIn(0, row.size), RowItem.Chip(zone, d.target, tr, w, entry = entry))
                        // A faded chip dropped on a card is mapped there as its own (on its own card, that replaces it).
                        val placed = withRow(base, card, row)
                        change(
                            Inheritance.tidy(placed),
                            (if (from == null || d.inherited) "Mapped " else "Moved ") + Describe.shortTarget(d.target) + " to " + actionTitle(currentControl, zi),
                        ) { bringSens(d.preset) }
                        if (fresh != null || onNewLine) chipDialog = card to RowItem.Chip(zone, d.target, tr, w,
                            Bindings.entries(placed, trig(zi, tr)).filter { it.target == d.target }.indexOfFirst { it.shape == entry.shape }.coerceAtLeast(0))
                    }
                    done = true
                } else if (from != null && libraryBounds.contains(dragPos)) {
                    // Dropped back on the library it goes; anywhere else it stays. A faded chip asks
                    // whether to stop it (Override) or make it its own (Replace).
                    if (d.inherited) fadedAsk = from to d.target else remove(from, d.target, d.n)
                    done = true
                }
            }

            is Dragged.Divider -> if (l != null) {
                val (card, at) = l
                val row = rowOf(card).filter { it != carried(card) }.toMutableList()
                row.add(at.coerceIn(0, row.size), RowItem.Divider(d.k))
                // A chip passed into a later zone fires on Hold there when that zone doesn't offer its trigger
                // (a Quick or Double swipe), as a dropped chip does: with the settings it had.
                val moved = row.mapIndexed { j, item ->
                    val z = zoneIn(row, j)
                    if (item !is RowItem.Chip || z == 0) return@mapIndexed item
                    val entry = Bindings.entry(currentMappings, trig(chipInput(card, item), item.trigger), item.target, item.n)
                    when {
                        !zoned(wheresOf(card).getOrNull(item.where)) -> item.copy(where = 0, trigger = Trigger.HOLD, entry = entry)
                        item.trigger !in Bindings.triggersOf(zin(card, z)) -> item.copy(trigger = Trigger.HOLD, entry = entry)
                        else -> item
                    }
                }
                change(withRow(currentMappings, card, moved), "Moved a zone divider of " + actionTitle(currentControl, card))
                done = true
            }

            // A card preset onto a card of its kind, a button preset anywhere on the cards: Add or Replace?
            is Dragged.Preset -> if (d.preset.level == PresetLevel.BUTTON) {
                if (actionsBounds.contains(dragPos)) {
                    presetAsk = d.preset to null
                    done = true
                }
            } else {
                cardAt(dragPos)?.let(::cardOf)?.takeIf { presetFits(d.preset, it) }?.let { c ->
                    selectedSrc = c.sources.first()
                    presetAsk = d.preset to c
                    done = true
                }
            }

            is Dragged.Card -> {
                val keys = liveOrder.map { orderKey(currentControl, it) }
                saveOrder(keys + order.filter { it !in keys }, byHand = true)
            }
        }
        if (done) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        cancelDrag()
    }

    val trackMove by rememberUpdatedState<(Offset) -> Unit> { moveDrag(it) }
    val trackEnd by rememberUpdatedState<() -> Unit> { endDrag() }
    val trackCancel by rememberUpdatedState<() -> Unit> { cancelDrag() }

    // While dragging near the top or bottom of the actions pane, scroll it; faster closer to the edge.
    // A card may be pulled past the edge (full speed); targets and chips scroll only inside the pane.
    val dragging = dragged != null
    LaunchedEffect(dragging) {
        if (!dragging) return@LaunchedEffect
        val edge = with(density) { 64.dp.toPx() }
        val maxStep = with(density) { 18.dp.toPx() }
        val rowEdge = with(density) { 48.dp.toPx() }
        while (true) {
            withFrameNanos { }
            val b = actionsBounds
            val p = dragPos
            val card = dragged is Dragged.Card
            if (p.x !in b.left..b.right || (!card && !b.contains(p))) continue
            val f = when {
                p.y < b.top + edge -> -((b.top + edge - p.y) / edge).coerceAtMost(1f)
                p.y > b.bottom - edge -> ((p.y - (b.bottom - edge)) / edge).coerceAtMost(1f)
                else -> 0f
            }
            if (f != 0f) listState.scrollBy(f * abs(f) * maxStep)
            // Near the left or right end of the row it lands in, scroll that row.
            landing?.first?.sources?.first()?.let { src ->
                val rb = rowBounds[src] ?: return@let
                val sc = rowScrolls[src] ?: return@let
                val h = when {
                    p.x < rb.left + rowEdge -> -((rb.left + rowEdge - p.x) / rowEdge).coerceAtMost(1f)
                    p.x > rb.right - rowEdge -> ((p.x - (rb.right - rowEdge)) / rowEdge).coerceAtMost(1f)
                    else -> 0f
                }
                if (h != 0f) sc.scrollBy(h * abs(h) * maxStep)
            }
            reorder()
            place()
        }
    }

    // Worked out once per edit, while the editor is open.
    val facts = rememberControlFacts(level ?: workspace ?: edited.shown.workspace(edited.index), control, editSet, mappings, parentView, control.physicalDevice, controlInputs, physicalTimings)

    /** A tap on check [c]: selects and shows the card it is about; for a tap that waits also the card's Tap time. */
    fun goTo(c: MappingCheck) {
        c.set?.let { if (it != editSet && c.source == null) onEditSet(it) }
        val src = c.source ?: return
        val at = shown.indexOfFirst { card -> linesOf(card).any { whereOn(it, src) != null } }
        if (at < 0) {
            // On another list (a finger count's, the gyro's, the wheel's): that list, with it selected.
            if (surfaceCards || physicalMotionId != null) fingers = when (src) {
                is InputSource.Surface -> src.fingers
                is InputSource.WheelSlot -> SLIDE_LIST
                is InputSource.Gyro -> 0
                else -> 1
            }
            selectedSrc = src
            return
        }
        val line = linesOf(shown[at]).first { whereOn(it, src) != null }
        selectedSrc = line.sources.first()
        if (c.kind == CheckKind.TAP_WAITS) gearOf(shown[at])?.invoke()
        val heads = 1 + (if (control.kind == TouchKind.STICK && !physical) 1 else 0) + (if (surfaceCards || physicalMotionId != null) 1 else 0)
        scope.launch { listState.animateScrollToItem(heads + at) }
    }

    /** Applies check [c]'s fix, as one Undo step. */
    fun fix(c: MappingCheck) = step(c.fixLabel ?: c.text) { emit(allMappings + c.fix) }

    val colors = MaterialTheme.colorScheme
    val actionsPane: @Composable () -> Unit = {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().onGloballyPositioned { c ->
                val b = c.boundsInRoot()
                if (b != actionsBounds) actionsBounds = b
            },
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "readout") {
                ControlReadout(facts.summary, facts.checks, ::goTo, ::fix, Modifier.animateItem())
            }
            if (control.kind == TouchKind.STICK && !physical) {
                item(key = "presets") {
                    Row(
                        Modifier.animateItem().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        for (p in Bindings.StickPreset.entries) {
                            FilterChip(
                                selected = presetMatches(view, inputs, p),
                                onClick = { presets.firstOrNull { it.stick == p }?.let { presetAsk = it to null } },
                                label = { Text(p.label) },
                            )
                        }
                    }
                }
            }
            shownGroups.forEachIndexed { g, list ->
                if (!surfaceCards && physicalMotionId != null) {
                    item(key = "header$g") {
                        Column(Modifier.animateItem(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                FilterChip(selected = fingers != 0, onClick = { fingers = 1 }, label = { Text("Button") })
                                FilterChip(selected = fingers == 0, onClick = { fingers = 0 }, label = { Text("Gyro") })
                            }
                            if (fingers == 0) {
                                Text(
                                    "While this is held: a gyro axis it maps does that instead of what the workspace maps it to " +
                                        "(faded until it maps its own); its gear sets the axis's sensitivity while held.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                if (surfaceCards) {
                    item(key = "header$g") {
                        Column(
                            Modifier.animateItem().padding(top = if (g == 0) 0.dp else 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                for (n in 1..4) {
                                    FilterChip(
                                        selected = fingers == n,
                                        onClick = { fingers = n },
                                        label = { Text(if (n == 1) "1 finger" else n.toString() + " fingers") },
                                    )
                                }
                                if (physicalInputs == null) {
                                    FilterChip(selected = fingers == 0, onClick = { fingers = 0 }, label = { Text("Gyro") })
                                }
                                if (ownOrder) {
                                    FilterChip(selected = fingers == SLIDE_LIST, onClick = { fingers = SLIDE_LIST }, label = { Text("Wheel & dial") })
                                }
                            }
                            if (fingers == SLIDE_LIST) {
                                WheelDialHeader(
                                    control, view, control.look.over(ButtonLook.BUILT_IN), selected?.sources?.first(),
                                    onSlot = { s ->
                                        selectedSrc = s
                                        // After the readout and the header.
                                        val at = list.indexOfFirst { it.sources.first() == s }
                                        if (at >= 0) scope.launch { listState.animateScrollToItem(at + 2) }
                                    },
                                    update = { change -> onControlChange?.invoke(change) },
                                )
                            }
                            if (fingers == 0) {
                                Text(
                                    if (control.isTouchpadStandIn) {
                                        "Gyro: what turning the phone does while gyro is on (roll and pitch move the mouse unless " +
                                                "mapped otherwise; its gear sets an axis's own sensitivity). Tilt: how far it leans " +
                                                "(sideways from upright, forward and back from where it was when tilt started); full at 30°."
                                    } else {
                                        "While this is pressed: a gyro axis it maps does that instead of what the workspace maps it to; " +
                                                "its tilt and shake work only meanwhile."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                items(list, key = { it.sources.first().toString() }) { input ->
                    val src = input.sources.first()
                    val d = dragged
                    val dragTarget = (d as? Dragged.Target)?.target
                    // A card preset fits only cards of its kind: the others grey out.
                    val dragCard = (d as? Dragged.Preset)?.preset?.takeIf { it.level == PresetLevel.CARD }
                    // A gyro axis card's Sensitivity line: shown while it has a chip (own or faded), or a
                    // sensitivity chip it can follow is dragged.
                    val sr = sensRow(input)
                    val gAxis = (src as? InputSource.Gyro)?.axis
                    val sensDrag = sr != null && dragTarget != null && gAxis != null && sensLinkOf(dragTarget, gAxis) != null
                    val sensLine = if (sr != null && (sr.link != null || sr.inherited != null || sensDrag)) SensLine(
                        own = sr.link?.let { it.label(false) + " = " + sr.show(it) },
                        faded = sr.inherited?.let { it.label(false) + " = " + sr.show(it) },
                        landing = sensHover?.sources?.first() == src,
                        onBounds = { b -> if (sensBounds[src] != b) sensBounds[src] = b },
                        onClick = { selectedSrc = src; sensDialog = input },
                        onDrag = { at ->
                            val l = sr.link
                            if (l != null) {
                                selectedSrc = src
                                startDrag(Dragged.Target(sensTargetOf(l), null, sensFrom = input), at)
                            }
                        },
                    ) else null
                    if (sensLine == null) SideEffect { sensBounds.remove(src) }
                    val fits = (dragTarget == null || allows(allowedTargets(input), dragTarget) || sensDrag) && (dragCard == null || presetFits(dragCard, input))
                    val zoneCount = zonesOf(input)
                    val zoneInputs = List(zoneCount) { z -> zin(input, z) }
                    val row = liveRow(input)
                    val l = landing
                    val landsHere = l != null && l.first.sources.first() == src
                    val rowScroll = rememberScrollState()
                    rowScrolls[src] = rowScroll
                    DisposableEffect(src) {
                        onDispose {
                            cardBounds.remove(src)
                            sensBounds.remove(src)
                            itemBounds.keys.removeAll { it.first == src }
                            rowScrolls.remove(src)
                            rowBounds.remove(src)
                        }
                    }
                    val all = cardInputs(input)
                    val own = all.flatMap { ti -> Bindings.targets(view, ti) }
                    val cardLines = linesOf(input)
                    val swipe = cardLines.size > 1
                    // A card of several lines (Swipe, Move, Position): each line has its own ⚙, the card's title none,
                    // so no line's settings hide behind another's.
                    val lineGears = swipe
                    // A layer shows only its own mappings: nothing faded from the level above there.
                    val parent = if (editSet == MappingSet.BASE) cardLines.flatMap(::parentOf) else emptyList()
                    // The level above passes down the whole card (Inheritance.cardOf) while it maps nothing
                    // itself, here or, in a layer, in Base: Base's mapping is what the layer does there.
                    val owns = own.isNotEmpty() || (editSet != MappingSet.BASE && all.any { ti -> Bindings.targets(mappings, ti).isNotEmpty() })
                    val hoverHere = hovered != null && cardLines.any { it.sources.first() == hovered?.sources?.first() }

                    // While a target is dragged, one new line under the others takes it (see newLineOf).
                    val newLine = if (swipe && d is Dragged.Target && fits) newLineOf(input) else null

                    /**
                     * Line [i] of the Swipe card ([line]: Any, then ↑ → ↓ ←): shown while it maps something
                     * (or shows the level above's); the new line while a target is dragged.
                     */
                    @Composable
                    fun swipeLine(i: Int, line: BindableInput): CardLine? {
                        val ls = line.sources.first()
                        val lrow = liveRow(line)
                        val inh = if (editSet != MappingSet.BASE) emptyList() else parentOf(line)
                        val rs = rememberScrollState()
                        DisposableEffect(ls) {
                            onDispose {
                                lineBounds.remove(ls)
                                itemBounds.keys.removeAll { it.first == ls }
                                rowScrolls.remove(ls)
                                rowBounds.remove(ls)
                            }
                        }
                        val isNew = newLine?.sources?.first() == ls
                        val show = lrow.isNotEmpty() || inh.isNotEmpty() || isNew ||
                            (d is Dragged.Divider && d.card.sources.first() == ls)
                        if (!show) {
                            SideEffect { lineBounds.remove(ls) }
                            return null
                        }
                        rowScrolls[ls] = rs
                        val lz = zonesOf(line)
                        val lands = landing?.first?.sources?.first() == ls
                        return CardLine(
                            key = ls,
                            label = if (isNew) "" else lineLabel(input, i),
                            selected = selected?.sources?.first() == ls,
                            row = lrow,
                            inherited = inh,
                            others = List(lz) { emptyList() },
                            optionsOf = { chip -> chipOptions(view, line, chip) },
                            rangeOf = { chip -> chipRangeText(view, line, chip) },
                            badge = { tr, _ -> Triggers.badge(ls, tr) },
                            landingZone = if (lands && (lz > 1 || lrow.any { it == RowItem.End })) zoneIn(lrow, lrow.indexOf(RowItem.Landing)) else -1,
                            addZone = addsZone(line),
                            rowScroll = rs,
                            onBounds = { b -> if (lineBounds[ls] != b) lineBounds[ls] = b },
                            onRowBounds = { b -> rowBounds[ls] = b },
                            onItemBounds = { item, b -> itemBounds[ls to item] = b },
                            onDivider = { k -> if (onZoneSettings != null) zoneDialog = line to k - 1 },
                            onDividerDrag = { k, at -> selectedSrc = ls; startDrag(Dragged.Divider(line, k), at) },
                            onChipDrag = { chip, at ->
                                selectedSrc = ls
                                startDrag(Dragged.Target(chip.target, trig(chipInput(line, chip), chip.trigger), n = chip.n), at)
                            },
                            onChipClick = { chip -> selectedSrc = ls; chipDialog = line to chip },
                            onInheritedDrag = { f, at ->
                                selectedSrc = ls
                                startDrag(Dragged.Target(f.target, trig(line, f.trigger), inherited = true), at)
                            },
                            onInheritedClick = { f -> selectedSrc = ls; fadedAsk = trig(line, f.trigger) to f.target },
                            onClick = { selectedSrc = ls },
                            onGear = if (lineGears && !isNew) gearOf(line) else null,
                        )
                    }
                    // The new line goes last, under the mapped ones.
                    val lines = if (!swipe) null else cardLines.mapIndexedNotNull { i, line -> key(line.sources.first()) { swipeLine(i, line) } }
                        .sortedBy { it.key == newLine?.sources?.first() }
                    val cardSelected = cardLines.any { it == selected } && hovered.let { h ->
                        // Only one card stands out: while a target is over another card, that one does.
                        h == null || h == input || hoverHere || dragTarget == null || !allows(allowedTargets(h), dragTarget)
                    }
                    val main = CardLine(
                        key = "", label = "", selected = cardSelected, row = row,
                        inherited = if (swipe) emptyList() else parent,
                        // Each set shows only its own chips: other sets' would clutter it.
                        others = zoneInputs.map { emptyList() },
                        optionsOf = { chip -> chipOptions(view, input, chip) },
                        rangeOf = { chip -> chipRangeText(view, input, chip) },
                        badge = { tr, w ->
                            val wi = wheresOf(input).getOrNull(w)
                            if (w == 0 || wi == null) Triggers.badge(src, tr)
                            else listOf(wi.label, Triggers.badge(wi.sources.first(), tr)).filter { it.isNotEmpty() }.joinToString(" · ")
                        },
                        landingZone = if (!swipe && landsHere && (zoneCount > 1 || row.any { it == RowItem.End })) zoneIn(row, row.indexOf(RowItem.Landing)) else -1,
                        addZone = addsZone(input),
                        rowScroll = rowScroll,
                        onBounds = {},
                        onRowBounds = { b -> rowBounds[src] = b },
                        onItemBounds = { item, b -> itemBounds[src to item] = b },
                        onDivider = { k -> if (onZoneSettings != null || stickDir(input)) zoneDialog = input to k - 1 },
                        onDividerDrag = { k, at -> selectedSrc = src; startDrag(Dragged.Divider(input, k), at) },
                        onChipDrag = { chip, at ->
                            selectedSrc = src
                            val from = trig(chipInput(input, chip), chip.trigger)
                            startDrag(Dragged.Target(chip.target, from, n = chip.n), at)
                        },
                        onChipClick = { chip -> selectedSrc = src; chipDialog = input to chip },
                        onInheritedDrag = { f, at ->
                            selectedSrc = src
                            startDrag(Dragged.Target(f.target, trig(zin(wheresOf(input).getOrNull(f.where) ?: input, f.zone), f.trigger), inherited = true), at)
                        },
                        onInheritedClick = { f ->
                            selectedSrc = src
                            fadedAsk = trig(zin(wheresOf(input).getOrNull(f.where) ?: input, f.zone), f.trigger) to f.target
                        },
                        // The Swipe card: a tap picks its ↑ line, where library taps then add.
                        onClick = { selectedSrc = cardLines.getOrNull(1)?.sources?.first() ?: src },
                        stickOuter = stickDir(input),
                    )
                    val buttons = CardButtons(
                        onGear = if (lineGears) null else gearOf(input),
                        onClear = if (parent.isNotEmpty()) ({ clear(input) }) else null,
                        onFollow = if (own.isNotEmpty() && editSet == MappingSet.BASE && cardLines.flatMap(::withOuter).any { parentOfInput(it, emptyList()).isNotEmpty() }) ({ follow(input) }) else null,
                        onSavePreset = if (own.any { it != OutputTarget.NoOutput }) ({
                            val title = actionTitle(control, input)
                            askName("Save card preset", title) { name ->
                                runtime.saveMappingPreset(
                                    MappingPreset(
                                        MappingPresets.newId(userPresets.map { it.id }), name, PresetLevel.CARD,
                                        MappingPresets.kindOf(input), MappingPresets.chipsOf(view, cardSlots(input)),
                                        control.takeIf { !physical && !control.isTouchpadStandIn },
                                    ).withSens(namingWorkspace()),
                                )
                                scope.launch { snackbar.showSnackbar("Saved card preset " + name + " (Presets)") }
                            }
                        }) else null,
                        inherit = inheritOf(input),
                        onInherit = { toggleInherit(input) },
                        buzz = if (own.any { !it.nothing && !Describe.isHaptic(it) }) Bindings.buzzes(view, all) else null,
                        onBuzz = { toggleBuzz(input) },
                        onHandleDrag = { at -> startCardDrag(input, at) },
                    )
                    val ctx = ChipContext(
                        parentName = parentName,
                        setOrder = sets.map { it.id },
                        setId = editSet,
                        onOther = onEditSet,
                        landingLabel = when (d) {
                            is Dragged.Target -> Describe.shortTarget(d.target)
                            else -> null
                        },
                    )
                    ActionCard(
                        title = when {
                            src is InputSource.Finger && isAxisCard(src) -> "Position"
                            isAxisCard(src) -> "Move"
                            isSurface(input) && (src as InputSource.Surface).input == SurfaceInput.HOLD -> "Touch"
                            isSurface(input) -> input.label
                            src is InputSource.Gyro -> gyroCardTitle(input, src)
                            else -> actionLabel(control, input)
                        },
                        main = main,
                        ctx = ctx,
                        buttons = buttons,
                        timing = timingLine(input),
                        hover = (dragTarget != null || dragCard != null) && fits && (hovered == input || hoverHere),
                        armed = (dragTarget != null || dragCard != null) && fits,
                        blocked = !fits,
                        lifted = cardDrag?.input == input,
                        note = if (zoneCount > 1 && !zonesWork) {
                            if (zoneSettings == null) null else "Drag start point is on, so only zone 1 works."
                        } else null,
                        onBounds = { b -> if (cardBounds[src] != b) cardBounds[src] = b },
                        modifier = Modifier.animateItem(),
                        lines = lines,
                        sens = sensLine,
                    )
                }
            }
        }
    }

    var query by remember { mutableStateOf("") }
    val tabs = remember(extras, physical) {
        LibraryTab.entries.filter { !(physical && it == LibraryTab.PHONE) }
    }
    var tab by remember(control.id) {
        mutableStateOf(
            when {
                recent.isNotEmpty() -> LibraryTab.RECENT
                control.kind == TouchKind.STICK && !physical -> LibraryTab.PRESETS
                else -> LibraryTab.KEYBOARD
            },
        )
    }
    var libraryView by remember {
        mutableStateOf(LibraryView.entries.firstOrNull { it.name == runtime.uiPref(PREF_VIEW) } ?: LibraryView.LIST)
    }
    val showView = { v: LibraryView ->
        libraryView = v
        if (v != LibraryView.TRY) runtime.setUiPref(PREF_VIEW, v.name)
    }
    val combo = remember(control.id, selectedSrc) { PictureCombo() }
    // When what is tapped in the library fires on the selected card: On touch again with each card.
    var addWhen by remember(control.id, selected?.sources?.first()) { mutableStateOf(Trigger.HOLD) }
    val addTriggers = remember(selected) { selected?.let(Bindings::triggersOf).orEmpty() }
    // The selected card's input a tap in the library adds to.
    val addTo = remember(selected, addWhen) { selected?.let { trig(it, if (addWhen in addTriggers) addWhen else Trigger.HOLD) } }
    // Where Try it's stage is: two fingers on it are no Undo.
    var tryStage by remember { mutableStateOf(Rect.Zero) }
    val libraryHead: @Composable () -> Unit = {
        LibraryViewBar(libraryView, showView, Modifier.padding(horizontal = 8.dp))
        if (libraryView != LibraryView.TRY && selected != null && addTriggers.size > 1) {
            WhenStrip(addTriggers, addWhen, { trigLabel(selected, it) }, { addWhen = it }, Modifier.padding(horizontal = 10.dp))
        }
    }

    /** The library as a drawing to pick from, or Try it. */
    val otherLibrary: @Composable () -> Unit = {
        if (libraryView == LibraryView.TRY) {
            val ws = facts.workspace
            val shortSide = LocalConfiguration.current.smallestScreenWidthDp
            val sends = facts.watched.firstOrNull { it.set == editSet && !it.target.nothing }?.target ?: OutputTarget.NoOutput
            val look = remember(control.look, ws.look, sends, GpColor.accent) {
                ShownLook(control.look.over(ws.look.over(edited.shown.defaults.look)).over(ButtonLook.BUILT_IN), Color(ActionColors.of(sends).toInt()), GpColor.accent)
            }
            TryPane(
                TryWhat(
                    ws, edited.shown.defaults, control, facts.watched, control.isTouchpadStandIn,
                    if (physical) inputs.flatMap { it.sources } else null, if (physical) mappings else emptyList(),
                    facts.tapMs, editSet, control.size * shortSide,
                ),
                look, control.label.ifBlank { if (sends.nothing) "" else Describe.shortTarget(sends) },
                Modifier.padding(horizontal = 8.dp), onStage = { tryStage = it },
            )
        } else {
            val card = addTo?.let { to ->
                val on = Bindings.targets(view, to).mapNotNullTo(HashSet()) { ActionUses.keyOf(it) }
                PictureCard(to.analog, { allows(selectedAllowed, it) }, { ActionUses.keyOf(it) in on }, if (physical) null else control.id)
            }
            ActionPicture(
                libraryView, card, facts.uses, combo,
                onAdd = { ts -> addTo?.let { assignAll(it, ts) } },
                onRemove = { t ->
                    addTo?.let { to -> Bindings.targets(view, to).firstOrNull { ActionUses.keyOf(it) == ActionUses.keyOf(t) }?.let { remove(to, it) } }
                },
                onDrag = { t, at -> startDrag(Dragged.Target(t, null), at) },
                Modifier.padding(horizontal = 8.dp),
                dragging = (dragged as? Dragged.Target)?.takeIf { it.from == null }?.target,
            )
        }
    }
    val chipCarried = (dragged as? Dragged.Target)?.let { it.from != null || it.sensFrom != null } == true
    // Read through derived state, so a moving finger doesn't recompose the panes every frame.
    val overLibrary by remember { derivedStateOf { (dragged as? Dragged.Target)?.let { it.from != null || it.sensFrom != null } == true && libraryBounds.contains(dragPos) } }
    val libraryPane: @Composable () -> Unit = {
        val q = query.trim()
        val shownPresets = when {
            q.isNotEmpty() -> presets.filter { it.label.contains(q, ignoreCase = true) }
            tab == LibraryTab.PRESETS -> presets
            else -> emptyList()
        }
        val presetsTab = q.isEmpty() && tab == LibraryTab.PRESETS
        val shownTargets = when {
            q.isNotEmpty() -> (Describe.allTargets + namedTargets + extras).distinct().filter {
                Describe.shortTarget(it).contains(q, ignoreCase = true) || Describe.target(it)
                    .contains(q, ignoreCase = true)
            }

            tab == LibraryTab.RECENT -> recent
            tab == LibraryTab.SENSITIVITY -> tabTargets(tab, extras) + namedTargets
            else -> tabTargets(tab, extras)
        }
        val current = addTo?.let { Bindings.targets(view, it) }.orEmpty()
        Box(Modifier.fillMaxSize().onGloballyPositioned { c ->
            val b = c.boundsInRoot()
            if (b != libraryBounds) libraryBounds = b
        }) {
            if (libraryView != LibraryView.LIST) Column(
                Modifier.fillMaxSize().gpPanelGlass().padding(top = 6.dp, bottom = 6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                libraryHead()
                otherLibrary()
            } else Column(Modifier.fillMaxSize().gpPanelGlass().imePadding().padding(top = 6.dp)) {
                libraryHead()
                Row(Modifier.padding(horizontal = 12.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                    SettingsSearchField(query, { query = it }, Modifier.weight(1f), placeholder = "Search: W, LT, wheel")
                    FilterChip(
                        selected = false,
                        enabled = selected != null,
                        onClick = { capturing = true },
                        leadingIcon = { GpIcon(GpIcons.Keyboard) },
                        label = { Text("Press a key") },
                    )
                }
                val tabScroll = rememberScrollState()
                if (q.isEmpty()) Row(
                    Modifier.moreFade(tabScroll).horizontalScroll(tabScroll).padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (t in tabs) FilterChip(selected = tab == t, onClick = { tab = t }, label = { Text(t.label) })
                }
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 12.dp),
                ) {
                    // Scrolls away with the list, which gets its line on a phone held sideways.
                    if (presetsTab) PresetLegend(Modifier.padding(vertical = 2.dp))
                    Text(
                        when {
                            presetsTab -> "Tap to add or replace · long-press to drag onto a card"
                            selected == null -> "Long-press a target to drag it onto an action."
                            else -> "Tap to add to " + actionTitle(control, addTo ?: selected) + " · long-press to drag"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                    if (shownPresets.isEmpty() && shownTargets.isEmpty()) {
                        Text(
                            when {
                                q.isNotEmpty() -> "Nothing matches \"" + q + "\""
                                tab == LibraryTab.RECENT -> "Targets you map show here."
                                else -> "Nothing here for this control."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.outline,
                        )
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        for (p in shownPresets) {
                            val chip = p.chips.singleOrNull()?.takeIf { p.level == PresetLevel.CHIP }
                            LibraryChip(
                                text = p.label,
                                // A chip or card preset goes onto the selected card: greyed where it doesn't fit.
                                enabled = p.level == PresetLevel.BUTTON || presetFits(p, selected),
                                mapped = p.stick?.let { presetMatches(view, inputs, it) } == true,
                                level = p.level,
                                dragging = (dragged as? Dragged.Preset)?.preset == p ||
                                    (chip != null && (dragged as? Dragged.Target)?.let { it.preset == p } == true),
                                dragKey = "preset:" + p.level + ":" + p.label + ":" +
                                    ((p.user as? MappingPreset)?.id ?: (p.user as? LibraryButton)?.id ?: ""),
                                onClick = { presetAsk = p to (if (p.level == PresetLevel.BUTTON) null else selected) },
                                // A chip preset drags as its chip; a card or button preset asks where it lands.
                                onDragStart = { at ->
                                    if (chip != null) {
                                        val ch = brought(p).chips.single()
                                        val entry = Bindings.Entry(ch.target, ch.options, ch.range ?: startRange(ch.target), ch.perDp)
                                        startDrag(Dragged.Target(ch.target, null, entry = entry, preset = p), at)
                                    }
                                    else startDrag(Dragged.Preset(p), at)
                                },
                            )
                        }
                        for (t in shownTargets) {
                            LibraryChip(
                                // On the Keyboard tab the mark already says that it is a key.
                                text = Describe.shortTarget(t).let { if (q.isEmpty() && tab == LibraryTab.KEYBOARD) it.removePrefix("Key ") else it },
                                enabled = selected != null && allows(selectedAllowed, t),
                                mapped = t in current,
                                target = t,
                                dragging = (dragged as? Dragged.Target)?.let { it.from == null && it.preset == null && it.target == t } == true,
                                dragKey = t,
                                onClick = { addTo?.let { pick(it, t) } },
                                onDragStart = { at -> startDrag(Dragged.Target(t, null), at) },
                            )
                        }
                    }
                    if (q.isEmpty() && tab == LibraryTab.SENSITIVITY) {
                        NamedSensManager(
                            namedSens,
                            onAdd = { touch ->
                                step(if (touch) "Added touch sensitivity" else "Added gyro sensitivity") { editWorkspace { w -> NamedSens.add(w, touch).first } }
                            },
                            onRename = { ns ->
                                askName("Rename sensitivity", ns.name) { n ->
                                    if (n != ns.name) step("Renamed " + ns.name) { editWorkspace { w -> NamedSens.rename(w, ns.id, n) } }
                                }
                            },
                            onDelete = { ns ->
                                val gone: (Mapping) -> Boolean = { m ->
                                    val t = m.target
                                    (t is OutputTarget.GyroSens && !ns.touch && t.named == ns.id) || (t is OutputTarget.TouchSens && ns.touch && t.named == ns.id)
                                }
                                // One step that Undo takes back exactly: the sensitivity, its slider chips and value, every
                                // link to it and this button's chips.
                                step("Deleted " + ns.name) {
                                    editWorkspace { NamedSens.delete(it, ns.id) }
                                    // A global control keeps its chips in a workspace that still has the sensitivity.
                                    if (!currentControl.global && currentMappings.any(gone)) emit(Inheritance.tidy(Bindings.compactZones(Bindings.viewSet(currentMappings.filterNot(gone), currentSet))))
                                }
                            },
                        )
                    }
                }
            }
            // A chip carried from an action: dropped here, it is removed.
            if (chipCarried) {
                Box(
                    Modifier.fillMaxSize().background(
                        if (overLibrary) colors.errorContainer.copy(alpha = 0.92f) else colors.surfaceContainerLow.copy(alpha = 0.85f),
                    ).drawBehind { brackets(if (overLibrary) GpColor.error else GpColor.edge, 18.dp, inset = 10.dp) },
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        GpIcon(GpIcons.Bin, size = 44.dp, tint = if (overLibrary) colors.onErrorContainer else colors.outline)
                        Text(
                            if (overLibrary) "Release to remove" else "Drop here to remove",
                            style = MaterialTheme.typography.titleSmall,
                            color = if (overLibrary) colors.onErrorContainer else colors.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }

    FullScreenDialog(onDismiss = onClose) {
        Surface(Modifier.fillMaxSize(), color = colors.surface) {
            Box(
                Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    // A two-finger tap undoes, a three-finger tap redoes, as in edit mode.
                    .fingerTaps(onTwo = { undoLast() }, onThree = { redoLast() }, skip = { libraryView == LibraryView.TRY && tryStage.contains(origin + it) })
                    .onGloballyPositioned { origin = it.positionInRoot() }
                    .pointerInput(Unit) {
                        // Once a source starts a drag, the finger is followed here, before the panes see it.
                        awaitPointerEventScope {
                            while (true) {
                                val e = awaitPointerEvent(PointerEventPass.Initial)
                                if (dragged == null) continue
                                val c = e.changes.firstOrNull { it.pressed }
                                if (c == null) {
                                    // A lift drops it. A cancel (a call, palm rejection) comes as lifts
                                    // already consumed: the drag stops and nothing changes. (A finger lifted
                                    // in the event before a cancel comes again unpressed and unconsumed.)
                                    if (e.changes.none { it.previousPressed && !it.isConsumed }) trackCancel() else trackEnd()
                                    continue
                                }
                                e.changes.forEach { it.consume() }
                                trackMove(origin + c.position)
                            }
                        }
                    },
            ) {
                Column(Modifier.fillMaxSize()) {
                    val compact = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    val portrait = LocalConfiguration.current.orientation == Configuration.ORIENTATION_PORTRAIT
                    // Portrait: two rows, the title (the label field) leading the first, the layer chips and actions
                    // the second. Landscape: one thin row scrolling sideways, the label first, Done kept at its end.
                    val titleBar: @Composable () -> Unit = {
                            Column(Modifier.widthIn(max = 220.dp).padding(end = 8.dp)) {
                                if (label != null && onLabel != null) {
                                    // The title is the label: type, add emoji or pick a symbol (☺).
                                    LabelField(label, if (control.isTouchpadStandIn) "Touchpad" else "Label", onLabel)
                                } else Text(
                                    control.label.ifBlank { control.id },
                                    style = MaterialTheme.typography.titleLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (portrait) Text(
                                    controlKindName(control) + " · mapping",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                            if (labelShown != null && onLabelShown != null) {
                                FilterChip(
                                    selected = labelShown,
                                    onClick = { onLabelShown(!labelShown) },
                                    label = { Text("Show on pad") },
                                )
                                Spacer(Modifier.width(8.dp))
                            }
                    }
                    val layerChips: @Composable () -> Unit = {
                            if (onSetsChange != null) {
                                SetChip("Base", MappingSet.BASE, editSet == MappingSet.BASE, { onEditSet(MappingSet.BASE) }, null)
                                for (st in sets) {
                                    SetChip(st.label, st.id, editSet == st.id, { onEditSet(st.id) }, { setMenu = st })
                                }
                                if (sets.size < MappingSet.MAX) {
                                    TextButton(onClick = {
                                        val id = (1..MappingSet.MAX).first { n -> sets.none { it.id == n } }
                                        step("Added layer " + id) { onSetsChange((sets + MappingSet(id)).sortedBy { it.id }, null) }
                                        onEditSet(id)
                                    }, contentPadding = compact) { Text("+ Layer") }
                                }
                                Spacer(Modifier.width(8.dp))
                            }
                    }
                    val actionButtons: @Composable () -> Unit = {
                            // One Settings: a touch control's own page (its look and the settings its actions
                            // share), else the shared settings (the touchpad's: the workspace's).
                            val shared = settings?.shared
                            val ownSettings = onSettings != null && !control.isTouchpadStandIn && physicalInputs == null
                            val openSettings: (() -> Unit)? = when {
                                ownSettings -> onSettings
                                shared != null -> ({ sharedOpen = true })
                                else -> onSettings
                            }
                            if (openSettings != null) BarButton(GpIcons.Gear, "Settings", openSettings)
                            Box {
                                BarButton(GpIcons.Sort, "Sort") { sortMenu = true }
                                DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                                    DropdownMenuItem(
                                        text = { Text("Default") },
                                        onClick = { sortMenu = false; confirmDefault = true },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Custom") },
                                        enabled = custom.isNotEmpty() && custom != order,
                                        onClick = { sortMenu = false; saveOrder(custom) },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Mapped first") },
                                        onClick = {
                                            sortMenu = false
                                            // Every action of the control in the order shown, the ones mapped in any layer first.
                                            val all = sorted(control, inputs, order)
                                            val keys = all.map { orderKey(control, it) }.distinct()
                                            // Any of the card's lines counts: its triggers, Wheres, zones and the Swipe card's arrows.
                                            val mapped = all.filter { input ->
                                                cardInputs(input).any { ti -> mappings.any { m -> ti.sources.any { Bindings.sameSource(it, m.source) } } }
                                            }.mapTo(HashSet()) { orderKey(control, it) }
                                            saveOrder(keys.filter { it in mapped } + keys.filter { it !in mapped } + order.filter { it !in keys })
                                        },
                                    )
                                }
                            }
                            val bulk = bulkInputs()
                            if (bulk.any { Bindings.targets(parentView, it).isNotEmpty() && Bindings.targets(view, it).isNotEmpty() }) {
                                var asking by remember { mutableStateOf(false) }
                                BarButton(GpIcons.Reset, "Reset all") { asking = true }
                                if (asking) ConfirmResetAll(
                                    "Every action follows $parentName again; what it maps here goes.",
                                    { asking = false },
                                ) { asking = false; followAll() }
                            }
                            if (bulk.any { (Bindings.targets(view, it).ifEmpty { Bindings.targets(parentView, it) }).any { t -> t != OutputTarget.NoOutput } }) {
                                BarButton(GpIcons.Close, "Clear all") { clearAll() }
                            }
                            // The whole control as a button preset (its mappings in the edited layer, its settings).
                            if (bulk.any { Bindings.targets(view, it).any { t -> t != OutputTarget.NoOutput } }) {
                                TextButton(onClick = {
                                    askName("Save button preset", control.label.ifBlank { controlKindName(control) }) { name ->
                                        val own = view.filter { m -> m.set == MappingSet.BASE && controlInputs.any { Bindings.belongs(m, it) } }
                                        val touch = !physical && !control.isTouchpadStandIn
                                        runtime.addToLibrary(
                                            ButtonLibrary.withSens(LibraryButton(
                                                ButtonLibrary.newId(library.map { it.id }), control.copy(group = null, sizeSync = null, toggleSync = null),
                                                mappings = if (touch) own else emptyList(), name = name,
                                                chips = if (touch) emptyList() else buttonChips(view),
                                            ), namingWorkspace()),
                                        )
                                        scope.launch {
                                            snackbar.showSnackbar("Saved button preset " + name + if (touch) " (Presets, and the Add menu's library)" else " (Presets)")
                                        }
                                    }
                                }, contentPadding = compact) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        GpIcon(GpIcons.Plus, size = 12.dp)
                                        PresetIcon(PresetLevel.BUTTON, colors.primary)
                                        Text("Preset")
                                    }
                                }
                            }
                    }
                    // Outside the scrolling row: Undo is never a scroll away.
                    val undoButtons: @Composable () -> Unit = {
                            // Changed since the last step (one still being typed or dragged): Undo takes that back first.
                            val unrecorded = remember(history, edited.shown) { !EditHistory.same(history.now, edited.shown) }
                            BarIcon(GpIcons.Undo, "Undo", history.undo.isNotEmpty() || unrecorded) { undoLast() }
                            BarIcon(GpIcons.Redo, "Redo", history.redo.isNotEmpty() && !unrecorded) { redoLast() }
                    }
                    val doneButton: @Composable () -> Unit = {
                            FilledTonalButton(onClick = onClose, contentPadding = compact) { Text("Done") }
                    }
                    val barScroll = rememberScrollState()
                    val barFade = Modifier.moreFade(barScroll).horizontalScroll(barScroll)
                    // The bar sits on its own background, divided from the editor under it.
                    Column(Modifier.fillMaxWidth().gpBar()) {
                        if (portrait) {
                            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) { titleBar() }
                                doneButton()
                            }
                            Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Row(
                                    Modifier.weight(1f).then(barFade).padding(start = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    layerChips(); actionButtons()
                                }
                                undoButtons()
                            }
                        } else {
                            Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Row(
                                    Modifier.weight(1f).then(barFade).padding(start = 16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    titleBar(); layerChips(); actionButtons()
                                }
                                undoButtons()
                                Spacer(Modifier.width(4.dp))
                                doneButton()
                            }
                    }
                    HorizontalDivider(color = colors.outlineVariant)
                    }
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                        val landscape = maxWidth > maxHeight
                        val total =
                            (if (landscape) constraints.maxWidth else constraints.maxHeight).toFloat().coerceAtLeast(1f)
                        val handle: @Composable () -> Unit = {
                            SplitHandle(
                                landscape = landscape,
                                onMove = { delta -> split = (split + delta / total).coerceIn(MIN_SPLIT, MAX_SPLIT) },
                                onEnd = { runtime.setUiPref(PREF_SPLIT, split.toString()) },
                            )
                        }
                        if (landscape) {
                            Row(Modifier.fillMaxSize()) {
                                Box(Modifier.weight(split).fillMaxHeight()) { actionsPane() }
                                handle()
                                Box(Modifier.weight(1f - split).fillMaxHeight()) { libraryPane() }
                            }
                        } else {
                            Column(Modifier.fillMaxSize()) {
                                Box(Modifier.weight(split).fillMaxWidth()) { actionsPane() }
                                handle()
                                Box(Modifier.weight(1f - split).fillMaxWidth()) { libraryPane() }
                            }
                        }
                    }
                }
                SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(12.dp))
                val d = dragged
                if (d != null) {
                    val removing = overLibrary
                    val label = when (d) {
                        is Dragged.Target -> Describe.shortTarget(d.target)
                        is Dragged.Preset -> d.preset.label
                        is Dragged.Card -> actionTitle(control, d.input)
                        is Dragged.Divider -> "┃ Zone divider"
                    }
                    Surface(
                        Modifier.offset {
                            IntOffset(
                                (dragPos.x - origin.x).roundToInt() - 40.dp.roundToPx(),
                                (dragPos.y - origin.y).roundToInt() - 64.dp.roundToPx(),
                            )
                        },
                        shape = CHIP_SHAPE,
                        color = if (removing) colors.errorContainer else GpColor.accentFill,
                        contentColor = if (removing) colors.onErrorContainer else GpColor.accentText,
                        border = BorderStroke(1.5.dp, if (removing) GpColor.error else GpColor.accent),
                        shadowElevation = 8.dp,
                    ) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                            when {
                                removing -> GpIcon(GpIcons.Bin, size = 16.dp)
                                d is Dragged.Target -> GpIcon(actionIcon(d.target), size = 16.dp)
                            }
                            Text(if (removing) "Remove $label" else label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        }
                    }
                }
            }
        }
    }

    if (confirmDefault) {
        AlertDialog(
            onDismissRequest = { confirmDefault = false },
            title = { Text("Default order?") },
            text = {
                Text(
                    (if (ownOrder) "Every action of this " else "Every action of every ") + controlKindName(control).lowercase() +
                            " goes back to its default place. The order you arranged by hand is lost.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDefault = false
                    saveOrder(emptyList(), byHand = true)
                }) { Text("Reorder", color = colors.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDefault = false }) { Text("Cancel") } },
        )
    }
    // A stick direction's separator: its outer zone's settings.
    zoneDialog?.takeIf { stickDir(it.first) }?.let { (input, _) ->
        val content = settings?.outer?.invoke(input)
        if (content != null) ContextCard(actionTitle(control, input) + " · outer", onDismiss = { zoneDialog = null }) { content() }
        else SideEffect { zoneDialog = null }
    }
    zoneDialog?.takeIf { !stickDir(it.first) }?.let { (input, zone) ->
        val src = input.sources.first() as? InputSource.Surface
        // The Swipe card's zones are the shared ones every direction follows (an arrow's own are in its ⚙ settings).
        val dir = src?.input?.holdDirection
        val zs = zoneSettings
        if (src != null && src.input.heldSwipe && zs != null && onZoneSettings != null) {
            ContextCard(actionTitle(control, input) + if (zone == null) " · zones" else " · zone " + (zone + 1), onDismiss = { zoneDialog = null }) {
                HoldZoneSettings(zs, Bindings.holdZoneCounts(mappings, src.id), control.id + "dlg", only = dir, zone = zone, onChange = onZoneSettings)
            }
        }
    }
    actionDialog?.let { input ->
        val content = settings?.action?.invoke(input)
        // A card's triggers that map something: their timing settings (long press time, double tap window), once each.
        val mappedTriggers = wheresOf(input).filterNotNull().flatMap { trigInputs(it) }
            .filter { (t, ti) -> t != Trigger.HOLD && Bindings.targets(view, ti).isNotEmpty() }
        fun mapped(vararg ts: Trigger) = mappedTriggers.firstOrNull { it.first in ts }?.second
        val timingContents = (
            if (Triggers.isSwipe(input.sources.first())) {
                // A swipe: its Long hold and Double swipe times (each arrow's Quick swipe settings are in its own ⚙).
                listOfNotNull(mapped(Trigger.LONG_PRESS, Trigger.DOUBLE_TAP))
            } else {
                listOfNotNull(mapped(Trigger.TAP, Trigger.LONG_PRESS), mapped(Trigger.DOUBLE_TAP))
            }
        ).mapNotNull { settings?.action?.invoke(it) } + areaGears(input)
        if (content != null || timingContents.isNotEmpty()) ContextCard(actionTitle(control, input), onDismiss = { actionDialog = null }) {
            content?.invoke()
            for (c in timingContents) c()
        }
    }
    presetAsk?.let { (p, card) ->
        val user = p.user
        PresetApplyDialog(
            name = p.label,
            level = p.level,
            where = if (card == null) "this " + controlKindName(control).lowercase() else actionTitle(control, cardOf(card)),
            canAdd = p.chips.isNotEmpty(),
            withSettings = presetSettings(p).isNotEmpty(),
            onApply = { replace, withSettings ->
                presetAsk = null
                if (p.level != PresetLevel.BUTTON && (card == null || !presetFits(p, card))) {
                    scope.launch { snackbar.showSnackbar("Select a card it fits first") }
                } else applyPreset(p, card, replace, withSettings)
            },
            onDismiss = { presetAsk = null },
            onRename = when (user) {
                is MappingPreset -> ({ presetAsk = null; askName("Rename preset", user.name) { n -> runtime.saveMappingPreset(user.copy(name = n)) } })
                is LibraryButton -> ({ presetAsk = null; askName("Rename preset", ButtonLibrary.name(user)) { n -> runtime.updateLibrary(user.copy(name = n)) } })
                else -> null
            },
            onDelete = when (user) {
                is MappingPreset -> ({ presetAsk = null; runtime.removeMappingPreset(user.id) })
                is LibraryButton -> ({ presetAsk = null; runtime.removeFromLibrary(user.id) })
                else -> null
            },
        )
    }
    naming?.let { (title, initial, save) ->
        PresetNameDialog(title, initial, onSave = { n -> naming = null; save(n) }, onDismiss = { naming = null })
    }
    fadedAsk?.let { (ti, x) ->
        AlertDialog(
            onDismissRequest = { fadedAsk = null },
            title = { Text(Describe.shortTarget(x) + " from " + parentName) },
            text = {
                Text(
                    "Override: it does nothing here (a Nothing takes its place); " + parentName + "'s other chips still come.\n" +
                        "Replace: it becomes a chip of its own, the same, to change as you like; if you change it, " +
                        parentName + "'s comes back.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    fadedAsk = null
                    change(withCopy(currentMappings, ti, x), "Replaced " + Describe.shortTarget(x) + " with its own")
                }) { Text("Replace") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { fadedAsk = null }) { Text("Cancel") }
                    TextButton(onClick = {
                        fadedAsk = null
                        change(withOffs(currentMappings, listOf(ti to x)), "Overrode " + Describe.shortTarget(x) + " (does nothing here)")
                    }) { Text("Override") }
                }
            },
        )
    }
    chipDialog?.let { (input, chip) ->
        val zi = chipInput(input, chip)
        val ti = trig(zi, chip.trigger)
        // Set orientation's Granular switch, applied with the rest.
        var granular by remember(chip) { mutableStateOf((chip.target as? OutputTarget.SetOrientation)?.granular == true) }
        // Calibrate's countdown and measuring time, applied with the rest.
        var calibrate by remember(chip) { mutableStateOf(chip.target as? OutputTarget.Calibrate) }
        // A sequence's, typed text's, camera turn's or mouse stick's settings, applied with the rest.
        var action by remember(chip) { mutableStateOf(chip.target.takeIf { hasActionOptions(it, zi) }) }
        // A button's touch card: a chip can move between its Touch, Area and Outside (Where); the Swipe
        // card's between its directions (Any, ↑ → ↓ ←), in its zone.
        val group = groupOf(input)
        val swipeCard = group.size > 1
        val names = if (swipeCard) List(group.size) { lineLabel(group.first(), it) }
        else listOf(WHERE_TOUCH, WHERE_AREA, WHERE_OUTSIDE)
        val choices = if (swipeCard) group.map { zin(it, chip.zone) } else wheresIn(input, chip.zone)
        // Only where its output works: Switch apps has no Move Y.
        val whereInputs = choices.mapIndexedNotNull { w, wi ->
            wi?.takeIf { it.sources == zi.sources || allows(allowedTargets(it), chip.target) }?.let { names[w] to it }
        }
            .takeIf { (chip.zone == 0 || swipeCard) && it.size > 1 }.orEmpty()
        val whereNow = whereInputs.indexOfFirst { it.second.sources == zi.sources }.coerceAtLeast(0)
        fun inputAt(w: Int) = whereInputs.getOrNull(w)?.second ?: input
        MappingChipDialog(
            wheres = whereInputs.map { it.first },
            where = whereNow,
            whereTitle = if (!swipeCard) null else if (isAxisCard(group.first().sources.first())) "Axis" else "Direction",
            title = Describe.shortTarget(chip.target) + " · " + actionTitle(control, input) +
                if (chip.zone == 0) "" else if (stickDir(input)) " · outer" else " · zone " + (chip.zone + 1),
            triggers = Bindings.triggersOf(zi),
            trigger = chip.trigger,
            triggerLabel = { w, t -> trigLabel(inputAt(w), t) },
            swipe = Triggers.isSwipe(input.sources.first()),
            analog = chip.target is OutputTarget.PadAxis || chip.target is OutputTarget.MouseAxis,
            options = Bindings.entry(view, ti, chip.target, chip.n)?.options,
            range = chipRange(chip.target, Bindings.entry(view, ti, chip.target, chip.n)?.range, sensLevel().gyro, sensLevel().touchpad.sensitivity),
            value = chipValue(chip.target, zi.sources.first(), Bindings.entry(view, ti, chip.target, chip.n), sensLevel().gyro),
            position = zi.sources.first() is InputSource.Finger,
            buttonHow = ti.sources.firstOrNull()?.let { chipButtonHow(it, chip.target) },
            cycleResetMs = ChipEdit.cycleReset(currentMappings, ti),
            others = ChipSpread.others(view, ti, chip.target, chip.n),
            onApply = { tr, o, w, r, pd, all ->
                chipDialog = null
                val target = (chip.target as? OutputTarget.SetOrientation)?.copy(granular = granular) ?: calibrate
                    ?: action?.let(::settledAction)?.takeUnless(ChipEdit::needsSetup) ?: chip.target
                val destInput = if (whereInputs.isEmpty()) zi else inputAt(w)
                val dest = trig(destInput, if (tr in Bindings.triggersOf(destInput)) tr else Trigger.HOLD)
                // Another trigger: it leaves this one's chips and joins that one's (keeping their order); one
                // the same there (same output and How) it merges with.
                val es = Bindings.entries(currentMappings, ti)
                var k = -1
                val at = es.indexOfFirst { it.target == chip.target && ++k == chip.n }
                val now = Bindings.Entry(target, o, r, pd)
                var next = if (dest == ti && at >= 0) Bindings.setEntries(currentMappings, ti, es.toMutableList().apply { set(at, now) })
                else Bindings.removeEntry(currentMappings, ti, chip.target, chip.n).let { base ->
                    Bindings.setEntries(base, dest, Bindings.entries(base, dest) + now)
                }
                // What its other axis, and the chips it takes turns with, share goes to them in the same step.
                if (target is OutputTarget.MouseAxis && target.stick != (chip.target as OutputTarget.MouseAxis).stick) {
                    next = ChipEdit.withStickSpeed(next, dest.sources.first(), target, target.stick)
                }
                if (o?.cycle == true) next = ChipEdit.withCycleReset(next, dest, o.cycleResetMs)
                // Its combo's other keys take its When and How along.
                if (all) next = ChipSpread.spread(next, ti, dest, o)
                change(
                    next,
                    Describe.shortTarget(chip.target) + ": " + trigLabel(if (whereInputs.isEmpty()) input else inputAt(w), tr) +
                            if (o == null) "" else " with options",
                )
            },
            onRemove = {
                chipDialog = null
                remove(ti, chip.target, chip.n)
            },
            onSavePreset = {
                chipDialog = null
                val e = Bindings.entry(view, ti, chip.target, chip.n)
                askName("Save chip preset", chipText("", chip.target, e?.options)) { name ->
                    runtime.saveMappingPreset(
                        MappingPreset(
                            MappingPresets.newId(userPresets.map { it.id }), name, PresetLevel.CHIP, MappingPresets.kindOf(input),
                            listOf(PresetChip(MappingPresets.slot(ti.sources.first()), chip.target, e?.options, e?.range, e?.perDp)),
                        ).withSens(namingWorkspace()),
                    )
                    scope.launch { snackbar.showSnackbar("Saved chip preset " + name + " (Presets)") }
                }
            },
            onDismiss = { chipDialog = null },
            onTargetSettings = if (Describe.isHaptic(chip.target)) {
                {
                    chipDialog = null
                    hapticDraft = Triple(ti, chip.target, chip.n)
                }
            } else null,
            targetOptions = if (chip.target is OutputTarget.SetOrientation) {
                {
                    OverrideSwitch(
                        "Granular",
                        if (granular) "Takes the exact angle you tilt the phone back as the new hold position (leaning sideways is left out)."
                        else "Snaps to the screen axis pointing most nearly up, either way up.",
                        granular, overridden = false, onReset = null,
                    ) { granular = it }
                }
            } else if (chip.target is OutputTarget.Calibrate) {
                { calibrate?.let { c ->
                    OverrideSlider(
                        "chipCalCountdown", if (c.countdownS == 0) "Countdown off" else "Countdown %.0f s", c.countdownS.toFloat(),
                        0f..OutputTarget.Calibrate.MAX_COUNTDOWN_S.toFloat(), 1f, overridden = false, onReset = null,
                        hint = "Time to lay the phone down still before measuring starts. The popup counts it down.",
                    ) { v -> calibrate = c.copy(countdownS = v.toInt()) }
                    OverrideSlider(
                        "chipCalMeasure", "Measure %.0f s", c.measureS.toFloat(),
                        OutputTarget.Calibrate.MIN_MEASURE_S.toFloat()..OutputTarget.Calibrate.MAX_MEASURE_S.toFloat(), 1f,
                        overridden = false, onReset = null,
                        hint = "How long the drift is measured. Longer averages out more noise, so it is more exact, but the phone " +
                            "must stay still for all of it. Pressing the button again while it counts or measures cancels.",
                    ) { v -> calibrate = c.copy(measureS = v.toInt()) }
                } }
            } else action?.let { a -> { ActionOptions(a, sensLevel().gyro.gameCountsPer360, runtime) { action = it } } },
        )
    }
    val shared = settings?.shared
    if (sharedOpen && shared != null) {
        SettingsDialog(
            title = control.label.ifBlank { control.id },
            subtitle = if (control.isTouchpadStandIn) "The empty pad area · this workspace's settings"
            else controlKindName(control) + " · settings its actions share",
            onClose = { sharedOpen = false },
            top = settings?.sharedTop,
        ) { shared() }
    }
    layerDraft?.let { (input, t) ->
        LayerTargetDialog(
            start = t,
            sets = sets,
            onAddSet = onSetsChange?.let { setsChange ->
                {
                    val id = (1..MappingSet.MAX).first { n -> sets.none { it.id == n } }
                    MappingSet(id).also { setsChange((sets + it).sortedBy { s -> s.id }, null) }
                }
            },
            onOk = { configured ->
                layerDraft = null
                assign(input, configured)
            },
            onCancel = { layerDraft = null },
        )
    }
    actionDraft?.let { (input, t) ->
        ActionDraftDialog(
            start = t,
            countsPer360 = sensLevel().gyro.gameCountsPer360,
            runtime = runtime,
            onOk = { configured ->
                actionDraft = null
                assign(input, configured)
            },
            onCancel = { actionDraft = null },
        )
    }
    setMenu?.let { st ->
        var setName by remember(st.id) { mutableStateOf(st.name) }
        var deleting by remember(st.id) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { setMenu = null },
            title = { Text(if (deleting) "Delete \"" + st.label + "\"?" else "Layer " + st.id) },
            text = {
                if (deleting) {
                    Text("Its mappings go too (every control, the touchpad and the controller), and so do the layer actions that switch to it.")
                } else {
                    OutlinedTextField(
                        value = setName,
                        onValueChange = { setName = it },
                        singleLine = true,
                        label = { Text("Name") },
                        placeholder = { Text("Layer " + st.id) },
                    )
                }
            },
            confirmButton = {
                if (deleting) {
                    TextButton(onClick = {
                        setMenu = null
                        if (editSet == st.id) onEditSet(MappingSet.BASE)
                        step("Deleted " + st.label) { onSetsChange?.invoke(sets.filterNot { it.id == st.id }, st.id) }
                    }) { Text("Delete", color = colors.error) }
                } else {
                    TextButton(onClick = {
                        setMenu = null
                        step("Renamed " + st.label) { onSetsChange?.invoke(sets.map { if (it.id == st.id) it.copy(name = setName.trim()) else it }, null) }
                    }) { Text("Rename") }
                }
            },
            dismissButton = {
                Row {
                    if (!deleting) TextButton(onClick = { deleting = true }) { Text("Delete layer", color = colors.error) }
                    TextButton(onClick = { setMenu = null }) { Text("Cancel") }
                }
            },
        )
    }
    sensDialog?.let { input ->
        val sr = sensRow(input)
        val g = input.sources.first() as? InputSource.Gyro
        val l = sr?.link ?: sr?.inherited
        if (sr != null && g != null && l != null) {
            var v by remember(input, l) { mutableFloatStateOf(l.scale) }
            AlertDialog(
                onDismissRequest = { sensDialog = null },
                title = { Text(g.axis.label + " sensitivity") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(l.source(false) + " × " + SensLink.fmt(v) + " = " + sr.show(l.copy(scale = v)))
                        Slider(
                            value = v.coerceIn(SensLink.MIN_SCALE, SensLink.MAX_SCALE),
                            onValueChange = { x -> v = ((x / 0.05f).roundToInt() * 0.05f).coerceIn(SensLink.MIN_SCALE, SensLink.MAX_SCALE) },
                            valueRange = SensLink.MIN_SCALE..SensLink.MAX_SCALE,
                            typedTitle = "Scale",
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            (if (sr.link == null) "From the level above; Done makes it this one's own. " else "") +
                                "Scale: this times what it follows (1 = the same). Remove: it follows the level above again.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        sensDialog = null
                        if (sr.link == null || v != l.scale) step("Changed " + g.axis.label + " sensitivity") { sr.set(l.copy(scale = v)) }
                    }) { Text("Done") }
                },
                dismissButton = {
                    if (sr.link != null) TextButton(onClick = { sensDialog = null; step("Removed " + g.axis.label + " sensitivity") { sr.set(null) } }) { Text("Remove") }
                },
            )
        }
    }
    hapticDraft?.let { (input, t, n) ->
        HapticTargetDialog(
            start = t,
            runtime = runtime,
            onOk = { configured ->
                hapticDraft = null
                // The chip's buzz changes in place, keeping its place, When and How.
                // Only that chip: another chip of the same buzz with another How stays as it is.
                val es = Bindings.entries(currentMappings, input)
                var k = -1
                val at = es.indexOfFirst { it.target == t && ++k == n }
                if (configured != t && at >= 0) {
                    change(
                        Bindings.setEntries(currentMappings, input, es.toMutableList().apply { set(at, es[at].copy(target = configured)) }),
                        Describe.shortTarget(configured) + " set up",
                    )
                }
            },
            onCancel = { hapticDraft = null },
        )
    }
    if (capturing) {
        Dialog(onDismissRequest = { capturing = false }) {
            Surface(Modifier.dialogPanel(), shape = GpShape.dialog, color = Color.Transparent) {
                KeyCapturePanel(
                    runtime = runtime,
                    accepts = { t -> selected?.let { allows(allowedTargets(it), t) } == true },
                    onKeys = { ts ->
                        capturing = false
                        addTo?.let { assignAll(it, ts) }
                    },
                    onCancel = { capturing = false },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 240.dp).padding(16.dp),
                )
            }
        }
    }
}

/** What every chip row of a card shares: the level above's name, the layers and the edited one, and what a drag shows. */
private class ChipContext(
    val parentName: String,
    /** The layers in their order (Base comes first): the row keeps every set's mappings in it. */
    val setOrder: List<Int>,
    /** The set the targets are in (0 = Base: plain chips, else its colour and number). */
    val setId: Int,
    val onOther: (Int) -> Unit,
    /** What the drag landing in a row ([RowItem.Landing]) shows: a target, else a divider. */
    val landingLabel: String?,
)

/** A card's title-row buttons; a null one is not shown. */
private class CardButtons(
    /** The action's own settings, opened by a gear before its title. */
    val onGear: (() -> Unit)?,
    /** ✕: it maps nothing, overriding the level above. */
    val onClear: (() -> Unit)?,
    /** ↺: it follows the level above again. */
    val onFollow: (() -> Unit)?,
    /** Saves the card as a card preset (its icon with a +, before ✕ and ↺). */
    val onSavePreset: (() -> Unit)?,
    /** The Inherit switch: the card takes the workspace's chips ([TouchControl.inherit]); null = not shown. */
    val inherit: Boolean?,
    val onInherit: () -> Unit,
    /** The Buzz switch: every chip of the card ticks the phone as it presses (nothing of its own to buzz: none). */
    val buzz: Boolean?,
    val onBuzz: () -> Unit,
    /** The handle starts moving the card. */
    val onHandleDrag: (Offset) -> Unit,
)

/**
 * One action of the control: its title and mapped targets ([main]: its chips, what the level above maps
 * there, other sets' targets and what a tap or drag on them does); [hover] a fitting drag over it, [blocked]
 * one it can't take. Its row lays out the edited set's chips; a held direction's is split into length zones by ┃
 * dividers, each closing the zone before it, and ends in a divider while anything is mapped.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActionCard(
    title: String,
    main: CardLine,
    ctx: ChipContext,
    buttons: CardButtons,
    /** When its triggers fire (a line under the chips); null = none. */
    timing: String?,
    hover: Boolean,
    /** What is being dragged could be dropped on this card. */
    armed: Boolean,
    blocked: Boolean,
    /** This card is being moved by its handle: it is raised and outlined where it will land. */
    lifted: Boolean,
    /** A line under the chips (zones that don't work now). */
    note: String?,
    onBounds: (Rect) -> Unit,
    modifier: Modifier = Modifier,
    /** A card of several labelled lines (the Swipe card's directions), each its own row; null = the one main row. */
    lines: List<CardLine>? = null,
    /** A gyro axis card's Sensitivity line under its chips; null = none. */
    sens: SensLine? = null,
) {
    val selected = main.selected
    val row = main.row
    val empty = if (lines != null) lines.none { l -> l.row.any { it is RowItem.Chip } } else row.none { it is RowItem.Chip }
    // Nothing to show under the title: the card is one line, so more of them fit.
    val nothing = if (lines != null) lines.isEmpty() else row.isEmpty() && main.others.all { it.isEmpty() } && main.inherited.isEmpty()
    val oneLine = nothing && sens == null && timing == null && note == null
    Surface(
        onClick = main.onClick,
        modifier = modifier
            .fillMaxWidth()
            .alpha(
                when {
                    blocked -> 0.45f
                    else -> 1f
                },
            )
            .cardFrame(
                when {
                    hover -> CardLook.HOVER
                    lifted -> CardLook.LIFTED
                    armed -> CardLook.FITS
                    selected -> CardLook.SELECTED
                    empty -> CardLook.EMPTY
                    else -> CardLook.MAPPED
                },
            )
            .onGloballyPositioned { onBounds(it.boundsInRoot()) },
        shape = CARD_SHAPE,
        color = Color.Transparent,
        contentColor = GpColor.text,
    ) {
        Column(
            Modifier.animateContentSize().padding(start = 4.dp, end = 4.dp, top = 2.dp, bottom = if (oneLine) 2.dp else 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            ActionCardTitle(
                title, main, buttons, hover, lifted,
                hint = when {
                    !nothing -> null
                    hover -> "Release to map"
                    selected && !armed -> "Tap an output to add it"
                    else -> "Drop here"
                },
            )
            if (!oneLine) Column(Modifier.padding(horizontal = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    nothing -> Unit
                    lines != null -> CardLines(lines, ctx)
                    else -> ChipRow(main, ctx)
                }
                if (sens != null) SensLineRow(sens, ctx)
                if (timing != null) Text(timing, style = MaterialTheme.typography.bodySmall, color = GpColor.textDim)
                if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = GpColor.error)
            }
        }
    }
}

/** A switch in a card's title row ([label], lit while [on]): Inherit, Buzz. */
@Composable
private fun CardPill(label: String, on: Boolean, icon: ImageVector? = null, onClick: () -> Unit) {
    val ink = if (on) GpColor.accentText else GpColor.textDim
    // Drawn lower than the finger gets.
    Box(Modifier.heightIn(min = 40.dp).toggleable(on, role = Role.Switch) { onClick() }.padding(horizontal = 3.dp), contentAlignment = Alignment.Center) {
        Row(
            Modifier
                .height(26.dp)
                .clip(CHIP_SHAPE)
                .background(if (on) GpColor.accentFill else Color.Transparent)
                .border(GpDim.hairline, if (on) GpColor.accent else GpColor.edge, CHIP_SHAPE)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (icon != null) GpIcon(icon, size = 14.dp, tint = ink)
            Text(label, style = MaterialTheme.typography.labelMedium, color = ink)
        }
    }
}

/** A card's title row: its settings, the title, what an empty card says ([hint]), Inherit, Buzz, save as preset, clear and reset, the zone a drag lands in, and the handle. */
@Composable
private fun ActionCardTitle(title: String, main: CardLine, buttons: CardButtons, hover: Boolean, lifted: Boolean, hint: String?) {
    val handleCoords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val handleDrag by rememberUpdatedState(buttons.onHandleDrag)
    val buzz = buttons.buzz
    val landingZone = main.landingZone
    Row(verticalAlignment = Alignment.CenterVertically) {
        buttons.onGear?.let { IconTap(GpIcons.Gear, "Settings of $title", it, tint = GpColor.accent) }
        Row(
            Modifier.weight(1f).padding(start = if (buttons.onGear == null) 10.dp else 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GpTag(
                title,
                Modifier.weight(1f, fill = false),
                when {
                    main.selected || hover -> GpColor.accentText
                    hint != null -> GpColor.textDim
                    else -> GpColor.text
                },
            )
            if (hint != null) Text(
                hint,
                style = MaterialTheme.typography.bodySmall,
                color = if (hover) GpColor.accentText else GpColor.textOff,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        buttons.inherit?.let { on -> CardPill("Inherit", on, onClick = buttons.onInherit) }
        if (buzz != null) CardPill("Buzz", buzz, GpIcons.Buzz, buttons.onBuzz)
        buttons.onSavePreset?.let { onSavePreset ->
            Row(
                Modifier.height(36.dp).clip(CHIP_SHAPE).clickable(onClickLabel = "Save as card preset", onClick = onSavePreset).padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                GpIcon(GpIcons.Plus, size = 12.dp, tint = GpColor.textDim)
                PresetIcon(PresetLevel.CARD, GpColor.textDim)
            }
        }
        buttons.onClear?.let { IconTap(GpIcons.Close, "Map nothing", it) }
        buttons.onFollow?.let { IconTap(GpIcons.Reset, "Follow the level above again", it) }
        if (landingZone >= 0) {
            Text(
                if (main.stickOuter) (if (landingZone == 0) "→ Regular" else "→ Outer")
                else "→ Zone " + (landingZone + 1) + if (landingZone >= main.others.size) " (new)" else "",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = GpColor.accent,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
        }
        Box(
            Modifier
                .size(40.dp)
                .dragSource("handle", handleCoords, longPress = false) { handleDrag(it) },
            contentAlignment = Alignment.Center,
        ) {
            GpIcon(GpIcons.Grip, tint = if (lifted) GpColor.accent else GpColor.edge, label = "Move $title")
        }
    }
}

/** A card's labelled lines (the Swipe card's directions), each with its label, gear and chip row. */
@Composable
private fun CardLines(lines: List<CardLine>, ctx: ChipContext) {
    val colors = MaterialTheme.colorScheme
    for (ln in lines) key(ln.key) {
        Column(
            Modifier.onGloballyPositioned { ln.onBounds(it.boundsInRoot()) },
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                Modifier.clip(CHIP_SHAPE).clickable(onClick = ln.onClick).padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ln.onGear?.let { g ->
                    IconTap(GpIcons.Gear, "Settings of ${ln.label}", g, tint = GpColor.accent)
                }
                if (ln.label.isEmpty()) Text(
                    "New",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.primary,
                ) else DirectionLabel(
                    ln.label,
                    color = if (ln.selected) colors.primary else colors.onSurfaceVariant,
                    style = MaterialTheme.typography.labelLarge,
                    bold = ln.selected,
                )
                if (ln.landingZone >= 0) Text(
                    "  → Zone " + (ln.landingZone + 1) + if (ln.landingZone >= ln.others.size) " (new)" else "",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.primary,
                )
            }
            if (ln.row.isEmpty() && ln.inherited.isEmpty()) Text(
                "Drop here",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(start = 2.dp, bottom = 4.dp),
            ) else ChipRow(ln, ctx)
        }
    }
}

/** The library chip that stands for link [l]: the one that, dropped on a Sensitivity line, makes it. */
private fun sensTargetOf(l: SensLink): OutputTarget.GyroSens = when {
    l.named > 0 -> OutputTarget.GyroSens(named = l.named)
    l.axis != null -> OutputTarget.GyroSens(l.axis!!)
    else -> OutputTarget.GyroSens()
}

/** The sensitivity a Sensitivity chip [t] dropped on gyro [axis]'s card makes it follow; null = none it can follow. */
private fun sensLinkOf(t: OutputTarget, axis: MotionAxis): SensLink? {
    val g = t as? OutputTarget.GyroSens ?: return null
    return when {
        g.named > 0 -> SensLink(SensLink.named(g.named))
        g.axis == MotionAxis.NONE -> SensLink(SensLink.SHARED)
        g.axis == axis -> null
        else -> SensLink(SensLink.axis(g.axis))
    }
}

/**
 * A gyro axis card's Sensitivity line: its own chip ([own], "Aim ×0.5 = 4.0"), else the level
 * above's ([faded]); [landing] a sensitivity chip is over it.
 */
private class SensLine(
    val own: String?,
    val faded: String?,
    val landing: Boolean,
    val onBounds: (Rect) -> Unit,
    val onClick: () -> Unit,
    /** A long press on its own chip starts dragging it (onto the library to unmap it). */
    val onDrag: (Offset) -> Unit,
)

@Composable
private fun SensLineRow(line: SensLine, ctx: ChipContext) {
    val colors = MaterialTheme.colorScheme
    val parentName = ctx.parentName
    val setId = ctx.setId
    val landingLabel = ctx.landingLabel
    // Laid out like a Swipe card's line: its label, then a framed row with one chip (own or faded).
    val ownCoords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    Column(
        Modifier.fillMaxWidth().onGloballyPositioned { line.onBounds(it.boundsInRoot()) },
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            "Sensitivity",
            style = MaterialTheme.typography.labelLarge,
            color = if (line.landing) colors.primary else colors.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
        if (line.own == null && line.faded == null && !line.landing) {
            Text(
                "Drop here",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(start = 2.dp, bottom = 4.dp),
            )
            return@Column
        }
        Row(
            Modifier
                .fillMaxWidth()
                .clip(GpShape.chip)
                .background(GpColor.bg)
                .border(GpDim.hairline, GpColor.hairline, GpShape.chip)
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when {
                // A dropped chip takes the line's one place: shown where it lands.
                line.landing -> LandingChip(landingLabel ?: "")

                line.own != null -> Row(
                    Modifier
                        .dragSource("sens", ownCoords) { at -> line.onDrag(at) }
                        .clip(CHIP_SHAPE)
                        .clickable(onClick = line.onClick)
                        .chipBody(if (setId == MappingSet.BASE) null else setColor(setId))
                        .heightIn(min = 32.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (setId != MappingSet.BASE) SetNumber(setId, Modifier.padding(start = 6.dp))
                    Text(
                        line.own,
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.onSecondaryContainer,
                        maxLines = 1,
                        modifier = Modifier.padding(start = if (setId == MappingSet.BASE) 10.dp else 6.dp, end = 10.dp),
                    )
                }

                else -> Row(
                    Modifier
                        .alpha(0.5f)
                        .clip(CHIP_SHAPE)
                        .clickable(onClick = line.onClick)
                        .border(1.dp, colors.outline, CHIP_SHAPE)
                        .heightIn(min = 32.dp)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (parentName.isNotEmpty()) Text(parentName, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    Text(
                        line.faded ?: "",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier.padding(start = if (parentName.isNotEmpty()) 6.dp else 0.dp),
                    )
                }
            }
        }
    }
}

/** One line of a card: its [label] (none on a one-line card), its chips and dividers, and what they do. */
private class CardLine(
    val key: Any,
    val label: String,
    val selected: Boolean,
    val row: List<RowItem>,
    val inherited: List<Faded>,
    val others: List<List<Triple<Int, OutputTarget, Trigger>>>,
    val optionsOf: (RowItem.Chip) -> MapOptions?,
    val rangeOf: (RowItem.Chip) -> String?,
    val badge: (Trigger, Int) -> String,
    val landingZone: Int,
    val addZone: Boolean,
    val rowScroll: ScrollState,
    val onBounds: (Rect) -> Unit,
    val onRowBounds: (Rect) -> Unit,
    val onItemBounds: (RowItem, Rect) -> Unit,
    val onDivider: (Int) -> Unit,
    val onDividerDrag: (Int, Offset) -> Unit,
    val onChipDrag: (RowItem.Chip, Offset) -> Unit,
    val onChipClick: (RowItem.Chip) -> Unit,
    val onInheritedDrag: (Faded, Offset) -> Unit,
    val onInheritedClick: (Faded) -> Unit,
    val onClick: () -> Unit,
    /** The line's own settings (a Move card's X and Y), opened by a gear before its label; null = none. */
    val onGear: (() -> Unit)? = null,
    /** A stick direction: its one separator starts its outer zone, labelled Outer. */
    val stickOuter: Boolean = false,
)

/** [line]'s framed, sideways scrolling row of chips and zone dividers (see [ActionCard]). */
@Composable
private fun ChipRow(line: CardLine, ctx: ChipContext) {
    val colors = MaterialTheme.colorScheme
    val parentName = ctx.parentName
    val setOrder = ctx.setOrder
    val setId = ctx.setId
    val onOther = ctx.onOther
    val landingLabel = ctx.landingLabel
    val chipDrag by rememberUpdatedState(line.onChipDrag)
    val chipClick by rememberUpdatedState(line.onChipClick)
    val inheritedDrag by rememberUpdatedState(line.onInheritedDrag)
    val inheritedClick by rememberUpdatedState(line.onInheritedClick)
    val dividerDrag by rememberUpdatedState(line.onDividerDrag)
    // A framed row; a shadow at an end that has more to scroll to.
    val shade = colors.scrim.copy(alpha = 0.28f)
    Row(
        Modifier
            .fillMaxWidth()
            .onGloballyPositioned { line.onRowBounds(it.boundsInRoot()) }
            .clip(GpShape.chip)
            // Plain inside, whatever the card's highlight, so the chips stay easy to read.
            .background(GpColor.bg)
            .border(GpDim.hairline, GpColor.hairline, GpShape.chip)
            .drawWithContent {
                drawContent()
                val w = ROW_SHADE_DP.dp.toPx()
                if (line.rowScroll.canScrollBackward) {
                    drawRect(Brush.horizontalGradient(listOf(shade, Color.Transparent), 0f, w), size = Size(w, size.height))
                }
                if (line.rowScroll.canScrollForward) {
                    drawRect(
                        Brush.horizontalGradient(listOf(Color.Transparent, shade), size.width - w, size.width),
                        topLeft = Offset(size.width - w, 0f), size = Size(w, size.height),
                    )
                }
            }
            .horizontalScroll(line.rowScroll)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Every set keeps its place in the row (Base, then the layers in order), whichever is edited.
        val rank = (listOf(MappingSet.BASE) + setOrder).let { o -> { n: Int -> o.indexOf(n) } }

        /** Zone [z]'s mappings in the other sets ranked before the one edited ([before]) or after it. */
        @Composable
        fun othersOf(z: Int, before: Boolean) {
            for ((n, t, tr) in line.others.getOrNull(z).orEmpty()) if ((rank(n) < rank(setId)) == before) key("o", z, n, t, tr) {
                Row(
                    Modifier
                        .alpha(0.5f)
                        .clip(CHIP_SHAPE)
                        .background(colors.surfaceVariant)
                        .clickable { onOther(n) }
                        .heightIn(min = 32.dp)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (n == MappingSet.BASE) {
                        Text("Base", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    } else SetNumber(n)
                    Text(
                        chipText(line.badge(tr, 0), t, null),
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
            }
        }
        // Faded: what the level above does here, in its zone (a stick direction's outer chips after its separator).
        @Composable
        fun fadedIn(z: Int) {
          for (f in line.inherited) if (f.zone == z) key("p", f) {
            val (tr, t) = f
            val coords = remember { arrayOfNulls<LayoutCoordinates>(1) }
            Row(
                Modifier
                    .dragSource("p" to f, coords) { inheritedDrag(f, it) }
                    .alpha(0.5f)
                    .clip(CHIP_SHAPE)
                    .clickable { inheritedClick(f) }
                    .border(1.dp, colors.outline, CHIP_SHAPE)
                    .heightIn(min = 32.dp)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(parentName, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                Text(
                    chipText(line.badge(tr, f.where), t, null),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
          }
        }
        var zone = 0
        fadedIn(0)
        othersOf(0, true)
        for (item in line.row) when (item) {
            is RowItem.Chip -> key(item) {
                val z = item.zone
                val t = item.target
                val chipCoords = remember { arrayOfNulls<LayoutCoordinates>(1) }
                val fg = colors.onSecondaryContainer
                Row(
                    Modifier
                        .onGloballyPositioned { line.onItemBounds(item, Rect(it.positionInRoot(), it.size.toSize())) }
                        .dragSource(item, chipCoords) { chipDrag(item, it) }
                        .clip(CHIP_SHAPE)
                        .clickable { chipClick(item) }
                        .chipBody(if (setId == MappingSet.BASE) null else setColor(setId))
                        .heightIn(min = 32.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (setId != MappingSet.BASE) SetNumber(setId, Modifier.padding(start = 6.dp))
                    ActionMark(t, modifier = Modifier.padding(start = if (setId == MappingSet.BASE) 9.dp else 6.dp))
                    Text(
                        chipText(line.badge(item.trigger, item.where), t, line.optionsOf(item), line.rangeOf(item), marks = false),
                        style = MaterialTheme.typography.labelLarge,
                        color = fg,
                        maxLines = 1,
                        modifier = Modifier.padding(start = 6.dp, end = 5.dp),
                    )
                    ChipMarks(line.optionsOf(item), fg)
                    Spacer(Modifier.width(5.dp))
                }
            }

            is RowItem.Divider -> {
                othersOf(zone, false)
                zone++
                val k = zone
                key(item) {
                    val coords = remember { arrayOfNulls<LayoutCoordinates>(1) }
                    ZoneDivider(
                        k, end = false, addZone = false,
                        Modifier
                            .onGloballyPositioned { line.onItemBounds(item, Rect(it.positionInRoot(), it.size.toSize())) }
                            .dragSource(item, coords) { dividerDrag(item.k, it) },
                        label = if (line.stickOuter) "Outer" else k.toString(),
                    ) { line.onDivider(k) }
                }
                fadedIn(zone)
                othersOf(zone, true)
            }

            RowItem.End -> {
                othersOf(zone, false)
                zone++
                val k = zone
                key(item) {
                    ZoneDivider(
                        k, end = true, addZone = line.addZone,
                        Modifier.onGloballyPositioned { line.onItemBounds(item, Rect(it.positionInRoot(), it.size.toSize())) },
                    ) { line.onDivider(k) }
                }
                othersOf(zone, true)
            }

            RowItem.Landing -> key(item) {
                if (landingLabel != null) {
                    LandingChip(landingLabel)
                } else {
                    ZoneDivider(0, end = false, addZone = false, landing = true) {}
                }
            }
        }
        othersOf(zone, false)
        for (z in zone + 1 until line.others.size) {
            othersOf(z, true); othersOf(z, false)
        }
    }
}

/**
 * A ┃ divider ending length zone [k] (from 1) of a held direction: chips after it fire further
 * along. [end]: the one after the last zone ([addZone]: a drop after it opens a new zone).
 * [landing]: where a dragged divider goes. A tap opens zone [k]'s settings.
 */
@Composable
private fun ZoneDivider(
    k: Int,
    end: Boolean,
    addZone: Boolean,
    modifier: Modifier = Modifier,
    landing: Boolean = false,
    /** Its text before the bar: the zone it starts (a stick direction's: Outer). */
    label: String = k.toString(),
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val c = colors.primary
    Row(
        modifier
            .clip(CHIP_SHAPE)
            .then(if (landing) Modifier.background(colors.primary.copy(alpha = 0.18f)) else Modifier.clickable(onClick = onClick))
            .heightIn(min = 32.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!landing) {
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = c,
                modifier = Modifier.padding(end = 4.dp),
            )
        }
        Box(Modifier.width(if (landing) 4.dp else 3.dp).height(28.dp).background(c))
        if (end && addZone) {
            Text("+", style = MaterialTheme.typography.labelLarge, color = c, modifier = Modifier.padding(start = 4.dp))
        }
    }
}

/** How wide the shadow at a mapping row's scrollable end is. */
private const val ROW_SHADE_DP = 20

/** A mapping set's colour (sets have no colour of their own: picked from a palette by id). */
internal fun setColor(id: Int): Color = SET_COLORS[(id - 1).mod(SET_COLORS.size)]

private val SET_COLORS = listOf(
    Color(0xFF6CB2F0), Color(0xFFEBA84F), Color(0xFF79C982), Color(0xFFB98CE3), Color(0xFFEE7873),
    Color(0xFF55CBD8), Color(0xFFCBD867), Color(0xFFEB82AC), Color(0xFFB4978A),
)

/** A mapping set's number in a small cut box of its colour. */
@Composable
private fun SetNumber(id: Int, modifier: Modifier = Modifier) {
    val c = setColor(id)
    Box(modifier.size(18.dp).cutBox(c.copy(alpha = 0.22f), c, 4.dp), contentAlignment = Alignment.Center) {
        Text(id.toString(), style = MaterialTheme.typography.labelSmall.copy(fontFamily = GP_MONO, letterSpacing = 0.sp), color = c, fontWeight = FontWeight.Bold)
    }
}

/** A set in the top bar: tap to edit it, long-press ([onLongClick]) to rename or delete it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SetChip(label: String, id: Int, selected: Boolean, onClick: () -> Unit, onLongClick: (() -> Unit)?) {
    val line = if (id == MappingSet.BASE) GpColor.accent else setColor(id)
    Row(
        Modifier
            .padding(horizontal = 2.dp)
            .clip(CHIP_SHAPE)
            .background(if (selected) line.copy(alpha = 0.16f) else Color.Transparent)
            .border(GpDim.hairline, if (selected) line else GpColor.edge, CHIP_SHAPE)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .heightIn(min = 32.dp)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (id != MappingSet.BASE) SetNumber(id, Modifier.padding(end = 6.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, color = if (selected) GpColor.text else GpColor.textDim, maxLines = 1)
    }
}

/** A target or preset of the library: tap to use it, long-press to drag it. */
@Composable
private fun LibraryChip(
    text: String,
    enabled: Boolean,
    mapped: Boolean,
    /** Being dragged: highlighted. */
    dragging: Boolean,
    dragKey: Any,
    onClick: () -> Unit,
    onDragStart: (Offset) -> Unit,
    /** A preset's level, shown by its icon before the text; null = none (a target). */
    level: PresetLevel? = null,
    /** What it maps, for its mark; null = a preset. */
    target: OutputTarget? = null,
) {
    val coords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val start by rememberUpdatedState(onDragStart)
    val lit = dragging || mapped
    val ink = if (lit) GpColor.accentText else GpColor.text
    val mark = if (lit) GpColor.accent else GpColor.textDim
    Row(
        Modifier
            .alpha(if (enabled || dragging) 1f else 0.38f)
            .dragSource(dragKey, coords) { start(it) }
            .gpGlass(CHIP_SHAPE, lit, arc = dragging)
            .clip(CHIP_SHAPE)
            .clickable(enabled = enabled, onClick = onClick)
            .heightIn(min = 36.dp)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // Mapped already: its mark gives way to a tick, so the chip keeps its width.
        when {
            mapped -> GpIcon(GpIcons.Check, size = 14.dp, tint = mark, label = "Mapped")
            level != null -> PresetIcon(level, mark, Modifier.size(14.dp))
            target != null -> ActionMark(target, mark)
        }
        Text(text, style = MaterialTheme.typography.labelLarge, color = ink, maxLines = 1)
    }
}

/**
 * A preset level's icon: a chip (a small cut box), a card (a panel holding a chip), a whole button (a
 * round button with a card in it).
 */
@Composable
internal fun PresetIcon(level: PresetLevel, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(16.dp)) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.09f)
        fun box(x: Float, y: Float, bw: Float, bh: Float) = drawRect(color, Offset(w * x, h * y), Size(w * bw, h * bh))
        fun frame(x: Float, y: Float, bw: Float, bh: Float) =
            drawPath(cutPath(Offset(w * x, h * y), Size(w * bw, h * bh), w * 0.16f), color, style = stroke)
        when (level) {
            PresetLevel.CHIP -> { frame(0.08f, 0.27f, 0.84f, 0.46f); box(0.3f, 0.45f, 0.4f, 0.1f) }
            PresetLevel.CARD -> { frame(0.06f, 0.12f, 0.88f, 0.76f); box(0.24f, 0.29f, 0.3f, 0.08f); box(0.24f, 0.5f, 0.52f, 0.2f) }
            PresetLevel.BUTTON -> { drawCircle(color, radius = w * 0.44f, style = stroke); box(0.3f, 0.36f, 0.4f, 0.28f) }
        }
    }
}

/** What the presets' icons mean, above the Presets tab. */
@Composable
private fun PresetLegend(modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme.onSurfaceVariant
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for ((level, name) in listOf(PresetLevel.CHIP to "chip", PresetLevel.CARD to "card", PresetLevel.BUTTON to "whole button")) {
            PresetIcon(level, c)
            Text(name, style = MaterialTheme.typography.bodySmall, color = c, modifier = Modifier.padding(end = 8.dp))
        }
    }
}

/**
 * Applying preset [name] ([level]) to [where] (a card's name, or "this button"): Add (beside what
 * is there), or Replace (asks first). [withSettings]: the "Apply with settings" switch (on by
 * default), when the preset brings settings. A preset of the user's can be renamed or deleted here.
 */
@Composable
private fun PresetApplyDialog(
    name: String,
    level: PresetLevel,
    where: String,
    canAdd: Boolean,
    withSettings: Boolean,
    onApply: (replace: Boolean, settings: Boolean) -> Unit,
    onDismiss: () -> Unit,
    onRename: (() -> Unit)?,
    onDelete: (() -> Unit)?,
) {
    var settings by remember { mutableStateOf(true) }
    var confirmReplace by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    if (confirmReplace) {
        AlertDialog(
            onDismissRequest = { confirmReplace = false },
            title = { Text("Replace?") },
            text = { Text("What $where maps now goes, and $name takes its place.") },
            confirmButton = { TextButton(onClick = { confirmReplace = false; onApply(true, withSettings && settings) }) { Text("Replace", color = colors.error) } },
            dismissButton = { TextButton(onClick = { confirmReplace = false }) { Text("Cancel") } },
        )
        return
    }
    if (confirmDelete && onDelete != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete preset \"$name\"?") },
            text = { Text("Mappings it already filled stay.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete() }) { Text("Delete", color = colors.error) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PresetIcon(level, colors.onSurface, Modifier.size(20.dp))
                Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Add: onto $where, beside what it maps. Replace: instead of what it maps.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (withSettings) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Apply with settings", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                if (settings) "Its " + (if (level == PresetLevel.BUTTON) "button" else "card") +
                                    " settings too, only those that change something here."
                                else "Only its mappings, with their own options.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                            )
                        }
                        Switch(checked = settings, onCheckedChange = { settings = it })
                    }
                }
                if (onRename != null || onDelete != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (onRename != null) TextButton(onClick = onRename) { Text("Rename") }
                        if (onDelete != null) TextButton(onClick = { confirmDelete = true }) { Text("Delete preset", color = colors.error) }
                    }
                }
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = { confirmReplace = true }) { Text("Replace") }
                TextButton(onClick = { onApply(false, withSettings && settings) }, enabled = canAdd) { Text("Add") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Names a preset before saving it ([title]), [initial] offered. */
@Composable
internal fun PresetNameDialog(title: String, initial: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("Name") })
        },
        confirmButton = { TextButton(onClick = { onSave(name.trim().ifEmpty { initial }) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** The bar between the two panes: drag it to resize them ([onMove] gets px along the split). */
@Composable
private fun SplitHandle(landscape: Boolean, onMove: (Float) -> Unit, onEnd: () -> Unit) {
    val move by rememberUpdatedState(onMove)
    val end by rememberUpdatedState(onEnd)
    Box(
        (if (landscape) Modifier.fillMaxHeight().width(20.dp) else Modifier.fillMaxWidth().height(20.dp))
            .pointerInput(landscape) {
                detectDragGestures(onDragEnd = { end() }, onDragCancel = { end() }) { change, amount ->
                    change.consume()
                    move(if (landscape) amount.x else amount.y)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(if (landscape) 2.dp else 40.dp, if (landscape) 40.dp else 2.dp)
                .background(GpColor.edge),
        )
    }
}

/**
 * The Toggle ends and Per dp of a value chip of [target] on [source] ([ChipValue]), null for any
 * other: a pad axis or trigger in % per dp, Gyro sensitivity in RWS per dp when [g]'s game is
 * known (else counts per degree per dp), Touch sensitivity in its own unit.
 */
private fun chipValue(target: OutputTarget, source: InputSource, e: Bindings.Entry?, g: GyroSettings): ChipValue? {
    if (!target.valueTarget || !source.slides) return null
    val move = source is InputSource.Surface
    val def = SetValue.defaultPerDp(target, e?.range)
    val init = SetValue.initial(target)
    return when (target) {
        is OutputTarget.GyroSens -> {
            val c = g.gameCountsPer360
            if (c > 0f) ChipValue(
                init, move, e?.perDp, def, 0.1f, 0.001f, { "%.3f RWS".format(it) },
                shown = { GameSens.rws(it, c) }, stored = { GameSens.sensOf(it, c) },
            ) else ChipValue(init, move, e?.perDp, def, 1f, 0.005f, { "%.3f".format(it) })
        }
        is OutputTarget.TouchSens -> ChipValue(init, move, e?.perDp, def, 0.1f, 0.001f, { "%.3f".format(it) })
        OutputTarget.TapTime, is OutputTarget.GyroGlide -> ChipValue(init, move, e?.perDp, def, 10f, 0.1f, { "%.1f ms".format(it) })
        is OutputTarget.TiltRange -> ChipValue(init, move, e?.perDp, def, 1f, 0.01f, { "%.2f°".format(it) })
        else -> ChipValue(
            init, move, e?.perDp, def, 5f, 0.05f, { "%.2f %%".format(it) },
            shown = { it * 100f }, stored = { it / 100f },
        )
    }
}

/** Touch sensitivity typed into a range goes up to this. */
private const val MAX_TOUCH_SENS_TYPED = 50f

/**
 * The Range of a chip of [target] ([ChipRange]), null for a target that takes none: a game pad
 * axis or trigger in %, Gyro sensitivity in RWS when [g]'s game is known, else counts per
 * degree, its slider up to the Slider cap (App › Gyro). A new Touch sensitivity range is centred on [touchSens].
 */
@Composable
private fun chipRange(target: OutputTarget, current: AxisRange?, g: GyroSettings, touchSens: Float): ChipRange? {
    val runtime = LocalContext.current.runtime
    val capRws by runtime.sensCapRws.collectAsStateWithLifecycle()
    val capCounts by runtime.sensCapCounts.collectAsStateWithLifecycle()
    return when (target) {
        is OutputTarget.PadAxis -> ChipRange(
            current, AxisRange(0f, 1f), AxisRange(0f, 1f), 0f..100f, 0f..100f, 1f, { "%.0f %%".format(it) },
            "What the input's 0 and full send: the stick or trigger moves from the first to the second as the input " +
                    "goes from 0 to full (past its deadzones). Drag one handle past the other to reverse it.",
            shown = { it * 100f }, stored = { it / 100f },
        )

        is OutputTarget.GyroSens -> {
            val c = g.gameCountsPer360
            val base = if (target.named > 0) g.sensitivity else g.sensitivityOf(if (target.axis == MotionAxis.NONE) MotionAxis.ROLL else target.axis)
            val initial = ChipEdit.aroundSens(base)
            val hint = "The gyro sensitivity at the input's 0 and at full; it changes evenly between them while the input " +
                    "is active (a finger on the button, a trigger off its rest) and goes back when it lets go. " +
                    "Drag one handle past the other to reverse it. Tap near a handle to type a value above the Slider cap."
            if (c > 0f) ChipRange(
                current, initial, null, 0f..capRws.coerceAtMost(GameSens.rws(MAX_GYRO_SENS, c)), 0f..GameSens.rws(MAX_GYRO_SENS, c),
                0.01f, { "%.2f RWS".format(it) }, hint,
                shown = { GameSens.rws(it, c) }, stored = { GameSens.sensOf(it, c) },
            ) else ChipRange(
                current, initial, null, 0f..capCounts.coerceAtMost(MAX_GYRO_SENS), 0f..MAX_GYRO_SENS,
                0.5f, { "%.1f".format(it) }, hint,
            )
        }

        is OutputTarget.TouchSens -> {
            val base = touchSens
            ChipRange(
                current, ChipEdit.aroundSens(base), null, 0f..10f, 0f..MAX_TOUCH_SENS_TYPED, 0.05f, { "%.2f".format(it) },
                "The touchpad's Move sensitivity at the input's 0 and at full; it changes evenly between them while " +
                    "the input is active and goes back when it lets go (unless a Toggle keeps it). Drag one handle past the other to reverse it.",
            )
        }

        OutputTarget.TapTime -> {
            val lo = Workspace.MIN_LONG_PRESS_MS.toFloat()
            val hi = Workspace.MAX_LONG_PRESS_MS.toFloat()
            ChipRange(
                current, ChipEdit.TAP_TIME_RANGE, null, lo..hi, lo..hi, 10f, { "%.0f ms".format(it) },
                "The Tap time at the input's 0 and at full: how long a tap may last, and the gap of a double tap, for " +
                    "the workspace's buttons, touchpad and keys without their own. It changes the taps to come while the " +
                    "input is active and goes back when it lets go (unless a Toggle keeps it). Drag one handle past the other to reverse it.",
            )
        }

        is OutputTarget.GyroGlide -> {
            val lo = GyroSettings.MIN_GLIDE_MS
            val hi = GyroSettings.MAX_GLIDE_MS
            ChipRange(
                current, ChipEdit.GLIDE_RANGE, null, lo..hi, lo..hi, 5f, { "%.0f ms".format(it) },
                "The gyro's inertia glide at the input's 0 and at full: how long the view glides on after a ratchet " +
                    "turns the gyro off. Inertia must be on (Settings › Gyro). It changes while the input is active and goes " +
                    "back when it lets go (unless a Toggle keeps it). Drag one handle past the other to reverse it.",
            )
        }

        is OutputTarget.TiltRange -> {
            val lo = GyroSettings.MIN_TILT_RANGE_DEG
            val hi = GyroSettings.MAX_TILT_RANGE_DEG
            ChipRange(
                current, ChipEdit.TILT_RANGE, null, lo..hi, lo..hi, 1f, { "%.0f°".format(it) },
                "The tilt range at the input's 0 and at full: how far you tilt the phone for a full Tilt. It changes " +
                    "while the input is active and goes back when it lets go (unless a Toggle keeps it). Drag one handle past the other to reverse it.",
            )
        }

        else -> null
    }
}

/**
 * The workspace's named sensitivities ([NamedSens]) in the library's Sensitivity tab: add a gyro
 * or touch one, rename (the pencil) or delete (the bin) each. Their chips are in the list above, to map onto sliders.
 */
@Composable
private fun NamedSensManager(
    named: List<NamedSens>,
    onAdd: (touch: Boolean) -> Unit,
    onRename: (NamedSens) -> Unit,
    onDelete: (NamedSens) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            "Your sensitivities: map one onto a slider to set it, and pick it in a sensitivity's settings (\"follows\") to use it. " +
                "Deleting one leaves what followed it at the value it gave.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = false, onClick = { onAdd(false) }, label = { Text("+ Gyro sens") })
            FilterChip(selected = false, onClick = { onAdd(true) }, label = { Text("+ Touch sens") })
        }
        for (ns in named) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    ns.name + if (ns.touch) "  (touch)" else "  (gyro)",
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                )
                IconTap(GpIcons.Pencil, "Rename " + ns.name, { onRename(ns) }, box = GpDim.touch)
                IconTap(GpIcons.Bin, "Delete " + ns.name, { onDelete(ns) }, box = GpDim.touch)
            }
        }
    }
}

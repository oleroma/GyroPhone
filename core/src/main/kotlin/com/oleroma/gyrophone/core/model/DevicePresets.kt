package com.oleroma.gyrophone.core.model

import com.oleroma.gyrophone.core.hid.AndroidKeyToHid
import com.oleroma.gyrophone.core.hid.HidUsage
import kotlinx.serialization.Serializable

/**
 * What the physical devices attached to the phone do: any game pad's buttons and sticks
 * ([controller]), a keyboard's keys ([keyboard]) and a mouse's buttons, wheel and movement
 * ([mouse]), and the phone's own volume rocker ([phone]). Presets live beside the workspaces, not in them: a workspace pins one
 * ([Workspace.devicePreset]) and uses it while it is active; a workspace pinning none leaves the
 * devices doing nothing. Mappings use the workspace's layer numbers ([Mapping.set]).
 */
@Serializable
data class DevicePreset(
    val id: String,
    val name: String,
    val controller: List<Mapping> = emptyList(),
    val keyboard: List<Mapping> = emptyList(),
    val mouse: List<Mapping> = emptyList(),
    /**
     * The phone's own keys: its volume rocker ([AndroidKey.VOLUME_UP], [AndroidKey.VOLUME_DOWN]),
     * read while the pad is open. A rocker key with no mapping here turns the PC's volume
     * ([DevicePresets.withPhoneDefaults]).
     */
    val phone: List<Mapping> = emptyList(),
    /** Keys and buttons (controller, keyboard, mouse, phone) with gesture timings of their own. */
    val timings: List<KeyTiming> = emptyList(),
    /** The sticks' tuning by [PhysicalSticks] id ("ls", "rs"); one not listed has the defaults. */
    val sticks: Map<String, StickTuning> = emptyMap(),
    /** The triggers' tuning by [PhysicalSticks] id ("lt", "rt"); one not listed has the defaults. */
    val triggers: Map<String, TriggerTuning> = emptyMap(),
    /** Keys and buttons with settings of their own while held ([HeldButton]): gyro sensitivity and acceleration, touchpad speed. */
    val held: List<HeldButton> = emptyList(),
) {
    /** Control [id]'s settings while held, or null. */
    fun held(id: String): HeldButton? = held.firstOrNull { it.id == id }

    /**
     * Control [id] (pressed by [sources]) with its settings in mapping set [set] [change]d; one left
     * with none, and no gyro mappings of its own ([motionMapped]), is dropped.
     */
    fun withHeld(id: String, sources: List<InputSource>, set: Int, change: (ButtonGyro) -> ButtonGyro): DevicePreset {
        val h = (held(id) ?: HeldButton(id, sources)).withGyro(set, change).copy(sources = sources)
        val rest = held.filter { it.id != id }
        return copy(held = if (h.gyro.isEmpty() && !motionMapped(id)) rest else rest + h)
    }

    /** Control [id] maps gyro axes of its own while held (its Motion tab). */
    fun motionMapped(id: String): Boolean = PhysicalDevice.entries.any { d ->
        mappings(d).any { (it.source as? InputSource.Gyro)?.id == HeldButton.GYRO_ID + id }
    }

    /**
     * These after control [id]'s (pressed by [sources]) mappings changed: kept as held while it
     * maps gyro axes of its own, so the engine knows what presses it; dropped once it has nothing.
     */
    fun syncHeld(id: String, sources: List<InputSource>): DevicePreset {
        val h = held(id)
        val rest = held.filter { it.id != id }
        return when {
            motionMapped(id) -> copy(held = rest + (h?.copy(sources = sources) ?: HeldButton(id, sources)))
            h != null && h.gyro.isEmpty() -> copy(held = rest)
            else -> this
        }
    }

    /** Stick [id]'s tuning in effect. */
    fun stick(id: String): StickTuning = sticks[id] ?: StickTuning()

    /** Trigger [id]'s tuning in effect. */
    fun trigger(id: String): TriggerTuning = triggers[id] ?: TriggerTuning()

    fun withStick(id: String, t: StickTuning): DevicePreset =
        copy(sticks = if (t == StickTuning()) sticks - id else sticks + (id to t))

    fun withTrigger(id: String, t: TriggerTuning): DevicePreset =
        copy(triggers = if (t == TriggerTuning()) triggers - id else triggers + (id to t))

    /** [keyCode]'s own timings, or null: the workspace's. */
    fun timing(keyCode: Int): KeyTiming? = timings.firstOrNull { it.keyCode == keyCode }

    /** With every key's times back to the workspace's; each keeps its How. */
    fun withoutTimes(): DevicePreset =
        copy(timings = timings.map { it.copy(longPressMs = null, doubleTapMs = null) }.filter { it.how != null })

    /** [keyCode] with its timings [change]d; one left with none of its own is dropped. */
    fun withTiming(keyCode: Int, change: (KeyTiming) -> KeyTiming): DevicePreset {
        val t = change(timing(keyCode) ?: KeyTiming(keyCode))
        val rest = timings.filter { it.keyCode != keyCode }
        return copy(timings = if (t.longPressMs == null && t.doubleTapMs == null && t.how == null) rest else rest + t)
    }

    fun mappings(device: PhysicalDevice): List<Mapping> = when (device) {
        PhysicalDevice.CONTROLLER -> controller
        PhysicalDevice.KEYBOARD -> keyboard
        PhysicalDevice.MOUSE -> mouse
        PhysicalDevice.PHONE -> phone
    }

    fun withMappings(device: PhysicalDevice, m: List<Mapping>): DevicePreset = when (device) {
        PhysicalDevice.CONTROLLER -> copy(controller = m)
        PhysicalDevice.KEYBOARD -> copy(keyboard = m)
        PhysicalDevice.MOUSE -> copy(mouse = m)
        PhysicalDevice.PHONE -> copy(phone = m)
    }
}

/**
 * A physical key's or button's own settings while held, per mapping set ([ButtonGyro], like a touch
 * button's [TouchControl.gyro]): [id] is its device and drawing's control ("CONTROLLER:lt"),
 * [sources] the inputs that press it (any of them held = it is held).
 */
@Serializable
data class HeldButton(val id: String, val sources: List<InputSource>, val gyro: List<ButtonGyro> = emptyList()) {
    companion object {
        /**
         * Before [id]: the button as a gyro mapping's owner ([InputSource.Gyro.id]), mapped in its
         * Motion tab: that axis does this instead while it is held.
         */
        const val GYRO_ID = "phys:"
    }

    /** Its settings with mapping sets [sets] in use (Base first): each set's own over the ones below. */
    fun gyroIn(sets: List<Int>): ButtonGyro =
        sets.fold(ButtonGyro()) { r, s -> gyro.firstOrNull { it.set == s }?.let { r.under(it) } ?: r }

    /** Copy with set [set]'s settings changed by [change] (one that sets nothing goes). */
    fun withGyro(set: Int, change: (ButtonGyro) -> ButtonGyro): HeldButton {
        val g = change(gyro.firstOrNull { it.set == set } ?: ButtonGyro(set))
        return copy(gyro = gyro.filterNot { it.set == set } + listOfNotNull(g.takeIf { it.any }))
    }
}

/**
 * A physical key's or button's own gesture timings ([InputSource.KeyGesture]); null = the
 * workspace's ([Workspace.longPressMs], [Workspace.doubleTapMs]).
 */
@Serializable
data class KeyTiming(
    val keyCode: Int,
    val longPressMs: Int? = null,
    val doubleTapMs: Int? = null,
    /** How its chips press when they don't set their own ([ButtonHow]); null = Held. */
    val how: How? = null,
    /** [how] Repeat's count. */
    val repeat: Int = 2,
) {
    /** It has a time of its own. */
    val timed: Boolean get() = longPressMs != null || doubleTapMs != null
}

/** How a stick's travel past its inner deadzone turns into output ([StickTuning.curve]). */
@Serializable
enum class StickCurve(val label: String) {
    LINEAR("Linear"),
    /** Finer near the centre: travel squared. */
    SOFT("Soft"),
    /** Quicker off the centre: the square root of travel. */
    AGGRESSIVE("Aggressive");

    fun apply(t: Float): Float = when (this) {
        LINEAR -> t
        SOFT -> t * t
        AGGRESSIVE -> kotlin.math.sqrt(t)
    }
}

/**
 * A physical stick's tuning, kept in its [DevicePreset]. The stick is read as one round vector:
 * nothing below [inner] (a share of full travel), full from [outer] on, travel between them
 * shaped by [curve] and scaled by [sensitivity]. Its directions (Left, Right, Up, Down) are pies
 * [pieX] (left and right) and [pieY] (up and down) degrees wide around their axis: wider than 90
 * overlap, so a diagonal presses both. [outerRing]: how far it is pushed (between the deadzones,
 * before the curve) for its Outer inputs ([AxisStage.OUTER]).
 */
@Serializable
data class StickTuning(
    val inner: Float = 0.10f,
    val outer: Float = 0.95f,
    val curve: StickCurve = StickCurve.LINEAR,
    val sensitivity: Float = 1f,
    val outerRing: Float = 0.85f,
    val pieX: Float = 135f,
    val pieY: Float = 135f,
    /**
     * Flick stick ([com.oleroma.gyrophone.core.engine.FlickStick]): the stick turns the camera
     * (mouse) the way it points, by the game's full turn; its own mappings do nothing then.
     */
    val flick: Boolean = false,
) {
    companion object {
        const val MIN_PIE = 30f
        const val MAX_PIE = 180f
    }
}

/**
 * A physical trigger's tuning, kept in its [DevicePreset]: its Press ([AxisStage.PRESS]) is on from
 * [press] of its pull, its Full pull ([AxisStage.FULL_PULL]) from [full].
 */
@Serializable
data class TriggerTuning(val press: Float = 0.5f, val full: Float = 0.95f)

/** The sticks and triggers a [DevicePreset] tunes, by id, with their axes. */
object PhysicalSticks {
    /** Stick id to its X and Y axes. */
    val sticks: Map<String, Pair<Int, Int>> = linkedMapOf(
        "ls" to (AndroidAxis.X to AndroidAxis.Y),
        "rs" to (AndroidAxis.Z to AndroidAxis.RZ),
    )

    /** [axis] is one of a stick's ([sticks]). */
    fun isStickAxis(axis: Int): Boolean = sticks.values.any { (x, y) -> axis == x || axis == y }

    /**
     * Whether a pad puts its right stick on RX / RY ([has]: it reports that axis). Pads on
     * Generic.kl do (and sometimes put triggers on Z / RZ); Z / RZ are the stick only without
     * RX / RY, or when the triggers have axes of their own (LTRIGGER, RTRIGGER, GAS, BRAKE).
     */
    fun rightStickOnRx(has: (Int) -> Boolean): Boolean {
        val triggers = has(AndroidAxis.LTRIGGER) || has(AndroidAxis.RTRIGGER) || has(AndroidAxis.GAS) || has(AndroidAxis.BRAKE)
        val zStick = has(AndroidAxis.Z) && has(AndroidAxis.RZ) &&
            (!has(AndroidAxis.RX) || !has(AndroidAxis.RY) || triggers)
        return !zStick && has(AndroidAxis.RX) && has(AndroidAxis.RY)
    }

    /**
     * Axis [axis] of a pad as the mappings and the controller drawing have it. On a pad whose right
     * stick is RX / RY ([rx], [rightStickOnRx]) that stick is Z / RZ, and its own Z / RZ (its
     * triggers) are LTRIGGER / RTRIGGER ([canonicalValue]). Other axes and pads keep theirs.
     */
    fun canonicalAxis(axis: Int, rx: Boolean): Int = if (!rx) axis else when (axis) {
        AndroidAxis.RX -> AndroidAxis.Z
        AndroidAxis.RY -> AndroidAxis.RZ
        AndroidAxis.Z -> AndroidAxis.LTRIGGER
        AndroidAxis.RZ -> AndroidAxis.RTRIGGER
        else -> axis
    }

    /** [value] of [axis] as its [canonicalAxis]'s: a trigger on a centred Z / RZ (at rest -1) as 0..1. */
    fun canonicalValue(axis: Int, value: Float, rx: Boolean): Float =
        if (rx && (axis == AndroidAxis.Z || axis == AndroidAxis.RZ)) ((value + 1f) * 0.5f).coerceIn(0f, 1f) else value

    /**
     * [value] of [axis] is held off its rest, for "Fade when phone rests"; [zStick]: the pad's right stick is Z / RZ
     * (else they are triggers, and it is RX / RY). A trigger only counts when pulled: some rest at -1.
     */
    fun offRest(axis: Int, value: Float, zStick: Boolean): Boolean {
        val stick = when (axis) {
            AndroidAxis.X, AndroidAxis.Y, AndroidAxis.HAT_X, AndroidAxis.HAT_Y -> true
            AndroidAxis.RX, AndroidAxis.RY -> if (zStick) return false else true
            AndroidAxis.Z, AndroidAxis.RZ -> zStick
            else -> false
        }
        return (if (stick) kotlin.math.abs(value) else value) > REST_OFF
    }

    private const val REST_OFF = 0.3f

    /** Trigger id to the axes its pull may come as. */
    val triggers: Map<String, Pair<Int, Int>> = linkedMapOf(
        "lt" to (AndroidAxis.LTRIGGER to AndroidAxis.BRAKE),
        "rt" to (AndroidAxis.RTRIGGER to AndroidAxis.GAS),
    )
}

/** The kinds of physical device a [DevicePreset] maps. */
enum class PhysicalDevice(val label: String) { CONTROLLER("Controller"), KEYBOARD("Keyboard"), MOUSE("Mouse"), PHONE("Phone") }

object DevicePresets {
    /** The id prefix of a physical control's stand-in in the editors ("dev:CONTROLLER:a"). */
    private const val STAND_IN_PREFIX = "dev:CONTROLLER:"

    /**
     * [p] with the mappings an older editor saved on a controller button's touch-button stand-in
     * (InputSource.Touch "dev:CONTROLLER:<id>", which never fire) moved to that button's press;
     * the stand-in's other touch and surface inputs are dropped.
     */
    fun fixStandIns(p: DevicePreset): DevicePreset {
        fun standIn(s: InputSource): String? = when (s) {
            is InputSource.Touch -> s.id
            is InputSource.TouchTap -> s.id
            is InputSource.TouchDoubleTap -> s.id
            is InputSource.TouchLongPress -> s.id
            is InputSource.TouchRelease -> s.id
            is InputSource.TouchArea -> s.id
            is InputSource.Surface -> s.id
            else -> null
        }?.takeIf { it.startsWith(STAND_IN_PREFIX) }
        if (p.controller.none { standIn(it.source) != null }) return p
        val controls = (PhysicalLayouts.controllerFront.controls + PhysicalLayouts.controllerBack.controls).associateBy { it.id }
        val fixed = p.controller.flatMap { m ->
            val id = standIn(m.source) ?: return@flatMap listOf(m)
            if (m.source !is InputSource.Touch) return@flatMap emptyList()
            // A stick's press is its Click; a button's its first input (Press), a trigger's its Pull.
            val inputs = controls[id.removePrefix(STAND_IN_PREFIX)]?.inputs.orEmpty()
            val press = inputs.firstOrNull { it.label == "Click" } ?: inputs.firstOrNull()
                ?: return@flatMap emptyList()
            press.sources.map { m.copy(source = it) }
        }.distinct()
        return p.copy(controller = fixed)
    }

    /**
     * [p] with its controller's old any-direction Outer mappings ([AxisStage.OUTER] on a whole stick
     * axis, a card no longer shown) as the same mapping in each of that stick's four directions'
     * outer zones; [p] itself when it has none.
     */
    fun foldOuterAny(p: DevicePreset): DevicePreset {
        fun any(s: InputSource) = s is InputSource.Axis && s.stage == AxisStage.OUTER && s.half == AxisHalf.FULL
        if (p.controller.none { any(it.source) }) return p
        val folded = p.controller.flatMap { m ->
            val s = m.source as? InputSource.Axis
            if (s == null || !any(s)) return@flatMap listOf(m)
            val (x, y) = PhysicalSticks.sticks.values.firstOrNull { (a, b) -> s.axis == a || s.axis == b } ?: (s.axis to -1)
            listOf(x to AxisHalf.NEGATIVE, x to AxisHalf.POSITIVE, y to AxisHalf.NEGATIVE, y to AxisHalf.POSITIVE)
                .filter { it.first >= 0 }
                .map { (a, h) -> m.copy(source = InputSource.Axis(a, h, AxisStage.OUTER)) }
        }.distinct()
        return p.copy(controller = folded)
    }

    /** [set] with every device preset's [foldOuterAny]; [set] itself when none has any. */
    fun foldOuterAny(set: Profile): Profile {
        val presets = set.devicePresets.map(::foldOuterAny)
        return if (presets.indices.all { presets[it] === set.devicePresets[it] }) set else set.copy(devicePresets = presets)
    }

    /** What a device does with nothing remapped: [standard]'s mappings of that device. */
    fun standardOf(device: PhysicalDevice): List<Mapping> = when (device) {
        PhysicalDevice.CONTROLLER -> KnownLayouts.standardControllerMappings()
        PhysicalDevice.KEYBOARD -> standardKeyboard()
        PhysicalDevice.MOUSE -> standardMouse()
        PhysicalDevice.PHONE -> standardPhone()
    }

    /** One line of what a control does: in mapping set [set], its input [input] (Press, Tap...) sends [targets]. */
    data class Remap(val set: Int, val input: String, val targets: List<OutputTarget>)

    /**
     * What a control with [inputs] of [device] does in [mappings], every set, Base first: its
     * remaps. A mapping that only does what the control is ([standardOf]: A to A, a key to the
     * same key, the rocker to the PC's volume) is not a remap.
     */
    fun remaps(device: PhysicalDevice, mappings: List<Mapping>, inputs: List<BindableInput>): List<Remap> {
        val same = standardOf(device).map { it.source to it.target }.toSet()
        return mappings.map { it.set }.distinct().sorted().flatMap { set ->
            inputs.mapNotNull { input ->
                val targets = mappings.filter {
                    it.set == set && input.sources.any { s -> Bindings.sameSource(s, it.source) } &&
                        (it.source to it.target) !in same
                }.map { it.target }.distinct()
                if (targets.isEmpty()) null else Remap(set, input.label, targets)
            }
        }
    }

    /** How a control swaps: sticks only with sticks, a mouse's movement with nothing, the rest with each other. */
    private fun swapKind(inputs: List<BindableInput>): Int = when {
        inputs.any { it.mouseMotion } -> 2
        inputs.any { it.analog } -> 1
        else -> 0
    }

    /** Whether controls with [a] and [b] inputs can swap what they do ([swap]). */
    fun canSwap(a: List<BindableInput>, b: List<BindableInput>): Boolean = swapKind(a) == swapKind(b) && swapKind(a) != 2

    /** Stands in for a mapping's source while [swap] compares what mappings do. */
    private val NO_SOURCE = InputSource.Key(-1)

    /** A control's main input: its Press, a trigger's Pull, a stick's Click; else its first. */
    private fun mainInput(inputs: List<BindableInput>): BindableInput? =
        inputs.firstOrNull { it.label == "Press" || it.label == "Pull" || it.label == "Click" } ?: inputs.firstOrNull()

    /**
     * Which input of [b] each input of [a] trades with: main with main ([mainInput]), the others
     * by gesture (a stick's "Click tap" with a button's "Tap") or name. One with no partner keeps
     * what it does (a trigger's Full pull swapped with a button).
     */
    private fun partners(a: List<BindableInput>, b: List<BindableInput>): List<Pair<BindableInput, BindableInput>> {
        // A gesture (Tap, Long press, Press pulse...) by its gesture; anything else by its name.
        fun name(i: BindableInput) = (i.sources.firstOrNull() as? InputSource.KeyGesture)?.let { "gesture " + it.gesture.name }
            ?: i.label.lowercase()
        val ma = mainInput(a)
        val mb = mainInput(b)
        return a.mapNotNull { i ->
            val j = if (i === ma) mb else b.firstOrNull { it !== mb && name(it) == name(i) }
            j?.let { i to it }
        }
    }

    /**
     * [p] with controls [aId] and [bId] of [device] (with inputs [a] and [b]) trading everything
     * they do, in every mapping set: their mappings, gyro while held ([HeldButton]) and their own
     * gesture timings. Sticks and triggers keep their tuning: that is about the hardware.
     */
    fun swap(
        p: DevicePreset,
        device: PhysicalDevice,
        aId: String,
        a: List<BindableInput>,
        bId: String,
        b: List<BindableInput>,
    ): DevicePreset {
        if (aId == bId || !canSwap(a, b)) return p
        val pairs = partners(a, b)
        fun owns(input: BindableInput, m: Mapping) = input.sources.any { Bindings.sameSource(it, m.source) }
        val list = p.mappings(device)
        val moved = pairs.flatMap { (i, j) ->
            // What x's mappings do (set, target, options, range), without their source.
            fun keys(x: BindableInput) = list.filter { owns(x, it) }.map { it.copy(source = NO_SOURCE) }.distinct()
            j.sources.flatMap { s -> keys(i).map { it.copy(source = s) } } +
                i.sources.flatMap { s -> keys(j).map { it.copy(source = s) } }
        }
        val kept = list.filterNot { m -> pairs.any { (i, j) -> owns(i, m) || owns(j, m) } }
        // Gyro while held: owned by the control's id.
        val ga = HeldButton.GYRO_ID + device.name + ":" + aId
        val gb = HeldButton.GYRO_ID + device.name + ":" + bId
        fun regyro(m: Mapping): Mapping {
            val g = m.source as? InputSource.Gyro ?: return m
            return when (g.id) {
                ga -> m.copy(source = g.copy(id = gb))
                gb -> m.copy(source = g.copy(id = ga))
                else -> m
            }
        }
        var out = p.withMappings(device, kept + moved)
        out = PhysicalDevice.entries.fold(out) { d, dev -> d.withMappings(dev, d.mappings(dev).map(::regyro)) }
        val ha = device.name + ":" + aId
        val hb = device.name + ":" + bId
        // Held is the control's main input: a button's Press, a trigger's Pull, a stick's Click.
        fun press(inputs: List<BindableInput>) = mainInput(inputs)?.sources.orEmpty()
        out = out.copy(
            held = out.held.map { h ->
                when (h.id) {
                    ha -> h.copy(id = hb, sources = press(b))
                    hb -> h.copy(id = ha, sources = press(a))
                    else -> h
                }
            },
        )
        // Own gesture timings follow the button's gestures.
        fun code(inputs: List<BindableInput>) = mainInput(inputs)?.sources?.firstNotNullOfOrNull { (it as? InputSource.Key)?.keyCode }
        val ka = code(a)
        val kb = code(b)
        if (ka != null && kb != null) {
            out = out.copy(
                timings = out.timings.map {
                    when (it.keyCode) {
                        ka -> it.copy(keyCode = kb)
                        kb -> it.copy(keyCode = ka)
                        else -> it
                    }
                },
            )
        }
        return out
    }

    fun newId(taken: Collection<String>): String {
        var n = 1
        while ("preset$n" in taken) n++
        return "preset$n"
    }

    /** "Preset 1", "Preset 2"…: the first not in [taken]. */
    fun newName(taken: Collection<String>): String {
        var n = 1
        while ("Preset $n" in taken) n++
        return "Preset $n"
    }

    /** A new preset where every device does what it is: pad to pad, keys to the same keys, mouse to mouse, rocker to PC volume. */
    fun standard(id: String, name: String): DevicePreset =
        DevicePreset(id, name, KnownLayouts.standardControllerMappings(), standardKeyboard(), standardMouse(), standardPhone())

    /** The phone's volume rocker to the PC's volume keys. */
    fun standardPhone(): List<Mapping> = listOf(
        Mapping(InputSource.Key(AndroidKey.VOLUME_UP), OutputTarget.Key(HidUsage.VOLUME_UP)),
        Mapping(InputSource.Key(AndroidKey.VOLUME_DOWN), OutputTarget.Key(HidUsage.VOLUME_DOWN)),
    )

    /**
     * [phone] mappings with each rocker key that nothing maps (no press or gesture of it, in any
     * set) turning the PC's volume ([standardPhone]): an unmapped rocker is the PC's volume.
     */
    fun withPhoneDefaults(phone: List<Mapping>): List<Mapping> {
        fun maps(m: Mapping, code: Int) = when (val s = m.source) {
            is InputSource.Key -> s.keyCode == code
            is InputSource.KeyGesture -> s.keyCode == code
            else -> false
        }
        val missing = standardPhone().filter { d -> phone.none { maps(it, (d.source as InputSource.Key).keyCode) } }
        return if (missing.isEmpty()) phone else phone + missing
    }

    /** [p] with [withPhoneDefaults] filled in, so its editor shows what the rocker does. */
    fun withPhoneDefaults(p: DevicePreset): DevicePreset {
        val phone = withPhoneDefaults(p.phone)
        return if (phone === p.phone) p else p.copy(phone = phone)
    }

    /**
     * Every key of a keyboard to the same key on the PC: the drawn keys, then the keys the drawing
     * has no place for (media and volume keys and the like).
     */
    fun standardKeyboard(): List<Mapping> =
        (PhysicalLayouts.keyboardRows.flatten().mapNotNull { it.code } + AndroidKeyToHid.keyCodes).mapNotNull { code ->
            AndroidKeyToHid.usage(code)?.let { Mapping(InputSource.Key(code), OutputTarget.Key(it)) }
        }.distinct()

    /** Mouse buttons, wheel and movement to the same on the PC. */
    fun standardMouse(): List<Mapping> = listOf(
        Mapping(InputSource.Key(AndroidKey.MOUSE_LEFT), OutputTarget.Mouse(MouseButton.LEFT)),
        Mapping(InputSource.Key(AndroidKey.MOUSE_RIGHT), OutputTarget.Mouse(MouseButton.RIGHT)),
        Mapping(InputSource.Key(AndroidKey.MOUSE_MIDDLE), OutputTarget.Mouse(MouseButton.MIDDLE)),
        Mapping(InputSource.Key(AndroidKey.MOUSE_BACK), OutputTarget.Mouse(MouseButton.BACK)),
        Mapping(InputSource.Key(AndroidKey.MOUSE_FORWARD), OutputTarget.Mouse(MouseButton.FORWARD)),
        Mapping(InputSource.Key(AndroidKey.MOUSE_WHEEL_UP), OutputTarget.Wheel(1)),
        Mapping(InputSource.Key(AndroidKey.MOUSE_WHEEL_DOWN), OutputTarget.Wheel(-1)),
        Mapping(InputSource.Axis(AndroidAxis.MOUSE_X), OutputTarget.MouseAxis(MouseMotion.MOVE_X)),
        Mapping(InputSource.Axis(AndroidAxis.MOUSE_Y), OutputTarget.MouseAxis(MouseMotion.MOVE_Y)),
    )

    /** The ids of the workspaces of [set] that pin preset [id]. */
    fun pinnedBy(set: Profile, id: String): List<String> =
        set.workspaces.filter { it.devicePreset == id }.map { it.id }

    /** [set] with [preset] added or, by id, replaced. */
    fun put(set: Profile, preset: DevicePreset): Profile {
        val i = set.devicePresets.indexOfFirst { it.id == preset.id }
        return set.copy(
            devicePresets = if (i < 0) set.devicePresets + preset
            else set.devicePresets.mapIndexed { k, p -> if (k == i) preset else p },
        )
    }

    /**
     * [p] with mapping set [set] gone from device preset [presetId]: its mappings on
     * every device, the Layer actions to it and its held buttons' settings in it ([HeldButton.gyro]).
     * Left as it is while another workspace pinning that preset still has a layer with that id.
     */
    fun dropSet(p: Profile, presetId: String?, set: Int): Profile {
        val id = presetId ?: return p
        val preset = p.devicePresets.firstOrNull { it.id == id } ?: return p
        if (p.workspaces.any { w -> w.devicePreset == id && w.sets.any { it.id == set } }) return p
        val next = PhysicalDevice.entries.fold(preset) { d, dev -> d.withMappings(dev, Bindings.dropSet(d.mappings(dev), set)) }
        // A held button left with no settings and no gyro mappings of its own goes ([DevicePreset.withHeld]).
        val held = next.held.mapNotNull { h ->
            if (h.gyro.none { it.set == set }) h
            else h.copy(gyro = h.gyro.filterNot { it.set == set }).takeIf { it.gyro.isNotEmpty() || next.motionMapped(it.id) }
        }
        val dropped = next.copy(held = held)
        return if (dropped == preset) p else put(p, dropped)
    }

    /** [set] without preset [id]; the workspaces that pinned it pin none. */
    fun remove(set: Profile, id: String): Profile = set.copy(
        devicePresets = set.devicePresets.filterNot { it.id == id },
        workspaces = set.workspaces.map { if (it.devicePreset == id) it.copy(devicePreset = null) else it },
    )

    /** [set] with exactly the workspaces [workspaceIds] pinning preset [id] (they leave their old one). */
    fun pin(set: Profile, id: String, workspaceIds: Set<String>): Profile = set.copy(
        workspaces = set.workspaces.map { w ->
            when {
                w.id in workspaceIds -> w.copy(devicePreset = id)
                w.devicePreset == id -> w.copy(devicePreset = null)
                else -> w
            }
        },
    )
}

/**
 * The physical devices as the device screens draw them, each control with the inputs its mapping
 * screen shows. Positions are fractions of a box of the given aspect (width / height).
 */
object PhysicalLayouts {
    /** A key of the keyboard drawing: [code] null is a gap; [width] in key units. */
    data class KeyCell(val code: Int?, val label: String, val width: Float = 1f)

    /** A button's press and, from its first key, its tap, double tap, long press and release. */
    fun buttonInputs(codes: List<Int>, press: String = "Press"): List<BindableInput> {
        val keys = codes.map { InputSource.Key(it) }
        return listOf(BindableInput(press, keys)) + ButtonGesture.entries.map { g ->
            BindableInput(g.label, codes.map { InputSource.KeyGesture(it, g) })
        }
    }

    /**
     * A stick's cards: its axes, its directions (each with its outer zone after a separator,
     * [Bindings.stickOuter], no card of its own) and its Click.
     */
    private fun stickInputs(x: Int, y: Int, click: Int) = listOf(
        BindableInput("X axis", listOf(InputSource.Axis(x)), analog = true),
        BindableInput("Y axis", listOf(InputSource.Axis(y)), analog = true),
        BindableInput("Left", listOf(InputSource.Axis(x, AxisHalf.NEGATIVE))),
        BindableInput("Right", listOf(InputSource.Axis(x, AxisHalf.POSITIVE))),
        BindableInput("Up", listOf(InputSource.Axis(y, AxisHalf.NEGATIVE))),
        BindableInput("Down", listOf(InputSource.Axis(y, AxisHalf.POSITIVE))),
    ) + buttonInputs(listOf(click), "Click").let { b -> b.map { if (it.label == "Click") it else it.copy(label = "Click " + it.label.lowercase()) } }

    /** A D-pad direction: its key (with gestures) and the hat axis half some pads report instead. */
    private fun dpad(label: String, code: Int, hat: Int, half: AxisHalf): List<BindableInput> {
        val b = buttonInputs(listOf(code))
        return listOf(b[0].copy(sources = b[0].sources + InputSource.Axis(hat, half))) + b.drop(1)
    }

    /** The back buttons (P1 and P2 on the right grip, P3 and P4 on the left) and the keys each may come as. */
    val paddles: Map<String, List<Int>> = mapOf(
        "p1" to listOf(AndroidKey.BUTTON_C, AndroidKey.BUTTON_1),
        "p2" to listOf(AndroidKey.BUTTON_Z, AndroidKey.BUTTON_1 + 1),
        "p3" to listOf(AndroidKey.BUTTON_1 + 2),
        "p4" to listOf(AndroidKey.BUTTON_1 + 3),
    )

    /** The controller drawings' box: width / height (a symmetric-stick gamepad seen from above). */
    const val CONTROLLER_ASPECT = 1.5f

    /** The top view's touchpad, drawn but not mapped: left, top, right, bottom. */
    val TOUCHPAD = listOf(0.335f, 0.06f, 0.665f, 0.40f)

    /** The controller's top, laid out symmetrically: D-pad and face buttons high, both sticks low. */
    val controllerFront: ControllerDiagram = run {
        val a = CONTROLLER_ASPECT
        fun round(id: String, label: String, kind: PhysicalKind, x: Float, y: Float, d: Float, inputs: List<BindableInput>) =
            PhysicalControl(id, label, kind, x, y, d / a, d, inputs)
        fun face(id: String, label: String, code: Int, dx: Float, dy: Float) =
            round(id, label, PhysicalKind.FACE, 0.80f + dx * 0.065f, 0.34f + dy * 0.065f * a, 0.088f, buttonInputs(listOf(code)))
        // D-pad: four keys around its centre, each a square of side [k].
        val (cx, cy, k) = Triple(0.20f, 0.34f, 0.088f)
        fun pad(id: String, label: String, code: Int, dx: Float, dy: Float, hat: Int, half: AxisHalf) = PhysicalControl(
            id, label, PhysicalKind.DPAD, cx + dx * k / a, cy + dy * k, k / a, k, dpad(label, code, hat, half),
        )
        ControllerDiagram(
            "Top", DiagramStyle.XBOX, a,
            listOf(
                face("a", "A", AndroidKey.BUTTON_A, 0f, 1f),
                face("b", "B", AndroidKey.BUTTON_B, 1f, 0f),
                face("x", "X", AndroidKey.BUTTON_X, -1f, 0f),
                face("y", "Y", AndroidKey.BUTTON_Y, 0f, -1f),
                round("ls", "LS", PhysicalKind.STICK, 0.35f, 0.56f, 0.20f, stickInputs(AndroidAxis.X, AndroidAxis.Y, AndroidKey.BUTTON_THUMBL)),
                round("rs", "RS", PhysicalKind.STICK, 0.65f, 0.56f, 0.20f, stickInputs(AndroidAxis.Z, AndroidAxis.RZ, AndroidKey.BUTTON_THUMBR)),
                pad("up", "↑", AndroidKey.DPAD_UP, 0f, -1f, AndroidAxis.HAT_Y, AxisHalf.NEGATIVE),
                pad("down", "↓", AndroidKey.DPAD_DOWN, 0f, 1f, AndroidAxis.HAT_Y, AxisHalf.POSITIVE),
                pad("left", "←", AndroidKey.DPAD_LEFT, -1f, 0f, AndroidAxis.HAT_X, AxisHalf.NEGATIVE),
                pad("right", "→", AndroidKey.DPAD_RIGHT, 1f, 0f, AndroidAxis.HAT_X, AxisHalf.POSITIVE),
                round("select", "View", PhysicalKind.SYSTEM, 0.29f, 0.14f, 0.08f, buttonInputs(listOf(AndroidKey.BUTTON_SELECT))),
                round("start", "Menu", PhysicalKind.SYSTEM, 0.71f, 0.14f, 0.08f, buttonInputs(listOf(AndroidKey.BUTTON_START))),
                round("home", "Home", PhysicalKind.SYSTEM, 0.5f, 0.56f, 0.085f, buttonInputs(listOf(AndroidKey.BUTTON_MODE))),
            ),
        )
    }

    /** The controller's underside, as held: triggers and bumpers along the top edge, four back buttons on the grips. */
    val controllerBack: ControllerDiagram = run {
        val a = CONTROLLER_ASPECT
        fun rect(id: String, label: String, kind: PhysicalKind, x: Float, y: Float, w: Float, h: Float, inputs: List<BindableInput>) =
            PhysicalControl(id, label, kind, x, y, w / a, h, inputs)
        fun trigger(code: Int, axis: Int, alt: Int) = listOf(
            BindableInput("Pull", listOf(InputSource.Axis(axis), InputSource.Axis(alt), InputSource.Key(code))),
            BindableInput("Press", listOf(InputSource.Axis(axis, stage = AxisStage.PRESS), InputSource.Axis(alt, stage = AxisStage.PRESS))),
            BindableInput("Full pull", listOf(InputSource.Axis(axis, stage = AxisStage.FULL_PULL), InputSource.Axis(alt, stage = AxisStage.FULL_PULL))),
        ) + ButtonGesture.entries.map { g -> BindableInput(g.label, listOf(InputSource.KeyGesture(code, g))) }
        fun paddle(id: String, x: Float, y: Float) =
            rect(id, id.uppercase(), PhysicalKind.FACE, x, y, 0.15f, 0.15f, buttonInputs(paddles.getValue(id)))
        ControllerDiagram(
            "Back", DiagramStyle.XBOX, a,
            listOf(
                rect("lt", "LT", PhysicalKind.TRIGGER, 0.20f, 0.14f, 0.27f, 0.14f, trigger(AndroidKey.BUTTON_L2, AndroidAxis.LTRIGGER, AndroidAxis.BRAKE)),
                rect("rt", "RT", PhysicalKind.TRIGGER, 0.80f, 0.14f, 0.27f, 0.14f, trigger(AndroidKey.BUTTON_R2, AndroidAxis.RTRIGGER, AndroidAxis.GAS)),
                rect("lb", "LB", PhysicalKind.SHOULDER, 0.22f, 0.30f, 0.33f, 0.08f, buttonInputs(listOf(AndroidKey.BUTTON_L1))),
                rect("rb", "RB", PhysicalKind.SHOULDER, 0.78f, 0.30f, 0.33f, 0.08f, buttonInputs(listOf(AndroidKey.BUTTON_R1))),
                paddle("p3", 0.11f, 0.56f),
                paddle("p4", 0.15f, 0.80f),
                paddle("p1", 0.89f, 0.56f),
                paddle("p2", 0.85f, 0.80f),
            ),
        )
    }

    // The handles drawing, in handle heights: a handle on each side of the phone (as the companion's
    // overlay draws them), the bumper and trigger above each handle, the back buttons and Home below.
    /** Its box's height in handle heights; its width is two handles and what is between them. */
    const val HANDLES_H = 1.52f
    /** Between the handles: the phone, or in [controllerHandlesNarrow] just a gap. */
    const val HANDLES_PHONE = 2f
    const val HANDLES_GAP = 0.2f
    /** Each handle's width; the phone fills the rest between them. */
    const val HANDLE_W = 0.5f
    /** Where the handles and the phone start, down from the box's top. */
    const val HANDLES_TOP = 0.36f

    /**
     * Every controller control in one drawing, laid out on the handles: on the left handle the stick
     * above the D-pad, on the right the face buttons above the stick, View and Menu in the handles'
     * inner top corners; above each handle its trigger, then its bumper, the same size; under each
     * handle its two back buttons, and Home under the phone.
     */
    val controllerHandles: ControllerDiagram = handles(HANDLES_PHONE)

    /** [controllerHandles] without the phone: the handles side by side, for a narrow (portrait) screen. */
    val controllerHandlesNarrow: ControllerDiagram = handles(HANDLES_GAP)

    /** The handles drawing with [between] handle heights between the handles. */
    private fun handles(between: Float): ControllerDiagram {
        val width = 2 * HANDLE_W + between
        val all = (controllerFront.controls + controllerBack.controls).associateBy { it.id }
        val t = HANDLES_TOP
        val left = HANDLE_W / 2
        val right = width - HANDLE_W / 2
        // A control centred at (x, y), w by h, all in handle heights.
        fun at(id: String, x: Float, y: Float, w: Float, h: Float = w) =
            all.getValue(id).copy(x = x / width, y = y / HANDLES_H, w = w / width, h = h / HANDLES_H)
        val stick = 0.27f
        val key = 0.125f
        val gap = 0.125f // from a cluster's centre to each of its keys
        val bar = HANDLE_W - 0.04f
        val barH = 0.13f
        val small = 0.12f
        val paddle = 0.2f
        val bottom = t + 1f + 0.03f + 0.06f
        return ControllerDiagram(
            "Controller", DiagramStyle.XBOX, width / HANDLES_H,
            listOf(
                at("lt", left, 0.02f + barH / 2, bar, barH),
                at("lb", left, 0.02f + barH * 1.5f + 0.04f, bar, barH),
                at("rt", right, 0.02f + barH / 2, bar, barH),
                at("rb", right, 0.02f + barH * 1.5f + 0.04f, bar, barH),
                at("ls", left, t + 0.38f, stick),
                at("up", left, t + 0.76f - gap, key),
                at("down", left, t + 0.76f + gap, key),
                at("left", left - gap, t + 0.76f, key),
                at("right", left + gap, t + 0.76f, key),
                at("y", right, t + 0.38f - gap, key),
                at("a", right, t + 0.38f + gap, key),
                at("x", right - gap, t + 0.38f, key),
                at("b", right + gap, t + 0.38f, key),
                at("rs", right, t + 0.76f, stick),
                at("select", HANDLE_W - 0.09f, t + 0.1f, small),
                at("start", width - HANDLE_W + 0.09f, t + 0.1f, small),
                at("p3", left - 0.115f, bottom, paddle, 0.12f),
                at("p4", left + 0.115f, bottom, paddle, 0.12f),
                at("p2", right - 0.115f, bottom, paddle, 0.12f),
                at("p1", right + 0.115f, bottom, paddle, 0.12f),
                at("home", width / 2, bottom, small),
            ),
        )
    }

    // Android key codes of a full keyboard.
    private fun letter(c: Char) = KeyCell(29 + (c - 'a'), c.uppercase())
    private fun gap(width: Float) = KeyCell(null, "", width)

    /**
     * A full-size keyboard, 23 key units wide: the main block (15), then after a half-unit gap
     * the navigation keys (3) and after another the number pad (4). The pad's + and Enter take one
     * row each, with a gap under them.
     */
    val keyboardRows: List<List<KeyCell>> = listOf(
        listOf(KeyCell(111, "Esc"), gap(1f)) + (1..4).map { KeyCell(130 + it, "F$it") } + gap(0.5f) +
            (5..8).map { KeyCell(130 + it, "F$it") } + gap(0.5f) + (9..12).map { KeyCell(130 + it, "F$it") } +
            listOf(gap(0.5f), KeyCell(120, "PrtSc"), KeyCell(116, "ScrLk"), KeyCell(121, "Pause")),
        listOf(KeyCell(68, "`")) + (1..9).map { KeyCell(7 + it, "$it") } + listOf(
            KeyCell(7, "0"), KeyCell(69, "-"), KeyCell(70, "="), KeyCell(67, "Bksp", 2f), gap(0.5f),
            KeyCell(124, "Ins"), KeyCell(122, "Home"), KeyCell(92, "PgUp"), gap(0.5f),
            KeyCell(143, "Num"), KeyCell(154, "/"), KeyCell(155, "*"), KeyCell(156, "−"),
        ),
        listOf(KeyCell(61, "Tab", 1.5f)) + "qwertyuiop".map(::letter) + listOf(
            KeyCell(71, "["), KeyCell(72, "]"), KeyCell(73, "\\", 1.5f), gap(0.5f),
            KeyCell(112, "Del"), KeyCell(123, "End"), KeyCell(93, "PgDn"), gap(0.5f),
            KeyCell(151, "7"), KeyCell(152, "8"), KeyCell(153, "9"), KeyCell(157, "+"),
        ),
        listOf(KeyCell(115, "Caps", 1.75f)) + "asdfghjkl".map(::letter) + listOf(
            KeyCell(74, ";"), KeyCell(75, "'"), KeyCell(66, "Enter", 2.25f), gap(4f),
            KeyCell(148, "4"), KeyCell(149, "5"), KeyCell(150, "6"),
        ),
        listOf(KeyCell(59, "Shift", 2.25f)) + "zxcvbnm".map(::letter) + listOf(
            KeyCell(55, ","), KeyCell(56, "."), KeyCell(76, "/"), KeyCell(60, "Shift", 2.75f), gap(1.5f),
            KeyCell(19, "↑"), gap(1.5f), KeyCell(145, "1"), KeyCell(146, "2"), KeyCell(147, "3"), KeyCell(160, "Enter"),
        ),
        listOf(
            KeyCell(113, "Ctrl", 1.25f), KeyCell(117, "Win", 1.25f), KeyCell(57, "Alt", 1.25f), KeyCell(62, "Space", 6.25f),
            KeyCell(58, "Alt", 1.25f), KeyCell(118, "Win", 1.25f), KeyCell(82, "Menu", 1.25f), KeyCell(114, "Ctrl", 1.25f),
            gap(0.5f), KeyCell(21, "←"), KeyCell(20, "↓"), KeyCell(22, "→"), gap(0.5f),
            KeyCell(144, "0", 2f), KeyCell(158, "."),
        ),
    )

    /** How many key units [keyboardRows] spans. */
    const val KEYBOARD_UNITS = 23f

    /** A mouse control: [x], [y], [w], [h] are fractions of a box of aspect [MOUSE_ASPECT]. */
    data class MouseControl(val id: String, val label: String, val x: Float, val y: Float, val w: Float, val h: Float, val inputs: List<BindableInput>)

    const val MOUSE_ASPECT = 0.8f

    /**
     * The phone's own keys, drawn on its top edge as held in landscape (the phone's [PHONE_TOP] and
     * down is its body): Vol + and Vol − of the rocker.
     * Each is a button like a controller's (press, tap, double tap, long press, release).
     */
    val phoneControls: List<MouseControl> = listOf(
        MouseControl("volup", "Vol +", 0.30f, 0.13f, 0.18f, 0.22f, buttonInputs(listOf(AndroidKey.VOLUME_UP))),
        MouseControl("voldown", "Vol −", 0.50f, 0.13f, 0.18f, 0.22f, buttonInputs(listOf(AndroidKey.VOLUME_DOWN))),
    )

    /** The phone drawing's box: width / height (the phone in landscape, the rocker above it). */
    const val PHONE_ASPECT = 2.2f

    /** Where the phone's body starts in its box, as a fraction of the height (the rocker sits above). */
    const val PHONE_TOP = 0.24f

    val mouseControls: List<MouseControl> = listOf(
        MouseControl("left", "Left", 0.31f, 0.2f, 0.27f, 0.3f, buttonInputs(listOf(AndroidKey.MOUSE_LEFT))),
        MouseControl("right", "Right", 0.69f, 0.2f, 0.27f, 0.3f, buttonInputs(listOf(AndroidKey.MOUSE_RIGHT))),
        MouseControl(
            "wheel", "Wheel", 0.5f, 0.2f, 0.09f, 0.22f,
            listOf(
                BindableInput("Wheel up", listOf(InputSource.Key(AndroidKey.MOUSE_WHEEL_UP))),
                BindableInput("Wheel down", listOf(InputSource.Key(AndroidKey.MOUSE_WHEEL_DOWN))),
                BindableInput("Tilt left", listOf(InputSource.Key(AndroidKey.MOUSE_WHEEL_LEFT))),
                BindableInput("Tilt right", listOf(InputSource.Key(AndroidKey.MOUSE_WHEEL_RIGHT))),
            ) + buttonInputs(listOf(AndroidKey.MOUSE_MIDDLE), "Click").map {
                if (it.label == "Click") it else it.copy(label = "Click " + it.label.lowercase())
            },
        ),
        MouseControl("forward", "5", 0.13f, 0.47f, 0.07f, 0.11f, buttonInputs(listOf(AndroidKey.MOUSE_FORWARD))),
        MouseControl("back", "4", 0.13f, 0.6f, 0.07f, 0.11f, buttonInputs(listOf(AndroidKey.MOUSE_BACK))),
        MouseControl(
            "move", "Move", 0.5f, 0.66f, 0.3f, 0.24f,
            listOf(
                BindableInput("Move X", listOf(InputSource.Axis(AndroidAxis.MOUSE_X)), mouseMotion = true),
                BindableInput("Move Y", listOf(InputSource.Axis(AndroidAxis.MOUSE_Y)), mouseMotion = true),
            ),
        ),
    )
}

package com.oleroma.gyrophone.core.model

import kotlinx.serialization.Serializable

/**
 * One complete setup inside a [Profile]: the on-screen controls and their [mappings], the
 * background touchpad, gyro settings, and the physical game [pads] attached to it. The screen and
 * the attached pads work at the same time and feed the same PC outputs.
 */
@Serializable
data class Workspace(
    val id: String,
    val name: String,
    val touchControls: List<TouchControl> = emptyList(),
    /**
     * Mappings of the touch controls ([InputSource.Touch] / [InputSource.TouchStick] sources) and,
     * once [TouchpadSettings.mapped], of the touchpad ([InputSource.isTouchpad]).
     */
    val mappings: List<Mapping> = emptyList(),
    /**
     * Its mappings follow the levels above chip by chip ([Inheritance]); false = saved before,
     * when mapping anything on an action overrode all of the level above's, until
     * [Inheritance.chipByChip] has turned that into Offs.
     */
    val chipInherit: Boolean = false,
    /** The touchpad's label (text, emoji, symbols), shown at the top centre of the pad while [touchpadLabelShown]. */
    val touchpadLabel: String = "",
    /** The pad shows [touchpadLabel] at its top centre, and what the touchpad sends as it does (as buttons show theirs). */
    val touchpadLabelShown: Boolean = false,
    val touchpad: TouchpadSettings = TouchpadSettings(),
    val gyro: GyroSettings = GyroSettings(),
    /** Opacity of the on-screen controls in play ([Profile.MIN_CONTROL_OPACITY]..1). */
    val controlOpacity: Float = 1f,
    /**
     * Physical game pads that act in this workspace; a connected pad not listed does nothing here.
     * Resolved ([WorkspaceMappings.resolve]): one for any pad, with [devicePreset]'s controller mappings.
     */
    val pads: List<AttachedPad> = emptyList(),
    /**
     * The [MappingProfile] a set saved before workspaces owned their mappings used; only read when
     * moving its mappings in ([WorkspaceMappings.fromProfiles]), null since.
     */
    val mappingProfileId: String? = null,
    /** Physical keyboard mappings; resolved from [devicePreset]. */
    val keyboard: List<Mapping> = emptyList(),
    /** How haptic targets without a feel of their own feel ([OutputTarget.Haptic]). */
    val haptics: HapticFeel = HapticFeel(),
    /** When haptic ticks without an edge of their own play ([OutputTarget.Haptic.edge]). */
    val hapticEdge: HapticEdge = HapticEdge.PRESS,
    /** Touch buttons: how long a press must be held to be a long press, in ms ([TouchControl.longPressMs]). */
    val longPressMs: Int = DEFAULT_LONG_PRESS_MS,
    /** Touch buttons: the longest gap between the taps of a double tap, in ms ([TouchControl.doubleTapMs]). */
    val doubleTapMs: Int = DEFAULT_DOUBLE_TAP_MS,
    /** The named mapping sets above Base ([Mapping.set], [OutputTarget.Layer]), by id. */
    val sets: List<MappingSet> = emptyList(),
    /**
     * The [DevicePreset] this workspace pins: what physical devices do while it is active. Null =
     * none, so the devices do nothing here.
     */
    val devicePreset: String? = null,
    /** A mouse's mappings: like [pads] and [keyboard], filled from [devicePreset] when resolved ([WorkspaceMappings.resolve]). */
    val mouse: List<Mapping> = emptyList(),
    /**
     * The phone's own keys' mappings (its volume rocker): like [mouse], filled from [devicePreset]
     * when resolved, with an unmapped rocker key turning the PC's volume even with no preset.
     */
    val phone: List<Mapping> = emptyList(),
    /**
     * The settings ([WorkspaceDefaults.keys]) this workspace sets itself; the others follow the
     * workspace defaults ([Profile.defaults]) when resolved. Null: one from before the defaults,
     * which sets each that differs from the built-in values ([WorkspaceDefaults.own]).
     */
    val ownSettings: Set<String>? = null,
    /** Physical keys' own gesture timings: filled from [devicePreset] when resolved, like [keyboard]. */
    val keyTimings: List<KeyTiming> = emptyList(),
    /** Physical sticks' tuning by [PhysicalSticks] id: filled from [devicePreset] when resolved; empty = raw sticks. */
    val stickTunings: Map<String, StickTuning> = emptyMap(),
    /** Physical triggers' tuning by [PhysicalSticks] id: filled from [devicePreset] when resolved, like [stickTunings]. */
    val triggerTunings: Map<String, TriggerTuning> = emptyMap(),
    /** Physical keys' and buttons' own settings while held: filled from [devicePreset] when resolved, like [keyTimings]. */
    val heldButtons: List<HeldButton> = emptyList(),
    /** The touchpad's finger position inputs' settings ([InputSource.Finger] with id ""), like [TouchControl.fingers]. */
    val padFingers: List<FingerAxisSettings> = emptyList(),
    /** Sensitivities kept by sliders ([SliderOverride]), over its settings in effect; the newest of each sensitivity only. */
    val sliders: List<SliderOverride> = emptyList(),
    /**
     * Its named sensitivities ([NamedSens]): made in the mapping editor's library as needed, set by
     * slider chips ([OutputTarget.GyroSens.named], [OutputTarget.TouchSens.named]) and followed by
     * sensitivity rows ([SensLink]).
     */
    val namedSens: List<NamedSens> = emptyList(),
    /**
     * The highest [NamedSens.id] it ever gave (0: none recorded): a new one takes a higher id, so a
     * deleted one's id is never given again, and a link or chip left pointing at it (a device
     * preset's, a library button's, one brought back by Undo) never follows a new one.
     */
    val namedSensLastId: Int = 0,
    /** How its touch controls look; what it leaves open follows the Defaults' (in [Profile.defaults], [ButtonLook.BUILT_IN]). */
    val look: ButtonLook = ButtonLook.NOTHING,
    /** The colour (ARGB) the whole app and pad take while it is active; null follows the Defaults' ([Profile.accentAt]). */
    val accent: Long? = null,
    /** Light and the rings of instruments behind its controls; null follows the Defaults' ([Profile.backdropAt]). */
    val backdrop: Boolean? = null,
) {
    /**
     * Some gyro mapping may be measured against gravity (World or Player space): the workspace's,
     * a layer's, or a held button's own: the accelerometer is needed.
     */
    val gyroSpaced: Boolean get() {
        fun ButtonGyro.spaced() = MotionAxis.shown.any { a -> ownSpace(a).let { it != null && it != GyroSpace.LOCAL } }
        // A layer's settings hold every value in effect when it was edited, but only its own keys
        // apply: an axis space it owns (the Gyro space itself is never a layer's).
        fun MappingSet.spaced(): Boolean {
            val g = settings?.gyro ?: return false
            val own = WorkspaceDefaults.layerOwn(this)
            return MotionAxis.shown.any { a ->
                val key = GyroSettings.spaceProp(a)?.let(WorkspaceDefaults::gyroKey)
                key != null && key in own && g.ownSpace(a).let { it != null && it != GyroSpace.LOCAL }
            }
        }
        return gyro.anySpaced || sets.any { it.spaced() } ||
            touchControls.any { c -> c.gyro.any { it.spaced() } } || heldButtons.any { b -> b.gyro.any { it.spaced() } }
    }

    /** The first attached pad that matches a device, or null (the device does nothing here). */
    fun padFor(vendorId: Int, productId: Int, name: String): AttachedPad? =
        pads.firstOrNull { it.matches(vendorId, productId, name) }

    companion object {
        /** The Tap time: a press shorter is a tap, one held longer a long press, and a second touch this soon after a lift a double tap. */
        const val DEFAULT_LONG_PRESS_MS = 300
        const val MIN_LONG_PRESS_MS = 100
        const val MAX_LONG_PRESS_MS = 1000
        const val DEFAULT_DOUBLE_TAP_MS = 300
        const val MIN_DOUBLE_TAP_MS = 100
        const val MAX_DOUBLE_TAP_MS = 800
    }
}

/** A physical game pad model attached to a [Workspace], with its own mappings. */
@Serializable
data class AttachedPad(
    val id: String,
    /** Which devices this is; null = any game pad (profiles migrated from before workspaces). */
    val match: DeviceMatch? = null,
    /** Display name: the model ("DualSense") or "Any gamepad". */
    val name: String = ANY_NAME,
    /** Face-button convention the mapping started from; see [KnownLayouts.familyMappings]. */
    val family: FaceLayout = FaceLayout.XBOX,
    /**
     * Android key / axis sources ([InputSource.Key], [InputSource.Axis]) to PC outputs: its
     * [own] or the workspace's [Workspace.controller] set in a resolved set, empty when stored.
     */
    val mappings: List<Mapping> = emptyList(),
    /**
     * The pad profile last loaded into [mappings] (pad profiles are gone); null on pads attached before pad
     * profiles were stored. Saving that profile again updates every pad that names it.
     */
    val presetId: String? = null,
    /**
     * This pad's own mappings, used instead of the workspace's controller set; null = the
     * workspace's. Only pads that mapped differently from the first pad of their workspace before
     * mapping profiles have them, so nothing changed for them on update.
     */
    val own: List<Mapping>? = null,
) {
    fun matches(vendorId: Int, productId: Int, name: String): Boolean =
        match?.matches(vendorId, productId, name) ?: true

    companion object {
        const val ANY_NAME = "Any gamepad"
    }
}

/** Touch-control sources live in a workspace; everything else belongs to an attached pad. */
val InputSource.isTouch: Boolean
    get() = this is InputSource.Touch || this is InputSource.TouchStick || this is InputSource.TouchStickDiagonal ||
            this is InputSource.TouchSwipe || this is InputSource.TouchRelease || this is InputSource.TouchDoubleTap ||
            this is InputSource.TouchTap || this is InputSource.TouchLongPress ||
            this is InputSource.TouchArea || this is InputSource.Surface || this is InputSource.Gyro ||
            this is InputSource.Tilt || this is InputSource.Shake || this is InputSource.Finger || slideInput

/** A source of the workspace touchpad ([InputSource.Surface] with no control id). */
val InputSource.isTouchpad: Boolean
    get() = this is InputSource.Surface && id.isEmpty()

/** A gyro axis of the workspace itself ([InputSource.Gyro] with no control id). */
val InputSource.isWorkspaceGyro: Boolean
    get() = this is InputSource.Gyro && id.isEmpty()

/** An input of the workspace itself, which it takes from the Defaults unless it maps it: touchpad, gyro, tilt or shake. */
val InputSource.isWorkspaceInput: Boolean
    get() = isTouchpad || isWorkspaceGyro ||
            (this is InputSource.Tilt && id.isEmpty()) || (this is InputSource.Shake && id.isEmpty()) ||
            (this is InputSource.Finger && id.isEmpty())

/**
 * This workspace with its touchpad mappings: as it is once resolved ([TouchpadSettings.mapped]),
 * else with the ones its touchpad switches stand for ([Bindings.defaultTouchpadMappings]).
 */
fun Workspace.withTouchpadMappings(): Workspace =
    if (touchpad.mapped) this
    else copy(mappings = mappings + Bindings.defaultTouchpadMappings(touchpad), touchpad = touchpad.copy(mapped = true))

package com.oleroma.gyrophone.core.model

import com.oleroma.gyrophone.core.hid.HidUsage

/** Human-readable names for the mapping editor. */
object Describe {
    private val axisNames = mapOf(
        AndroidAxis.X to "Left stick X", AndroidAxis.Y to "Left stick Y",
        AndroidAxis.Z to "Right stick X", AndroidAxis.RZ to "Right stick Y",
        AndroidAxis.HAT_X to "D-pad X", AndroidAxis.HAT_Y to "D-pad Y",
        AndroidAxis.LTRIGGER to "Left trigger", AndroidAxis.RTRIGGER to "Right trigger",
        AndroidAxis.GAS to "Gas", AndroidAxis.BRAKE to "Brake",
    )

    fun source(s: InputSource): String = when (s) {
        is InputSource.Key -> "Controller " + (AndroidKey.names[s.keyCode] ?: "key ${s.keyCode}")
        is InputSource.KeyGesture -> "Controller " + (AndroidKey.names[s.keyCode] ?: "key ${s.keyCode}") + " " +
                s.gesture.label.lowercase()

        is InputSource.Axis -> (axisNames[s.axis] ?: "Axis ${s.axis}") + half(s.half) + when (s.stage) {
            AxisStage.NONE -> ""
            AxisStage.OUTER -> " outer"
            AxisStage.PRESS -> " press"
            AxisStage.FULL_PULL -> " full pull"
        }
        is InputSource.Touch -> "Touch ${s.id}"
        is InputSource.TouchStick -> "Touch stick ${s.id} ${s.axis}" + half(s.half) + if (s.outer) " outer" else ""
        is InputSource.TouchStickDiagonal -> "Touch stick ${s.id} ${s.diagonal.label}" + if (s.outer) " outer" else ""
        is InputSource.TouchSwipe -> "Swipe on ${s.id} ${s.axis}" + half(s.half)
        is InputSource.TouchRelease -> "Touch ${s.id} release"
        is InputSource.TouchDoubleTap -> "Touch ${s.id} double tap"
        is InputSource.TouchTap -> "Touch ${s.id} tap"
        is InputSource.TouchLongPress -> "Touch ${s.id} long press"
        is InputSource.TouchArea -> "Touch ${s.id} ${s.kind.label.lowercase()}" + if (s.on == Trigger.HOLD) "" else " " + s.on.label.lowercase()
        is InputSource.Surface -> (if (s.id.isEmpty()) "Touchpad" else "Swipe on ${s.id}") +
                " ${s.fingers} finger" + (if (s.fingers > 1) "s " else " ") + s.input.label.lowercase() +
                if (s.zone > 0) " zone ${s.zone + 1}" else ""
        is InputSource.Gyro -> "Gyro " + s.axis.label.lowercase() + if (s.id.isEmpty()) "" else " on ${s.id}"
        is InputSource.Tilt -> "Tilt " + when (s.axis) {
            StickAxis.X -> when (s.half) {
                AxisHalf.FULL -> "sideways"
                AxisHalf.POSITIVE -> "right"
                AxisHalf.NEGATIVE -> "left"
            }

            StickAxis.Y -> when (s.half) {
                AxisHalf.FULL -> "forward and back"
                AxisHalf.POSITIVE -> "back"
                AxisHalf.NEGATIVE -> "forward"
            }
        } + if (s.id.isEmpty()) "" else " on ${s.id}"

        is InputSource.WheelSlot -> (if (s.slot == WheelSettings.CENTER) "Wheel middle" else "Wheel slot ${s.slot + 1}") + " on ${s.id}"
        is InputSource.Spin -> s.way.label.substringBeforeLast(' ') + " on ${s.id}"
        is InputSource.Shake -> "Shake" + if (s.id.isEmpty()) "" else " on ${s.id}"
        is InputSource.Finger -> s.axis.label + if (s.id.isEmpty()) " on the touchpad" else " on ${s.id}"
    }

    fun target(t: OutputTarget): String = when (t) {
        is OutputTarget.Pad -> "Gamepad ${t.button.label}"
        is OutputTarget.PadAxis -> "Gamepad ${t.axis}" + if (t.scale < 0) " (inverted)" else ""
        is OutputTarget.Key -> "Key " + HidUsage.labelOrHex(t.usage) + keyMode(t.mode)
        is OutputTarget.Mouse -> "Mouse ${t.button.name.lowercase()}"
        is OutputTarget.Wheel -> if (t.step > 0) "Wheel up" else "Wheel down"
        is OutputTarget.SideWheel -> if (t.step > 0) "Wheel right" else "Wheel left"
        is OutputTarget.Turn -> "Turn the camera ${degrees(t)} " + (if (t.way.x) t.way.label.lowercase() else "to look " + t.way.label.lowercase()) +
            (if (t.overMs > 0) " over ${t.overMs} ms" else " at once")
        is OutputTarget.Sequence -> if (t.steps.isEmpty()) "Sequence (one press plays a list of key presses and waits)"
        else "Sequence" + (if (t.name.isBlank()) "" else " ${t.name}") + ": " + t.steps.joinToString(", ") { step(it) }
        is OutputTarget.TypeText -> if (t.text.isEmpty()) "Type text (one press types it on the PC)"
        else "Type \"${t.text}\"" + if (t.enter) " and Enter" else ""
        is OutputTarget.MouseAxis -> t.motion.label + if (t.scale < 0) ", reversed" else ""
        OutputTarget.GyroHold -> "Ratchet (flip gyro while held)"
        OutputTarget.GyroToggle -> "Toggle gyro (swap what a ratchet does)"
        OutputTarget.GyroPause -> "Ratchet (flip gyro while held)"
        is OutputTarget.GyroPauseAxis -> "Ratchet ${t.axis.label.lowercase()} (flip it while held)"
        OutputTarget.SwitchApps -> "Switch apps (Alt+Tab)"
        OutputTarget.Zoom -> "Zoom (Ctrl + wheel)"
        is OutputTarget.Haptic -> when {
            t.held -> "Haptic while held"
            else -> "Haptic tick" + when (t.edge) {
                null -> ""
                HapticEdge.PRESS -> " on press"
                HapticEdge.RELEASE -> " on release"
                HapticEdge.BOTH -> " on press and release"
            }
        } + feel(t.feel)

        is OutputTarget.HapticStep -> "Haptic per ${t.percent} % step" + feel(t.feel)
        is OutputTarget.Layer -> layer(t) + if (t.set < 0) "" else " → " + setName(t.set)
        OutputTarget.LayerBack -> "Layer back (to the layers before the last change)"
        OutputTarget.LetGo -> "(Let go): ends the toggles set to end on it"
        OutputTarget.BlackScreen -> "Black screen (the phone's screen goes black until tapped)"
        OutputTarget.PreviousWorkspace -> "Previous workspace (the pad shows the one before)"
        OutputTarget.NextWorkspace -> "Next workspace (the pad shows the one after)"
        OutputTarget.Fullscreen -> "Fullscreen (the buttons at the top of the pad hide, or come back)"
        is OutputTarget.SetOrientation -> "Set orientation" + (if (t.granular) ", granular" else "") +
            " (the way you hold the phone now becomes the base for the gyro, the displays and the PC overlays)"
        OutputTarget.ClearDisplays -> "Clear displays (pointers on the pad and the PC lose their paint and trail)"
        is OutputTarget.Calibrate -> "Calibrate gyro (counts down ${t.countdownS} s to lay the phone still, then measures its drift for ${t.measureS} s)"
        OutputTarget.NoOutput -> "Nothing (blocks the layer below)"
        is OutputTarget.Off -> "Nothing instead of the inherited " + shortTarget(t.of)
        is OutputTarget.GyroSens -> gyroSens(t)
        is OutputTarget.TouchSens -> touchSens(t)
        OutputTarget.TapTime -> "Tap time (how long a tap may last, and the gap of a double tap)"
        is OutputTarget.GyroGlide -> "Gyro glide" + (if (t.axis == MotionAxis.NONE) "" else ", " + t.axis.label.lowercase()) +
            " (how long inertia glides on after a ratchet; Inertia must be on)"
        is OutputTarget.TiltRange -> "Tilt range" + when (t.axis) {
            null -> ""
            StickAxis.X -> ", sideways"
            StickAxis.Y -> ", forward and back"
        } + " (how far you tilt for full)"
    }

    private fun degrees(t: OutputTarget.Turn): String =
        (if (t.degrees % 1f == 0f) t.degrees.toInt().toString() else t.degrees.toString()) + "°"

    /** One sequence step in words: "tap E 50 ms", "press Left Shift", "wait 100 ms". */
    fun step(s: SequenceStep): String {
        val what = s.target?.let { " " + shortTarget(it).removePrefix("Key ") }.orEmpty()
        return s.kind.label.lowercase() + what + if (s.kind == StepKind.WAIT || (s.kind == StepKind.TAP && SequenceStep.holds(s.target))) " ${s.ms} ms" else ""
    }

    /** A sequence's chip: its name, else its first outputs in order ("Shift › E › Q…"). */
    private fun sequenceText(t: OutputTarget.Sequence): String {
        if (t.name.isNotBlank()) return t.name
        val outs = t.steps.filter { it.target != null && it.kind != StepKind.RELEASE }
        if (outs.isEmpty()) return "Sequence"
        return outs.take(SEQUENCE_SHOWN).joinToString(" › ") { shortTarget(it.target!!).removePrefix("Key ") } + if (outs.size > SEQUENCE_SHOWN) "…" else ""
    }

    /** How many of a sequence's outputs, and of a text's letters, its chip shows. */
    private const val SEQUENCE_SHOWN = 3
    private const val TEXT_SHOWN = 14

    /** "Gyro sensitivity", "Gyro sensitivity, yaw" or a named one's name ("Aim, gyro sensitivity"). */
    fun gyroSens(t: OutputTarget.GyroSens): String =
        if (t.named > 0) NamedSens.nameOf(t.named, false) + ", gyro sensitivity"
        else "Gyro sensitivity" + if (t.axis == MotionAxis.NONE) "" else ", " + t.axis.label.lowercase()

    /** "Touch sensitivity", "Touch sensitivity, Move X" or a named one's name ("Scope, touch sensitivity"). */
    fun touchSens(t: OutputTarget.TouchSens): String =
        if (t.named > 0) NamedSens.nameOf(t.named, true) + ", touch sensitivity" else "Touch sensitivity" + when (t.axis) {
            null -> ""
            StickAxis.X -> ", Move X"
            StickAxis.Y -> ", Move Y"
        }

    /** The "Layers" picker group: each action with no set yet (set -1, picked next), and Nothing. */
    val layerTargets: List<OutputTarget> = listOf(
        OutputTarget.Layer(-1), OutputTarget.Layer(-1, whileHeld = true),
        OutputTarget.Layer(-1, override = true), OutputTarget.Layer(-1, override = true, whileHeld = true),
        OutputTarget.LayerBack, OutputTarget.NoOutput,
    )

    /**
     * The "Other" picker group: (Let go), Black screen, Clear displays, Previous
     * / Next workspace and Fullscreen.
     */
    val otherTargets: List<OutputTarget> = listOf(
        OutputTarget.LetGo, OutputTarget.BlackScreen, OutputTarget.ClearDisplays,
        OutputTarget.PreviousWorkspace, OutputTarget.NextWorkspace, OutputTarget.Fullscreen,
    )

    /** "Layer set", "Layer hold", "Override layer set" or "Override layer hold". */
    fun layer(t: OutputTarget.Layer): String = when {
        t.override && t.whileHeld -> "Override layer hold"
        t.override -> "Override layer set"
        t.whileHeld -> "Layer hold"
        else -> "Layer set"
    }

    /** A layer's name where no profile is at hand: "Base" or "Layer 2". */
    fun setName(set: Int): String = if (set == MappingSet.BASE) "Base" else "Layer $set"

    fun isHaptic(t: OutputTarget): Boolean = t is OutputTarget.Haptic || t is OutputTarget.HapticStep

    /** ", system strong", ", custom 120 · 20 ms" or "" for the workspace's feel. */
    fun feel(f: HapticFeel?): String = when {
        f == null -> ""
        f.system -> ", system " + systemLevel(f.strength).lowercase()
        else -> ", custom ${f.strength} · ${f.lengthMs} ms"
    }

    /** Light / Medium / Strong: the system click effect a strength picks. */
    fun systemLevel(strength: Int): String = when {
        strength < 86 -> "Light"
        strength < 171 -> "Medium"
        else -> "Strong"
    }

    private fun half(h: AxisHalf) = when (h) {
        AxisHalf.FULL -> ""
        AxisHalf.POSITIVE -> " +"
        AxisHalf.NEGATIVE -> " −"
    }

    /** Compact chip text, e.g. "A", "LT", "Key W", "Mouse L", "Wheel ↑", "Gyro hold". */
    fun shortTarget(t: OutputTarget): String = when (t) {
        is OutputTarget.Pad -> when (t.button) {
            GamepadButton.DPAD_UP -> "D-pad ↑"
            GamepadButton.DPAD_DOWN -> "D-pad ↓"
            GamepadButton.DPAD_LEFT -> "D-pad ←"
            GamepadButton.DPAD_RIGHT -> "D-pad →"
            else -> t.button.label
        }

        is OutputTarget.PadAxis -> when (t.axis) {
            GamepadAxis.LX -> "LS X"
            GamepadAxis.LY -> "LS Y"
            GamepadAxis.RX -> "RS X"
            GamepadAxis.RY -> "RS Y"
            GamepadAxis.LT -> "LT"
            GamepadAxis.RT -> "RT"
        } + if (t.scale < 0) " inv" else ""

        is OutputTarget.Key -> "Key " + HidUsage.labelOrHex(t.usage) + keyMode(t.mode)
        is OutputTarget.Mouse -> when (t.button) {
            MouseButton.LEFT -> "Mouse L"
            MouseButton.RIGHT -> "Mouse R"
            MouseButton.MIDDLE -> "Mouse M"
            MouseButton.BACK -> "Mouse Back"
            MouseButton.FORWARD -> "Mouse Fwd"
        }

        is OutputTarget.Wheel -> if (t.step > 0) "Wheel ↑" else "Wheel ↓"
        is OutputTarget.SideWheel -> if (t.step > 0) "Wheel →" else "Wheel ←"
        is OutputTarget.Turn -> "Turn " + when (t.way) {
            Direction.LEFT -> "← "
            Direction.RIGHT -> "→ "
            Direction.UP -> "↑ "
            Direction.DOWN -> "↓ "
        } + degrees(t)
        is OutputTarget.Sequence -> sequenceText(t)
        is OutputTarget.TypeText -> if (t.text.isEmpty()) "Type text"
        else "“" + (if (t.text.length > TEXT_SHOWN) t.text.take(TEXT_SHOWN) + "…" else t.text) + "”" + if (t.enter) " ⏎" else ""
        is OutputTarget.MouseAxis -> when (t.motion) {
            MouseMotion.MOVE_X -> "Mouse X"
            MouseMotion.MOVE_Y -> "Mouse Y"
            MouseMotion.WHEEL -> "Scroll"
            MouseMotion.HWHEEL -> "Scroll ↔"
        } + if (t.scale < 0) " rev" else ""

        OutputTarget.GyroHold -> "Ratchet"
        OutputTarget.GyroToggle -> "Gyro ⇄"
        OutputTarget.GyroPause -> "Ratchet"
        is OutputTarget.GyroPauseAxis -> "Ratchet " + t.axis.label.lowercase()
        OutputTarget.SwitchApps -> "Alt+Tab"
        OutputTarget.Zoom -> "Zoom"
        is OutputTarget.Haptic -> when {
            t.held -> "Buzz held"
            t.edge == HapticEdge.PRESS -> "Buzz in"
            t.edge == HapticEdge.RELEASE -> "Buzz out"
            t.edge == HapticEdge.BOTH -> "Buzz in/out"
            else -> "Buzz"
        }

        is OutputTarget.HapticStep -> "Buzz ${t.percent}%"
        is OutputTarget.Layer -> layer(t) + if (t.set < 0) "" else " " + (if (t.set == MappingSet.BASE) "Base" else t.set.toString())
        OutputTarget.LayerBack -> "Layer back"
        OutputTarget.LetGo -> "(Let go)"
        OutputTarget.BlackScreen -> "Black screen"
        OutputTarget.PreviousWorkspace -> "← Workspace"
        OutputTarget.NextWorkspace -> "Workspace →"
        OutputTarget.Fullscreen -> "Fullscreen"
        is OutputTarget.SetOrientation -> if (t.granular) "Set orientation (granular)" else "Set orientation"
        OutputTarget.ClearDisplays -> "Clear displays"
        is OutputTarget.Calibrate -> "Calibrate"

        OutputTarget.NoOutput -> "Nothing"
        is OutputTarget.Off -> "Nothing (" + shortTarget(t.of) + ")"
        is OutputTarget.GyroSens -> if (t.named > 0) NamedSens.nameOf(t.named, false) else "Sens" + if (t.axis == MotionAxis.NONE) "" else " " + t.axis.label.lowercase()
        is OutputTarget.TouchSens -> if (t.named > 0) NamedSens.nameOf(t.named, true) else "Touch sens" + when (t.axis) {
            null -> ""
            StickAxis.X -> " X"
            StickAxis.Y -> " Y"
        }
        OutputTarget.TapTime -> "Tap time"
        is OutputTarget.GyroGlide -> "Glide" + if (t.axis == MotionAxis.NONE) "" else " " + t.axis.label.lowercase()
        is OutputTarget.TiltRange -> "Tilt range" + when (t.axis) {
            null -> ""
            StickAxis.X -> " X"
            StickAxis.Y -> " Y"
        }
    }

    private val keyboardOrder: List<Int> = buildList {
        addAll(0x04..0x1D) // letters
        addAll(0x1E..0x27) // digits
        addAll(0x3A..0x45) // F1-F12
        addAll(0x68..0x73) // F13-F24
        addAll(HidUsage.LEFT_CTRL..HidUsage.RIGHT_GUI)
        addAll(listOf(0x2C, 0x28, 0x29, 0x2A, 0x2B, 0x39)) // Space, Enter, Esc, Backspace, Tab, Caps Lock
        addAll(listOf(0x52, 0x51, 0x50, 0x4F)) // arrows
        addAll(0x49..0x4E) // Insert, Home, Page Up, Delete, End, Page Down
        addAll(listOf(0x46, 0x47, 0x48, 0x65)) // Print Screen, Scroll Lock, Pause, Menu
        addAll(0x2D..0x38) // symbols
        addAll(0x53..0x63) // keypad
    }

    /** The picker group of the outputs that do more than one thing: sequences, typed text, camera turns. */
    const val MACROS = "Macros"

    /** Picker targets in display groups. */
    val targetGroups: List<Pair<String, List<OutputTarget>>> = listOf(
        "Gamepad buttons" to GamepadButton.entries.map { OutputTarget.Pad(it) },
        "Gamepad sticks & triggers" to GamepadAxis.entries.flatMap {
            if (it.isTrigger) listOf(OutputTarget.PadAxis(it)) else listOf(
                OutputTarget.PadAxis(it),
                OutputTarget.PadAxis(it, -1f)
            )
        },
        "Mouse" to MouseButton.entries.map { OutputTarget.Mouse(it) } + listOf(
            OutputTarget.Wheel(1),
            OutputTarget.Wheel(-1),
            OutputTarget.SideWheel(-1),
            OutputTarget.SideWheel(1),
        ),
        "Mouse motion" to MouseMotion.entries.flatMap {
            listOf(
                OutputTarget.MouseAxis(it),
                OutputTarget.MouseAxis(it, -1f)
            )
        },
        // The empty ones are set up as they are added.
        MACROS to listOf(
            OutputTarget.Sequence(), OutputTarget.TypeText(),
            OutputTarget.Turn(180f, Direction.RIGHT), OutputTarget.Turn(90f, Direction.LEFT), OutputTarget.Turn(90f, Direction.RIGHT),
            OutputTarget.Turn(45f, Direction.UP), OutputTarget.Turn(45f, Direction.DOWN),
        ),
        "Gyro" to listOf(OutputTarget.GyroPause) +
            MotionAxis.shown.map { OutputTarget.GyroPauseAxis(it) } +
            OutputTarget.GyroToggle + OutputTarget.Calibrate() + OutputTarget.SetOrientation() +
            OutputTarget.GyroGlide() + MotionAxis.shown.map { OutputTarget.GyroGlide(it) } +
            listOf(OutputTarget.TiltRange(), OutputTarget.TiltRange(StickAxis.X), OutputTarget.TiltRange(StickAxis.Y)),
        "Touch" to listOf(OutputTarget.TapTime),
        // Every sensitivity a slider can set: the gyro's and the touchpad's (the workspace's named ones join them in the library).
        "Sensitivity" to listOf(OutputTarget.GyroSens()) + MotionAxis.shown.map { OutputTarget.GyroSens(it) } +
            listOf(OutputTarget.TouchSens(), OutputTarget.TouchSens(StickAxis.X), OutputTarget.TouchSens(StickAxis.Y)),
        "Phone" to listOf(
            OutputTarget.Haptic(held = false),
            OutputTarget.Haptic(held = true),
            OutputTarget.HapticStep()
        ),
        "Media" to HidUsage.media.map { OutputTarget.Key(it) },
        "Keyboard" to (keyboardOrder.filter { it in HidUsage.names } + HidUsage.names.keys.sorted())
            .distinct().filter { it !in HidUsage.media }.map { OutputTarget.Key(it) },
    )

    /** Every target the picker offers, in display order. */
    val allTargets: List<OutputTarget> = targetGroups.flatMap { it.second }

    /** Targets that make sense for an analog input (full stick axis). */
    val analogTargets: List<OutputTarget> = allTargets.filterIsInstance<OutputTarget.PadAxis>()

    /** Targets of a swipe axis: mouse motion and scrolling, or a game pad axis (floating stick). */
    val swipeTargets: List<OutputTarget> =
        allTargets.filter { it is OutputTarget.MouseAxis || it is OutputTarget.PadAxis }

    /**
     * Targets of the picker for [analog] / [swipe] inputs; mouse motion only follows swipes.
     * [extra]: targets only this input offers (switching apps, zoom), in a group of their own.
     * [mouseSpeed]: a stick or tilt axis, which moves the mouse as fast as it is pushed ([movesMouseAtSpeed]).
     */
    fun pickerGroups(
        analog: Boolean,
        swipe: Boolean,
        extra: List<OutputTarget> = emptyList(),
        mouseMotion: Boolean = false,
        mouseSpeed: Boolean = false,
    ): List<Pair<String, List<OutputTarget>>> {
        // Haptics follow any input.
        val allowed: (OutputTarget) -> Boolean = when {
            mouseMotion -> { t -> t is OutputTarget.MouseAxis }
            swipe -> { t -> t is OutputTarget.MouseAxis || t.valueTarget || isHaptic(t) }
            analog -> { t -> t.valueTarget || isHaptic(t) || (mouseSpeed && t is OutputTarget.MouseAxis) }
            else -> { t -> t !is OutputTarget.MouseAxis }
        }
        val groups = targetGroups.map { (name, list) -> name to list.filter(allowed) }.filter { it.second.isNotEmpty() }
        return if (extra.isEmpty()) groups else listOf("Presets" to extra) + groups
    }

    /** How a key target's [mode] reads after its name; nothing for a plain held key. */
    private fun keyMode(mode: KeyMode): String = when (mode) {
        KeyMode.HOLD -> ""
        KeyMode.TOGGLE -> " (toggle)"
        KeyMode.NEXT_KEY -> " (next key)"
    }
}

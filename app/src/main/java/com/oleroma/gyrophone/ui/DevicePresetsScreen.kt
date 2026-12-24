package com.oleroma.gyrophone.ui

import com.oleroma.gyrophone.core.model.BindableInput
import com.oleroma.gyrophone.core.model.InputSource
import androidx.compose.foundation.BorderStroke
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.Surface
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.max
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.oleroma.gyrophone.core.model.Describe
import com.oleroma.gyrophone.core.model.DevicePreset
import com.oleroma.gyrophone.core.model.DevicePresets
import com.oleroma.gyrophone.core.model.HeldButton
import com.oleroma.gyrophone.core.model.Inheritance
import com.oleroma.gyrophone.core.model.MappingSet
import com.oleroma.gyrophone.core.model.PhysicalDevice
import com.oleroma.gyrophone.core.model.Profile
import com.oleroma.gyrophone.core.model.PhysicalControl
import com.oleroma.gyrophone.core.model.PhysicalLayouts
import com.oleroma.gyrophone.core.model.withSets
import com.oleroma.gyrophone.runtime.GamepadRuntime

/**
 * The device screens (the pad's Controller capsule): the device presets as tabs along the top
 * (tap to pick, long-press to rename, duplicate or delete; + adds one), the picked device drawn in
 * the middle (the controller from the top and the back, a keyboard or a mouse), and the devices to
 * switch between along the bottom. A tap on a control opens its mapping screen, as for touch
 * controls. Which preset a workspace uses is picked in its edit mode.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DevicePresetsScreen(runtime: GamepadRuntime, onBack: () -> Unit) {
    val profile by runtime.activeProfile.collectAsStateWithLifecycle()
    val wsIndex by runtime.workspaceIndex.collectAsStateWithLifecycle()
    val controllers by runtime.controllers.collectAsStateWithLifecycle()
    val current = wsIndex.coerceIn(0, profile.workspaces.lastIndex)
    val ws = profile.workspace(current)
    val presets = profile.devicePresets
    // The preset shown is the one the current workspace uses: picking a tab makes it that one.
    val preset = presets.firstOrNull { it.id == ws.devicePreset }
    var deviceName by rememberSaveable { mutableStateOf(PhysicalDevice.CONTROLLER.name) }
    val device = PhysicalDevice.entries.firstOrNull { it.name == deviceName } ?: PhysicalDevice.CONTROLLER
    var editing by remember { mutableStateOf<Element?>(null) }
    var menuFor by remember { mutableStateOf<DevicePreset?>(null) }
    var mapSet by remember { mutableIntStateOf(MappingSet.BASE) }
    val board = remember(device, preset?.id) { ControlBoard() }
    var undo by remember { mutableStateOf<Swapped?>(null) }
    // "Press a button": waiting for a press on an attached device, to open that control's editor.
    var learning by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    // The tab in use is in sight, however many there are.
    val shown = remember { BringIntoViewRequester() }
    LaunchedEffect(preset?.id) {
        // Once it is laid out.
        withFrameNanos { }
        withFrameNanos { }
        if (preset != null) shown.bringIntoView()
    }

    /** [p] with the current workspace using preset [id] (null: none, its devices do nothing). */
    fun using(p: Profile, id: String?): Profile =
        p.copy(workspaces = p.workspaces.mapIndexed { i, w -> if (i == current) w.copy(devicePreset = id) else w })

    /** The current workspace uses preset [id] from now on (null: none, its devices do nothing). */
    fun use(id: String?) {
        runtime.editActiveProfile { p -> using(p, id) }
    }

    /** Adds a standard preset, and the current workspace uses it. */
    fun add() {
        var made: String? = null
        runtime.editActiveProfile { p ->
            val id = DevicePresets.newId(p.devicePresets.map { it.id })
            made = id
            DevicePresets.put(p, DevicePresets.standard(id, DevicePresets.newName(p.devicePresets.map { it.name })))
        }
        made?.let { use(it) }
    }

    // Clear of the camera cutout at the top (in portrait); in landscape the cutout side has nothing it would hide.
    Column(Modifier.fillMaxSize().background(colors.surface).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
          // Outside the scrolling tabs: the way out is always in sight.
          TextButton(onClick = onBack) { Text("← Pad") }
          val tabScroll = rememberScrollState()
          Row(Modifier.weight(1f).moreFade(tabScroll).horizontalScroll(tabScroll), verticalAlignment = Alignment.CenterVertically) {
            if (presets.isNotEmpty()) GpTab("None", selected = preset == null, onClick = { use(null) }, onLongClick = {})
            for (p in presets) {
                GpTab(
                    p.name,
                    selected = p.id == preset?.id,
                    onClick = { use(p.id) },
                    onLongClick = { menuFor = p },
                    modifier = if (p.id == preset?.id) Modifier.bringIntoViewRequester(shown) else Modifier,
                )
            }
            TextButton(onClick = { add() }) { Text("+ Preset") }
          }
        }
        HorizontalDivider()
        Box(Modifier.weight(1f).fillMaxWidth().padding(8.dp)) {
            if (preset == null) {
                Column(Modifier.align(Alignment.Center).widthIn(max = 420.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(if (presets.isEmpty()) "No device presets yet" else "No preset in " + ws.name, style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (presets.isEmpty()) "A preset says what a controller, a keyboard and a mouse attached to the phone do. " +
                            "Each workspace uses one preset, or none."
                        else "Controllers, keyboards and mice attached to the phone do nothing in this workspace. " +
                            "Tap a preset above to use it here.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                    FilledTonalButton(onClick = { add() }) { Text("+ New preset") }
                }
            } else {
                val all = preset.mappings(device)
                val said = remember(all, device) { HashMap<String, Says>() }
                fun lines(e: Element) = DevicePresets.remaps(device, all, e.inputs).map { r ->
                    val layer = if (r.set == MappingSet.BASE) "" else (ws.sets.firstOrNull { it.id == r.set }?.label ?: "Layer ${r.set}") + " · "
                    layer + r.input to r.targets.joinToString(", ") { Describe.shortTarget(it) }
                }
                board.wire(
                    says = { e -> said.getOrPut(e.id) { saysOf(device, all, e.inputs) } },
                    onOpen = { editing = it },
                    onSwap = { a, b ->
                        val swap = Swapped("Swapped ${a.label} and ${b.label}", preset) { DevicePresets.swap(it, device, a.id, a.inputs, b.id, b.inputs) }
                        runtime.editActiveProfile { p ->
                            val now = p.devicePresets.firstOrNull { it.id == preset.id } ?: return@editActiveProfile p
                            DevicePresets.put(p, swap.swap(now))
                        }
                        undo = swap
                    },
                )
                // Not under the open editor, nor while a press is waited for (it goes there instead).
                FollowDevice(runtime, board, on = editing == null && !learning && (device != PhysicalDevice.CONTROLLER || controllers.isNotEmpty()))
                BoardArea(board, Modifier.fillMaxSize()) {
                    when (device) {
                        PhysicalDevice.CONTROLLER -> {
                            // A back button can be picked when an attached pad has it, or none is attached to tell.
                            val has = { c: PhysicalControl ->
                                val keys = PhysicalLayouts.paddles[c.id]
                                keys == null || controllers.isEmpty() || controllers.any { p -> p.keys.isEmpty() || p.keys.any { it in keys } }
                            }
                            HandlesView(board, has) { ControllerStatus(controllers.map { it.name }) }
                        }
                        PhysicalDevice.KEYBOARD -> KeyboardView(board)
                        PhysicalDevice.MOUSE -> MouseView(board)
                        PhysicalDevice.PHONE -> PhoneView(board)
                    }
                    BoardOverlay(
                        board,
                        lines = ::lines,
                        undo = undo?.message,
                        onUndo = {
                            val old = undo
                            undo = null
                            if (old != null) runtime.editActiveProfile { p ->
                                val now = p.devicePresets.firstOrNull { it.id == old.before.id } ?: return@editActiveProfile p
                                DevicePresets.put(p, old.undo(now))
                            }
                        },
                        onUndoGone = { undo = null },
                    )
                }
            }
        }
        HorizontalDivider()
        val switch = @Composable {
            DeviceSwitch(
                PhysicalDevice.entries,
                device,
                label = { it.label },
                icon = {
                    when (it) {
                        PhysicalDevice.CONTROLLER -> DeviceGlyph.PAD
                        PhysicalDevice.KEYBOARD -> DeviceGlyph.KEYBOARD
                        PhysicalDevice.MOUSE -> DeviceGlyph.MOUSE
                        PhysicalDevice.PHONE -> DeviceGlyph.PHONE
                    }
                },
                onPick = { deviceName = it.name },
            )
        }
        val press = @Composable { if (preset != null) TextButton(onClick = { learning = true }) { Text("Press a button…") } }
        val hint = @Composable { modifier: Modifier, align: TextAlign ->
            if (preset != null) Text(
                "Tap: edit · Hold: what it does · Hold and drag: swap",
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
                textAlign = align,
                modifier = modifier,
            )
        }
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)) {
            // On a narrow (portrait) screen the switch fills a row of its own.
            if (maxWidth >= ONE_ROW) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                switch()
                press()
                hint(Modifier.weight(1f).padding(start = 12.dp), TextAlign.End)
            } else Column(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    hint(Modifier.weight(1f).padding(horizontal = 4.dp), TextAlign.Start)
                    press()
                }
                switch()
            }
        }
    }

    if (learning) {
        PressButtonDialog(
            runtime,
            onPressed = { kind, element ->
                learning = false
                deviceName = kind.name
                editing = element
            },
            onDismiss = { learning = false },
        )
    }

    val e = editing
    if (e != null && preset != null) {
        // A key or button (not a stick or a wheel axis): what presses it, for its settings and gyro while held.
        val held = e.inputs.firstOrNull { !it.analog }?.takeIf { !e.stick }?.let { PhysicalHeld(device.name + ":" + e.id, it.sources) }
        val editSet = if (ws.sets.any { it.id == mapSet }) mapSet else MappingSet.BASE
        ControlMappingScreen(
            control = physicalStandIn(device, e.id, e.label, e.stick),
            mappings = preset.mappings(device),
            runtime = runtime,
            onMappingsChange = { m ->
                runtime.editActiveProfile { p ->
                    val now = p.devicePresets.firstOrNull { it.id == preset.id } ?: return@editActiveProfile p
                    val next = now.withMappings(device, m)
                    // Gyro mapped while held needs what presses the button.
                    DevicePresets.put(p, if (held == null) next else next.syncHeld(held.id, held.sources))
                }
            },
            onSettings = null,
            onClose = { editing = null },
            sets = ws.sets,
            editSet = if (ws.sets.any { it.id == mapSet }) mapSet else MappingSet.BASE,
            onEditSet = { mapSet = it },
            onSetsChange = { sets, removed ->
                runtime.editActiveProfile { p ->
                    val next = p.updateWorkspace(current) { it.withSets(sets, removed) }
                    // The layer's mappings in the preset go too, and the Layer actions to it, unless
                    // another workspace using the preset still has a layer with that id.
                    if (removed == null) next else DevicePresets.dropSet(next, preset.id, removed)
                }
            },
            physicalInputs = e.inputs,
            physicalMotionId = held?.let { HeldButton.GYRO_ID + it.id },
            physicalGyro = held?.let { preset.held(it.id)?.gyro.orEmpty() },
            physicalTimings = preset.timings,
            inherited = held?.let { h -> Inheritance.gyroInherited(Inheritance.workspace(ws, profile.defaults), HeldButton.GYRO_ID + h.id, editSet) }.orEmpty(),
            parentName = "Workspace",
            level = ws,
            settings = physicalSettings(runtime, preset, ws, held, editSet) { change ->
                runtime.editActiveProfile { p ->
                    val now = p.devicePresets.firstOrNull { it.id == preset.id } ?: return@editActiveProfile p
                    DevicePresets.put(p, change(now))
                }
            },
        )
    }

    menuFor?.let { p -> PresetMenu(runtime, p, using = { pr, id -> using(pr, id) }, onDismiss = { menuFor = null }) }
}

/** What controller is attached, or how to attach one. */
@Composable
private fun ControllerStatus(names: List<String>) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        GpTag(if (names.isEmpty()) "No controller" else "Connected", color = if (names.isEmpty()) GpColor.textDim else GpColor.accent)
        Text(
            if (names.isEmpty()) "Plug one into the phone, or pair it over Bluetooth." else names.joinToString(),
            style = MaterialTheme.typography.bodySmall,
            color = if (names.isEmpty()) GpColor.textDim else GpColor.text,
            textAlign = TextAlign.Center,
        )
    }
}

/** From this width the bottom bar is one row. */
private val ONE_ROW = 700.dp

/** A swap just made on [before], for its Undo: [swap] made it, and done again takes it back. */
private class Swapped(val message: String, val before: DevicePreset, val swap: (DevicePreset) -> DevicePreset) {
    /** [now] without the swap; an edit made since stays. */
    fun undo(now: DevicePreset): DevicePreset = if (now == swap(before)) before else swap(now)
}

/** A long press on a preset's tab: its name, Reset all (its keys' own times), Duplicate and Delete. */
@Composable
private fun PresetMenu(
    runtime: GamepadRuntime,
    preset: DevicePreset,
    /** The profile with the current workspace using the given preset. */
    using: (Profile, String) -> Profile,
    onDismiss: () -> Unit,
) {
    val profile by runtime.activeProfile.collectAsStateWithLifecycle()
    var name by remember(preset.id) { mutableStateOf(preset.name) }
    var deleting by remember(preset.id) { mutableStateOf(false) }
    val users = profile.workspaces.filter { it.devicePreset == preset.id }.map { it.name }
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (deleting) "Delete \"${preset.name}\"?" else "Preset") },
        text = {
            if (deleting) {
                Text(
                    "Its controller, keyboard and mouse mappings go." +
                        if (users.isEmpty()) "" else " " + users.joinToString() + " will use no preset.",
                )
            } else {
                Column {
                    OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("Name") })
                    Text(
                        if (users.isEmpty()) "No workspace uses it yet: pick it in a workspace's edit mode."
                        else "Used in " + users.joinToString(),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    // Keys' own long press / double tap times (their ⚙): all back to the workspace's. Their How stays.
                    val timed = profile.devicePresets.firstOrNull { it.id == preset.id }?.timings.orEmpty().count { it.timed }
                    ResetAllButton("Workspace" + if (timed > 0) " ($timed keys)" else "", timed > 0) {
                        runtime.editActiveProfile { p ->
                            val now = p.devicePresets.firstOrNull { it.id == preset.id } ?: return@editActiveProfile p
                            DevicePresets.put(p, now.withoutTimes())
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (deleting) {
                TextButton(onClick = {
                    runtime.editActiveProfile { DevicePresets.remove(it, preset.id) }
                    onDismiss()
                }) { Text("Delete", color = colors.error) }
            } else {
                TextButton(onClick = {
                    runtime.editActiveProfile { p ->
                        val now = p.devicePresets.firstOrNull { it.id == preset.id } ?: preset
                        DevicePresets.put(p, now.copy(name = name.trim().ifBlank { preset.name }))
                    }
                    onDismiss()
                }) { Text("Done") }
            }
        },
        dismissButton = {
            Row {
                if (deleting) {
                    TextButton(onClick = { deleting = false }) { Text("Cancel") }
                } else {
                    TextButton(onClick = { deleting = true }) { Text("Delete", color = colors.error) }
                    TextButton(onClick = {
                        runtime.editActiveProfile { p ->
                            val id = DevicePresets.newId(p.devicePresets.map { it.id })
                            // One edit: the copy is added and the current workspace uses it.
                            using(DevicePresets.put(p, preset.copy(id = id, name = preset.name + " copy")), id)
                        }
                        onDismiss()
                    }) { Text("Duplicate") }
                }
            }
        },
    )
}

/**
 * "Press a button": waits for a press on a controller, keyboard or mouse attached to the phone,
 * then [onPressed] gets the view it is on and its control, to open that control's editor. A press
 * no view shows says so and waits for the next.
 */
@Composable
private fun PressButtonDialog(
    runtime: GamepadRuntime,
    onPressed: (PhysicalDevice, Element) -> Unit,
    onDismiss: () -> Unit,
) {
    var message by remember { mutableStateOf<String?>(null) }
    var arm by remember { mutableIntStateOf(0) }
    val latest by rememberUpdatedState(onPressed)
    Dialog(onDismissRequest = onDismiss) {
        ListenInThisWindow(runtime)
        DisposableEffect(arm) {
            val listener: (PhysicalDevice, InputSource) -> Unit = { kind, source ->
                val element = pressedElement(kind, source)
                if (element != null) latest(kind, element)
                else {
                    message = "That one isn't on the " + kind.label.lowercase() + " view. Press another."
                    arm++
                }
            }
            runtime.learnListener = listener
            onDispose { if (runtime.learnListener === listener) runtime.learnListener = null }
        }
        Surface(Modifier.dialogPanel(), shape = GpShape.dialog, color = Color.Transparent) {
            Column(
                Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Press a button…", style = MaterialTheme.typography.titleLarge)
                Text(
                    message ?: "On a controller, keyboard or mouse attached to the phone. Its editor opens.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (message != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                OutlinedButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    }
}

/** The control of [device]'s view that [source] is one of the inputs of; null when none. */
private fun pressedElement(device: PhysicalDevice, source: InputSource): Element? {
    fun same(a: InputSource, b: InputSource): Boolean = when {
        a is InputSource.Axis && b is InputSource.Axis -> a.axis == b.axis
        a is InputSource.Key && b is InputSource.Key -> a.keyCode == b.keyCode
        a is InputSource.KeyGesture && b is InputSource.Key -> a.keyCode == b.keyCode
        else -> false
    }
    fun has(inputs: List<BindableInput>) = inputs.any { i -> i.sources.any { same(it, source) } }
    return when (device) {
        PhysicalDevice.CONTROLLER -> PhysicalLayouts.controllerHandles.controls.firstOrNull { has(it.inputs) }
            ?.let(::elementOf)
        PhysicalDevice.KEYBOARD -> {
            val code = (source as? InputSource.Key)?.keyCode
            PhysicalLayouts.keyboardRows.flatten().firstOrNull { it.code != null && it.code == code }
                ?.let { k -> k.code?.let { keyElement(it, k.label) } }
        }
        PhysicalDevice.MOUSE -> PhysicalLayouts.mouseControls.firstOrNull { has(it.inputs) }?.let { Element(it.id, it.label, false, it.inputs) }
        PhysicalDevice.PHONE -> null
    }
}

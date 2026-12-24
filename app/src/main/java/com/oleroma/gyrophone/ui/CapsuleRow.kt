package com.oleroma.gyrophone.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.oleroma.gyrophone.core.model.ProfileExport
import com.oleroma.gyrophone.core.model.WorkspaceEdits
import com.oleroma.gyrophone.runtime.GamepadRuntime

/** One capsule of the pad's top row: a workspace (by index in the profile), Controller, App, Defaults or Connection. */
internal sealed interface Capsule {
    data class Ws(val index: Int) : Capsule
    /** The device screens: what physical devices do ([com.oleroma.gyrophone.core.model.DevicePreset]). */
    data object Devices : Capsule
    /** The whole app's settings (gear). Saved as 'S', the old Settings capsule's place. */
    data object App : Capsule
    /** The Defaults every workspace follows (sliders). */
    data object Defaults : Capsule
    /** How you move the phone in play. */
    data object Stats : Capsule
    data object Connection : Capsule
}

/**
 * The capsules in row order from the saved [order] ('W' = a workspace slot, 'D', 'S' = App, 'F' = Defaults, 'T' = Stats, 'C'), filled with
 * [count] workspaces in profile order. Workspaces beyond the saved slots are new ones: they were
 * added at the front, so their slots go first; missing ones drop the last slots.
 */
internal fun capsules(order: String, count: Int): List<Capsule> {
    val seen = HashSet<Char>()
    val t = order.filter { it == 'W' || (it in "DSFTC" && seen.add(it)) }.toMutableList()
    // New since the order was saved: right before Settings.
    if ('D' !in t) t.add(t.indexOf('S').takeIf { it >= 0 } ?: t.size, 'D')
    if ('S' !in t) t.add('S')
    // Defaults, split off the old Settings capsule: right after App.
    if ('F' !in t) t.add(t.indexOf('S') + 1, 'F')
    // Stats: right after Defaults.
    if ('T' !in t) t.add(t.indexOf('F') + 1, 'T')
    if ('C' !in t) t.add('C')
    var w = t.count { it == 'W' }
    while (w < count) { t.add(0, 'W'); w++ }
    while (w > count) { t.removeAt(t.lastIndexOf('W')); w-- }
    var next = 0
    return t.map {
        when (it) {
            'W' -> Capsule.Ws(next++)
            'D' -> Capsule.Devices
            'S' -> Capsule.App
            'F' -> Capsule.Defaults
            'T' -> Capsule.Stats
            else -> Capsule.Connection
        }
    }
}

private fun encode(row: List<Capsule>): String = row.joinToString("") {
    when (it) {
        is Capsule.Ws -> "W"
        Capsule.Devices -> "D"
        Capsule.App -> "S"
        Capsule.Defaults -> "F"
        Capsule.Stats -> "T"
        Capsule.Connection -> "C"
    }
}

/**
 * The pad's top row in play: + (add a workspace at the front), then the workspaces, Controller,
 * App, Defaults and Connection in the saved order. It scrolls; long-press a capsule and drag it to reorder (moving
 * workspaces reorders them). Tap a workspace to switch to it, the current one to edit its layout.
 */
@Composable
internal fun CapsuleRow(
    runtime: GamepadRuntime,
    onEdit: () -> Unit,
    onDevices: () -> Unit,
    onApp: () -> Unit,
    onDefaults: () -> Unit,
    onStats: () -> Unit,
    onConnection: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val profile by runtime.activeProfile.collectAsStateWithLifecycle()
    val wsIndex by runtime.workspaceIndex.collectAsStateWithLifecycle()
    val visuals by runtime.touchVisuals.collectAsStateWithLifecycle()
    val order by runtime.capsuleOrder.collectAsStateWithLifecycle()
    val source = capsules(order, profile.workspaces.size)
    /** The live order while a capsule is dragged (a copy of [source] taken at drag start). */
    val row = remember { mutableStateListOf<Capsule>() }
    var dragged by remember { mutableStateOf<Capsule?>(null) }
    var dragX by remember { mutableFloatStateOf(0f) }
    val widths = remember { mutableStateMapOf<Capsule, Int>() }
    val shown = if (dragged == null) source else row.toList()
    var adding by remember { mutableStateOf(false) }
    val gap = 8.dp
    val current by rememberUpdatedState(wsIndex)
    val tips = rememberSetupTips(runtime)

    fun drop() {
        val moved = row.filterIsInstance<Capsule.Ws>().map { it.index }
        runtime.setCapsuleOrder(encode(row))
        if (moved != moved.sorted()) {
            val p = runtime.activeProfile.value
            val now = moved.indexOf(current)
            runtime.editActiveProfile { it.copy(workspaces = moved.map { i -> p.workspaces[i] }) }
            runtime.switchWorkspace(now)
        }
        dragged = null
        dragX = 0f
    }

    Row(
        modifier.horizontalScroll(rememberScrollState(), enabled = dragged == null),
        horizontalArrangement = Arrangement.spacedBy(gap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CapsuleChip("+", selected = false, onTap = { adding = true })
        for (c in shown) key(c) {
            val label = when (c) {
                is Capsule.Ws -> profile.workspaces.getOrNull(c.index)?.name.orEmpty()
                Capsule.Devices -> "Controller, keyboard and mouse"
                Capsule.App -> "App"
                Capsule.Defaults -> "Defaults"
                Capsule.Stats -> "Stats"
                // A dot while the Connection page has Setup tips.
                Capsule.Connection -> if (tips.isEmpty()) "Connection" else "Connection •"
            }
            val isDragged = dragged == c
            CapsuleChip(
                label,
                icons = c == Capsule.Devices,
                // After the icons: the device preset the current workspace uses (nothing for none).
                iconsText = if (c == Capsule.Devices) profile.workspaces.getOrNull(wsIndex)?.devicePreset
                    ?.let { id -> profile.devicePresets.firstOrNull { it.id == id }?.name }.orEmpty() else "",
                icon = when (c) {
                    Capsule.App -> EditIcons.Gear
                    Capsule.Defaults -> EditIcons.Tune
                    else -> null
                },
                // The workspace you are in: another tap edits it.
                endIcon = GpIcons.Pencil.takeIf { c is Capsule.Ws && c.index == wsIndex },
                selected = c is Capsule.Ws && c.index == wsIndex,
                mark = if (c is Capsule.Ws) workspaceColour(profile, c.index, visuals.accent) else null,
                modifier = Modifier
                    .onSizeChanged { widths[c] = it.width }
                    .zIndex(if (isDragged) 1f else 0f)
                    .graphicsLayer {
                        if (isDragged) {
                            translationX = dragX
                            scaleX = 1.08f
                            scaleY = 1.08f
                        }
                    }
                    .pointerInput(c) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = {
                                row.clear()
                                row.addAll(capsules(runtime.capsuleOrder.value, runtime.activeProfile.value.workspaces.size))
                                dragged = c
                                dragX = 0f
                            },
                            onDragEnd = { drop() },
                            onDragCancel = { drop() },
                        ) { change, drag ->
                            change.consume()
                            dragX += drag.x
                            // Swap with a neighbour once the capsule is past half of it.
                            val at = row.indexOf(c)
                            val step = gap.toPx()
                            if (dragX > 0 && at < row.lastIndex) {
                                val next = widths[row[at + 1]] ?: 0
                                if (dragX > next / 2f + step) {
                                    row.removeAt(at); row.add(at + 1, c)
                                    dragX -= next + step
                                }
                            } else if (dragX < 0 && at > 0) {
                                val prev = widths[row[at - 1]] ?: 0
                                if (-dragX > prev / 2f + step) {
                                    row.removeAt(at); row.add(at - 1, c)
                                    dragX += prev + step
                                }
                            }
                        }
                    },
                // A held press started a reorder (the tap sees the lift before the drag ends): no tap, also
                // when let go without moving. (An onLongPress on the tap would eat the drag's moves.)
                onTap = {
                    if (dragged == null) when (c) {
                        is Capsule.Ws -> if (c.index == wsIndex) onEdit() else runtime.switchWorkspace(c.index)
                        Capsule.Devices -> onDevices()
                        Capsule.App -> onApp()
                        Capsule.Defaults -> onDefaults()
                        Capsule.Stats -> onStats()
                        Capsule.Connection -> onConnection()
                    }
                },
            )
        }
    }

    val context = LocalContext.current
    val importFile = rememberImportFile(
        onRead = { r ->
            if (r.kind != ProfileExport.WORKSPACE) {
                note(context, "This file holds everything: import it in App settings")
            } else {
                runtime.importWorkspace(r)
                note(context, "Added " + runtime.activeProfile.value.workspaces.last().name + if (r.dropped > 0) " (${r.dropped} mappings this version can't use left out)" else "")
            }
        },
        onError = { note(context, it) },
    )
    if (adding) {
        val screen = LocalConfiguration.current
        // Sideways, whichever way the phone is held now: a wheel of slots is laid out round for this screen.
        val wide = maxOf(screen.screenWidthDp, screen.screenHeightDp).toFloat() / minOf(screen.screenWidthDp, screen.screenHeightDp)
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("Add workspace") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    AddWorkspaceChoices(
                        remember { newWorkspaces(profile.workspaces.size, wide) },
                        onPick = { w ->
                            adding = false
                            runtime.editActiveProfile { WorkspaceEdits.add(it, w, at = 0).first }
                            runtime.switchWorkspace(0)
                        },
                        onFile = {
                            adding = false
                            importFile()
                        },
                    )
                }
            },
            confirmButton = { TextButton(onClick = { adding = false }) { Text("Cancel") } },
        )
    }
}

/** Lower than [GpDim.touch]: the row lies over the pad, and taller would take touches from the controls under it. */
private val CAPSULE_HEIGHT = 40.dp

@Composable
private fun CapsuleChip(
    text: String,
    selected: Boolean,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
    icons: Boolean = false,
    /** Shown after the device icons ([icons]): the preset in use. */
    iconsText: String = "",
    /** Drawn before [text] (App's gear, Defaults' sliders). */
    icon: ImageVector? = null,
    /** Drawn after [text]. */
    endIcon: ImageVector? = null,
    /** A workspace's colour: its tab's mark, and the edge and bar of the one in use. */
    mark: Color? = null,
) {
    val tap by rememberUpdatedState(onTap)
    Surface(
        modifier = modifier.pointerInput(Unit) { detectTapGestures(onTap = { tap() }) }.gpGlass(GpShape.button, selected, accent = mark.takeIf { selected }),
        shape = GpShape.button,
        color = Color.Transparent,
    ) {
        if (icons) {
            Row(
                Modifier.semantics { contentDescription = text + if (iconsText.isEmpty()) "" else ", $iconsText" }
                    .height(CAPSULE_HEIGHT).padding(start = 14.dp, end = if (iconsText.isEmpty()) 14.dp else 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DeviceIcons(GpColor.text)
                if (iconsText.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        iconsText,
                        color = GpColor.text,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 160.dp),
                    )
                }
            }
            return@Surface
        }
        val fg = when {
            selected -> GpColor.accentText
            mark != null -> GpColor.textDim
            else -> GpColor.text
        }
        Row(
            Modifier.height(CAPSULE_HEIGHT)
                .drawBehind { if (mark != null) tabMark(mark, selected) }
                .padding(start = if (icon != null) 12.dp else if (mark != null) 24.dp else 16.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text,
                color = fg,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 180.dp),
            )
            if (endIcon != null) GpIcon(endIcon, Modifier.padding(start = 8.dp), 15.dp, fg, "Edit")
        }
    }
}

/** A workspace tab's colour: a slanted bar before its name, and along the bottom of the one in use ([selected]). */
private fun DrawScope.tabMark(color: Color, selected: Boolean) {
    val w = 3.dp.toPx()
    val h = 14.dp.toPx()
    val lean = 3.dp.toPx()
    val x = 11.dp.toPx()
    val y = (size.height - h) / 2
    drawPath(Path().apply { moveTo(x + lean, y); lineTo(x + lean + w, y); lineTo(x + w, y + h); lineTo(x, y + h); close() }, color)
    if (selected) drawRect(color, Offset(0f, size.height - w), Size(size.width, w))
}

/** A game pad, a keyboard and a mouse, drawn in [color] side by side, each about a line of text tall. */
@Composable
private fun DeviceIcons(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(66.dp, 20.dp)) {
        val line = 1.6.dp.toPx()
        val stroke = Stroke(width = line, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val u = size.height / 20f
        // Game pad: a body with two grips, a D-pad cross on the left and two buttons on the right.
        val pad = Path().apply {
            moveTo(6 * u, 5 * u)
            lineTo(18 * u, 5 * u)
            cubicTo(22 * u, 5 * u, 24 * u, 12 * u, 23.5f * u, 15 * u)
            cubicTo(23 * u, 17.5f * u, 20 * u, 17.5f * u, 18.5f * u, 15 * u)
            lineTo(17 * u, 13 * u)
            lineTo(7 * u, 13 * u)
            lineTo(5.5f * u, 15 * u)
            cubicTo(4 * u, 17.5f * u, 1 * u, 17.5f * u, 0.5f * u, 15 * u)
            cubicTo(0f, 12 * u, 2 * u, 5 * u, 6 * u, 5 * u)
            close()
        }
        drawPath(pad, color, style = stroke)
        drawLine(color, Offset(5 * u, 9 * u), Offset(9 * u, 9 * u), line, StrokeCap.Round)
        drawLine(color, Offset(7 * u, 7 * u), Offset(7 * u, 11 * u), line, StrokeCap.Round)
        drawCircle(color, 1.1f * u, Offset(16 * u, 8 * u))
        drawCircle(color, 1.1f * u, Offset(18.5f * u, 10.5f * u))
        // Keyboard: a slab with two rows of keys and a space bar.
        val kx = 28 * u
        drawRoundRect(color, Offset(kx, 4 * u), Size(22 * u, 13 * u), CornerRadius(2 * u), style = stroke)
        for (row in 0..1) for (k in 0..4) {
            drawCircle(color, 0.9f * u, Offset(kx + 3.5f * u + k * 3.75f * u, 7.5f * u + row * 3 * u))
        }
        drawLine(color, Offset(kx + 6 * u, 13.8f * u), Offset(kx + 16 * u, 13.8f * u), line, StrokeCap.Round)
        // Mouse: a tall rounded body split at the top into two buttons.
        val mx = 56 * u
        drawRoundRect(color, Offset(mx, 2 * u), Size(10 * u, 16 * u), CornerRadius(5 * u), style = stroke)
        drawLine(color, Offset(mx + 5 * u, 2.5f * u), Offset(mx + 5 * u, 8 * u), line, StrokeCap.Round)
        drawLine(color, Offset(mx + 0.5f * u, 8 * u), Offset(mx + 9.5f * u, 8 * u), line, StrokeCap.Round)
    }
}

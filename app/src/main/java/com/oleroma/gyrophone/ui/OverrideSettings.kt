package com.oleroma.gyrophone.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.oleroma.gyrophone.core.model.ChildOverride
import com.oleroma.gyrophone.core.model.DirField
import com.oleroma.gyrophone.core.model.Direction
import com.oleroma.gyrophone.core.model.HoldZone
import com.oleroma.gyrophone.core.model.MoveField
import com.oleroma.gyrophone.core.model.MoveSlot
import com.oleroma.gyrophone.core.model.SurfaceField
import com.oleroma.gyrophone.core.model.TouchControl
import com.oleroma.gyrophone.core.model.TouchpadSettings
import com.oleroma.gyrophone.core.model.WorkspaceDefaults
import com.oleroma.gyrophone.core.model.ownSurface
import com.oleroma.gyrophone.core.model.surfaceSettings
import kotlin.math.roundToInt

/**
 * Touch surface settings at one level over its parent: [eff] in effect, which ones it sets itself
 * ([isOwn], and per direction [isDirOwn]; shown highlighted with a ↺), and edits ([edit] gets the
 * settings in effect changed; the changed ones, shared or per direction, become its own).
 * [parentName] names what a reset goes back to. [setZones] sets its length zones (shared, and per
 * direction or null), which are always its own.
 */
internal class SurfaceLevel(
    val eff: TouchpadSettings,
    val parentName: String,
    val isOwn: (SurfaceField) -> Boolean,
    val isDirOwn: (Direction, DirField) -> Boolean,
    val edit: ((TouchpadSettings) -> TouchpadSettings) -> Unit,
    val reset: (SurfaceField) -> Unit,
    val resetDir: (Direction, DirField) -> Unit,
    val resetAll: () -> Unit,
    val setZones: (List<HoldZone>, List<List<HoldZone>>?) -> Unit,
    val isMoveOwn: (MoveSlot, MoveField) -> Boolean,
    val resetMove: (MoveSlot, MoveField) -> Unit,
    /** The children below this level that set any of these keys themselves ([ChildLine]); null = none, or a level without children. */
    val childrenOf: (List<String>) -> ChildInfo? = { null },
) {
    /** The children setting [f] themselves. */
    fun kids(f: SurfaceField): ChildInfo? = childrenOf(listOf(WorkspaceDefaults.touchpadKey(f)))

    /** The children setting direction [d]'s [f] themselves. */
    fun kids(d: Direction, f: DirField): ChildInfo? = childrenOf(listOf(WorkspaceDefaults.dirKey(d, f)))

    /** The children setting Move [m]'s [fields] themselves. */
    fun kids(m: MoveSlot, vararg fields: MoveField): ChildInfo? = childrenOf(fields.map { WorkspaceDefaults.moveKey(m, it) })

    val anyOwn: Boolean
        get() = SurfaceField.entries.any(isOwn) || Direction.entries.any(::anyDirOwn) ||
            MoveSlot.entries.any { m -> MoveField.of(m).any { isMoveOwn(m, it) } }

    /** Direction [d] sets any of its own settings. */
    fun anyDirOwn(d: Direction) = DirField.entries.any { isDirOwn(d, it) }
}

/** A touchpad button's surface over the workspace touchpad [pad]; [update] changes the button. */
internal fun buttonSurfaceLevel(
    control: TouchControl,
    pad: TouchpadSettings,
    update: ((TouchControl) -> TouchControl) -> Unit,
): SurfaceLevel {
    val own = control.ownSurface
    return SurfaceLevel(
        eff = control.surfaceSettings(pad),
        parentName = "Workspace",
        isOwn = { it.button && it.isOwn(own) },
        isDirOwn = { d, f -> f.isOwn(own, d) },
        edit = { change ->
            update { c ->
                val was = c.surfaceSettings(pad)
                c.copy(surface = SurfaceField.edited(c.ownSurface, was, change(was)))
            }
        },
        reset = { f -> update { c -> c.copy(surface = f.drop(c.ownSurface)) } },
        resetDir = { d, f -> update { c -> c.copy(surface = f.drop(c.ownSurface, d)) } },
        resetAll = { update { c -> c.copy(surface = SurfaceField.dropAll(c.ownSurface)) } },
        setZones = { a, b -> update { c -> c.copy(surface = c.ownSurface.copy(holdZones = a, dirHoldZones = b)) } },
        isMoveOwn = { m, f -> f.isOwn(own, m) },
        resetMove = { m, f -> update { c -> c.copy(surface = f.drop(c.ownSurface, m)) } },
    )
}

/** The touchpad settings of workspace settings [level] (a workspace's, or the defaults'): its keys of them. */
internal fun workspaceSurfaceLevel(level: WorkspaceLevel) = SurfaceLevel(
    eff = level.ws.touchpad,
    parentName = level.parentName,
    isOwn = { f -> level.isOwn(WorkspaceDefaults.touchpadKey(f)) },
    isDirOwn = { d, f -> level.isOwn(WorkspaceDefaults.dirKey(d, f)) },
    edit = { change -> level.edit { it.copy(touchpad = change(it.touchpad)) } },
    reset = { f -> level.reset(WorkspaceDefaults.touchpadKey(f)) },
    resetDir = { d, f -> level.reset(WorkspaceDefaults.dirKey(d, f)) },
    resetAll = { level.resetKeys(WorkspaceDefaults.touchpadKeys)() },
    setZones = { a, b -> level.edit { it.copy(touchpad = it.touchpad.copy(holdZones = a, dirHoldZones = b)) } },
    isMoveOwn = { m, f -> level.isOwn(WorkspaceDefaults.moveKey(m, f)) },
    resetMove = { m, f -> level.reset(WorkspaceDefaults.moveKey(m, f)) },
    childrenOf = { level.kids(it) },
)

/**
 * A setting that may differ from its parent's: [overridden] ones are highlighted and get a ↺
 * that sets them back to the parent's value ([onReset]; null = no parent).
 */
@Composable
internal fun OverrideRow(
    title: String,
    overridden: Boolean,
    onReset: (() -> Unit)?,
    hint: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    children: ChildInfo? = null,
    /** The setting's value, at the right end of the title row. */
    value: String? = null,
    content: @Composable ColumnScope.() -> Unit = {},
) = Searchable(title, hint) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .drawBehind {
                if (!overridden) return@drawBehind
                // Set here: a bar in the accent and the faintest tint, so a page of them stays calm.
                // Drawn into the panel's margin, so its text lines up with the rows that follow the parent.
                val out = 8.dp.toPx()
                drawRect(GpColor.accent.copy(alpha = 0.06f), Offset(-out, 0f), Size(size.width + 2 * out, size.height))
                drawRect(GpColor.accent, Offset(-out, 0f), Size(2.dp.toPx(), size.height))
            }
            .padding(vertical = 2.dp),
    ) {
        // Beside a switch the hint goes on under the title, so the row is no taller than its text.
        val notes = @Composable {
            if (children != null) ChildLine(children)
            if (hint != null) {
                Text(
                    hint,
                    Modifier.padding(top = 2.dp, bottom = 4.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        Row(Modifier.heightIn(min = if (trailing != null) GpDim.touch else 32.dp), verticalAlignment = if (trailing != null) Alignment.Top else Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(top = if (trailing != null) 12.dp else 4.dp, bottom = 4.dp)) {
                Text(title, style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
                if (trailing != null) notes()
            }
            if (overridden && onReset != null) {
                TextButton(onClick = onReset, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                    Text("↺ Reset")
                }
            }
            if (value != null) ValueText(value, overridden)
            trailing?.invoke()
        }
        content()
        if (trailing == null) notes()
    }
}

/**
 * A slider setting: [format] shows the value; it snaps to [step] and hands the value to [onDone]
 * once the drag ends; [onLive] gets it while it is dragged (null once it ends), for a live
 * preview. [key] restarts the draft when the setting's owner changes.
 */
@Composable
internal fun OverrideSlider(
    key: String,
    format: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    step: Float,
    overridden: Boolean,
    onReset: (() -> Unit)?,
    hint: String? = null,
    onLive: ((Float?) -> Unit)? = null,
    children: ChildInfo? = null,
    typedRange: ClosedFloatingPointRange<Float>? = null,
    onDone: (Float) -> Unit,
) {
    var v by remember(key, value) { mutableStateOf(value) }
    val (name, shown) = nameAndValue(format, v)
    OverrideRow(name, overridden, onReset, hint, children = children, value = shown) {
        Slider(
            value = v,
            onValueChange = {
                v = (it / step).roundToInt() * step
                onLive?.invoke(v)
            },
            valueRange = range,
            onValueChangeFinished = {
                onDone(v)
                onLive?.invoke(null)
            },
            typedRange = typedRange,
            typedTitle = format.format(v),
        )
    }
}

/** A slider's value beside its name, in monospace digits so it doesn't jump while dragged. */
@Composable
internal fun ValueText(text: String, own: Boolean = false) =
    Text(text, Modifier.padding(start = 8.dp), color = if (own) GpColor.accent else GpColor.text, style = GpText.value, maxLines = 1)

/** A slider's name and value, over it. */
@Composable
internal fun SliderHeader(name: String, value: String) = Row(Modifier.heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    ValueText(value)
}

/** [format]'s name and [v] in it: "Glide %.0f ms" gives "Glide" and "325 ms". One with no number ("Smoothing off") splits before "off". */
internal fun nameAndValue(format: String, v: Float): Pair<String, String?> {
    val at = format.indexOf('%')
    val cut = when {
        at > 0 -> format.lastIndexOf(' ', at)
        format.endsWith(" off") -> format.length - " off".length
        else -> -1
    }
    if (cut <= 0) return format.format(v) to null
    return format.take(cut).trimEnd(':', ' ') to format.drop(cut + 1).format(v)
}

/** A text of a name and a value ("Line 2.5 dp") parted before its first number, "×" or "off"; no value if it has none. */
internal fun nameAndValue(text: String): Pair<String, String> {
    val m = VALUE_START.find(text) ?: return text to ""
    return text.take(m.range.first).trimEnd(':', ' ') to text.drop(m.range.first).trim()
}

private val VALUE_START = Regex(" (?=× ?\\d|[-−]?\\d|off$)")

/** A switch setting, highlighted when [overridden]. */
@Composable
internal fun OverrideSwitch(
    title: String,
    hint: String?,
    checked: Boolean,
    overridden: Boolean,
    onReset: (() -> Unit)?,
    enabled: Boolean = true,
    children: ChildInfo? = null,
    onChange: (Boolean) -> Unit,
) = OverrideRow(title, overridden, onReset, hint, children = children, trailing = {
    Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
})

/** A time in ms ([title] shows it), set in steps of 10 ms; highlighted when [overridden]. */
@Composable
internal fun MsOverride(
    key: String,
    title: String,
    ms: Int,
    range: IntRange,
    overridden: Boolean,
    onReset: (() -> Unit)?,
    hint: String? = null,
    children: ChildInfo? = null,
    /** Under the slider, drawn with the time as it is dragged. */
    picture: (@Composable (Int) -> Unit)? = null,
    onSet: (Int) -> Unit,
) {
    var live by remember(key, ms) { mutableStateOf<Float?>(null) }
    OverrideSlider(
        key, "$title %.0f ms", ms.toFloat(), range.first.toFloat()..range.last.toFloat(), 10f,
        overridden, onReset, hint, onLive = { live = it }, children = children,
    ) { onSet(it.roundToInt()) }
    if (picture != null) NotSearching { picture((live ?: ms.toFloat()).roundToInt()) }
}

/** "Reset all to …": every setting of a level back to its parent's, once confirmed. */
@Composable
internal fun ResetAllButton(parentName: String, enabled: Boolean, onClick: () -> Unit) {
    var asking by remember { mutableStateOf(false) }
    TextButton(onClick = { asking = true }, enabled = enabled) { Text("↺ Reset all to $parentName") }
    if (asking) ConfirmResetAll("Every setting here goes back to $parentName.", { asking = false }) { asking = false; onClick() }
}

/** Asks before a Reset all, which [text] explains: [onConfirm] or [onDismiss]. */
@Composable
internal fun ConfirmResetAll(text: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Reset all?") },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Reset all") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * The children below a level (workspaces, layers, buttons) that set a setting themselves, so the
 * level's value doesn't reach them, and [reset] to make them follow it again.
 */
internal class ChildInfo(val children: List<ChildOverride>, val reset: () -> Unit)

/**
 * Under a setting: how many children set it themselves, with their names and values ("3 own:
 * Apex 2.6 · Apex › Sniper 0.8 · …"), the first [SHOWN] until "+N more" is tapped, and a
 * Reset children button that, once confirmed, makes them all follow this level again.
 */
@Composable
internal fun ChildLine(info: ChildInfo) {
    val kids = info.children
    if (kids.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val long = kids.size > SHOWN
    val shown = if (open || !long) kids else kids.take(SHOWN)
    Row(Modifier.padding(bottom = 4.dp), verticalAlignment = Alignment.Top) {
        Text(
            buildAnnotatedString {
                append("${kids.size} own: ")
                shown.forEachIndexed { i, c ->
                    if (i > 0) append(" · ")
                    append(c.name)
                    c.value?.let { v -> withStyle(SpanStyle(color = colors.onSurfaceVariant)) { append(" $v") } }
                }
                if (long) withStyle(SpanStyle(color = colors.onSurfaceVariant)) {
                    append(if (open) "  ▴ less" else " · +${kids.size - SHOWN} more ▾")
                }
            },
            Modifier
                .weight(1f)
                .padding(top = 6.dp)
                .then(if (long) Modifier.clickable { open = !open } else Modifier),
            style = MaterialTheme.typography.bodySmall,
            color = colors.tertiary,
        )
        TextButton(onClick = { asking = true }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
            Text("Reset children", style = MaterialTheme.typography.labelMedium, color = colors.tertiary)
        }
    }
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text("Reset children?") },
            text = {
                Text(
                    kids.joinToString(", ") { it.name } +
                        (if (kids.size == 1) " stops setting its own value and follows" else " stop setting their own values and follow") +
                        " this one again.",
                )
            },
            confirmButton = { TextButton(onClick = { asking = false; info.reset() }) { Text("Reset children") } },
            dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancel") } },
        )
    }
}

/** How many children [ChildLine] lists before "+N more". */
private const val SHOWN = 3

package com.oleroma.gyrophone.ui

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.oleroma.gyrophone.core.model.Describe
import com.oleroma.gyrophone.core.model.OutputTarget
import com.oleroma.gyrophone.core.model.SequenceRecorder
import com.oleroma.gyrophone.core.model.SequenceStep
import com.oleroma.gyrophone.core.model.SequenceTimeline
import com.oleroma.gyrophone.core.model.StepKind
import com.oleroma.gyrophone.runtime.GamepadRuntime
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private val ROW_HEIGHT = 40.dp
private val ROW_GAP = 4.dp

/** Wide enough for a time slider in each row. */
private val WIDE = 400.dp
private const val SLIDER_MAX_MS = 1_000f
private const val MS_STEP = 10f
private const val MAX_NAME = 24

/** A step of the list being edited, with an id that stays with it as it moves. */
private class StepRow(val id: Int, val step: SequenceStep)

private fun outputText(t: OutputTarget) = Describe.shortTarget(t).removePrefix("Key ")

/**
 * The step list of sequence [t]: a picture of what is down when, the steps (dragged by their handle
 * to reorder), and buttons that add one or record them live. [onChange] gets the sequence after
 * each edit, steps without an output yet included.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SequenceEditor(t: OutputTarget.Sequence, runtime: GamepadRuntime?, onChange: (OutputTarget) -> Unit) {
    val now by rememberUpdatedState(t)
    val change by rememberUpdatedState(onChange)
    var lastId by remember { mutableIntStateOf(t.steps.size) }
    val rows = remember { mutableStateListOf<StepRow>().apply { t.steps.forEachIndexed { i, s -> add(StepRow(i, s)) } } }
    // The step whose output is being picked, by id; -1 = none.
    var picking by remember { mutableIntStateOf(-1) }
    var recording by remember { mutableStateOf(false) }

    fun emit() = change(now.copy(steps = rows.map { it.step }))
    fun row(s: SequenceStep) = StepRow(++lastId, s)
    fun set(i: Int, s: SequenceStep) {
        rows[i] = StepRow(rows[i].id, s)
        emit()
    }
    fun add(s: SequenceStep) {
        if (rows.size >= SequenceStep.MAX_STEPS) return
        rows.add(row(s))
        picking = if (s.kind != StepKind.WAIT && s.target == null) lastId else -1
        emit()
    }

    val timeline = remember(t.steps) { SequenceTimeline.of(t.steps) }
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            HudTag("One press plays this once", Modifier.weight(1f))
            HudTag("%d/%d steps".format(rows.size, SequenceStep.MAX_STEPS), color = if (rows.size == SequenceStep.MAX_STEPS) colors.error else colors.onSurfaceVariant)
            HudTag(timeText(timeline.totalMs), color = if (timeline.tooLong) colors.error else colors.primary)
        }
        if (timeline.bars.isNotEmpty()) TimelinePicture(timeline)
        if (timeline.tooLong) ActionHint("Too long: it stops and lets everything go after ${SequenceStep.MAX_TOTAL_MS / 1000} s.", error = true)

        if (recording && runtime != null) {
            RecordPanel(
                runtime, SequenceStep.MAX_STEPS - rows.size,
                onDone = { steps ->
                    recording = false
                    rows.addAll(steps.map(::row))
                    emit()
                },
                onCancel = { recording = false },
            )
            return@Column
        }

        StepList(
            rows, picking, runtime,
            onPicking = { picking = it },
            onSet = ::set,
            onOutputs = { i, ts ->
                val s = rows[i].step
                // Several pressed together on a tap: the first ones are held around the last.
                val steps = if (s.kind == StepKind.TAP && ts.size > 1 && ts.all(SequenceStep::holds)) SequenceStep.combo(ts) else listOf(s.copy(target = ts.last()))
                if (rows.size - 1 + steps.size <= SequenceStep.MAX_STEPS) {
                    rows.removeAt(i)
                    rows.addAll(i, steps.map(::row))
                }
                picking = -1
                emit()
            },
            onRemove = { i ->
                rows.removeAt(i)
                emit()
            },
            onMoved = ::emit,
        )

        val stillDown = down(rows.map { it.step })
        val room = rows.size < SequenceStep.MAX_STEPS
        if (room) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            HudCell("+ Tap", on = rows.isEmpty()) { add(SequenceStep(StepKind.TAP, ms = SequenceStep.DEFAULT_TAP_MS)) }
            HudCell("+ Wait") { add(SequenceStep(StepKind.WAIT, ms = SequenceStep.DEFAULT_WAIT_MS)) }
            HudCell("+ Press") { add(SequenceStep(StepKind.PRESS)) }
            if (stillDown.isNotEmpty()) HudCell("+ Release ${outputText(stillDown.last())}") { add(SequenceStep(StepKind.RELEASE, stillDown.last())) }
            if (runtime != null) HudCell("● Record") {
                picking = -1
                recording = true
            }
        }
        ActionHint(
            "Tap presses and lets go; Press stays down until its Release, or the end. Tap a step's word to change it, its time to type it, " +
                "and drag ≡ to reorder." + if (stillDown.isEmpty()) "" else " " + stillDown.joinToString(", ", transform = ::outputText) + " is let go at the end.",
        )
        OverrideSwitch(
            "Stop when let go", if (t.stopOnLetGo) "Letting go of the button ends it early, and lets go of all it holds." else "It plays to its end, however short the press.",
            t.stopOnLetGo, overridden = false, onReset = null,
        ) { onChange(t.copy(stopOnLetGo = it)) }
        OutlinedTextField(
            value = t.name, onValueChange = { onChange(t.copy(name = it.take(MAX_NAME))) }, singleLine = true,
            label = { Text("Name (optional)") }, modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** What [steps] leave down, in the order they pressed it. */
private fun down(steps: List<SequenceStep>): List<OutputTarget> {
    val out = LinkedHashSet<OutputTarget>()
    for (s in steps) when (s.kind) {
        StepKind.PRESS -> s.target?.let(out::add)
        StepKind.TAP, StepKind.RELEASE -> s.target?.let(out::remove)
        StepKind.WAIT -> Unit
    }
    return out.toList()
}

private fun timeText(ms: Int) = if (ms < 1000) "$ms ms" else "%.2f s".format(ms / 1000f)

@Composable
private fun StepList(
    rows: SnapshotStateList<StepRow>,
    picking: Int,
    runtime: GamepadRuntime?,
    onPicking: (Int) -> Unit,
    onSet: (Int, SequenceStep) -> Unit,
    onOutputs: (Int, List<OutputTarget>) -> Unit,
    onRemove: (Int) -> Unit,
    onMoved: () -> Unit,
) {
    var dragged by remember { mutableIntStateOf(-1) }
    var dragY by remember { mutableFloatStateOf(0f) }
    val pitch = with(LocalDensity.current) { (ROW_HEIGHT + ROW_GAP).toPx() }
    val moved by rememberUpdatedState(onMoved)
    val pick by rememberUpdatedState(onPicking)
    Column(verticalArrangement = Arrangement.spacedBy(ROW_GAP)) {
        rows.forEachIndexed { i, r ->
            key(r.id) {
                val lifted = dragged == r.id
                val handle = Modifier.pointerInput(r.id) {
                    fun end() {
                        dragged = -1
                        moved()
                    }
                    detectDragGestures(
                        onDragStart = {
                            pick(-1)
                            dragged = r.id
                            dragY = 0f
                        },
                        onDragEnd = ::end, onDragCancel = ::end,
                    ) { c, d ->
                        c.consume()
                        dragY += d.y
                        // Past half of its neighbour they trade places, as often as the finger went that far.
                        while (true) {
                            val at = rows.indexOfFirst { it.id == r.id }
                            val to = if (dragY > pitch / 2) at + 1 else if (dragY < -pitch / 2) at - 1 else break
                            if (at < 0 || to !in rows.indices) break
                            rows.add(to, rows.removeAt(at))
                            dragY += (at - to) * pitch
                        }
                    }
                }
                Column(
                    Modifier.zIndex(if (lifted) 1f else 0f).graphicsLayer { translationY = if (lifted) dragY else 0f },
                ) {
                    StepLine(i, r.step, lifted, handle, picking == r.id, { onPicking(if (picking == r.id) -1 else r.id) }, { onSet(i, it) }, { onRemove(i) })
                    if (picking == r.id) OutputPicker(r.step.kind, r.step.target, runtime) { onOutputs(i, it) }
                }
            }
        }
    }
}

/** Step [i]: its handle, its kind (a tap on it changes it), its output and its time. */
@Composable
private fun StepLine(
    i: Int, s: SequenceStep, lifted: Boolean, handle: Modifier, picking: Boolean,
    onPick: () -> Unit, onSet: (SequenceStep) -> Unit, onRemove: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var typing by remember { mutableStateOf(false) }
    val timed = s.kind == StepKind.WAIT || (s.kind == StepKind.TAP && !SequenceStep.fires(s.target))
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = maxWidth >= WIDE
        Row(
            Modifier.fillMaxWidth().height(ROW_HEIGHT).background(if (lifted) colors.surfaceVariant else colors.onSurface.copy(alpha = 0.04f)),
            verticalAlignment = Alignment.CenterVertically,
            // Narrow, the room goes to the output's name.
            horizontalArrangement = Arrangement.spacedBy(if (wide) 6.dp else 2.dp),
        ) {
            Box(Modifier.width(2.dp).fillMaxHeight().background(colors.primary.copy(alpha = if (s.kind == StepKind.WAIT) 0.25f else 0.9f)))
            Box(handle.size(40.dp, ROW_HEIGHT).semantics { contentDescription = "Move step ${i + 1}" }, contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(14.dp, 9.dp)) {
                    for (k in 0..2) drawLine(colors.onSurfaceVariant, Offset(0f, size.height * k / 2f), Offset(size.width, size.height * k / 2f), 1.dp.toPx())
                }
            }
            if (wide) HudTag("%02d".format(i + 1), Modifier.width(20.dp), colors.outline)
            Box(
                Modifier.width(62.dp).fillMaxHeight().clickable(enabled = s.kind != StepKind.WAIT) { onSet(nextKind(s)) },
                contentAlignment = Alignment.CenterStart,
            ) { HudTag(s.kind.label, color = if (s.kind == StepKind.WAIT) colors.onSurfaceVariant else colors.primary) }
            if (s.kind != StepKind.WAIT) {
                HudCell(s.target?.let(::outputText) ?: "Pick…", if (wide) Modifier.width(104.dp) else Modifier.weight(1f), on = picking, error = s.target == null && !picking, onClick = onPick)
            }
            if (timed && (wide || s.kind == StepKind.WAIT)) {
                Slider(
                    value = s.ms.toFloat(), onValueChange = { onSet(s.copy(ms = (it / MS_STEP).roundToInt() * MS_STEP.toInt())) },
                    modifier = Modifier.weight(1f), valueRange = 0f..SLIDER_MAX_MS,
                    typedRange = 0f..SequenceStep.MAX_STEP_MS.toFloat(), typedTitle = TIME_TITLE,
                )
            } else if (wide) Spacer(Modifier.weight(1f))
            if (timed) Text(
                "${s.ms} ms", Modifier.width(56.dp).clickable { typing = true }.padding(vertical = 10.dp),
                fontSize = 12.sp, textAlign = TextAlign.End, color = colors.onSurface, maxLines = 1,
            )
            Box(Modifier.size(40.dp, ROW_HEIGHT).clickable(onClick = onRemove), contentAlignment = Alignment.Center) {
                GpIcon(GpIcons.Close, size = 14.dp, tint = colors.onSurfaceVariant, label = "Remove step ${i + 1}")
            }
        }
    }
    if (typing) TypeValueDialog(TIME_TITLE, s.ms.toFloat(), 0f..SequenceStep.MAX_STEP_MS.toFloat(), { typing = false }) {
        typing = false
        onSet(s.copy(ms = it.roundToInt()))
    }
}

private const val TIME_TITLE = "Time in ms"

/** [s] as the next kind its output can be: Tap, Press, Release, Tap… */
private fun nextKind(s: SequenceStep): SequenceStep {
    val kinds = listOf(StepKind.TAP, StepKind.PRESS, StepKind.RELEASE).filter { k -> s.target?.let { SequenceStep.takes(k, it) } != false }
    val k = kinds[(kinds.indexOf(s.kind) + 1) % kinds.size]
    return s.copy(kind = k, ms = if (k == StepKind.TAP) SequenceStep.DEFAULT_TAP_MS else 0)
}

/** The picker's tabs: their word and the group of [Describe.targetGroups] they show. */
private val STEP_TABS = listOf("Keys" to "Keyboard", "Mouse" to "Mouse", "Gamepad" to "Gamepad buttons", "Media" to "Media", "Turns" to Describe.MACROS)

/** The outputs a step of [kind] can have, by tab. */
private fun stepGroups(kind: StepKind): List<Pair<String, List<OutputTarget>>> = STEP_TABS.map { (word, group) ->
    word to Describe.targetGroups.firstOrNull { it.first == group }?.second.orEmpty().filter { SequenceStep.takes(kind, it) }
}.filter { it.second.isNotEmpty() }

/** Picks a step's output in place, under it: by a tab, a search or a press ([onPick] gets all pressed together). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OutputPicker(kind: StepKind, current: OutputTarget?, runtime: GamepadRuntime?, onPick: (List<OutputTarget>) -> Unit) {
    val groups = remember(kind) { stepGroups(kind) }
    var tab by remember { mutableIntStateOf(groups.indexOfFirst { current in it.second }.coerceAtLeast(0)) }
    var query by remember { mutableStateOf("") }
    var capturing by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().padding(top = 4.dp).hudFrame(colors.primary, colors.primary.copy(alpha = 0.03f)).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (capturing && runtime != null) {
            KeyCapturePanel(runtime, accepts = { SequenceStep.takes(kind, it) }, onKeys = { if (it.isNotEmpty()) onPick(it) else capturing = false }, onCancel = { capturing = false }, Modifier.fillMaxWidth())
            return@Column
        }
        // Wraps in a narrow dialog, so "Press a key" is never squeezed out.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            groups.forEachIndexed { i, (name, _) -> HudCell(name, on = query.isBlank() && tab == i) { tab = i; query = "" } }
            if (runtime != null) HudCell("Press a key") { capturing = true }
        }
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("Search") })
        val shown = remember(groups, tab, query) {
            val q = query.trim()
            if (q.isEmpty()) groups.getOrNull(tab)?.second.orEmpty()
            else groups.flatMap { it.second }.filter { outputText(it).contains(q, ignoreCase = true) || Describe.target(it).contains(q, ignoreCase = true) }
        }
        LazyVerticalGrid(
            GridCells.Adaptive(76.dp), Modifier.fillMaxWidth().height(176.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            items(shown) { o -> HudCell(outputText(o), Modifier.fillMaxWidth(), on = o == current) { onPick(listOf(o)) } }
        }
    }
}

/** Takes what is pressed, live, as steps ([SequenceRecorder]), up to [room] of them. */
@Composable
private fun RecordPanel(runtime: GamepadRuntime, room: Int, onDone: (List<SequenceStep>) -> Unit, onCancel: () -> Unit) {
    val recorder = remember { SequenceRecorder() }
    var steps by remember { mutableStateOf<List<SequenceStep>>(emptyList()) }
    ListenInThisWindow(runtime)
    DisposableEffect(Unit) {
        val listener: (String, OutputTarget?, Boolean) -> Unit = { id, t, down ->
            val at = SystemClock.uptimeMillis()
            if (down) recorder.press(id, t, at) else recorder.release(id, at)
            steps = recorder.steps().take(room)
        }
        runtime.pressListener = listener
        onDispose { if (runtime.pressListener === listener) runtime.pressListener = null }
    }
    RecordReadout(steps, onDone = { onDone(steps) }, onCancel = onCancel)
}

@Composable
internal fun RecordReadout(steps: List<SequenceStep>, onDone: () -> Unit, onCancel: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().hudFrame(colors.error, colors.error.copy(alpha = 0.05f)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        HudTag("● Recording", color = colors.error)
        if (steps.isEmpty()) ActionHint("Press keys, mouse buttons or a controller, on the phone or the PC, in the order and timing you want. Windows and the game get them too.")
        else {
            TimelinePicture(remember(steps) { SequenceTimeline.of(steps) })
            Text(steps.takeLast(RECORDED_SHOWN).joinToString("   ") { Describe.step(it) }, fontSize = 12.sp, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HudCell("Use ${steps.size} step" + if (steps.size == 1) "" else "s", on = steps.isNotEmpty()) { if (steps.isNotEmpty()) onDone() }
            HudCell("Cancel", onClick = onCancel)
        }
    }
}

private const val RECORDED_SHOWN = 4

/** Lanes of the picture; more outputs than this are counted below it. */
private const val MAX_LANES = 6

/** Round tick distances (ms); the first that gives at most [MAX_TICKS]. */
private val TICKS_MS = intArrayOf(10, 25, 50, 100, 250, 500, 1_000, 2_500, 5_000, 10_000)
private const val MAX_TICKS = 8

/** When each output is down: a lane each, over a ruler of the sequence's time. */
@Composable
internal fun TimelinePicture(t: SequenceTimeline) {
    val colors = MaterialTheme.colorScheme
    val measure = rememberTextMeasurer()
    val outputs = remember(t) { t.bars.map { it.target }.distinct() }
    val lanes = min(outputs.size, MAX_LANES)
    val style = TextStyle(color = colors.onSurface, fontSize = 10.sp)
    val tickStyle = TextStyle(color = colors.onSurfaceVariant, fontSize = 9.sp)
    Column(Modifier.fillMaxWidth().hudFrame(colors.primary, colors.primary.copy(alpha = 0.04f)).padding(horizontal = 12.dp, vertical = 9.dp)) {
        Canvas(Modifier.fillMaxWidth().height((lanes * 17 + 15).dp)) {
            val labels = 58.dp.toPx()
            val lane = 17.dp.toPx()
            val floor = lanes * lane
            val total = max(t.totalMs, 1)
            val width = size.width - labels
            fun x(ms: Int) = labels + width * ms / total
            val hair = 1.dp.toPx()
            val every = TICKS_MS.firstOrNull { total / it <= MAX_TICKS } ?: TICKS_MS.last()
            for (ms in 0..total step every) {
                drawLine(colors.onSurfaceVariant.copy(alpha = 0.16f), Offset(x(ms), 0f), Offset(x(ms), floor), hair)
                drawLine(colors.onSurfaceVariant.copy(alpha = 0.7f), Offset(x(ms), floor), Offset(x(ms), floor + 3.dp.toPx()), hair)
                val m = measure.measure("$ms", tickStyle)
                val left = (x(ms) - m.size.width / 2f).coerceIn(labels - m.size.width / 2f, size.width - m.size.width)
                drawText(m, topLeft = Offset(left, floor + 3.dp.toPx()))
            }
            drawLine(colors.onSurfaceVariant.copy(alpha = 0.7f), Offset(labels, floor), Offset(size.width, floor), hair)
            for (k in 0 until lanes) {
                val y = k * lane
                val m = measure.measure(outputText(outputs[k]), style, TextOverflow.Ellipsis, maxLines = 1, constraints = Constraints(maxWidth = (labels - 8.dp.toPx()).toInt()))
                drawText(m, topLeft = Offset(0f, y + (lane - m.size.height) / 2f))
            }
            for (b in t.bars) {
                val k = outputs.indexOf(b.target)
                if (k >= lanes) continue
                val top = k * lane + 3.dp.toPx()
                val h = lane - 6.dp.toPx()
                val from = x(b.fromMs)
                // One that fires at once is a mark.
                val w = max(x(b.toMs) - from, 2.dp.toPx())
                drawRect(colors.primary.copy(alpha = 0.28f), Offset(from, top), Size(w, h))
                drawLine(colors.primary, Offset(from, top), Offset(from, top + h), 2.dp.toPx())
                drawLine(colors.primary.copy(alpha = 0.7f), Offset(from, top + h), Offset(from + w, top + h), hair)
            }
        }
        if (outputs.size > lanes) HudTag("+${outputs.size - lanes} more")
    }
}

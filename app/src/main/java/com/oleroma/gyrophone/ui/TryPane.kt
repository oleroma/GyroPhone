package com.oleroma.gyrophone.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangedIgnoreConsumed
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oleroma.gyrophone.core.engine.TryBar
import com.oleroma.gyrophone.core.engine.TryMark
import com.oleroma.gyrophone.core.engine.TryRun
import com.oleroma.gyrophone.core.model.InputSource
import com.oleroma.gyrophone.core.model.Mapping
import com.oleroma.gyrophone.core.model.MappingSet
import com.oleroma.gyrophone.core.model.MouseMotion
import com.oleroma.gyrophone.core.model.OutputTarget
import com.oleroma.gyrophone.core.model.TouchControl
import com.oleroma.gyrophone.core.model.TouchKind
import com.oleroma.gyrophone.core.model.heightRatio
import com.oleroma.gyrophone.core.model.Workspace
import com.oleroma.gyrophone.core.model.nothing
import kotlin.math.hypot
import kotlin.math.roundToInt

/** What Try it tries: the edited control in its workspace, as edited. A new value starts afresh. */
internal data class TryWhat(
    /** The workspace with the edit in it, and the Defaults it follows. */
    val workspace: Workspace,
    val defaults: Workspace,
    /** The touch control; the touchpad's or a physical control's stand-in when [physical] or [touchpad]. */
    val control: TouchControl,
    /** The control's own mappings, whose triggers and outputs are shown. */
    val watched: List<Mapping>,
    val touchpad: Boolean = false,
    /** A physical control's inputs; null = a touch control or the touchpad. */
    val physical: List<InputSource>? = null,
    /** All its device's mappings, for a physical one. */
    val deviceMappings: List<Mapping> = emptyList(),
    /** Its Tap time and double-tap window (ms). */
    val tapMs: Int = 0,
    /** The layer edited: where it starts. */
    val set: Int = MappingSet.BASE,
    /** Its width on the pad, in dp. */
    val widthDp: Float = 96f,
)

/** The physical inputs [what]'s drawn copy works: an axis pair, one key or trigger, or neither. */
private val TryWhat.axes: List<Int> get() = physical.orEmpty().filterIsInstance<InputSource.Axis>().map { it.axis }.distinct()
private val TryWhat.button: InputSource? get() = physical?.firstOrNull { it is InputSource.Key || it is InputSource.Axis }

/** The timeline's span and grid. */
private const val WINDOW_NS = 3_000_000_000L
private const val GRID_NS = 500_000_000L

/**
 * "Try it": a live copy of the edited control on a stage. Touching it shows what GP would send, as chips lit
 * while they are on and as lanes on a timeline with when each trigger fired. It runs on an engine of its own
 * ([TryRun]) that ends in this picture: nothing goes to the PC, and the pad's engine doesn't know of it.
 *
 * Frames are asked for only from a touch until all is quiet again. [onStage]: the stage's bounds in the root,
 * where two fingers are no undo.
 */
@Composable
internal fun TryPane(
    what: TryWhat,
    look: ShownLook,
    label: String,
    modifier: Modifier = Modifier,
    onStage: (Rect) -> Unit = {},
    clock: () -> Long = System::nanoTime,
    /** Plays touches into the run (a preview's). */
    script: ((TryRun, Float) -> Unit)? = null,
) {
    if (what.physical != null && what.button == null) {
        Box(modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Text("Buttons, keys and sticks can be tried here; a mouse's movement can't.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
        return
    }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val d = LocalDensity.current
        val narrow = maxHeight < 260.dp
        val lanesHeight = if (narrow) 96.dp else if (maxHeight > 420.dp) 180.dp else 132.dp
        val stageW = (maxWidth * 0.52f)
        val stageH = maxHeight - lanesHeight - 6.dp
        val slop = LocalViewConfiguration.current.touchSlop
        val side = with(d) { maxOf(stageW, stageH).toPx() }
        val most = minOf(stageW.value, stageH.value / what.control.heightRatio.coerceAtLeast(0.1f)) * 0.62f
        val widthDp = what.widthDp.coerceIn(minOf(56f, most), maxOf(56f, most))
        var restart by remember { mutableIntStateOf(0) }
        val run = remember(what, side, restart) {
            if (what.physical != null) TryRun.physical(what.workspace, what.deviceMappings, what.watched, what.set, clock)
            else TryRun.touch(what.workspace, what.defaults, what.control.takeUnless { what.touchpad }, what.watched, side, widthDp * d.density, d.density, slop, what.set, clock)
        }
        val live = remember(run) { TryLive(run) }
        LaunchedEffect(run, live.running) {
            if (script != null) script(run, side)
            while (live.running || script != null) {
                withFrameNanos { }
                run.step()
                live.sync()
            }
        }
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth().height(stageH), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TryStage(what, look, label, live, side, widthDp, Modifier.width(stageW).fillMaxHeight().onGloballyPositioned { onStage(it.boundsInRoot()) })
                TryNow(what, live, { restart++ }, Modifier.weight(1f).fillMaxHeight())
            }
            TryTimeline(live, what.tapMs, Modifier.fillMaxWidth().height(lanesHeight))
        }
    }
}

/** What the picture reads of [run], brought up to date by [sync] after each touch and frame. */
private class TryLive(val run: TryRun) {
    /** The run's time, read while drawing only. */
    var time by mutableLongStateOf(run.time())
    var running by mutableStateOf(false)
    var pressed by mutableStateOf(false)
    var latched by mutableStateOf(false)
    var now by mutableStateOf<Map<OutputTarget, Float>>(emptyMap())
    var layer by mutableIntStateOf(MappingSet.BASE)
    var knob by mutableStateOf(Offset.Zero)
    var touched by mutableStateOf(false)

    /** Counts moved and wheel notches of the last touch, once it moved the mouse. */
    var travel by mutableStateOf("")

    fun sync() {
        time = run.time()
        pressed = run.pressed()
        latched = run.latched()
        now = run.now
        layer = run.layer
        knob = Offset(run.stickX, run.stickY)
        val (x, y) = run.travel
        travel = if (x == 0 && y == 0) "" else "$x, $y counts"
        running = run.active()
    }

    fun touch(act: TryRun.() -> Unit) {
        touched = true
        run.act()
        sync()
    }
}

/** The control's copy in a framed field; its touches go to the run and nowhere else. */
@Composable
private fun TryStage(what: TryWhat, look: ShownLook, label: String, live: TryLive, side: Float, widthDp: Float, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current.density
    val accent = colors.primary
    Box(
        modifier
            .drawBehind {
                drawRect(colors.surfaceContainerLowest)
                // Fine crosses, for a sense of distance.
                val gap = 24.dp.toPx()
                val arm = 2.dp.toPx()
                val cross = colors.outlineVariant.copy(alpha = 0.45f)
                var y = size.height / 2 % gap
                while (y < size.height) {
                    var x = size.width / 2 % gap
                    while (x < size.width) {
                        drawLine(cross, Offset(x - arm, y), Offset(x + arm, y), 1f)
                        drawLine(cross, Offset(x, y - arm), Offset(x, y + arm), 1f)
                        x += gap
                    }
                    y += gap
                }
                brackets(if (live.pressed || live.running) accent else colors.outline, 12.dp)
            }
            .pointerInput(live, side) {
                val stick = what.axes.takeIf { it.size >= 2 && what.control.kind == TouchKind.STICK }
                val button = what.button
                awaitPointerEventScope {
                    var owner: Long? = null
                    while (true) {
                        val e = awaitPointerEvent()
                        for (c in e.changes) {
                            val id = c.id.value
                            // The run's square has the control in its middle, as the stage does.
                            val x = c.position.x + (side - size.width) / 2
                            val y = c.position.y + (side - size.height) / 2
                            val taken = c.isConsumed
                            if (what.physical == null) when {
                                c.changedToDown() -> live.touch { down(id, x, y) }
                                c.changedToUpIgnoreConsumed() -> live.touch { up(id, x, y, cancelled = taken) }
                                c.positionChangedIgnoreConsumed() -> live.touch { move(id, x, y) }
                            } else {
                                // A physical one has one finger: the first.
                                if (c.changedToDown() && owner == null) {
                                    owner = id
                                    if (stick == null) button?.let { b -> live.touch { press(b, true) } }
                                }
                                if (owner == id) {
                                    val up = c.changedToUpIgnoreConsumed()
                                    if (stick != null) {
                                        val r = widthDp * density / 2
                                        val dx = (c.position.x - size.width / 2) / r
                                        val dy = (c.position.y - size.height / 2) / r
                                        val len = hypot(dx, dy).coerceAtLeast(1f)
                                        live.touch { if (up) push(stick[0], stick[1], 0f, 0f, false) else push(stick[0], stick[1], dx / len, dy / len, true) }
                                    } else if (up) button?.let { b -> live.touch { press(b, false) } }
                                    if (up) owner = null
                                }
                            }
                            c.consume()
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        when {
            what.touchpad -> if (!live.pressed && !live.running) Text("Touchpad", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            what.physical != null -> PhysicalCopy(what, label, live, widthDp)
            else -> LiveControl(
                control = what.control, shown = look, editing = false, label = label, selectedTint = null,
                pressed = { live.pressed }, latched = { live.latched }, liveLabel = { null },
                widthDp = widthDp.dp, heightDp = (widthDp * what.control.heightRatio).dp,
                knob = { live.knob }, knobRadiusPx = widthDp * density * 0.3f,
                modifier = Modifier.wrapContentSize(unbounded = true),
            )
        }
        EditorTag("Not sent", Modifier.align(Alignment.TopStart).padding(start = 9.dp, top = 6.dp), colors.outline)
    }
}

/** A physical control, drawn plainly: a key, or a stick's ring with its position. */
@Composable
private fun PhysicalCopy(what: TryWhat, label: String, live: TryLive, widthDp: Float) {
    val colors = MaterialTheme.colorScheme
    val accent = colors.primary
    val stick = what.control.kind == TouchKind.STICK
    Box(
        Modifier.size(widthDp.dp).drawBehind {
            val on = live.running && live.run.pressed() || live.now.isNotEmpty()
            val line = if (on) accent else colors.outline
            if (!stick) {
                cutBox(if (on) accent.copy(alpha = 0.22f) else colors.surfaceContainerHigh, line, 10.dp)
                return@drawBehind
            }
            val r = size.minDimension / 2
            drawCircle(line, r, style = Stroke(1.dp.toPx()))
            drawCircle(colors.outlineVariant, r / 2, style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 4.dp.toPx()))))
            val at = center + live.knob * (r * 0.62f)
            drawLine(line.copy(alpha = 0.6f), center, at, 1.dp.toPx())
            drawCircle(colors.surfaceContainerHigh, r * 0.36f, at)
            drawCircle(line, r * 0.36f, at, style = Stroke(1.5.dp.toPx()))
        },
        contentAlignment = Alignment.Center,
    ) {
        if (!stick) Text(label, color = colors.onSurface, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(6.dp))
    }
}

/** What is on right now: the control's own outputs as chips, lit while sent, and anything else that comes on. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TryNow(what: TryWhat, live: TryLive, onReset: () -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val mapped = remember(what) {
        // A stick's axis lights by the way it is pushed, so it has no chip at rest.
        what.watched.map { it.target }.filter { !it.nothing && it !is OutputTarget.PadAxis && it !is OutputTarget.MouseAxis }.distinct().take(MAX_CHIPS)
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            EditorTag("Would send", Modifier.weight(1f))
            if (live.touched) Text(
                "Reset", color = colors.primary, style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.clickable(onClick = onReset).padding(horizontal = 12.dp, vertical = 12.dp),
            )
        }
        val chips = mapped + live.now.keys.filter { it !in mapped }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            for (t in chips) TryChip(t, live.now[t])
        }
        if (live.travel.isNotEmpty()) Text(live.travel, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        if (live.layer != MappingSet.BASE) Text(
            "Layer: " + (what.workspace.sets.firstOrNull { it.id == live.layer }?.name ?: live.layer.toString()),
            color = setColor(live.layer), style = MaterialTheme.typography.labelMedium,
        )
        if (!live.touched) Text(
            "Touch the copy: what GP would send lights up here. Nothing reaches the PC.",
            color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
        )
    }
}

private const val MAX_CHIPS = 10

/** Output [t]: lit while on, filled from the left as far as an analog one is pushed. */
@Composable
private fun TryChip(t: OutputTarget, level: Float?) {
    val colors = MaterialTheme.colorScheme
    val accent = colors.primary
    val on = level != null
    Box(
        Modifier.height(26.dp).drawBehind {
            cutBox(if (on) accent.copy(alpha = 0.12f) else Color.Transparent, if (on) accent else colors.outlineVariant, 5.dp)
            if (level != null) clipRect(right = size.width * level.coerceIn(0f, 1f)) { cutBox(accent.copy(alpha = 0.26f), Color.Transparent, 5.dp) }
        }.padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            tryName(t) + if (level != null && level < 0.995f) " " + (level * 100).roundToInt() + "%" else "",
            color = if (on) accent else colors.onSurfaceVariant, fontSize = 12.sp, lineHeight = 14.sp,
            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1,
        )
    }
}

/** [t]'s name here: a motion without the direction its chip has. */
private fun tryName(t: OutputTarget): String = when {
    t is OutputTarget.MouseAxis && t.motion == MouseMotion.MOVE_X -> "Mouse X"
    t is OutputTarget.MouseAxis && t.motion == MouseMotion.MOVE_Y -> "Mouse Y"
    else -> TryRun.name(t)
}

/**
 * The last seconds, now at the right edge: the finger's lane with the Tap time marked on it, one lane per output
 * that came on, and a dashed line where each trigger fired. It stands still once all is quiet.
 */
@Composable
private fun TryTimeline(live: TryLive, tapMs: Int, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val texts = rememberTextMeasurer(cacheSize = 64)
    Canvas(modifier) {
        val now = live.time
        val from = now - WINDOW_NS
        val gutter = 64.dp.toPx()
        val top = 16.dp.toPx()
        val foot = 14.dp.toPx()
        val right = size.width - 6.dp.toPx()
        val line = 1.dp.toPx()
        fun x(t: Long) = gutter + (t - from).toFloat() / WINDOW_NS * (right - gutter)
        val floor = size.height - foot
        fun say(s: String, at: Offset, color: Color, sp: Float = 9f, width: Float = Float.MAX_VALUE, weight: FontWeight = FontWeight.Normal) =
            texts.line(s, sp, weight, width).also { drawText(it, color, at) }

        // Grid: time fixed to the window, so it reads as "ago".
        for (i in 0..(WINDOW_NS / GRID_NS).toInt()) {
            val gx = x(now - i * GRID_NS)
            val whole = i % 2 == 0
            drawLine(colors.outlineVariant.copy(alpha = if (whole) 0.6f else 0.3f), Offset(gx, top), Offset(gx, floor + if (whole) 3.dp.toPx() else 0f), line)
            if (whole) {
                val t = texts.line(if (i == 0) "now" else "−${i / 2} s", 8.5f, FontWeight.Normal, Float.MAX_VALUE)
                drawText(t, colors.outline, Offset((gx - t.size.width / 2f).coerceAtMost(size.width - t.size.width), floor + 3.dp.toPx()))
            }
        }

        // Lanes: the finger, then each output in the order it came on.
        val seen = live.run.bars.filter { it.end > from }
        val targets = seen.map { it.target }.distinct()
        val laneH = ((floor - top) / (targets.size + 1)).coerceIn(12.dp.toPx(), 22.dp.toPx())
        val fits = ((floor - top) / laneH).toInt() - 1
        fun lane(i: Int, name: String, color: Color, bars: List<TryBar>) {
            val y = top + laneH * i
            say(name, Offset(2.dp.toPx(), y + laneH / 2 - 7.dp.toPx()), color, 10f, gutter - 8.dp.toPx(), FontWeight.Medium)
            drawLine(colors.outlineVariant.copy(alpha = 0.35f), Offset(gutter, y + laneH / 2), Offset(right, y + laneH / 2), line)
            for (b in bars) {
                val a = x(maxOf(b.start, from))
                val z = x(minOf(b.end, now)).coerceAtLeast(a + 2.dp.toPx())
                val h = laneH * 0.52f
                val on = b.end == Long.MAX_VALUE
                val at = Offset(a, y + (laneH - h) / 2)
                drawRect(color.copy(alpha = if (on) 0.42f else 0.24f), at, Size(z - a, h))
                if (b.start >= from) drawLine(color, at, at + Offset(0f, h), 1.5.dp.toPx())
                if (!on) drawLine(color.copy(alpha = 0.6f), at + Offset(z - a, 0f), at + Offset(z - a, h), line)
                // How long it lasted, where there is room for it.
                val ms = ((minOf(b.end, now) - b.start) / 1_000_000).toString() + " ms"
                val t = texts.line(ms, 8.5f, FontWeight.Normal, Float.MAX_VALUE)
                if (z - a > t.size.width + 8.dp.toPx()) drawText(t, color, Offset(z - t.size.width - 4.dp.toPx(), y + (laneH - t.size.height) / 2))
            }
        }
        val fingers = live.run.fingers.filter { it.end > from }
        lane(0, "Finger", colors.onSurfaceVariant, fingers)
        targets.take(fits).forEachIndexed { i, t -> lane(i + 1, t?.let(::tryName).orEmpty(), colors.primary, seen.filter { it.target == t }) }

        // The Tap time on the finger's lane: let go before it and it is a tap, stay and it is a long press.
        if (tapMs > 0) for (f in fingers) {
            val at = f.start + tapMs * 1_000_000L
            if (at in from..now && f.end >= at) {
                val tx = x(at)
                drawLine(colors.onSurface, Offset(tx, top + laneH * 0.14f), Offset(tx, top + laneH * 0.86f), 1.5.dp.toPx())
            }
        }
        marks(live.run.marks.filter { it.at > from }, ::x, texts, colors.tertiary, floor)
    }
}

/** Where each trigger fired: a dashed line down the lanes, its name on top; a name with no room left is dropped. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.marks(
    marks: List<TryMark>, x: (Long) -> Float, texts: TextMeasurer, color: Color, floor: Float,
) {
    val dash = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 3.dp.toPx()))
    var free = Float.MAX_VALUE
    // The newest first: its name matters most.
    for (m in marks.asReversed()) {
        val at = x(m.at)
        drawLine(color.copy(alpha = 0.8f), Offset(at, 14.dp.toPx()), Offset(at, floor), 1.dp.toPx(), pathEffect = dash)
        val t = texts.line(m.label, 9.5f, FontWeight.Medium, Float.MAX_VALUE)
        val left = (at - 2.dp.toPx()).coerceIn(0f, (size.width - t.size.width).coerceAtLeast(0f))
        if (left + t.size.width > free) continue
        drawText(t, color, Offset(left, 0f))
        free = left - 6.dp.toPx()
    }
}

/** [s] on one line, cut with "…" at [width] px. */
private fun TextMeasurer.line(s: String, sp: Float, weight: FontWeight, width: Float) = measure(
    s, TextStyle(fontSize = sp.sp, fontWeight = weight), overflow = TextOverflow.Ellipsis, maxLines = 1,
    constraints = if (width == Float.MAX_VALUE) Constraints() else Constraints(maxWidth = width.toInt().coerceAtLeast(1)),
)

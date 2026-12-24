package com.oleroma.gyrophone.ui

import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oleroma.gyrophone.core.model.BindableInput
import com.oleroma.gyrophone.core.model.ChipEdit
import com.oleroma.gyrophone.core.model.Describe
import com.oleroma.gyrophone.core.model.Direction
import com.oleroma.gyrophone.core.model.OutputTarget
import com.oleroma.gyrophone.core.model.StepKind
import com.oleroma.gyrophone.core.model.StickCurve
import com.oleroma.gyrophone.core.model.StickSpeed
import com.oleroma.gyrophone.core.model.TextTyping
import com.oleroma.gyrophone.runtime.GamepadRuntime
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * The settings of the outputs that do more than one thing (camera turns, typed text, sequences) and
 * of sticks that move the mouse. They show in the chip's own settings, and in a dialog of their own
 * when one that does nothing yet is added ([ActionDraftDialog]).
 */

/** Whether [target] on [input] has settings of its own here ([ActionOptions]). */
internal fun hasActionOptions(target: OutputTarget, input: BindableInput): Boolean = when (target) {
    is OutputTarget.Turn, is OutputTarget.TypeText, is OutputTarget.Sequence -> true
    is OutputTarget.MouseAxis -> input.mouseSpeed
    else -> false
}

/** [target] as it is kept: without a sequence's steps that have no output yet. */
internal fun settledAction(target: OutputTarget): OutputTarget = when (target) {
    is OutputTarget.Sequence -> target.copy(steps = target.steps.filter { it.kind == StepKind.WAIT || it.target != null }, name = target.name.trim())
    else -> target
}

/**
 * [target]'s own settings; [onChange] gets it as edited. [countsPer360]: the workspace's game
 * ([com.oleroma.gyrophone.core.model.GyroSettings.gameCountsPer360], 0 = not set). Without a
 * [runtime] a sequence offers no recording.
 */
@Composable
internal fun ActionOptions(target: OutputTarget, countsPer360: Float, runtime: GamepadRuntime?, onChange: (OutputTarget) -> Unit) {
    when (target) {
        is OutputTarget.Turn -> TurnOptions(target, countsPer360 > 0f, onChange)
        is OutputTarget.TypeText -> TextOptions(target, onChange)
        is OutputTarget.Sequence -> SequenceEditor(target, runtime, onChange)
        is OutputTarget.MouseAxis -> StickMouseOptions(target, countsPer360, onChange)
        else -> Unit
    }
}

/** Sets up [start], an output that does nothing yet ([ChipEdit.needsSetup]), before it is mapped: [onOk] gets it. */
@Composable
internal fun ActionDraftDialog(
    start: OutputTarget,
    countsPer360: Float,
    runtime: GamepadRuntime,
    onOk: (OutputTarget) -> Unit,
    onCancel: () -> Unit,
) {
    var t by remember { mutableStateOf(start) }
    val done = settledAction(t)
    AlertDialog(
        onDismissRequest = onCancel,
        // A stray tap beside it must not lose a typed text or a list of steps; Back and Cancel still leave.
        properties = DialogProperties(dismissOnClickOutside = t == start),
        title = { Text(if (start is OutputTarget.TypeText) "Type text" else Describe.shortTarget(start)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionOptions(t, countsPer360, runtime) { t = it }
            }
        },
        confirmButton = { TextButton(onClick = { onOk(done) }, enabled = !ChipEdit.needsSetup(done)) { Text("Add") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

// ---- The drawn parts they share ----

private val CUT = 7.dp

/** A readout's frame: a hairline with one cut corner, brackets at the others and a dim fill. */
internal fun Modifier.hudFrame(line: Color, fill: Color = Color.Transparent): Modifier = drawBehind {
    val cut = CUT.toPx()
    val w = size.width
    val h = size.height
    val shape = Path().apply {
        moveTo(0f, 0f); lineTo(w - cut, 0f); lineTo(w, cut); lineTo(w, h); lineTo(0f, h); close()
    }
    drawPath(shape, fill)
    drawPath(shape, line.copy(alpha = line.alpha * 0.35f), style = Stroke(1.dp.toPx()))
    val b = 1.5.dp.toPx()
    fun corner(x: Float, y: Float, dx: Float, dy: Float) {
        drawLine(line, Offset(x, y), Offset(x + dx * cut, y), b)
        drawLine(line, Offset(x, y), Offset(x, y + dy * cut), b)
    }
    corner(0f, 0f, 1f, 1f); corner(0f, h, 1f, -1f); corner(w, h, -1f, -1f)
    drawLine(line, Offset(w - cut, 0f), Offset(w, cut), b)
}

/** A small spaced caption. */
@Composable
internal fun HudTag(text: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) = Text(
    text.uppercase(), modifier, color = color, fontSize = 10.sp, lineHeight = 12.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.Medium, maxLines = 1,
)

@Composable
internal fun ActionHint(text: String, error: Boolean = false) = Text(
    text, style = MaterialTheme.typography.bodySmall,
    color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
)

/** Something that keeps the output from working, framed so it isn't missed. */
@Composable
private fun ActionWarning(text: String) {
    val c = MaterialTheme.colorScheme.error
    Box(Modifier.fillMaxWidth().hudFrame(c, c.copy(alpha = 0.08f)).padding(horizontal = 12.dp, vertical = 8.dp)) {
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** A square instrument beside its settings. */
@Composable
private fun Dial(side: Dp = 104.dp, draw: DrawScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Canvas(Modifier.size(side).hudFrame(colors.primary, colors.primary.copy(alpha = 0.04f)).padding(12.dp)) { draw() }
}

// ---- Camera turn ----

private val TURN_QUICK = listOf(45f, 90f, 135f, 180f)
private const val DEGREES_STEP = 5f
private const val OVER_STEP_MS = 10f

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TurnOptions(t: OutputTarget.Turn, gameKnown: Boolean, onChange: (OutputTarget) -> Unit) {
    if (!gameKnown) ActionWarning(
        "This workspace has no game set, so the turn does nothing yet: GP must know how far the mouse turns the camera. " +
            "Set it in this workspace's settings: Gyro, Game, Set game.",
    )
    val colors = MaterialTheme.colorScheme
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Dial { turnDial(t, colors.primary, colors.onSurfaceVariant) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            HudTag("Way")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (d in listOf(Direction.LEFT, Direction.RIGHT, Direction.UP, Direction.DOWN)) {
                    FilterChip(selected = t.way == d, onClick = { onChange(t.copy(way = d)) }, label = { Text(d.label) })
                }
            }
            HudTag("Degrees")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (q in TURN_QUICK) FilterChip(selected = t.degrees == q, onClick = { onChange(t.copy(degrees = q)) }, label = { Text("%.0f°".format(q)) })
            }
        }
    }
    OverrideRow("Turn ${degreesText(t.degrees)}", overridden = false, onReset = null, hint = "Tap the slider to type an exact number, like 22.5.") {
        Slider(
            value = t.degrees,
            // Only a drag snaps: a typed value is kept as typed.
            onValueChange = { onChange(t.copy(degrees = it)) },
            valueRange = 0f..OutputTarget.Turn.MAX_DEGREES,
            steps = (OutputTarget.Turn.MAX_DEGREES / DEGREES_STEP).toInt() - 1,
            typedTitle = "Degrees",
        )
    }
    OverrideRow(
        if (t.overMs == 0) "At once" else "Over ${t.overMs} ms", overridden = false, onReset = null,
        hint = if (t.overMs == 0) "The whole turn goes in one mouse move. If a game limits how fast it turns and stops short, give it some time."
        else "It turns evenly over this time. Your gyro and sticks still aim meanwhile, on top of it.",
    ) {
        Slider(
            value = t.overMs.toFloat(),
            onValueChange = { onChange(t.copy(overMs = ((it / OVER_STEP_MS).roundToInt() * OVER_STEP_MS).toInt())) },
            valueRange = 0f..OutputTarget.Turn.MAX_OVER_MS.toFloat(),
            typedTitle = "Time in ms",
        )
    }
}

private fun degreesText(d: Float) = (if (d % 1f == 0f) "%.0f°" else "%.1f°").format(d)

private const val DIAL_TICKS = 24

/** The turn seen from above (from the side for Up and Down): a sweep from straight ahead to where it ends. */
private fun DrawScope.turnDial(t: OutputTarget.Turn, accent: Color, dim: Color) {
    val r = size.minDimension / 2f
    val c = center
    fun at(deg: Float, radius: Float) = Offset(c.x + radius * cos(Math.toRadians(deg.toDouble())).toFloat(), c.y + radius * sin(Math.toRadians(deg.toDouble())).toFloat())
    val ahead = if (t.way.x) -90f else 0f
    for (i in 0 until DIAL_TICKS) {
        val a = ahead + i * 360f / DIAL_TICKS
        val long = i % (DIAL_TICKS / 4) == 0
        drawLine(dim.copy(alpha = if (long) 0.8f else 0.35f), at(a, r), at(a, r - (if (long) 6.dp else 3.dp).toPx()), 1.dp.toPx())
    }
    val sweep = if (t.way == Direction.LEFT || t.way == Direction.UP) -t.degrees else t.degrees
    val ring = r - 11.dp.toPx()
    val box = Offset(c.x - ring, c.y - ring)
    val side = Size(2 * ring, 2 * ring)
    drawArc(accent.copy(alpha = 0.14f), ahead, sweep, useCenter = true, topLeft = box, size = side)
    drawArc(accent, ahead, sweep, useCenter = false, topLeft = box, size = side, style = Stroke(1.5.dp.toPx()))
    drawLine(dim, c, at(ahead, ring), 1.dp.toPx())
    drawLine(accent, c, at(ahead + sweep, r - 4.dp.toPx()), 1.5.dp.toPx(), StrokeCap.Square)
    drawCircle(accent, 2.dp.toPx(), c)
}

// ---- Stick to mouse ----

private const val DEG_STEP = 5f
private const val COUNTS_STEP = 50f
private const val NOTCHES_STEP = 1f
private const val CURVE_POINTS = 24

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StickMouseOptions(t: OutputTarget.MouseAxis, countsPer360: Float, onChange: (OutputTarget) -> Unit) {
    val s = t.stick ?: StickSpeed.DEFAULT
    // The defaults are kept as none, so they stay the defaults.
    fun set(n: StickSpeed) = onChange(t.copy(stick = n.takeUnless { it == StickSpeed.DEFAULT }))
    val colors = MaterialTheme.colorScheme
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Dial { curvePlot(s.curve, colors.primary, colors.onSurfaceVariant) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            HudTag("Curve")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (c in StickCurve.entries) FilterChip(selected = s.curve == c, onClick = { set(s.copy(curve = c)) }, label = { Text(c.label) })
            }
            ActionHint(
                when (s.curve) {
                    StickCurve.LINEAR -> "Twice as far, twice as fast."
                    StickCurve.SOFT -> "Finer near the centre, for small corrections."
                    StickCurve.AGGRESSIVE -> "Quick as soon as it leaves the centre."
                },
            )
        }
    }
    when {
        t.motion.scrolls -> SpeedSlider("%.0f notches a second", s.notchesPerS, StickSpeed.MAX_NOTCHES_PER_S, NOTCHES_STEP, "At full push.") { set(s.copy(notchesPerS = it)) }
        countsPer360 > 0f -> SpeedSlider("%.0f° a second", s.degPerS, StickSpeed.MAX_DEG_PER_S, DEG_STEP, "How fast the camera turns at full push.") { set(s.copy(degPerS = it)) }
        else -> SpeedSlider(
            "%.0f counts a second", s.countsPerS, StickSpeed.MAX_COUNTS_PER_S, COUNTS_STEP,
            "Mouse movement at full push. Set the workspace's game (Gyro settings) to set this in degrees a second instead.",
        ) { set(s.copy(countsPerS = it)) }
    }
    OverrideSwitch("Reverse", null, t.scale < 0f, overridden = false, onReset = null) { onChange(t.copy(scale = if (it) -1f else 1f)) }
    ActionHint("Speed and curve count for both axes of the stick, Reverse for this one. The stick's deadzone is its own setting. Gyro aim adds on top.")
}

@Composable
private fun SpeedSlider(format: String, value: Float, max: Float, step: Float, hint: String, onSet: (Float) -> Unit) =
    OverrideRow(format.format(value), overridden = false, onReset = null, hint = hint) {
        Slider(value = value, onValueChange = { onSet((it / step).roundToInt() * step) }, valueRange = 0f..max, typedTitle = "Speed")
    }

/** Speed (up) by how far the stick is pushed (across). */
private fun DrawScope.curvePlot(curve: StickCurve, accent: Color, dim: Color) {
    val hair = 1.dp.toPx()
    for (i in 1..3) {
        val f = i / 4f
        drawLine(dim.copy(alpha = 0.18f), Offset(size.width * f, 0f), Offset(size.width * f, size.height), hair)
        drawLine(dim.copy(alpha = 0.18f), Offset(0f, size.height * f), Offset(size.width, size.height * f), hair)
    }
    drawLine(dim.copy(alpha = 0.7f), Offset(0f, size.height), Offset(size.width, size.height), hair)
    drawLine(dim.copy(alpha = 0.7f), Offset(0f, 0f), Offset(0f, size.height), hair)
    val line = Path()
    for (i in 0..CURVE_POINTS) {
        val x = i / CURVE_POINTS.toFloat()
        val y = size.height * (1f - curve.apply(x))
        if (i == 0) line.moveTo(0f, y) else line.lineTo(size.width * x, y)
    }
    val area = Path().apply { addPath(line); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
    drawPath(area, accent.copy(alpha = 0.12f))
    drawPath(line, accent, style = Stroke(1.5.dp.toPx()))
}

// ---- Typed text ----

@Composable
private fun TextOptions(t: OutputTarget.TypeText, onChange: (OutputTarget) -> Unit) {
    val typed = remember(t.text) { TextTyping.type(t.text) }
    OutlinedTextField(
        value = t.text,
        onValueChange = { v -> onChange(t.copy(text = v.replace("\r", "").take(TextTyping.MAX_CHARS))) },
        label = { Text("Text") },
        placeholder = { Text("gg wp") },
        supportingText = { Text("${t.text.length} of ${TextTyping.MAX_CHARS}") },
        isError = typed.missing.isNotEmpty(),
        maxLines = 4,
        modifier = Modifier.fillMaxWidth(),
    )
    if (typed.missing.isNotEmpty()) ActionWarning("No key types ${spaced(typed.missing)} so " + (if (typed.missing.length == 1) "it is" else "they are") + " left out.")
    if (typed.unsure.isNotEmpty()) ActionHint(
        "Your PC's keyboard layout isn't US: ${spaced(typed.unsure)} may come out as something else. Letters are right.",
    )
    OverrideSwitch("Enter at the end", "Presses Enter once it is typed, which sends a chat message.", t.enter, overridden = false, onReset = null) {
        onChange(t.copy(enter = it))
    }
    ActionHint("One press types it once, as fast as games can read. It goes to whatever has the keyboard on the PC, so open the chat first. Never type a password here: it is saved with the workspace.")
}

private fun spaced(chars: String) = chars.toList().joinToString(" ")

/** A tappable cell of a sequence's editor: an outlined cut-corner box around [text]. */
@Composable
internal fun HudCell(text: String, modifier: Modifier = Modifier, on: Boolean = false, error: Boolean = false, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val c = if (error) colors.error else if (on) colors.primary else colors.onSurfaceVariant
    Box(
        modifier
            .heightIn(min = 40.dp)
            .background(if (on) colors.primary.copy(alpha = 0.12f) else Color.Transparent)
            .drawBehind {
                drawRect(c.copy(alpha = if (on || error) 0.9f else 0.35f), style = Stroke(1.dp.toPx()))
            }
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, fontSize = 12.sp, lineHeight = 15.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            color = if (error) colors.error else if (on) colors.primary else colors.onSurface)
    }
}

package com.oleroma.gyrophone.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import com.oleroma.gyrophone.core.model.ActionDrawing
import com.oleroma.gyrophone.core.model.MouseButton
import com.oleroma.gyrophone.core.model.OutputTarget
import com.oleroma.gyrophone.core.model.PhysicalControl
import com.oleroma.gyrophone.core.model.PhysicalKind
import com.oleroma.gyrophone.core.model.PhysicalLayouts

/** A controller's control as its drawing has it. */
internal fun elementOf(c: PhysicalControl): Element = Element(c.id, c.label, c.kind == PhysicalKind.STICK, c.inputs, markOf(c), partOf(c))

private fun markOf(c: PhysicalControl): Mark = when {
    c.kind == PhysicalKind.DPAD -> Mark.ARROW
    c.id == "select" -> Mark.VIEW
    c.id == "start" -> Mark.MENU
    c.id == "home" -> Mark.HOME
    else -> Mark.NAME
}

private fun partOf(c: PhysicalControl): Part = when (c.id) {
    "up" -> Part.DPAD_UP
    "down" -> Part.DPAD_DOWN
    "left" -> Part.DPAD_LEFT
    "right" -> Part.DPAD_RIGHT
    "lt" -> Part.TRIGGER_LEFT
    "rt" -> Part.TRIGGER_RIGHT
    "lb" -> Part.SHOULDER_LEFT
    "rb" -> Part.SHOULDER_RIGHT
    "p3", "p4" -> Part.PADDLE_LEFT
    "p1", "p2" -> Part.PADDLE_RIGHT
    "ls", "rs" -> Part.STICK
    else -> Part.ROUND
}

/** Where a control's action stands beside the landscape drawing: out in the margin or in over the phone. */
private enum class Side(val dir: Int) { LEFT(-1), RIGHT(1) }

/** The side each control has free, so its line crosses no other control. */
private val SIDES: Map<String, Side> =
    listOf("lt", "lb", "ls", "up", "left", "down", "p3", "start", "x", "p2").associateWith { Side.LEFT } +
        listOf("select", "right", "p4", "rt", "rb", "y", "b", "a", "rs", "p1").associateWith { Side.RIGHT }

/**
 * The controller drawn as the companion's overlay draws it: the phone with a handle on each side,
 * the triggers and bumpers above the handles, the back buttons and Home below
 * ([PhysicalLayouts.controllerHandles]), as large as fits. In landscape a line leads from each
 * remapped control to what it does; on a narrow (portrait) screen there is no phone, the handles are
 * larger and it stands in them. [has]: whether a control can be picked. [status] stands in the phone,
 * or above the handles.
 */
@Composable
internal fun HandlesView(board: ControlBoard, has: (PhysicalControl) -> Boolean, status: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val phone = maxWidth > maxHeight
        val d = if (phone) PhysicalLayouts.controllerHandles else PhysicalLayouts.controllerHandlesNarrow
        val top = if (phone) 0.dp else STATUS_H
        val w = min(maxWidth, (maxHeight - top) * d.aspect)
        val h = w / d.aspect
        if (!phone) Box(Modifier.align(Alignment.TopCenter).height(STATUS_H), Alignment.Center) { status() }
        board.besides = if (phone) SIDES.keys else emptySet()
        Box(Modifier.align(Alignment.Center).padding(top = top).size(w, h)) {
            Canvas(Modifier.fillMaxSize()) { drawHandles(phone) }
            for (c in d.controls) {
                DeviceControl(
                    board, elementOf(c), enabled = has(c),
                    modifier = Modifier.offset(w * (c.x - c.w / 2f), h * (c.y - c.h / 2f)).size(w * c.w, h * c.h),
                )
            }
            if (phone) {
                val unit = h / PhysicalLayouts.HANDLES_H
                Box(Modifier.align(Alignment.TopCenter).offset(y = unit * PhysicalLayouts.HANDLES_TOP).size(w - unit * 2 * PhysicalLayouts.HANDLE_W - CALLOUT_IN * 2, unit), Alignment.Center) { status() }
            }
        }
        if (phone) Callouts(board, d.controls, w, h, unitX = (maxWidth - w) / 2, unitY = (maxHeight - h) / 2)
    }
}

/** The handles, and between them the phone: shells in thin lines, with their seams and the sticks' and buttons' wells. */
private fun DrawScope.drawHandles(phone: Boolean) {
    val u = size.height / PhysicalLayouts.HANDLES_H
    val top = PhysicalLayouts.HANDLES_TOP * u
    val hw = PhysicalLayouts.HANDLE_W * u
    val hair = Stroke(1.dp.toPx())
    val line = GpColor.edge.copy(alpha = 0.7f)
    val faint = GpColor.edge.copy(alpha = 0.32f)
    for (left in listOf(true, false)) {
        val x0 = if (left) 0f else size.width - hw
        // Big round corners outside, small ones against the phone.
        val outer = CornerRadius(0.15f * u)
        val inner = CornerRadius(0.02f * u)
        fun shell(inset: Float) = Path().apply {
            val r = Rect(x0 + inset, top + inset, x0 + hw - inset, top + u - inset)
            addRoundRect(if (left) RoundRect(r, outer, inner, inner, outer) else RoundRect(r, inner, outer, outer, inner))
        }
        drawPath(shell(0f), GpColor.surface1.copy(alpha = 0.7f))
        drawPath(shell(0f), line, style = hair)
        drawPath(shell(0.025f * u), faint, style = hair)
        val mid = x0 + hw / 2
        val stickY = top + (if (left) 0.38f else 0.76f) * u
        val keysY = top + (if (left) 0.76f else 0.38f) * u
        drawCircle(faint, 0.157f * u, Offset(mid, stickY), style = hair)
        drawCircle(faint, 0.205f * u, Offset(mid, keysY), style = hair)
        // The grip's ribs down the outside.
        for (i in 0 until 7) {
            val y = top + (0.32f + i * 0.06f) * u
            val x = if (left) x0 + 0.035f * u else x0 + hw - 0.035f * u
            drawLine(faint, Offset(x, y), Offset(x + (if (left) 1 else -1) * 0.018f * u, y), hair.width)
        }
    }
    if (!phone) return
    val body = Rect(hw, top, size.width - hw, top + u)
    drawRoundRect(line, body.topLeft, body.size, CornerRadius(0.11f * u), style = hair)
    val inset = 0.04f * u
    drawRoundRect(GpColor.bg, body.topLeft + Offset(inset, inset), Size(body.width - 2 * inset, body.height - 2 * inset), CornerRadius(0.08f * u))
    drawRoundRect(faint, body.topLeft + Offset(inset, inset), Size(body.width - 2 * inset, body.height - 2 * inset), CornerRadius(0.08f * u), style = hair)
}

/** What each remapped control does, beside the drawing ([w] x [h] at [unitX], [unitY]): its action at the end of a line from it. */
@Composable
private fun BoxScope.Callouts(board: ControlBoard, controls: List<PhysicalControl>, w: Dp, h: Dp, unitX: Dp, unitY: Dp) {
    val measure = rememberTextMeasurer(CALLOUT_CACHE)
    // Not a parent of the controls and without input of its own: touches go to what is under it.
    Canvas(Modifier.matchParentSize()) {
        val at = Offset(unitX.toPx(), unitY.toPx())
        val u = h.toPx() / PhysicalLayouts.HANDLES_H
        val handle = PhysicalLayouts.HANDLE_W * u
        val gap = 5.dp.toPx()
        for (c in controls) {
            val side = SIDES[c.id] ?: continue
            val says = board.says(board.elements[c.id] ?: continue)
            val main = says.main ?: continue
            val edgeX = at.x + (c.x + side.dir * c.w / 2) * w.toPx() + side.dir * 2.dp.toPx()
            val y = at.y + c.y * h.toPx()
            val leftHandle = c.x < 0.5f
            val out = leftHandle == (side == Side.LEFT)
            // The lines of one column end under each other, clear of the handle.
            val end = when {
                out -> if (leftHandle) at.x - CALLOUT_LINE.toPx() else at.x + w.toPx() + CALLOUT_LINE.toPx()
                else -> if (leftHandle) at.x + handle + CALLOUT_LINE.toPx() else at.x + w.toPx() - handle - CALLOUT_LINE.toPx()
            }
            val room = if (out) (if (leftHandle) end else size.width - end) - gap * 2 else CALLOUT_IN.toPx() - gap
            if (room <= 0f) continue
            val more = if (says.more > 0) "  +${says.more}" else ""
            val text = measure.measure(main + more, CALLOUT_TEXT, TextOverflow.Ellipsis, maxLines = 1, constraints = Constraints(maxWidth = room.toInt()))
            val color = if (board.live.level(c.id) > 0f) GpColor.text else GpColor.accentText
            drawLine(GpColor.accent.copy(alpha = 0.55f), Offset(edgeX, y), Offset(end, y), 1.dp.toPx())
            drawCircle(GpColor.accent, 1.5.dp.toPx(), Offset(end, y))
            drawText(text, color, Offset(if (side == Side.LEFT) end - gap - text.size.width else end + gap, y - text.size.height / 2))
        }
    }
}

private val STATUS_H = 52.dp
/** How far a line runs past the handle, and the room for the actions written over the phone. */
private val CALLOUT_LINE = 12.dp
private val CALLOUT_IN = 92.dp
private val CALLOUT_TEXT = GpText.tag.copy(letterSpacing = 0.sp, fontSize = 12.sp, lineHeight = 14.sp)
private const val CALLOUT_CACHE = 32

/**
 * A full keyboard, all of it in sight: the width split in key units; in portrait the arrows and
 * the number pad go under the main block.
 */
@Composable
internal fun KeyboardView(board: ControlBoard) {
    board.besides = emptySet()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val narrow = maxWidth < maxHeight
        val rows = PhysicalLayouts.keyboardRows
        val blocks = if (narrow) listOf(rows.map { split(it, 0f, MAIN_UNITS) }, rows.map { split(it, MAIN_UNITS, PhysicalLayouts.KEYBOARD_UNITS) }) else listOf(rows)
        val units = if (narrow) MAIN_UNITS else PhysicalLayouts.KEYBOARD_UNITS
        val unit = (maxWidth - KEYS_EDGE * 2) / units
        val keyH = min(unit * (if (narrow) 1.6f else 1.3f), (maxHeight - KEYS_EDGE * 2 * blocks.size - 40.dp) / (rows.size * blocks.size))
        Column(Modifier.align(Alignment.Center), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
            for (block in blocks) Column(Modifier.gpPanel(bracket = GpColor.accent).padding(KEYS_EDGE)) {
                for (row in block) Row {
                    for (k in row) {
                        val code = k.code
                        val size = Modifier.size(unit * k.width, keyH)
                        if (code == null) Spacer(size)
                        else DeviceControl(board, keyElement(code, k.label), enabled = true, modifier = size.padding(1.5.dp))
                    }
                }
            }
            AttachHint("keyboard")
        }
    }
}

/** How a keyboard or mouse gets here: GP isn't told which are attached, so this always stands beside its drawing. */
@Composable
private fun AttachHint(device: String, modifier: Modifier = Modifier) = Text(
    "Plug a $device into the phone, or pair it over Bluetooth.",
    modifier,
    style = MaterialTheme.typography.labelSmall,
    color = GpColor.textDim,
    textAlign = TextAlign.Center,
)

internal fun keyElement(code: Int, label: String) = Element("key$code", label, false, PhysicalLayouts.buttonInputs(listOf(code)))

/** The cells of [row] that start in units [from] until [to]. */
private fun split(row: List<PhysicalLayouts.KeyCell>, from: Float, to: Float): List<PhysicalLayouts.KeyCell> {
    var x = 0f
    return row.filter { k -> (x >= from && x < to).also { x += k.width } }
}

/** The letters' block of the keyboard, in key units. */
private const val MAIN_UNITS = 15f
private val KEYS_EDGE = 6.dp

/** A mouse control's place in [MouseDrawing]'s units. */
private fun mousePlace(id: String): Rect? {
    fun spot(b: MouseButton) = ActionDrawing.mouse.spots.first { (it.target as? OutputTarget.Mouse)?.button == b }.let { Rect(it.x, it.y, it.x + it.w, it.y + it.h) }
    val x = ActionDrawing.MOUSE_MIDDLE
    return when (id) {
        "left" -> spot(MouseButton.LEFT)
        "right" -> spot(MouseButton.RIGHT)
        "forward" -> spot(MouseButton.FORWARD)
        "back" -> spot(MouseButton.BACK)
        "wheel" -> Rect(x - 19f, 14f, x + 19f, 142f)
        "move" -> Rect(x - 31f, 148f, x + 31f, 210f)
        else -> null
    }
}

private fun mousePart(id: String): Part = when (id) {
    "left" -> Part.MOUSE_LEFT
    "right" -> Part.MOUSE_RIGHT
    "forward" -> Part.MOUSE_FORWARD
    "back" -> Part.MOUSE_BACK
    "wheel" -> Part.MOUSE_WHEEL
    else -> Part.MOUSE_MOVE
}

/** A mouse from above ([MouseDrawing]): its buttons, wheel, side buttons and movement. */
@Composable
internal fun MouseView(board: ControlBoard) {
    board.besides = emptySet()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val u = min(maxHeight / ActionDrawing.PAD_HEIGHT, maxWidth / MOUSE_W)
        if (maxWidth > maxHeight) AttachHint("mouse", Modifier.align(Alignment.CenterEnd).width((maxWidth - u * MOUSE_W) / 2 - 24.dp))
        else AttachHint("mouse", Modifier.align(Alignment.TopCenter))
        Box(Modifier.align(Alignment.Center).size(u * MOUSE_W, u * ActionDrawing.PAD_HEIGHT)) {
            Canvas(Modifier.fillMaxSize()) {
                // Without the picture picker's line to its motions, right of the body.
                clipRect(right = size.width) { with(MouseDrawing) { drawMouse(size.height / ActionDrawing.PAD_HEIGHT, GpColor.edge, GpColor.accent) } }
            }
            for (c in PhysicalLayouts.mouseControls) {
                val r = mousePlace(c.id) ?: continue
                DeviceControl(
                    board, Element(c.id, c.label, false, c.inputs, part = mousePart(c.id)), enabled = true,
                    modifier = Modifier.offset(u * r.left, u * r.top).size(u * r.width, u * r.height),
                )
            }
        }
    }
}

/** The mouse's box: as far left of its body's middle as right of it. */
private const val MOUSE_W = ActionDrawing.MOUSE_MIDDLE + 84f

/**
 * The phone in landscape with its volume rocker on the top edge. The rocker acts while the pad is
 * open; a key mapped to nothing turns the PC's volume.
 */
@Composable
internal fun PhoneView(board: ControlBoard) {
    board.besides = emptySet()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val h = min(min(maxHeight, maxWidth / PhysicalLayouts.PHONE_ASPECT), PHONE_MAX_H)
        val w = h * PhysicalLayouts.PHONE_ASPECT
        Box(Modifier.align(Alignment.Center).size(w, h)) {
            Canvas(Modifier.fillMaxSize()) {
                val hair = Stroke(1.dp.toPx())
                val faint = GpColor.edge.copy(alpha = 0.35f)
                val top = size.height * PhysicalLayouts.PHONE_TOP
                val body = Rect(size.width * 0.02f, top, size.width * 0.98f, size.height * 0.98f)
                fun ring(inset: Float) = Triple(body.topLeft + Offset(inset, inset), Size(body.width - 2 * inset, body.height - 2 * inset), CornerRadius(size.height * 0.12f - inset))
                val inset = size.height * 0.035f
                val (at, s, r) = ring(0f)
                drawRoundRect(GpColor.surface1, at, s, r)
                drawRoundRect(GpColor.edge, at, s, r, style = hair)
                val (sAt, sSize, sR) = ring(inset)
                drawRoundRect(GpColor.bg, sAt, sSize, sR)
                drawRoundRect(faint, sAt, sSize, sR, style = hair)
                // The camera, as on the phone held with its top to the left.
                drawCircle(GpColor.edge, size.height * 0.022f, Offset(body.left + inset * 2.6f, body.center.y), style = hair)
            }
            for (c in PhysicalLayouts.phoneControls) {
                DeviceControl(
                    board, Element(c.id, c.label, false, c.inputs, part = if (c.id == "volup") Part.ROCKER_LEFT else Part.ROCKER_RIGHT), enabled = true,
                    modifier = Modifier.offset(w * (c.x - c.w / 2f), h * (c.y - c.h / 2f)).size(w * c.w, h * c.h),
                )
            }
            Text(
                "The volume keys work while the pad is open. Not remapped, they turn the PC's volume.",
                style = MaterialTheme.typography.bodySmall,
                color = GpColor.textDim,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center).padding(top = h * PhysicalLayouts.PHONE_TOP).width(w * 0.7f),
            )
        }
    }
}

private val PHONE_MAX_H = 300.dp

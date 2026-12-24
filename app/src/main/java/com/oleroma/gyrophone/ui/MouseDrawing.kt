package com.oleroma.gyrophone.ui

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.oleroma.gyrophone.core.model.ActionDrawing
import com.oleroma.gyrophone.core.model.DrawnAction
import com.oleroma.gyrophone.core.model.MouseButton
import com.oleroma.gyrophone.core.model.OutputTarget

/**
 * The mouse in the picture picker, seen from above: its body, and each button as a piece of it, cut
 * along the body's curve. In the drawing's units ([ActionDrawing.mouse]).
 */
internal object MouseDrawing {
    private const val CX = ActionDrawing.MOUSE_MIDDLE

    /** The body, [grow] units larger on every side and [shift] to the right. */
    private fun body(grow: Float = 0f, shift: Float = 0f): Path = half(grow, shift, 1f).let { r -> Path().also { it.op(r, half(grow, shift, -1f), PathOperation.Union) } }

    /** Its right half ([k] = 1) or left (-1), from the nose down the flank to the tail; a hair over the middle, so the two join. */
    private fun half(grow: Float, shift: Float, k: Float): Path = Path().apply {
        val x = CX + shift
        val top = 3f - grow
        val end = 249f + grow
        moveTo(x - k * JOIN, top)
        lineTo(x, top)
        cubicTo(x + k * (44f + grow), top, x + k * (74f + grow), 14f, x + k * (76f + grow), 66f)
        cubicTo(x + k * (77f + grow), 100f, x + k * (67f + grow), 116f, x + k * (69f + grow), 150f)
        cubicTo(x + k * (73f + grow), 206f, x + k * (48f + grow), end, x, end)
        lineTo(x - k * JOIN, end)
        close()
    }

    private const val JOIN = 0.5f

    private fun rect(l: Float, t: Float, r: Float, b: Float, round: Float = 0f) = Path().apply { addRoundRect(RoundRect(Rect(l, t, r, b), CornerRadius(round))) }
    private infix fun Path.and(o: Path) = Path().also { it.op(this, o, PathOperation.Intersect) }
    private infix fun Path.minus(o: Path) = Path().also { it.op(this, o, PathOperation.Difference) }

    private val shell = body()
    private val inside = body(grow = -5f)
    private val wheel = rect(CX - 19f, 14f, CX + 19f, 142f, 19f)
    private val tilt = rect(CX - 43f, 166f, CX + 43f, 204f, 19f)

    /** What [s] looks like, or null for one that is a plain box. */
    private fun shape(s: DrawnAction): Path? = when (val t = s.target) {
        is OutputTarget.Mouse -> when (t.button) {
            MouseButton.LEFT -> inside and rect(0f, 0f, CX - 23f, 141f)
            MouseButton.RIGHT -> inside and rect(CX + 23f, 0f, ActionDrawing.PAD_WIDTH, 141f)
            MouseButton.MIDDLE -> wheel and rect(0f, s.y + 1.5f, ActionDrawing.PAD_WIDTH, s.y + s.h - 1.5f)
            // Two blades along the thumb's side.
            MouseButton.FORWARD, MouseButton.BACK -> (body(shift = -44f) and rect(0f, s.y + 1.5f, CX, s.y + s.h - 1.5f)) minus body(grow = 4f)
        }
        is OutputTarget.Wheel -> wheel and rect(0f, s.y + 1.5f, ActionDrawing.PAD_WIDTH, s.y + s.h - 1.5f)
        is OutputTarget.SideWheel -> tilt and rect(s.x + 1.5f, 0f, s.x + s.w - 1.5f, ActionDrawing.PAD_HEIGHT)
        else -> null
    }

    private val shapes: Map<DrawnAction, Path?> = ActionDrawing.mouse.spots.associateWith(::shape)

    /** [s]'s own outline, its box [w] px wide and [h] high; null = a plain box. */
    fun outline(s: DrawnAction, w: Float, h: Float): Path? {
        val p = shapes[s] ?: return null
        return Path().apply {
            addPath(p)
            transform(Matrix().apply { scale(w / s.w, h / s.h); translate(-s.x, -s.y) })
        }
    }

    /** The body behind the buttons: a dark shell with a lit rim, its seams, and the frame round what follows a motion. */
    fun DrawScope.drawMouse(u: Float, line: Color, accent: Color) {
        val m = Matrix().apply { scale(u, u) }
        fun scaled(p: Path) = Path().apply { addPath(p); transform(m) }
        val hair = 1.dp.toPx()
        val outer = scaled(shell)
        drawPath(outer, Brush.verticalGradient(listOf(line.copy(alpha = 0.16f), line.copy(alpha = 0.03f)), endY = ActionDrawing.PAD_HEIGHT * u))
        drawPath(outer, line, style = Stroke(hair))
        // The tail's light, and the seams that run into it.
        val glow = Path().apply {
            moveTo((CX - 46f) * u, 212f * u)
            cubicTo((CX - 34f) * u, 236f * u, (CX + 34f) * u, 236f * u, (CX + 46f) * u, 212f * u)
        }
        for ((w, a) in listOf(6f to 0.10f, 3f to 0.22f, 1.2f to 0.9f)) drawPath(glow, accent.copy(alpha = a), style = Stroke(w.dp.toPx()))
        for (k in intArrayOf(-1, 1)) {
            val seam = Path().apply {
                moveTo((CX + k * 64f) * u, 146f * u)
                cubicTo((CX + k * 52f) * u, 158f * u, (CX + k * 56f) * u, 190f * u, (CX + k * 46f) * u, 212f * u)
            }
            drawPath(seam, line.copy(alpha = 0.7f), style = Stroke(hair))
        }
        // Between what is pressed and what follows a motion.
        val x = (CX + 76f + ActionDrawing.MOUSE_MOTION_X) / 2 * u
        drawLine(line.copy(alpha = 0.6f), Offset(x, 14f * u), Offset(x, 238f * u), hair, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 4.dp.toPx())))
    }
}

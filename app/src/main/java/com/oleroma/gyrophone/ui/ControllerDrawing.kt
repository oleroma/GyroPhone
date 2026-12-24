package com.oleroma.gyrophone.ui

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.oleroma.gyrophone.core.model.ActionDrawing
import com.oleroma.gyrophone.core.model.DrawnAction
import com.oleroma.gyrophone.core.model.GamepadAxis
import com.oleroma.gyrophone.core.model.GamepadButton
import com.oleroma.gyrophone.core.model.OutputTarget
import kotlin.math.atan2

/**
 * The controller in the picture picker, seen from the front: its shell, and each button in its real shape
 * (round face buttons, a joined D-pad, triggers, a stick as a cap with a ring of four pushes). In the
 * drawing's units ([ActionDrawing.controller]).
 */
internal object ControllerDrawing {
    private const val W = ActionDrawing.PAD_WIDTH
    private const val H = ActionDrawing.PAD_HEIGHT
    private const val STICK = 57f

    /** [s]'s own outline in its box, [w] px wide and [h] high. */
    fun outline(s: DrawnAction, w: Float, h: Float): Path? {
        val p = shape(s) ?: return null
        p.transform(Matrix().apply { scale(w / s.w, h / s.h); translate(-s.x, -s.y) })
        return p
    }

    private fun shape(s: DrawnAction): Path? {
        val cx = s.x + s.w / 2
        val cy = s.y + s.h / 2
        return when (val t = s.target) {
            is OutputTarget.PadAxis -> when (t.axis) {
                GamepadAxis.LT, GamepadAxis.RT -> trigger(s, left = t.axis == GamepadAxis.LT)
                GamepadAxis.LX, GamepadAxis.LY -> push(ActionDrawing.LEFT_STICK, cx, cy)
                GamepadAxis.RX, GamepadAxis.RY -> push(ActionDrawing.RIGHT_STICK, cx, cy)
            }
            is OutputTarget.Pad -> when (t.button) {
                GamepadButton.LB, GamepadButton.RB -> bumper(s, left = t.button == GamepadButton.LB)
                GamepadButton.DPAD_UP, GamepadButton.DPAD_DOWN, GamepadButton.DPAD_LEFT, GamepadButton.DPAD_RIGHT -> dpad(cx, cy)
                GamepadButton.BACK, GamepadButton.START, GamepadButton.SHARE -> circle(cx, cy, 16f)
                GamepadButton.M1, GamepadButton.M2, GamepadButton.M3, GamepadButton.M4 -> paddle(s, left = cx < W / 2)
                else -> circle(cx, cy, 20f)
            }
            else -> null
        }
    }

    private fun circle(x: Float, y: Float, r: Float) = Path().apply { addOval(Rect(Offset(x, y), r)) }

    private fun polygon(vararg p: Float) = Path().apply {
        moveTo(p[0], p[1])
        for (i in 2 until p.size step 2) lineTo(p[i], p[i + 1])
        close()
    }

    /** One way of the stick at [at]: a piece of the ring round its cap, towards ([x], [y]). */
    private fun push(at: Pair<Float, Float>, x: Float, y: Float): Path {
        val way = Math.toDegrees(atan2(y - at.second, x - at.first).toDouble()).toFloat()
        val c = Offset(at.first, at.second)
        return Path().apply {
            arcTo(Rect(c, STICK - 1f), way - 41f, 82f, true)
            arcTo(Rect(c, 25f), way + 37f, -74f, false)
            close()
        }
    }

    /** One arm of the D-pad's cross, its point at the middle. */
    private fun dpad(x: Float, y: Float): Path {
        val (mx, my) = ActionDrawing.DPAD
        val dx = (x - mx) / ActionDrawing.PAD_KEY
        val dy = (y - my) / ActionDrawing.PAD_KEY
        val half = 19f
        fun at(along: Float, across: Float) = Offset(mx + dx * along - dy * across, my + dy * along + dx * across)
        val pts = listOf(at(3f, 0f), at(half + 2f, half), at(56f, half), at(61f, half - 5f), at(61f, 5f - half), at(56f, -half), at(half + 2f, -half))
        return polygon(*pts.flatMap { listOf(it.x, it.y) }.toFloatArray())
    }

    /** A trigger, seen over the shoulder: high in the middle, falling away to the outside. */
    private fun trigger(s: DrawnAction, left: Boolean): Path = Path().apply {
        val outer = if (left) s.x + 1f else s.x + s.w - 1f
        val inner = if (left) s.x + s.w - 1f else s.x + 1f
        val k = if (left) 1f else -1f
        moveTo(inner, 2f)
        lineTo(outer + k * 30f, 2f)
        cubicTo(outer + k * 12f, 4f, outer + k * 2f, 18f, outer, 40f)
        lineTo(inner, 40f)
        close()
    }

    private fun bumper(s: DrawnAction, left: Boolean): Path {
        val outer = if (left) s.x + 1f else s.x + s.w - 1f
        val inner = if (left) s.x + s.w - 1f else s.x + 1f
        val k = if (left) 1f else -1f
        return polygon(outer, 10f, inner - k * 14f, 10f, inner, 24f, inner, 40f, outer, 40f)
    }

    /** A back button: a blade leaning along its grip. */
    private fun paddle(s: DrawnAction, left: Boolean): Path {
        val k = if (left) 5f else -5f
        return Path().apply {
            addRoundRect(RoundRect(Rect(Offset(s.x + 6f, s.y + 2f), Size(s.w - 12f, s.h - 4f)), CornerRadius(9f)))
            // Leans outward at the bottom.
            val m = s.y + s.h / 2
            transform(Matrix().apply { values[Matrix.SkewX] = -k / 20f; values[Matrix.TranslateX] = k / 20f * m })
        }
    }

    /** The shell behind the buttons: its grips run off the bottom, its light fades with them. */
    fun DrawScope.drawController(u: Float, line: Color) {
        val m = Matrix().apply { scale(u, u) }
        val hair = 1.dp.toPx()
        val shell = Path().apply {
            moveTo(150f, 46f)
            lineTo(W - 150f, 46f)
            cubicTo(W - 120f, 42f, W - 60f, 40f, W - 30f, 56f)
            cubicTo(W - 6f, 72f, W - 1f, 130f, W - 1f, H)
            lineTo(1f, H)
            cubicTo(1f, 130f, 6f, 72f, 30f, 56f)
            cubicTo(60f, 40f, 120f, 42f, 150f, 46f)
            close()
            transform(m)
        }
        val fade = Brush.verticalGradient(0f to line, 0.6f to line.copy(alpha = line.alpha * 0.8f), 1f to line.copy(alpha = 0f), startY = 40f * u, endY = H * u)
        drawPath(shell, Brush.verticalGradient(listOf(line.copy(alpha = 0.16f), Color.Transparent), startY = 40f * u, endY = H * u))
        drawPath(shell, fade, style = Stroke(hair))
        // The middle plate's seam, from the shoulders down between the sticks.
        for (k in intArrayOf(-1, 1)) {
            val seam = Path().apply {
                moveTo(W / 2 + k * 76f, 46f)
                lineTo(W / 2 + k * 70f, 100f)
                lineTo(W / 2 + k * 22f, 146f)
                lineTo(W / 2 + k * 22f, H)
                transform(m)
            }
            drawPath(seam, fade, style = Stroke(hair), alpha = 0.6f)
        }
        for (at in listOf(ActionDrawing.LEFT_STICK, ActionDrawing.RIGHT_STICK)) drawCircle(line.copy(alpha = 0.5f), 60f * u, Offset(at.first * u, at.second * u), style = Stroke(hair))
        drawCircle(line.copy(alpha = 0.35f), 68f * u, Offset(ActionDrawing.FACE.first * u, ActionDrawing.FACE.second * u), style = Stroke(hair))
    }

    /** The symbol printed on [t] on a real controller, in [color]; nothing on one that shows its name ([hasSymbol]). */
    fun DrawScope.symbol(t: OutputTarget, color: Color) {
        val b = (t as? OutputTarget.Pad)?.button ?: return
        val u = size.minDimension / 24f
        val pen = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun line(x: Float, y: Float, x2: Float, y2: Float) = drawLine(color, center + Offset(x * u, y * u), center + Offset(x2 * u, y2 * u), pen.width, StrokeCap.Round)
        when (b) {
            // Two windows, one behind the other.
            GamepadButton.BACK -> {
                drawRect(color, center + Offset(-3f * u, -2f * u), Size(9f * u, 8f * u), style = pen)
                line(-7f, 2f, -7f, -6f); line(-7f, -6f, 2f, -6f)
            }
            GamepadButton.START -> for (i in -1..1) line(-6f, i * 5f, 6f, i * 5f)
            GamepadButton.GUIDE -> {
                drawCircle(color, 9f * u, center, style = pen)
                line(-4.5f, -4.5f, 4.5f, 4.5f); line(4.5f, -4.5f, -4.5f, 4.5f)
            }
            // An arrow out of a tray.
            GamepadButton.SHARE -> {
                line(0f, 2f, 0f, -8f); line(-4f, -4.5f, 0f, -8f); line(4f, -4.5f, 0f, -8f)
                line(-7f, 0f, -7f, 7f); line(-7f, 7f, 7f, 7f); line(7f, 7f, 7f, 0f)
            }
            else -> Unit
        }
    }

    /** [t] is drawn as a symbol, so it needs no name on it. */
    fun hasSymbol(t: OutputTarget): Boolean = (t as? OutputTarget.Pad)?.button.let { it == GamepadButton.BACK || it == GamepadButton.START || it == GamepadButton.GUIDE || it == GamepadButton.SHARE }
}

package com.oleroma.gyrophone.ui

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.oleroma.gyrophone.core.model.ActionDrawing
import com.oleroma.gyrophone.core.model.BindableInput
import com.oleroma.gyrophone.core.model.Describe
import com.oleroma.gyrophone.core.model.DevicePresets
import com.oleroma.gyrophone.core.model.Bindings
import com.oleroma.gyrophone.core.model.Mapping
import com.oleroma.gyrophone.core.model.MappingSet
import com.oleroma.gyrophone.core.model.MouseButton
import com.oleroma.gyrophone.core.model.OutputTarget
import com.oleroma.gyrophone.core.model.PhysicalDevice

/** The real shape a device drawing's control has. */
internal enum class Part {
    KEY, ROUND, STICK,
    DPAD_UP, DPAD_DOWN, DPAD_LEFT, DPAD_RIGHT,
    TRIGGER_LEFT, TRIGGER_RIGHT, SHOULDER_LEFT, SHOULDER_RIGHT, PADDLE_LEFT, PADDLE_RIGHT,
    MOUSE_LEFT, MOUSE_RIGHT, MOUSE_FORWARD, MOUSE_BACK, MOUSE_WHEEL, MOUSE_MOVE,
    ROCKER_LEFT, ROCKER_RIGHT;

    /** One of a D-pad's arms: which way it points (y down), or null. */
    val way: Offset? get() = when (this) {
        DPAD_UP -> Offset(0f, -1f)
        DPAD_DOWN -> Offset(0f, 1f)
        DPAD_LEFT -> Offset(-1f, 0f)
        DPAD_RIGHT -> Offset(1f, 0f)
        else -> null
    }
}

/** The closed line through [p] (x, y pairs), its corners round by [r] px, or half the shorter side at one if that is less. */
internal fun roundPolygon(p: FloatArray, r: Float): Path = Path().apply {
    val n = p.size / 2
    fun at(i: Int) = Offset(p[2 * (i % n)], p[2 * (i % n) + 1])
    for (i in 0 until n) {
        val c = at(i)
        val a = at(i + n - 1) - c
        val b = at(i + 1) - c
        val k = minOf(r, a.getDistance() / 2, b.getDistance() / 2)
        val from = c + a * (k / a.getDistance().coerceAtLeast(1e-3f))
        val to = c + b * (k / b.getDistance().coerceAtLeast(1e-3f))
        if (i == 0) moveTo(from.x, from.y) else lineTo(from.x, from.y)
        quadraticTo(c.x, c.y, to.x, to.y)
    }
    close()
}

/** [part]'s outline in a box of [s] px. A D-pad's arm runs on past its box to the cross's middle. */
internal fun partOutline(part: Part, s: Size): Path {
    val w = s.width
    val h = s.height
    fun polygon(vararg p: Float) = roundPolygon(FloatArray(p.size) { p[it] * if (it % 2 == 0) w else h }, minOf(w, h) * CORNER)
    fun round(left: Float, right: Float) = Path().apply {
        addRoundRect(RoundRect(Rect(Offset.Zero, s), CornerRadius(left), CornerRadius(right), CornerRadius(right), CornerRadius(left)))
    }
    fun mouse(b: MouseButton) = ActionDrawing.mouse.spots.first { (it.target as? OutputTarget.Mouse)?.button == b }.let { MouseDrawing.outline(it, w, h) } ?: round(0f, 0f)
    return when (part) {
        Part.KEY -> (minOf(w, h) * CORNER).let { round(it, it) }
        Part.ROUND, Part.STICK, Part.MOUSE_MOVE -> Path().apply { addOval(Rect(s.center(), minOf(w, h) / 2)) }
        Part.DPAD_UP, Part.DPAD_DOWN, Part.DPAD_LEFT, Part.DPAD_RIGHT -> {
            val d = part.way ?: Offset.Zero
            val half = minOf(w, h) / 2
            // Along the arm from its box's middle, and across it.
            fun at(along: Float, across: Float) = s.center() + Offset(d.x * along - d.y * across, d.y * along + d.x * across) * half
            val pts = listOf(at(-1.9f, 0f), at(-1.02f, 0.9f), at(0.72f, 0.9f), at(1f, 0.62f), at(1f, -0.62f), at(0.72f, -0.9f), at(-1.02f, -0.9f))
            roundPolygon(FloatArray(pts.size * 2) { if (it % 2 == 0) pts[it / 2].x else pts[it / 2].y }, half * 0.3f)
        }
        Part.TRIGGER_LEFT, Part.TRIGGER_RIGHT -> {
            // High at the inside, rolling off to the outside.
            fun x(v: Float) = (if (part == Part.TRIGGER_LEFT) v else 1f - v) * w
            Path().apply {
                moveTo(x(1f), 0f)
                lineTo(x(0.30f), 0f)
                cubicTo(x(0.12f), 0.03f * h, x(0.02f), 0.4f * h, x(0f), h)
                lineTo(x(1f), h)
                close()
            }
        }
        Part.SHOULDER_LEFT -> polygon(0f, 0f, 0.92f, 0f, 1f, 0.45f, 1f, 1f, 0.06f, 1f, 0f, 0.6f)
        Part.SHOULDER_RIGHT -> polygon(1f, 0f, 0.08f, 0f, 0f, 0.45f, 0f, 1f, 0.94f, 1f, 1f, 0.6f)
        Part.PADDLE_LEFT -> polygon(0.08f, 0f, 0.94f, 0f, 1f, 0.2f, 0.92f, 1f, 0.06f, 1f, 0f, 0.8f)
        Part.PADDLE_RIGHT -> polygon(0.92f, 0f, 0.06f, 0f, 0f, 0.2f, 0.08f, 1f, 0.94f, 1f, 1f, 0.8f)
        Part.MOUSE_LEFT -> mouse(MouseButton.LEFT)
        Part.MOUSE_RIGHT -> mouse(MouseButton.RIGHT)
        Part.MOUSE_FORWARD -> mouse(MouseButton.FORWARD)
        Part.MOUSE_BACK -> mouse(MouseButton.BACK)
        Part.MOUSE_WHEEL -> round(minOf(w, h) / 2, minOf(w, h) / 2)
        Part.ROCKER_LEFT -> round(h * 0.4f, 0f)
        Part.ROCKER_RIGHT -> round(0f, h * 0.4f)
    }
}

private fun Size.center() = Offset(width / 2, height / 2)

/** How round a key's or a shoulder's corners are, of its shorter side. */
private const val CORNER = 0.22f

/** The lines on [part] that make it look like what it is: a stick's ring, a trigger's ribs, a wheel's notches. */
internal fun DrawScope.partDetail(part: Part, color: Color) {
    val hair = Stroke(1.dp.toPx())
    val r = size.minDimension / 2
    when (part) {
        Part.STICK -> {
            // The gate round the cap, a tick each way.
            for (i in 0 until 4) {
                val d = Offset(if (i == 0) 1f else if (i == 2) -1f else 0f, if (i == 1) 1f else if (i == 3) -1f else 0f)
                drawLine(color, center + d * (r * 0.90f), center + d * r, hair.width)
            }
        }
        Part.MOUSE_WHEEL -> for (i in 1..6) {
            val y = size.height * i / 7f
            drawLine(color.copy(alpha = 0.5f), Offset(0f, y), Offset(size.width * 0.2f, y), hair.width)
            drawLine(color.copy(alpha = 0.5f), Offset(size.width * 0.8f, y), Offset(size.width, y), hair.width)
        }
        // Moves every way: four arrowheads round it.
        Part.MOUSE_MOVE -> for (way in listOf(Offset(1f, 0f), Offset(-1f, 0f), Offset(0f, 1f), Offset(0f, -1f))) arrowHead(center + way * (r * 0.84f), way, r * 0.1f, color)
        else -> Unit
    }
}

/** A small filled triangle at [at] pointing [way], [r] px from its middle to its point. */
internal fun DrawScope.arrowHead(at: Offset, way: Offset, r: Float, color: Color) {
    val side = Offset(-way.y, way.x)
    val tip = at + way * r
    val a = at - way * r + side * (r * 1.2f)
    val b = at - way * r - side * (r * 1.2f)
    val p = Path().apply { moveTo(tip.x, tip.y); lineTo(a.x, a.y); lineTo(b.x, b.y); close() }
    drawPath(p, color)
    drawPath(p, color, style = Stroke(1.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** What a control says it does: [main], its most important action, [more] others; [off]: it does nothing at all. */
internal data class Says(val main: String?, val more: Int, val off: Boolean) {
    val mapped: Boolean get() = main != null
}

/** What the control with [inputs] of [device] does in [all]: its own press first, a stick's four ways as one ("W A S D"). */
internal fun saysOf(device: PhysicalDevice, all: List<Mapping>, inputs: List<BindableInput>): Says {
    val remaps = DevicePresets.remaps(device, all, inputs)
    if (remaps.isEmpty()) {
        fun owns(m: Mapping) = inputs.any { i -> i.sources.any { Bindings.sameSource(it, m.source) } }
        // A volume key mapped to nothing still turns the PC's volume.
        return Says(null, 0, off = device != PhysicalDevice.PHONE && all.none(::owns))
    }
    val total = remaps.sumOf { it.targets.size }
    fun short(t: OutputTarget) = Describe.shortTarget(t).removePrefix("Key ")
    val base = remaps.filter { it.set == MappingSet.BASE }
    val ways = STICK_WAYS.mapNotNull { way -> base.firstOrNull { it.input == way } }
    if (ways.size == STICK_WAYS.size) return Says(ways.joinToString(" ") { short(it.targets.first()) }, total - ways.size, off = false)
    val main = base.firstOrNull { it.input in MAIN_INPUTS } ?: remaps.first()
    return Says(short(main.targets.first()), total - 1, off = false)
}

/** In the order WASD is said. */
private val STICK_WAYS = listOf("Up", "Left", "Down", "Right")
private val MAIN_INPUTS = setOf("Press", "Pull", "X axis", "Move X")

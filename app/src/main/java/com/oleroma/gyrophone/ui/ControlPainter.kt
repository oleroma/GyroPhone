package com.oleroma.gyrophone.ui

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import com.oleroma.gyrophone.core.model.ButtonLook
import com.oleroma.gyrophone.core.model.HoldEffect
import com.oleroma.gyrophone.core.model.LookDepth
import com.oleroma.gyrophone.core.model.LookFill
import com.oleroma.gyrophone.core.model.LookOutline
import com.oleroma.gyrophone.core.model.LookTint
import com.oleroma.gyrophone.core.model.PressEffect
import com.oleroma.gyrophone.core.model.ShapeOutline
import com.oleroma.gyrophone.core.model.TouchShape
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

internal fun argb(c: Long): Color = Color(c.toInt())

/** [c] mixed with white ([by] > 0) or black (< 0). */
internal fun shade(c: Color, by: Float): Color =
    if (by >= 0) lerp(c, Color.White.copy(alpha = c.alpha), by) else lerp(c, Color.Black.copy(alpha = c.alpha), -by)

/** [shape]'s outline in [r], its corners rounded by [rounding] (0..1 of half its short side). */
internal fun controlPath(shape: TouchShape, turn: Int, rounding: Float, r: Rect): Path = Path().apply {
    val short = min(r.width, r.height)
    val corners = ShapeOutline.corners(shape, turn)
    when {
        shape == TouchShape.CIRCLE -> addOval(r)
        shape == TouchShape.PILL -> addRoundRect(RoundRect(r, CornerRadius(short / 2)))
        corners.isEmpty() -> addRoundRect(RoundRect(r, CornerRadius(short / 2 * rounding.coerceIn(0f, 1f))))
        else -> {
            val n = corners.size / 2
            val c = r.center
            fun at(i: Int) = (i.mod(n) * 2).let { Offset(c.x + corners[it] * r.width / 2, c.y + corners[it + 1] * r.height / 2) }
            for (i in 0 until n) {
                val p = at(i)
                val a = at(i - 1) - p
                val b = at(i + 1) - p
                // Each corner is cut back along both sides, at most to their middles, and bridged by a curve.
                val cut = min(short / 2 * rounding.coerceIn(0f, 1f), min(a.getDistance(), b.getDistance()) / 2)
                val from = p + a / a.getDistance() * cut
                val to = p + b / b.getDistance() * cut
                if (i == 0) moveTo(from.x, from.y) else lineTo(from.x, from.y)
                quadraticTo(p.x, p.y, to.x, to.y)
            }
            close()
        }
    }
}

/**
 * When a control was pressed and let go, for its effects ([ControlPainter.draw]): times in ns of the
 * frame clock, -1 while it never was. Plain fields: [now] is the one state, so a frame of an effect
 * redraws the control and recomposes nothing.
 */
internal class PressTimes {
    var pressed = -1L
    var released = -1L

    /** Where the finger landed, from the control's top left (px); unspecified = its middle. */
    var spot = Offset.Unspecified
}

/** What a control shows this frame besides its look. */
internal class ControlState(
    /** Pressed, latched or selected: the colour it is lit in; null at rest. */
    val lit: Color?,
    /** Its outline's colour where something other than its look decides it (a toggle sync, a selection). */
    val rim: Color? = null,
)

/**
 * Draws one control's body as its [look] says (every level resolved, [action] the colour of what it
 * sends). All paths and brushes are made once per size and look; a frame only draws them.
 */
internal class ControlPainter(
    private val look: ButtonLook,
    shape: TouchShape,
    turn: Int,
    private val size: Size,
    private val dp: Float,
    action: Color?,
) {
    private val tinted = action != null && look.tint == LookTint.ACTION
    private val colored = tinted || look.color != null

    /** The main colour. */
    val main: Color = if (tinted) action!! else argb(look.color ?: ButtonLook.DEFAULT_COLOR)
    private val second: Color = look.color2?.let(::argb) ?: shade(main, -0.45f)
    private val line: Color = look.outlineColor?.let(::argb) ?: if (colored) main else REST_LINE

    /** What it lights up in when pressed. */
    val pressColor: Color = look.pressColor?.let(::argb) ?: if (colored) shade(main, 0.35f) else PRESSED
    private val fill = look.fill ?: LookFill.NONE
    private val outline = look.outline ?: LookOutline.SOLID
    private val width = (look.outlineWidth ?: 2f) * dp
    private val depth = look.depth ?: LookDepth.FLAT
    private val deep = look.depthAmount ?: 0.5f
    private val short = min(size.width, size.height)
    private val middle = Offset(size.width / 2, size.height / 2)
    private val inset = if (outline == LookOutline.NONE) 0f else width / 2
    private val full = Rect(Offset.Zero, size)

    /** Its edge, and the line's own path inside it (a line is drawn within the control's size, as a border is). */
    private val edge = controlPath(shape, turn, look.rounding ?: 0f, full)
    private val rim = if (inset == 0f) edge else controlPath(shape, turn, look.rounding ?: 0f, full.deflate(min(inset, short / 4)))
    private val inner = if (outline == LookOutline.DOUBLE) controlPath(shape, turn, look.rounding ?: 0f, full.deflate(min(width * 2.2f + inset, short / 3))) else null
    private val measure = PathMeasure().apply { setPath(rim, false) }
    private val length = measure.length
    private val segment = Path()

    private val fillBrush: Brush? = (look.fillAlpha ?: 1f).let { a ->
        when (fill) {
            LookFill.NONE -> null
            LookFill.SOLID -> SolidColor(main.copy(alpha = a))
            LookFill.LINEAR -> gradient(main.copy(alpha = a), second.copy(alpha = a), look.fillAngle ?: 90)
            LookFill.RADIAL -> Brush.radialGradient(
                0f to shade(main, 0.18f).copy(alpha = a), 0.55f to main.copy(alpha = a), 1f to second.copy(alpha = a),
                center = Offset(size.width * 0.42f, size.height * 0.34f), radius = max(size.width, size.height) * 0.72f,
            )
        }
    }
    private val rimBrush: Brush = if (outline == LookOutline.GRADIENT) gradient(line, look.color2?.let(::argb) ?: second, look.fillAngle ?: 45) else SolidColor(line)
    private val rimStroke = Stroke(
        width,
        join = StrokeJoin.Round,
        cap = if (outline == LookOutline.DOTTED) StrokeCap.Round else StrokeCap.Butt,
        pathEffect = when (outline) {
            LookOutline.DASHED -> dashes(7 * dp + width, 4 * dp + width)
            LookOutline.DOTTED -> dashes(0.01f, width * 2.4f + dp)
            else -> null
        },
    )
    private val gloss = Brush.verticalGradient(
        0f to Color.White.copy(alpha = 0.34f * deep), 0.48f to Color.White.copy(alpha = 0.05f * deep), 0.5f to Color.Transparent,
        1f to Color.Transparent, startY = 0f, endY = size.height,
    )
    private val body = when (depth) {
        LookDepth.RAISED -> Brush.verticalGradient(
            0f to Color.White.copy(alpha = 0.26f * deep), 0.45f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.38f * deep), endY = size.height,
        )
        LookDepth.SUNKEN -> Brush.verticalGradient(
            0f to Color.Black.copy(alpha = 0.55f * deep), 0.4f to Color.Black.copy(alpha = 0.12f * deep), 1f to Color.White.copy(alpha = 0.10f * deep), endY = size.height,
        )
        LookDepth.GLASS -> Brush.verticalGradient(
            0.55f to Color.Transparent, 1f to Color.White.copy(alpha = 0.24f * deep), endY = size.height,
        )
        LookDepth.FLAT -> null
    }
    private val bevel = Brush.verticalGradient(
        0f to Color.White.copy(alpha = 0.75f * deep), 0.5f to Color.White.copy(alpha = 0.04f), 1f to Color.Black.copy(alpha = 0.6f * deep), endY = size.height,
    )
    private val bevelIn = Brush.verticalGradient(
        0f to Color.Black.copy(alpha = 0.8f * deep), 0.5f to Color.Transparent, 1f to Color.White.copy(alpha = 0.4f * deep), endY = size.height,
    )

    private fun dashes(on: Float, off: Float): PathEffect {
        // A whole number of dashes round the shape, so the ends meet.
        val n = max(1f, kotlin.math.round(length / (on + off)))
        val k = length / (n * (on + off))
        return PathEffect.dashPathEffect(floatArrayOf(on * k, off * k))
    }

    private fun gradient(a: Color, b: Color, angle: Int): Brush {
        val r = angle * PI.toFloat() / 180
        val dir = Offset(cos(r), sin(r))
        val reach = (abs(dir.x) * size.width + abs(dir.y) * size.height) / 2
        return Brush.linearGradient(listOf(a, b), middle - dir * reach, middle + dir * reach)
    }

    /** An effect or its fade still runs at [now], so another frame is due. */
    fun running(t: PressTimes, held: Boolean, now: Long): Boolean {
        if (held && (look.hold ?: HoldEffect.STEADY) != HoldEffect.STEADY) return true
        if (t.pressed < 0 || !animates(look)) return false
        return since(t.pressed, now) < 1f || (!held && t.released >= 0 && since(t.released, now) < 1f)
    }

    private fun since(at: Long, now: Long): Float = (now - at) / 1e6f / (look.pressMs ?: 1)

    /** The body at [now] with [state]; its label and a stick's knob are drawn over it by the caller. */
    fun draw(scope: DrawScope, state: ControlState, t: PressTimes, now: Long) = with(scope) {
        val moving = animates(look) && t.pressed >= 0
        val held = state.lit != null
        val at = if (moving) since(t.pressed, now).coerceIn(0f, 1f) else 1f
        // How lit it is: at once with the press, fading after the lift.
        val light = when {
            held -> 1f
            moving && t.released >= 0 -> (1f - since(t.released, now)).coerceIn(0f, 1f).let { it * it }
            else -> 0f
        }
        val lit = state.lit ?: pressColor
        val breath = if (held && look.hold == HoldEffect.BREATHE) 0.62f + 0.38f * cos((now - t.pressed) / 1e9f * 2 * PI.toFloat() / BREATH_S) else 1f
        val glow = (look.glow ?: 0f) * (1 - light) + max(look.glow ?: 0f, look.pressGlow ?: 0f) * light * breath
        val sunk = 1f - (look.sink ?: 0f) * ButtonLook.MAX_SINK * light
        scale(sunk, sunk, middle) {
            if (depth == LookDepth.RAISED) shadow(1f - 0.6f * light)
            if (glow > 0.01f) halo(lerp(state.rim ?: line, lit, light), glow)
            fillBrush?.let { drawPath(edge, it) }
            body?.let { drawPath(edge, it) }
            val effect = look.press ?: PressEffect.NONE
            if (light > 0f) {
                // The part an effect fills in is left to it while it runs.
                val wash = if (effect == PressEffect.FILL_UP || (effect == PressEffect.RIPPLE && held && at < 1f)) 0.10f else 0.25f
                drawPath(edge, lit.copy(alpha = lit.alpha * light * breath * if (fillBrush == null) wash else wash + 0.12f))
            }
            if (moving) inside(effect, lit, t, at, light, held)
            if (depth == LookDepth.GLASS) clipPath(edge) {
                // A curved sheen: an oval's lower edge across the top half.
                drawOval(gloss, Offset(-size.width * 0.2f, -size.height * 0.55f), Size(size.width * 1.4f, size.height * 1.05f))
            }
            if (depth != LookDepth.FLAT) clipPath(edge) {
                drawPath(edge, if (depth == LookDepth.SUNKEN || (depth == LookDepth.RAISED && held)) bevelIn else bevel, style = Stroke(max(2.5f * dp, short * 0.05f)))
            }
            if (outline != LookOutline.NONE || state.rim != null || held) {
                val solid = state.rim ?: if (light > 0f) lerp(line, lit, light) else null
                if (solid != null) drawPath(rim, solid, style = if (outline == LookOutline.NONE) Stroke(2 * dp) else rimStroke)
                else drawPath(rim, rimBrush, style = rimStroke)
                inner?.let { drawPath(it, solid ?: line, alpha = 0.6f, style = Stroke(max(dp, width * 0.5f))) }
            }
            if (moving) over(effect, lit, t, at, light, held)
            if (held && look.hold == HoldEffect.ORBIT) orbit(lit, (now - t.pressed) / 1e9f / ORBIT_S)
        }
    }

    /** A soft dark copy under the control, as if it stood off the pad. */
    private fun DrawScope.shadow(k: Float) = translate(0f, short * 0.045f * deep * k) {
        drawPath(edge, Color.Black.copy(alpha = 0.4f * deep))
        for (i in SHADOW downTo 1) drawPath(edge, Color.Black.copy(alpha = 0.075f * deep), style = Stroke(i * short * 0.02f * deep, join = StrokeJoin.Round))
    }

    /** Light round the edge: wide faint lines under narrow bright ones. */
    private fun DrawScope.halo(c: Color, k: Float) {
        val reach = min(short * 0.28f, GLOW_DP * dp)
        for (i in HALO downTo 1) {
            val f = i / HALO.toFloat()
            drawPath(edge, c.copy(alpha = c.alpha * k * 0.17f * (1.15f - f)), style = Stroke(reach * f * 2, join = StrokeJoin.Round))
        }
    }

    private fun spotOf(t: PressTimes) = if (t.spot == Offset.Unspecified) middle else t.spot

    /** The effects that stay within the edge, under the outline. */
    private fun DrawScope.inside(effect: PressEffect, c: Color, t: PressTimes, at: Float, light: Float, held: Boolean) {
        val out = 1 - (1 - at) * (1 - at) * (1 - at)
        when (effect) {
            PressEffect.RIPPLE -> {
                val o = spotOf(t)
                val far = hypot(max(o.x, size.width - o.x), max(o.y, size.height - o.y))
                val r = max(1f, far * 1.15f * out)
                val a = 0.62f * (1 - at) + (if (held) 0.12f else 0f)
                if (a > 0.01f) clipPath(edge) {
                    drawCircle(
                        Brush.radialGradient(0f to c.copy(alpha = a * 0.35f), 0.72f to c.copy(alpha = a * 0.6f), 0.93f to c.copy(alpha = a), 1f to c.copy(alpha = 0f), center = o, radius = r),
                        r, o,
                    )
                }
            }
            PressEffect.FILL_UP -> {
                val level = if (held) out else out * light
                if (level > 0.003f) clipPath(edge) {
                    val y = size.height * (1 - level)
                    drawRect(Brush.verticalGradient(listOf(c.copy(alpha = 0.75f), c.copy(alpha = 0.25f)), startY = y, endY = size.height), Offset(0f, y), Size(size.width, size.height - y))
                    if (level < 0.98f) drawLine(shade(c, 0.5f), Offset(0f, y), Offset(size.width, y), 2 * dp)
                }
            }
            PressEffect.FLASH -> if (at < 1f) drawPath(edge, Color.White.copy(alpha = 0.85f * (1 - at) * (1 - at)))
            PressEffect.SCAN -> if (at < 1f) clipPath(edge) {
                val band = size.height * 0.45f
                val y = -band + (size.height + band) * at
                drawRect(Brush.verticalGradient(listOf(c.copy(alpha = 0f), c.copy(alpha = 0.6f)), startY = y, endY = y + band), Offset(0f, y), Size(size.width, band))
                drawLine(shade(c, 0.6f), Offset(0f, y + band), Offset(size.width, y + band), 2 * dp)
            }
            PressEffect.NONE, PressEffect.PULSE, PressEffect.SWEEP, PressEffect.SPARKS -> Unit
        }
    }

    /** The effects on or outside the edge, over the outline. */
    private fun DrawScope.over(effect: PressEffect, c: Color, t: PressTimes, at: Float, light: Float, held: Boolean) {
        when (effect) {
            PressEffect.PULSE -> for (k in 0..1) {
                val p = (at * 1.25f - k * 0.25f).coerceIn(0f, 1f)
                if (p <= 0f || p >= 1f) continue
                // The same distance out on every side, however long the control is.
                val grow = outsideDp(look) * dp * 0.9f * (1 - (1 - p) * (1 - p))
                scale(1 + 2 * grow / size.width, 1 + 2 * grow / size.height, middle) {
                    drawPath(edge, c.copy(alpha = 0.8f * (1 - p)), style = Stroke(2.5f * dp * (1 - p) + 0.5f * dp))
                }
            }
            PressEffect.SWEEP -> {
                val a = if (held) 1f else light
                if (a > 0.01f) piece(0f, if (held) 1 - (1 - at) * (1 - at) else 1f, c.copy(alpha = a), width + 1.5f * dp)
            }
            PressEffect.SPARKS -> if (at < 1f) {
                val o = spotOf(t)
                val reach = short * 0.42f + outsideDp(look) * dp * 0.8f
                for (i in 0 until SPARKS) {
                    // The same few directions every time, uneven enough to look thrown.
                    val angle = (i + 0.6f * sin(i * 12.9898f)) * 2 * PI.toFloat() / SPARKS
                    val speed = 0.55f + 0.45f * abs(sin(i * 78.233f))
                    val d = reach * speed * (1 - (1 - at) * (1 - at))
                    val tail = reach * 0.16f * (1 - at)
                    val dir = Offset(cos(angle), sin(angle))
                    val fall = Offset(0f, reach * 0.18f * at * at)
                    drawLine(lerp(Color.White, c, min(1f, at * 2)).copy(alpha = 1 - at * at), o + dir * max(0f, d - tail) + fall, o + dir * d + fall, 2.6f * dp * (1 - 0.6f * at), StrokeCap.Round)
                }
            }
            PressEffect.NONE, PressEffect.RIPPLE, PressEffect.FILL_UP, PressEffect.FLASH, PressEffect.SCAN -> Unit
        }
    }

    /** The outline from [from] to [to] (0..1 round it, past 1 it goes on from the start). */
    private fun DrawScope.piece(from: Float, to: Float, c: Color, w: Float) {
        segment.reset()
        measure.getSegment(from * length, min(to, 1f) * length, segment, true)
        if (to > 1f) measure.getSegment(0f, (to - 1f) * length, segment, true)
        drawPath(segment, c, style = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }

    /** Two lights running round the outline, [turns] rounds so far. */
    private fun DrawScope.orbit(c: Color, turns: Float) {
        for (k in 0..1) {
            val head = (turns + k * 0.5f).mod(1f)
            for (i in 0 until TAIL) {
                val from = (head + i * 0.03f).mod(1f)
                piece(from, from + 0.032f, shade(c, 0.6f).copy(alpha = (i + 1f) / TAIL), width + dp * (0.5f + i * 0.35f))
            }
        }
    }

    companion object {
        val REST_LINE = Color(0x66FFFFFF)
        val PRESSED = Color(0xFF7CC4FF)
        private const val GLOW_DP = 14f
        private const val HALO = 7
        private const val SHADOW = 7
        private const val SPARKS = 16
        private const val TAIL = 6
        private const val BREATH_S = 1.6f
        private const val ORBIT_S = 1.4f

        /** [look] plays something from frame to frame after a press or lift. */
        fun animates(look: ButtonLook): Boolean =
            (look.press ?: PressEffect.NONE) != PressEffect.NONE || (look.pressGlow ?: 0f) > 0f || (look.sink ?: 0f) > 0f ||
                (look.hold ?: HoldEffect.STEADY) != HoldEffect.STEADY

        /** How far (dp) [look] draws outside the control: the room its layer needs round it. */
        fun outsideDp(look: ButtonLook): Float {
            val glow = if ((look.glow ?: 0f) > 0f || (look.pressGlow ?: 0f) > 0f) GLOW_DP + 2 else 0f
            val press = when (look.press) {
                PressEffect.PULSE, PressEffect.SPARKS -> 22f
                else -> 0f
            }
            val shadow = if (look.depth == LookDepth.RAISED) 10f else 0f
            return max(max(glow, press), shadow)
        }
    }
}

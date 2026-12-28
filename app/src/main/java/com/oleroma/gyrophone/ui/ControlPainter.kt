package com.oleroma.gyrophone.ui

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.PointMode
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
    val corners = ShapeOutline.corners(shape, turn, r.width / 2, r.height / 2)
    when {
        shape == TouchShape.CIRCLE -> addOval(r)
        shape == TouchShape.PILL -> addRoundRect(RoundRect(r, CornerRadius(short / 2)))
        corners.isEmpty() -> addRoundRect(RoundRect(r, CornerRadius(short / 2 * rounding.coerceIn(0f, 1f))))
        else -> {
            val n = corners.size / 2
            val c = r.center
            // A segment's last two corners are its inner edge's ends.
            val hollow = shape == TouchShape.SEGMENT
            fun at(i: Int) = (i.mod(n) * 2).let { Offset(c.x + corners[it], c.y + corners[it + 1]) }
            for (i in 0 until n) {
                val p = at(i)
                if (hollow && i >= n - 2) {
                    if (i == n - 2) lineTo(p.x, p.y) else {
                        val mid = (at(n - 2) + p) / 2f
                        val bend = mid + (c - mid) * ShapeOutline.SEGMENT_HOLLOW
                        quadraticTo(bend.x, bend.y, p.x, p.y)
                    }
                    continue
                }
                val a = at(i - 1) - p
                val b = at(i + 1) - p
                // Each corner is cut back along both sides, at most to their middles, and bridged by a curve.
                // Between a segment's ends its corners only stand for a curve.
                val curve = hollow && i in 2..n - 5
                val cut = min(if (curve) short else short / 2 * rounding.coerceIn(0f, 1f), min(a.getDistance(), b.getDistance()) / 2)
                val from = p + a / max(a.getDistance(), TINY) * cut
                val to = p + b / max(b.getDistance(), TINY) * cut
                if (i == 0) moveTo(from.x, from.y) else lineTo(from.x, from.y)
                quadraticTo(p.x, p.y, to.x, to.y)
            }
            close()
        }
    }
}

/** Two corners on one spot (no height, say) still divide. */
private const val TINY = 1e-3f

/**
 * Where along [shape]'s outline in [r] its [LookOutline.BRACKETS] sit, as x, y pairs: its corners, or
 * four points on the diagonals of one that has none.
 */
private fun bracketPoints(shape: TouchShape, turn: Int, r: Rect): FloatArray {
    val corners = ShapeOutline.corners(shape, turn, r.width / 2, r.height / 2)
    if (corners.isNotEmpty()) return FloatArray(corners.size) { corners[it] + if (it % 2 == 0) r.center.x else r.center.y }
    val inset = when (shape) {
        TouchShape.CIRCLE -> 1 - DIAGONAL
        TouchShape.PILL -> min(r.width, r.height) / 2 * (1 - DIAGONAL)
        else -> 0f
    }
    val x = if (shape == TouchShape.CIRCLE) r.width / 2 * inset else inset
    val y = if (shape == TouchShape.CIRCLE) r.height / 2 * inset else inset
    return floatArrayOf(r.left + x, r.top + y, r.right - x, r.top + y, r.right - x, r.bottom - y, r.left + x, r.bottom - y)
}

/** A circle's point on the diagonal, of its radius along each side. */
private const val DIAGONAL = 0.7071f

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

    /** The last press's effect has begun and its lift's has not. */
    val down: Boolean get() = pressed >= 0 && released < 0

    fun press(at: Long, where: Offset) {
        pressed = at
        released = -1L
        spot = where
    }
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
 * sends, [accent] the app's own). All paths and brushes are made once per size and look; a frame only draws them.
 */
internal class ControlPainter(
    private val look: ButtonLook,
    private val shape: TouchShape,
    private val turn: Int,
    private val size: Size,
    private val dp: Float,
    action: Color?,
    accent: Color,
) {
    private val tint = tintOf(look, action, accent)

    /** The main colour. */
    val main: Color = tint ?: argb(ButtonLook.DEFAULT_COLOR)
    private val second: Color = look.color2?.let(::argb) ?: shade(main, -0.45f)
    private val line: Color = look.outlineColor?.let(::argb)
        ?: tint?.let { it.copy(alpha = it.alpha * if (look.outline == LookOutline.DIAL) DIAL_ALPHA else REST_ALPHA) } ?: REST_LINE

    /** What it lights up in when pressed. */
    val pressColor: Color = look.pressColor?.let(::argb) ?: when {
        look.tint == LookTint.OWN && look.outlineColor != null -> accent
        tint != null -> shade(main, 0.3f)
        else -> PRESSED
    }
    private val fill = look.fill ?: LookFill.NONE
    private val outline = look.outline ?: LookOutline.SOLID
    private val width = (look.outlineWidth ?: 2f) * dp
    private val depth = look.depth ?: LookDepth.FLAT
    private val deep = look.depthAmount ?: 0.5f
    private val short = min(size.width, size.height)
    private val middle = Offset(size.width / 2, size.height / 2)
    private val inset = if (outline == LookOutline.NONE) 0f else width / 2
    private val full = Rect(Offset.Zero, size)

    /** Which way the control's far side is: where a turned shape points, up for the others. */
    private val facing: Offset = when (if (shape.turns) turn.mod(4) else 0) {
        1 -> Offset(1f, 0f)
        2 -> Offset(0f, 1f)
        3 -> Offset(-1f, 0f)
        else -> Offset(0f, -1f)
    }

    /** Its edge, and the line's own path inside it (a line is drawn within the control's size, as a border is). */
    private val edge = controlPath(shape, turn, look.rounding ?: 0f, full)
    private val rim = if (inset == 0f) edge else controlPath(shape, turn, look.rounding ?: 0f, full.deflate(min(inset, short / 4)))
    private val inner = if (outline == LookOutline.DOUBLE) controlPath(shape, turn, look.rounding ?: 0f, full.deflate(min(width * 2.2f + inset, short / 3))) else null
    private val measure = PathMeasure().apply { setPath(rim, false) }
    private val length = measure.length
    private val segment = Path()

    /** The pieces of the outline that are drawn strong, or alone. */
    private val dial: DialParts? = when (shape) {
        TouchShape.CIRCLE -> if (outline == LookOutline.DIAL || look.press == PressEffect.ARC) DialParts() else null
        TouchShape.SEGMENT -> if (look.press == PressEffect.ARC) DialParts() else null
        // Light alone shows a press on the others.
        else -> null
    }
    private val pieces: Path? = when (outline) {
        LookOutline.BRACKETS, LookOutline.FRAME -> brackets(shape, turn)
        LookOutline.SEGMENTED -> chunks()
        LookOutline.TICKS -> ticks()
        else -> null
    }

    /** A pattern's lines or dots over the whole control, clipped to it when drawn. */
    private val pattern: Path? = when (fill) {
        LookFill.SCANLINES -> lines(3.5f * dp, upright = true)
        LookFill.HATCH -> lines(6 * dp, upright = false)
        else -> null
    }

    /** What stands just off the edge of a round control or a slot: the far side's arc, and round a large round control a scale. */
    private inner class DialParts {
        private val off = PathMeasure().apply { setPath(controlPath(shape, turn, look.rounding ?: 0f, full.inflate(DIAL_DP * dp)), false) }

        /** Along the outline from the far side's middle, at most half way round each way. */
        private val far: Float
        private val reach: Float
        val fine = Path()
        val coarse = Path()
        val arc = Path()

        /** Only a large round control has its scale: on every button it would be noise. */
        val scaled = shape == TouchShape.CIRCLE && short >= SCALE_FROM_DP * dp

        init {
            val to = Offset(middle.x + facing.x * size.width, middle.y + facing.y * size.height)
            val steps = 240
            var best = Float.MAX_VALUE
            var found = 0f
            for (i in 0 until steps) {
                val d = off.length * i / steps
                val away = (off.getPosition(d) - to).getDistance()
                if (away < best) { best = away; found = d }
            }
            far = found
            val side = if (facing.x == 0f) size.width else size.height
            reach = side * if (shape == TouchShape.SEGMENT) 0.44f else 0.36f
            add(arc, far - reach, far + reach)
            // Five dp apart, a whole number of fours.
            val n = if (scaled) max(2, (off.length / (5 * dp) / 4).toInt()) * 4 else 0
            for (i in 0 until n) {
                val d = (far + off.length * i / n).mod(off.length)
                val p = off.getPosition(d)
                val t = off.getTangent(d)
                val out = if (-t.y * (p.x - middle.x) + t.x * (p.y - middle.y) < 0) -1f else 1f
                val normal = Offset(-t.y, t.x) * out
                val long = i % 4 == 0
                val a = p + normal * (1.5f * dp)
                val b = a + normal * ((if (long) 4f else 2f) * dp)
                (if (long) coarse else fine).run { moveTo(a.x, a.y); lineTo(b.x, b.y) }
            }
        }

        private fun add(out: Path, from: Float, to: Float) {
            val a = from.mod(off.length)
            val b = a + (to - from)
            off.getSegment(a, min(b, off.length), out, true)
            if (b > off.length) off.getSegment(0f, b - off.length, out, true)
        }

        private val opening = Path()

        /** The arc opened by [k]. */
        fun opened(k: Float): Path = if (k >= 1f) arc else opening.apply { reset(); add(this, far - reach * k, far + reach * k) }
    }

    /** Pieces of [rim] round each bracket point. */
    private fun brackets(shape: TouchShape, turn: Int): Path = Path().also { out ->
        val at = bracketPoints(shape, turn, full.deflate(inset))
        val n = at.size / 2
        val reach = min(length / n * 0.3f, max(6 * dp, short * BRACKET))
        // How far along the outline each point is: the nearest of evenly spaced samples.
        val steps = (length / dp).toInt().coerceIn(24, 1200)
        val near = FloatArray(n) { Float.MAX_VALUE }
        val where = FloatArray(n)
        for (i in 0 until steps) {
            val d = length * i / steps
            val p = measure.getPosition(d)
            for (k in 0 until n) {
                val away = hypot(p.x - at[2 * k], p.y - at[2 * k + 1])
                if (away < near[k]) { near[k] = away; where[k] = d }
            }
        }
        for (k in 0 until n) addPiece(out, where[k] - reach, where[k] + reach)
    }

    /** The outline broken into even pieces with small gaps. */
    private fun chunks(): Path = Path().also { out ->
        val n = CHUNKS
        val gap = min(length / n * 0.3f, 5 * dp)
        for (i in 0 until n) addPiece(out, length * i / n + gap / 2, length * (i + 1) / n - gap / 2)
    }

    /** Short marks inward all round, every fourth longer. */
    private fun ticks(): Path = Path().also { out ->
        val n = (length / (5 * dp)).toInt().coerceIn(8, 120) / 4 * 4
        for (i in 0 until n) {
            val d = length * i / n
            val p = measure.getPosition(d)
            val t = measure.getTangent(d)
            val long = if (i % 4 == 0) 5 * dp else 2.5f * dp
            // Inward, whichever way the outline runs.
            val side = if (-t.y * (middle.x - p.x) + t.x * (middle.y - p.y) < 0) -long else long
            out.moveTo(p.x, p.y)
            out.lineTo(p.x - t.y * side, p.y + t.x * side)
        }
    }

    private fun addPiece(out: Path, from: Float, to: Float) {
        val a = from.mod(length)
        val b = a + (to - from)
        measure.getSegment(a, min(b, length), out, true)
        if (b > length) measure.getSegment(0f, b - length, out, true)
    }

    /** Lines [gap] px apart, level or leaning at 45°. */
    private fun lines(gap: Float, upright: Boolean): Path = Path().also { out ->
        val lean = if (upright) 0f else size.height
        var y = gap / 2
        if (upright) while (y < size.height) { out.moveTo(0f, y); out.lineTo(size.width, y); y += gap }
        else while (y < size.width + lean) { out.moveTo(y, 0f); out.lineTo(y - lean, size.height); y += gap }
    }

    /** x, y pairs. */
    private val dots: FloatArray = if (fill != LookFill.DOTS) FloatArray(0) else {
        val gap = 6 * dp
        val nx = (size.width / 2 / gap).toInt()
        val ny = (size.height / 2 / gap).toInt()
        val across = 2 * nx + 1
        FloatArray(across * (2 * ny + 1) * 2) { i ->
            val k = i / 2
            if (i % 2 == 0) middle.x + (k % across - nx) * gap else middle.y + (k / across - ny) * gap
        }
    }
    private val dotPaint = Paint().apply {
        color = main.copy(alpha = look.fillAlpha ?: 1f)
        strokeWidth = 1.3f * dp
        strokeCap = StrokeCap.Round
    }

    /** What [PressEffect.LOCK_ON] closes in. */
    private val lockPieces: Path by lazy(LazyThreadSafetyMode.NONE) { if (outline == LookOutline.BRACKETS || outline == LookOutline.FRAME) pieces!! else brackets(shape, turn) }

    /** [PressEffect.CHARGE]'s lights, all of them. */
    private val allCharges: Path by lazy(LazyThreadSafetyMode.NONE) {
        Path().also { for (i in 0 until CHARGES) measure.getSegment((i + 0.12f) / CHARGES * length, (i + 0.88f) / CHARGES * length, it, true) }
    }

    private val fillBrush: Brush? = (look.fillAlpha ?: 1f).let { a ->
        when (fill) {
            LookFill.NONE, LookFill.EDGE -> null
            LookFill.SCANLINES, LookFill.HATCH, LookFill.DOTS -> SolidColor(main.copy(alpha = a * UNDER_PATTERN))
            LookFill.DEEP -> Brush.radialGradient(
                0f to DEEP_DARK.copy(alpha = a), 0.6f to lerp(DEEP_DARK, main, 0.015f).copy(alpha = a), 1f to lerp(DEEP_DARK, main, 0.06f).copy(alpha = a),
                center = middle - facing * (short * 0.12f), radius = max(size.width, size.height) * 0.6f,
            )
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

    // The lines light and shadow are built from, narrowest first.
    private val haloLines by lazy(LazyThreadSafetyMode.NONE) { lines(HALO, min(short * 0.28f, GLOW_DP * dp) * 2) }
    private val edgeLines by lazy(LazyThreadSafetyMode.NONE) { lines(HALO, min(short * 0.34f, EDGE_DP * dp) * 2) }
    private val shadowLines by lazy(LazyThreadSafetyMode.NONE) { lines(SHADOW, SHADOW * short * 0.02f * deep) }

    /** [n] strokes up to [widest] px wide. */
    private fun lines(n: Int, widest: Float) = Array(n) { Stroke(widest * (it + 1) / n, join = StrokeJoin.Round) }

    private var pourColor = Color.Unspecified
    private var pour: Brush? = null

    /** [LookFill.DEEP] lit: light from the far side, dark at the near one, as on a wheel's slot. */
    private fun pourBrush(c: Color): Brush = pour?.takeIf { pourColor == c } ?: run {
        val along = if (facing.x == 0f) size.height else size.width
        Brush.radialGradient(
            0.30f to c.copy(alpha = 0.16f), 0.65f to c.copy(alpha = 0.32f), 1f to c.copy(alpha = 0.56f),
            center = middle - facing * (along * 0.62f), radius = along * 1.14f,
        )
    }.also { pour = it; pourColor = c }

    // The running effects' gradients, made once for a colour (and a finger's place) and moved or faded from frame to frame.
    private var washColor = Color.Unspecified
    private var rippleAt = Offset.Unspecified
    private var ripple: Brush? = null
    private var level: Brush? = null
    private var band: Brush? = null

    private fun rippleBrush(c: Color, o: Offset, r: Float): Brush {
        forColor(c)
        return ripple?.takeIf { rippleAt == o } ?: Brush.radialGradient(
            0f to c.copy(alpha = 0.35f), 0.72f to c.copy(alpha = 0.6f), 0.93f to c.copy(alpha = 1f), 1f to c.copy(alpha = 0f), center = o, radius = r,
        ).also { ripple = it; rippleAt = o }
    }

    private fun levelBrush(c: Color): Brush {
        forColor(c)
        return level ?: Brush.verticalGradient(listOf(c.copy(alpha = 0.75f), c.copy(alpha = 0.25f)), startY = 0f, endY = size.height).also { level = it }
    }

    private fun bandBrush(c: Color, height: Float): Brush {
        forColor(c)
        return band ?: Brush.verticalGradient(listOf(c.copy(alpha = 0f), c.copy(alpha = 0.6f)), startY = 0f, endY = height).also { band = it }
    }

    private fun forColor(c: Color) {
        if (c == washColor) return
        washColor = c
        ripple = null; level = null; band = null
    }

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
        return ((look.press ?: PressEffect.NONE) != PressEffect.NONE && since(t.pressed, now) < 1f) || (!held && t.released >= 0 && since(t.released, now) < 1f)
    }

    /** Held with its press effect over, and nothing but a slow [HoldEffect.BREATHE] left. */
    fun onlyBreathes(t: PressTimes, held: Boolean, now: Long): Boolean =
        held && look.hold == HoldEffect.BREATHE && since(t.pressed, now) >= 1f

    private fun since(at: Long, now: Long): Float = (now - at) / 1e6f / max(1, look.pressMs ?: 1)

    /** The body at [now] with [state]; its label and a stick's knob are drawn over it by the caller. */
    fun draw(scope: DrawScope, state: ControlState, t: PressTimes, now: Long) = with(scope) {
        val held = state.lit != null
        // The frame a press shows in comes before its effect begins ([PressTimes.press]): the last press's must not flash up.
        val moving = animates(look) && t.pressed >= 0 && !(held && t.released >= 0)
        val at = if (moving) since(t.pressed, now).coerceIn(0f, 1f) else 1f
        // How lit it is: at once with the press, fading after the lift.
        val light = when {
            held -> 1f
            // The frame a lift shows in, before its fade begins.
            moving && t.released < 0 -> 1f
            moving -> (1f - since(t.released, now)).coerceIn(0f, 1f).let { it * it }
            else -> 0f
        }
        val lit = state.lit ?: pressColor
        val breath = if (held && moving && look.hold == HoldEffect.BREATHE) 0.62f + 0.38f * cos((now - t.pressed) / 1e9f * 2 * PI.toFloat() / BREATH_S) else 1f
        val glow = (look.glow ?: 0f) * (1 - light) + max(look.glow ?: 0f, look.pressGlow ?: 0f) * light * breath
        val sunk = 1f - (look.sink ?: 0f) * ButtonLook.MAX_SINK * light
        scale(sunk, sunk, middle) {
            if (depth == LookDepth.RAISED) shadow(1f - 0.6f * light)
            if (glow > 0.01f) halo(lerp(state.rim ?: line, lit, light), glow)
            fillBrush?.let { drawPath(edge, it) }
            when {
                fill == LookFill.EDGE -> edgeLight(if (light > 0f) lerp(main, lit, light) else main, (look.fillAlpha ?: 1f) * (1 + light))
                pattern != null -> clipPath(edge) { drawPath(pattern, main.copy(alpha = look.fillAlpha ?: 1f), style = Stroke(dp)) }
                dots.isNotEmpty() -> clipPath(edge) { drawContext.canvas.drawRawPoints(PointMode.Points, dots, dotPaint) }
            }
            body?.let { drawPath(edge, it) }
            val effect = look.press ?: PressEffect.NONE
            if (light > 0f && fill == LookFill.DEEP) drawPath(edge, pourBrush(if (look.pressColor == null) shade(main, 0.1f) else lit), alpha = light * breath * min(1f, POUR_DP * dp / short))
            else if (light > 0f) {
                // The part an effect fills in is left to it while it runs.
                // A large control lights up less, so a stick held for minutes doesn't glare.
                val area = min(1f, WASH_DP * dp / short)
                val wash = area * if (effect == PressEffect.FILL_UP || (effect == PressEffect.RIPPLE && held && at < 1f)) 0.10f else 0.25f
                drawPath(edge, lit.copy(alpha = lit.alpha * light * breath * if (fillBrush == null) wash else wash + 0.12f * area))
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
                when {
                    pieces != null -> {
                        val c = solid ?: line
                        val alone = outline == LookOutline.BRACKETS || outline == LookOutline.SEGMENTED
                        if (!alone || state.rim != null) drawPath(rim, c.copy(alpha = c.alpha * FAINT), style = Stroke(max(dp, width * 0.6f)))
                        drawPath(pieces, solid ?: main, style = Stroke(if (outline == LookOutline.FRAME) width * 1.5f else width, join = StrokeJoin.Miter))
                    }
                    solid != null -> drawPath(rim, solid, style = if (outline == LookOutline.NONE) Stroke(2 * dp) else rimStroke)
                    else -> drawPath(rim, rimBrush, style = rimStroke)
                }
                if (outline == LookOutline.DIAL && dial != null && dial.scaled) {
                    val c = state.rim ?: if (light > 0f) lerp(main, lit, light) else main
                    drawPath(dial.fine, c.copy(alpha = c.alpha * (0.12f + 0.1f * light)), style = Stroke(dp))
                    drawPath(dial.coarse, c.copy(alpha = c.alpha * (0.30f + 0.2f * light)), style = Stroke(dp))
                }
                inner?.let { drawPath(it, solid ?: line, alpha = 0.6f, style = Stroke(max(dp, width * 0.5f))) }
            }
            if (moving) over(effect, lit, t, at, light, held)
            if (held && moving && look.hold == HoldEffect.RING) ring(lit, (now - t.pressed) / 1e9f, at)
            if (held && moving && look.hold == HoldEffect.ORBIT) orbit(lit, (now - t.pressed) / 1e9f / ORBIT_S)
        }
    }

    /** A soft dark copy under the control, as if it stood off the pad. */
    private fun DrawScope.shadow(k: Float) = translate(0f, short * 0.045f * deep * k) {
        drawPath(edge, Color.Black.copy(alpha = 0.4f * deep))
        for (i in SHADOW downTo 1) drawPath(edge, Color.Black.copy(alpha = 0.075f * deep), style = shadowLines[i - 1])
    }

    /** Light round the edge: wide faint lines under narrow bright ones. */
    private fun DrawScope.halo(c: Color, k: Float) {
        for (i in HALO downTo 1) {
            val f = i / HALO.toFloat()
            drawPath(edge, c.copy(alpha = c.alpha * k * 0.105f * (1.1f - f)), style = haloLines[i - 1])
        }
    }

    /** Light along the inside of the edge, fading toward the middle. */
    private fun DrawScope.edgeLight(c: Color, k: Float) = clipPath(edge) {
        for (i in HALO downTo 1) {
            val f = i / HALO.toFloat()
            drawPath(edge, c.copy(alpha = (c.alpha * k * 0.14f * (1.15f - f)).coerceIn(0f, 1f)), style = edgeLines[i - 1])
        }
    }

    /** Pieces of a ring turning round it, [s] seconds after the press; they open as it starts. */
    private fun DrawScope.ring(c: Color, s: Float, at: Float) {
        val grow = 7 * dp * (1 - (1 - at) * (1 - at))
        scale(1 + 2 * grow / size.width, 1 + 2 * grow / size.height, middle) {
            val shift = (s / RING_S).mod(1f)
            for (i in 0 until RING_PIECES) {
                val from = (shift + i / RING_PIECES.toFloat()).mod(1f)
                piece(from, from + 0.55f / RING_PIECES, c.copy(alpha = c.alpha * 0.8f * at), 1.5f * dp)
            }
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
                val r = max(1f, far * 1.15f)
                val a = 0.62f * (1 - at) + (if (held) 0.12f else 0f)
                if (a > 0.01f) clipPath(edge) {
                    val grown = max(out, 1f / r)
                    scale(grown, grown, o) { drawCircle(rippleBrush(c, o, r), r, o, alpha = a) }
                }
            }
            PressEffect.FILL_UP -> {
                val level = if (held) out else out * light
                if (level > 0.003f) clipPath(edge) {
                    val y = size.height * (1 - level)
                    scale(1f, level, Offset(0f, size.height)) { drawRect(levelBrush(c), Offset.Zero, size) }
                    if (level < 0.98f) drawLine(shade(c, 0.5f), Offset(0f, y), Offset(size.width, y), 2 * dp)
                }
            }
            PressEffect.FLASH -> if (at < 1f) drawPath(edge, Color.White.copy(alpha = 0.85f * (1 - at) * (1 - at)))
            PressEffect.SCAN -> if (at < 1f) clipPath(edge) {
                val band = size.height * 0.45f
                val y = -band + (size.height + band) * at
                translate(0f, y) { drawRect(bandBrush(c, band), Offset.Zero, Size(size.width, band)) }
                drawLine(shade(c, 0.6f), Offset(0f, y + band), Offset(size.width, y + band), 2 * dp)
            }
            PressEffect.NONE, PressEffect.PULSE, PressEffect.SWEEP, PressEffect.SPARKS, PressEffect.LOCK_ON, PressEffect.CHARGE, PressEffect.ARC -> Unit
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
            PressEffect.LOCK_ON -> {
                // From outside to just off the edge, where they stay while it is held.
                val a = if (held) min(1f, at * 3) else light
                val out = 1 - (1 - at) * (1 - at) * (1 - at)
                val away = (LOCK_FROM_DP - (LOCK_FROM_DP - LOCK_DP) * out) * dp
                if (a > 0.01f) scale(1 + 2 * away / size.width, 1 + 2 * away / size.height, middle) {
                    drawPath(lockPieces, c.copy(alpha = c.alpha * a), style = Stroke(2 * dp, join = StrokeJoin.Miter))
                }
            }
            // Past a round control or a slot, where a thumb doesn't cover it; light alone does on the rest.
            PressEffect.ARC -> if (dial != null) {
                val a = if (held) 1f else light
                // Half open at once, so the first frame of a press already shows it.
                if (a > 0.01f) drawPath(dial.opened(if (held) 0.5f + 0.5f * (1 - (1 - at) * (1 - at)) else 1f), c.copy(alpha = c.alpha * a), style = Stroke(2 * dp))
            }
            PressEffect.CHARGE -> {
                val a = if (held) 1f else light
                val n = CHARGES
                val lead = at * (n + 4)
                // All lit and settled: one path, cheap to draw again under a hold effect.
                if (a > 0.01f && at >= 1f) drawPath(allCharges, c.copy(alpha = c.alpha * a), style = Stroke(width + dp * 0.8f, join = StrokeJoin.Round))
                else if (a > 0.01f) for (i in 0 until n) {
                    val on = (lead - i).coerceIn(0f, 4f)
                    if (on <= 0f) continue
                    // Each flares as it lights, then settles.
                    val flare = if (at < 1f && on < 4f) 1f - on / 4 else 0f
                    val from = i / n.toFloat()
                    piece(from + 0.12f / n, from + 0.88f / n, shade(c, 0.6f * flare).copy(alpha = c.alpha * a), width + dp * (0.8f + 2 * flare), StrokeCap.Butt)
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
    private fun DrawScope.piece(from: Float, to: Float, c: Color, w: Float, cap: StrokeCap = StrokeCap.Round) {
        segment.reset()
        measure.getSegment(from * length, min(to, 1f) * length, segment, true)
        if (to > 1f) measure.getSegment(0f, (to - 1f) * length, segment, true)
        drawPath(segment, c, style = Stroke(w, cap = cap, join = StrokeJoin.Round))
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
        /** The glass of [LookFill.DEEP]. */
        val DEEP_DARK = Color(0xFF14181C)

        /** How far off the edge a dial's arc is; its scale stands just outside that. */
        private const val DIAL_DP = 4.5f
        private const val DIAL_ALPHA = 0.34f

        /** From this size a round control, a stick, has a scale round it. */
        private const val SCALE_FROM_DP = 96f

        /** Controls up to this wide take the full light of [LookFill.DEEP]. */
        private const val POUR_DP = 110f

        /** An outline in a control's own colour is a little quieter than its corners. */
        private const val REST_ALPHA = 0.75f

        /** A framed outline's line between its strong pieces. */
        private const val FAINT = 0.45f

        /** The even wash under a pattern, of the pattern's own strength. */
        private const val UNDER_PATTERN = 0.25f

        /** A bracket's arm, of the short side. */
        private const val BRACKET = 0.16f
        private const val CHUNKS = 6
        private const val EDGE_DP = 16f
        private const val RING_PIECES = 3
        private const val RING_S = 3.2f
        private const val CHARGES = 20
        private const val LOCK_FROM_DP = 16f
        private const val LOCK_DP = 5f
        /** Controls up to this wide light up fully when pressed. */
        private const val WASH_DP = 72f
        private const val GLOW_DP = 14f
        private const val HALO = 11
        private const val SHADOW = 7
        private const val SPARKS = 16
        private const val TAIL = 6
        private const val BREATH_S = 1.6f
        private const val ORBIT_S = 1.4f

        /** The colour [look] is drawn in; null = none of its own: plain white lines, blue while pressed. */
        fun tintOf(look: ButtonLook, action: Color?, accent: Color): Color? = when (look.tint ?: LookTint.ACCENT) {
            LookTint.ACCENT -> accent
            LookTint.ACTION -> action ?: accent
            LookTint.OWN -> look.color?.let(::argb)
        }

        /** [look] plays something from frame to frame after a press or lift. */
        fun animates(look: ButtonLook): Boolean =
            (look.press ?: PressEffect.NONE) != PressEffect.NONE || (look.pressGlow ?: 0f) > 0f || (look.sink ?: 0f) > 0f ||
                (look.hold ?: HoldEffect.STEADY) != HoldEffect.STEADY

        /** How far (dp) [look] draws outside the control: the room its layer needs round it. */
        fun outsideDp(look: ButtonLook): Float {
            val glow = if ((look.glow ?: 0f) > 0f || (look.pressGlow ?: 0f) > 0f) GLOW_DP + 2 else 0f
            val press = when (look.press) {
                PressEffect.PULSE, PressEffect.SPARKS -> 22f
                PressEffect.LOCK_ON -> LOCK_FROM_DP + 2
                else -> 0f
            }
            val shadow = if (look.depth == LookDepth.RAISED) 10f else 0f
            val ring = if (look.hold == HoldEffect.RING) 9f else 0f
            val dial = if (look.outline == LookOutline.DIAL || look.press == PressEffect.ARC) DIAL_DP + 7 else 0f
            return maxOf(glow, press, shadow, maxOf(ring, dial))
        }
    }
}

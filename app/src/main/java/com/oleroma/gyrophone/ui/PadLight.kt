package com.oleroma.gyrophone.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import com.oleroma.gyrophone.core.model.Backlight
import com.oleroma.gyrophone.core.model.ButtonLook
import com.oleroma.gyrophone.core.model.EdgeLight
import com.oleroma.gyrophone.core.model.LookOutline
import com.oleroma.gyrophone.core.model.TouchControl
import com.oleroma.gyrophone.core.model.TouchKind
import com.oleroma.gyrophone.core.model.TouchShape
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Where a control stands on the pad (px), what its light looks like, and its opacity: [alpha] in use, [idle] at rest. [hit]: a finger there is on it. */
internal class LitPlace(
    val control: TouchControl, val rect: Rect, val shown: ShownLook, val alpha: Float = 1f, val idle: Float = alpha,
    val hit: (Offset) -> Boolean = rect::contains,
) {
    val look: ButtonLook get() = shown.look

    /** It lights something when pressed. */
    val lights: Boolean = (look.lightAmount ?: 0f) > 0f &&
        ((look.edgeLight ?: EdgeLight.NONE) != EdgeLight.NONE || (look.backlight ?: Backlight.NONE) != Backlight.NONE)
}

/**
 * The light a pad's controls give off as they are pressed ([ButtonLook.edgeLight], [ButtonLook.backlight]),
 * and a finger on its touchpad ([ButtonLook.touchLight]): under the controls the light behind them
 * ([PadLightBehind]), over them the light on their outlines ([PadLightOver]), which the controls round a
 * lit one catch too. Drawing only, from a press that already went out: it reads touches and never takes one.
 * Frames run while a light moves or fades; a steady one is drawn again only when its finger moves. Main thread only.
 */
internal class PadLights {
    private var spots: Map<String, LightSpot> = emptyMap()
    private val waves = ArrayList<Wave>()
    private val fingers = HashMap<Long, Finger>()
    private var held: Set<String> = emptySet()
    private var touchLight = 0f
    private var touchColor = Color.Unspecified
    private var dp = 1f

    /** The newest frame, and bumped by a finger's move: the two states the drawing reads. */
    private var frame by mutableLongStateOf(0L)
    private var moved by mutableIntStateOf(0)

    /** Bumped when a light starts or begins to fade: the frames run from there until all are still. */
    var wake by mutableIntStateOf(0)
        private set

    /** The pad's controls as they stand now, back first; lights that are on stay on. [touch] 0..1: the light under a touchpad finger, in [color]. */
    fun layout(places: List<LitPlace>, touch: Float, color: Color, density: Float) {
        val old = spots
        dp = density
        spots = places.associate { p -> p.control.id to LightSpot(p, density).also { s -> old[p.control.id]?.let(s::resume) } }
        touchLight = touch
        touchColor = color
        if (touch <= 0f) fingers.clear()
        moved++
        wake++
    }

    /** The controls that are pressed or on now. */
    fun held(ids: Set<String>) {
        if (ids == held) return
        for (id in ids) if (id !in held) spots[id]?.let { s ->
            s.press(fingers.values.firstOrNull { it.on == id }?.at)
            if (s.waves) {
                // Those already out step back, so quick presses don't pile up into a tangle.
                for (w in waves) w.dim *= OLDER
                // Each a little fainter than the one ahead of it.
                var by = 1f
                // Broad ones overlap: many of them share the light one would have.
                if (s.look.backlight == Backlight.SHAPE) by /= 1 + 0.3f * (s.count - 1) * (s.look.waveSoft ?: 0f)
                for (i in 0 until s.count) { send(Wave(s, dp, i * ECHO_MS, by)); by *= ECHO_ALPHA }
            }
        }
        for (id in held) if (id !in ids) spots[id]?.release()
        held = ids
        wake++
    }

    private fun send(w: Wave) {
        if (waves.size == MAX_WAVES) waves.removeAt(0)
        waves += w
    }

    fun down(finger: Long, at: Offset) {
        // The front one of those under it.
        val on = spots.values.lastOrNull { it.hit(at) }
        if (on == null && touchLight <= 0f) return
        fingers[finger] = Finger(on?.id, at)
        if (on == null) wake++
    }

    fun move(finger: Long, at: Offset) {
        val f = fingers[finger] ?: return
        if (f.released >= 0 || (at - f.at).getDistanceSquared() < 1f) return
        f.at = at
        if (f.on == null) moved++
        else spots[f.on]?.let { s ->
            if (s.held && s.look.edgeLight == EdgeLight.FOLLOW) { s.finger = at; moved++ }
        }
    }

    fun up(finger: Long) {
        val f = fingers[finger] ?: return
        if (f.on != null) fingers.remove(finger) else { f.released = SOON; wake++ }
    }

    fun clear() {
        fingers.clear()
        waves.clear()
        held = emptySet()
        for (s in spots.values) s.stop()
        moved++
    }

    /** Something still moves or fades at [now]; what is over is dropped. */
    fun tick(now: Long): Boolean {
        var on = false
        for (s in spots.values) {
            if (s.tick(now)) on = true
            if (s.sendsMore(now)) send(Wave(s, dp, by = AGAIN_ALPHA))
        }
        for (w in waves) w.start(now)
        waves.removeAll { it.run(now) >= 1f }
        val it = fingers.values.iterator()
        while (it.hasNext()) {
            val f = it.next()
            if (f.on != null) continue
            if (f.landed < 0) f.landed = now
            if (f.released == SOON) f.released = now
            if (f.released >= 0 && ms(f.released, now) >= TOUCH_FADE_MS) it.remove()
            else if (f.released >= 0 || ms(f.landed, now) < TOUCH_RISE_MS) on = true
        }
        frame = now
        return on || waves.isNotEmpty()
    }

    /** All that still moves is a held control's slow beat. */
    fun onlyBeats(now: Long): Boolean = waves.isEmpty() && fingers.values.none { it.on == null } && spots.values.none { it.runs(now) && !it.onlyBeats(now) }

    /** The light behind the controls. [push]: how a stick is pushed. */
    fun behind(scope: DrawScope, push: (String) -> Offset) = with(scope) {
        val now = read()
        for (s in spots.values) {
            val level = s.level(now)
            if (level <= 0f || !s.behind) continue
            val stick = s.stick
            val k = if (stick) push(s.id) else Offset.Zero
            val by = if (stick) STICK_REST + (1 - STICK_REST) * min(1f, k.getDistance()) else 1f
            // A stick's stands behind the side it is pushed to.
            val c = s.rect.center + Offset(k.x * s.rect.width, k.y * s.rect.height) * 0.42f
            translate(c.x, c.y) {
                scale(s.glowX, s.glowY, Offset.Zero) { drawCircle(s.glow, UNIT, Offset.Zero, alpha = (s.amount * level * by).coerceIn(0f, 1f)) }
            }
        }
        for (w in waves) if (w.on(now)) {
            val t = w.run(now)
            if (w.outline != null) {
                w.outline.draw(this, w.tone, w.front(t), w.amount * w.strength(t), w.soft, dp)
                continue
            }
            val r = w.front(t)
            translate(w.center.x, w.center.y) {
                scale(r / UNIT, r / UNIT, Offset.Zero) { drawCircle(w.ring, UNIT, Offset.Zero, alpha = w.amount * WAVE_ALPHA * w.strength(t)) }
            }
        }
        for (f in fingers.values) if (f.on == null) {
            val r = TOUCH_DP * dp
            translate(f.at.x, f.at.y) { scale(r / UNIT, r / UNIT, Offset.Zero) { drawCircle(touchGlow(), UNIT, Offset.Zero, alpha = touchLight * f.level(now)) } }
        }
    }

    /** The light on the controls' outlines: the pressed ones' own, and what the others catch of it. */
    fun over(scope: DrawScope, push: (String) -> Offset) = with(scope) {
        val now = read()
        for (s in spots.values) {
            val level = s.level(now)
            if (level <= 0f) continue
            s.edge(this, now, level, if (s.stick) push(s.id) else Offset.Zero)
            val near = (s.look.lightNear ?: 0f) * min(1f, s.amount * NEAR_BOOST) * level
            if (near > 0f && s.behind) catch(s.near, s.rect, NEAR_DP * dp, near, s.id)
        }
        for (w in waves) if (w.on(now) && w.near > 0f) {
            val t = w.run(now)
            val front = w.front(t)
            for (o in spots.values) if (o.id != w.id && !o.held) {
                val d = (w.away(o.rect.center) - front) / (WAVE_WIDE_DP * dp)
                val a = w.near * w.amount * w.strength(t) * exp(-d * d)
                if (a > SEEN) o.rim(this, w.color, a)
            }
        }
        for (f in fingers.values) if (f.on == null) {
            val a = touchLight * f.level(now)
            if (a > SEEN) catch(f.near(touchColor, NEAR_DP * dp), Rect(f.at, 0f), NEAR_DP * dp, a, null)
        }
    }

    private fun read(): Long {
        @Suppress("UNUSED_EXPRESSION") moved
        return frame
    }

    /** The outlines within [reach] of [from] in [light], which fades with the way from it: brightest on the side that faces it. */
    private fun DrawScope.catch(light: Brush, from: Rect, reach: Float, a: Float, but: String?) {
        for (o in spots.values) {
            if (o.id == but || o.held) continue
            val dx = max(0f, max(o.rect.left - from.right, from.left - o.rect.right))
            val dy = max(0f, max(o.rect.top - from.bottom, from.top - o.rect.bottom))
            if (dx * dx + dy * dy < reach * reach) o.rim(this, light, a)
        }
    }

    private var glowColor = Color.Unspecified
    private var glow: Brush? = null
    private fun touchGlow(): Brush = glow?.takeIf { glowColor == touchColor } ?: softLight(touchColor, 0f).also { glow = it; glowColor = touchColor }

    /** A finger: [on] a control, or null = on the touchpad. */
    private class Finger(val on: String?, var at: Offset) {
        var landed = SOON
        var released = -1L
        private var lit: Brush? = null
        private var litAt = Offset.Unspecified

        fun level(now: Long): Float = when {
            landed < 0 -> 0f
            released >= 0 -> fall(ms(released, now) / TOUCH_FADE_MS)
            else -> min(1f, ms(landed, now) / TOUCH_RISE_MS)
        }

        fun near(c: Color, reach: Float): Brush = lit?.takeIf { litAt == at } ?: nearLight(c, at, 0f, reach).also { lit = it; litAt = at }
    }
}

/**
 * [path]'s outline as it grows evenly outward: points along it, each with the way it moves. Where
 * the shape is hollow (a wheel slot's inner edge) it is left open until it has grown past the wheel's hub,
 * then bridged straight, so it never crosses itself; at a sharp corner the points fan out to a curve.
 */
internal class GrowingOutline(path: Path) {
    /** x, y, then the way out from there, for each point. */
    private val points: FloatArray

    /** While open, the points left out at the start and the end; none = it has no hollow. */
    private var skipFirst = 0
    private var skipLast = 0

    /** From here on (px out) the hollow is bridged: under the slot across the hub, where the bridge starts out of sight. */
    private val bridged: Float

    init {
        val m = PathMeasure().apply { setPath(path, false) }
        val all = List(SAMPLES) { m.getPosition(m.length * it / SAMPLES) }
        val round = hull(all)
        // The side that bridges the hollow, put last: its middle is far from the shape's own edge.
        val gap = round.indices.firstOrNull { i ->
            val mid = (round[i] + round[(i + 1) % round.size]) / 2f
            all.minOf { (it - mid).getDistance() } > m.length * HOLLOW
        }
        bridged = if (gap == null) 0f else BRIDGED * path.getBounds().let { min(it.width, it.height) }
        val hull = if (gap == null) round else List(round.size) { round[(gap + 1 + it) % round.size] }
        val out = ArrayList<Float>()
        val n = hull.size
        // Each side's outward direction; the hull runs clockwise on the screen.
        val sides = FloatArray(n) { val d = hull[(it + 1) % n] - hull[it]; atan2(-d.x, d.y) }
        for (i in 0 until n) {
            val before = out.size
            val from = sides[(i + n - 1) % n]
            val turn = (sides[i] - from).mod(2 * PI.toFloat()).let { if (it > PI) it - 2 * PI.toFloat() else it }
            val steps = 1 + (abs(turn) / FAN).toInt()
            for (k in 0..steps) {
                if (steps == 1 && k == 1) continue
                val a = from + turn * if (steps == 1) 0.5f else k / steps.toFloat()
                out += hull[i].x; out += hull[i].y; out += cos(a); out += sin(a)
            }
            // Of the two corners at the bridge only the direction away from it.
            if (gap != null && i == 0) skipFirst = (out.size - before) / 4 - 1
            if (gap != null && i == n - 1) skipLast = (out.size - before) / 4 - 1
        }
        points = out.toFloatArray()
    }

    // One mesh: for each point a row of [ACROSS] corners from the light's inner side to its outer one. Smooth and
    // drawn once, where strokes over each other would show steps and, faint, a wrong tint.
    private val rows = points.size / 4
    private val xy = FloatArray(rows * ACROSS.size * 2)
    private val colors = IntArray(rows * ACROSS.size)

    /** Two triangles for each square of the mesh, the ones between the last point and the first at the end. */
    private val squares = ShortArray(rows * (ACROSS.size - 1) * 6).also { t ->
        var k = 0
        for (i in 0 until rows) for (j in 0 until ACROSS.size - 1) {
            val a = i * ACROSS.size + j
            val b = (i + 1) % rows * ACROSS.size + j
            t[k++] = a.toShort(); t[k++] = b.toShort(); t[k++] = (a + 1).toShort()
            t[k++] = b.toShort(); t[k++] = (b + 1).toShort(); t[k++] = (a + 1).toShort()
        }
    }
    private val shades = IntArray(ACROSS.size)

    /** Light in [c] along the outline [by] px further out: [soft] 0 a fine line, 1 broad and blurred. */
    fun draw(scope: DrawScope, c: Color, by: Float, a: Float, soft: Float, dp: Float) {
        if (a <= SEEN) return
        val wide = (2.5f + 30 * soft) * dp
        val peak = a * (0.7f - 0.35f * soft)
        for (j in ACROSS.indices) shades[j] = c.copy(alpha = (peak * LIT[j]).coerceIn(0f, 1f)).toArgb()
        var v = 0
        for (i in points.indices step 4) for (j in ACROSS.indices) {
            // Never back over the control's own edge: a new wave comes out from under it.
            val d = max(0f, by + ACROSS[j] * wide)
            xy[v * 2] = points[i] + points[i + 2] * d
            xy[v * 2 + 1] = points[i + 1] + points[i + 3] * d
            colors[v++] = shades[j]
        }
        val open = by < bridged
        val row = (ACROSS.size - 1) * 6
        val first = if (open) skipFirst else 0
        val count = if (open) rows - 1 - skipFirst - skipLast else rows
        scope.drawContext.canvas.nativeCanvas.drawVertices(
            android.graphics.Canvas.VertexMode.TRIANGLES, xy.size, xy, 0, null, 0, colors, 0, squares, first * row, count * row, MESH_PAINT,
        )
    }

    private companion object {
        const val SAMPLES = 96

        /** A bridge's middle is at least this far from the edge, of the outline's length: more than half the way between two samples. */
        const val HOLLOW = 0.012f

        /** Of the shape's short side. */
        const val BRIDGED = 1.12f

        /** Points at a corner are at most this far apart in direction (radians). */
        const val FAN = 0.12f

        /** Across the light: where the mesh's corners are (of its half width) and how lit. */
        val ACROSS = floatArrayOf(-1f, -0.62f, -0.36f, -0.14f, 0f, 0.14f, 0.36f, 0.62f, 1f)
        val LIT = floatArrayOf(0f, 0.12f, 0.45f, 0.88f, 1f, 0.88f, 0.45f, 0.12f, 0f)
        val MESH_PAINT by lazy(LazyThreadSafetyMode.NONE) { android.graphics.Paint() }

        /** The convex outline round [all], clockwise on the screen. */
        fun hull(all: List<Offset>): List<Offset> {
            val sorted = all.distinct().sortedWith(compareBy({ it.x }, { it.y }))
            if (sorted.size < 3) return sorted
            fun half(of: List<Offset>): List<Offset> {
                val h = ArrayList<Offset>()
                for (p in of) {
                    while (h.size >= 2) {
                        val a = h[h.size - 1] - h[h.size - 2]
                        val b = p - h[h.size - 1]
                        if (a.x * b.y - a.y * b.x > 0) break
                        h.removeAt(h.size - 1)
                    }
                    h += p
                }
                return h.dropLast(1)
            }
            return half(sorted) + half(sorted.reversed())
        }
    }
}

/** A ring of light on its way out over the pad, or an outline of its control's shape ([outline]). [late] ms after the press, [by] as bright. */
private class Wave(s: LightSpot, dp: Float, private val late: Float = 0f, by: Float = 1f) {
    val id = s.id
    val center = s.rect.center
    val outline = if (s.look.backlight == Backlight.SHAPE) s.outline else null
    private val rect = s.rect
    val tone = s.color
    val color = SolidColor(tone)
    val amount = s.amount * by
    val near = s.look.lightNear ?: 0f
    var dim = 1f
    private var at = SOON
    private val from = if (outline != null) 0f else min(s.rect.width, s.rect.height) / 2
    private val reach = (s.look.waveReach ?: 1).coerceIn(1, ButtonLook.MAX_WAVE_REACH).toFloat()
    private val far = from + reach * dp
    private val lasts = reach / (WAVE_DP_S * (s.look.waveSpeed ?: 1f).coerceAtLeast(ButtonLook.MIN_WAVE_SPEED)) * 1000
    val soft = (s.look.waveSoft ?: 0f).coerceIn(0f, 1f)
    val ring: Brush by lazy(LazyThreadSafetyMode.NONE) {
        val out = 0.03f + 0.5f * soft
        val peak = 1 - out
        val inside = peak - min(peak, 0.06f + 0.9f * soft)
        fun at(k: Float) = s.color.copy(alpha = k)
        Brush.radialGradient(
            inside to at(0f), (inside + 2 * peak) / 3 to at(0.18f), peak to at(0.8f - 0.35f * soft), peak + out * 0.45f to at(0.28f), 1f to at(0f),
            center = Offset.Zero, radius = UNIT,
        )
    }

    fun start(now: Long) {
        if (at < 0) at = now + (late * 1e6f).toLong()
    }

    /** It has left. */
    fun on(now: Long): Boolean = at in 0..now
    fun run(now: Long): Float = if (at < 0) 0f else ms(at, now) / lasts

    /** How far [p] is from where it started, as [front] counts it. */
    fun away(p: Offset): Float = if (outline == null) (p - center).getDistance()
    else Offset(max(0f, abs(p.x - center.x) - rect.width / 2), max(0f, abs(p.y - center.y) - rect.height / 2)).getDistance()
    fun front(t: Float): Float = from + (far - from) * (1 - (1 - t) * (1 - t))
    fun strength(t: Float): Float = fall(t) * dim
}

/** One control's light. Its paths and brushes are made on its first use: a pad mostly has a few lit. */
private class LightSpot(place: LitPlace, private val dp: Float) {
    val id = place.control.id
    val rect = place.rect
    val look = place.look
    val hit = place.hit
    private val idle = place.idle
    val lights = place.lights
    val stick = place.control.kind == TouchKind.STICK
    val lasts = max(1, look.lightMs ?: 1).toFloat()
    val amount = (look.lightAmount ?: 0f) * place.alpha
    val color = look.lightColor?.let(::argb) ?: look.pressColor?.let(::argb) ?: ControlPainter.tintOf(look, place.shown.action, place.shown.accent) ?: ControlPainter.PRESSED
    private val bright = shade(color, 0.45f)
    private val shape = if (stick) TouchShape.CIRCLE else place.control.shape
    private val turn = place.control.turn

    /** It lights the pad round it. */
    val behind = lights && look.backlight != Backlight.NONE

    /** It sends light out over the pad. */
    val waves = lights && (look.backlight == Backlight.WAVE || look.backlight == Backlight.SHAPE)
    val outline: GrowingOutline by lazy(LazyThreadSafetyMode.NONE) { GrowingOutline(controlPath(shape, turn, look.rounding ?: 0f, rect)) }
    val count = (look.waveCount ?: 1).coerceIn(1, ButtonLook.MAX_WAVES)
    private val more = waves && look.waveHold != false
    private var sent = 0

    /** Held long enough for one more outline; asked once a frame. */
    fun sendsMore(now: Long): Boolean {
        if (!held || pressed < 0 || !more) return false
        val due = (ms(pressed, now) / AGAIN_MS).toInt()
        return (due > sent).also { sent = due }
    }

    var held = false
        private set

    /** Where the finger is (px on the pad); unspecified = none, or a stick's. */
    var finger = Offset.Unspecified
    private var pressed = -1L
    private var released = -1L

    /** 0..1: built up by quick presses, so a burst glows more than a single one. */
    private var heat = 0f

    private val part = if (stick) 0.25f else 0.5f
    val glowX = (rect.width * part + GLOW_REACH_DP * dp) / UNIT
    val glowY = (rect.height * part + GLOW_REACH_DP * dp) / UNIT
    val glow: Brush by lazy(LazyThreadSafetyMode.NONE) { softLight(color, if (stick) 0f else min(rect.width / 2 / (glowX * UNIT), rect.height / 2 / (glowY * UNIT))) }
    val near: Brush by lazy(LazyThreadSafetyMode.NONE) { nearLight(color, rect.center, max(rect.width, rect.height) / 2, NEAR_DP * dp) }

    private val rimPath: Path by lazy(LazyThreadSafetyMode.NONE) {
        val inset = if (look.outline == LookOutline.NONE) 0f else (look.outlineWidth ?: 2f) * dp / 2
        controlPath(shape, turn, look.rounding ?: 0f, rect.deflate(min(inset, min(rect.width, rect.height) / 4)))
    }
    private val measure by lazy(LazyThreadSafetyMode.NONE) { PathMeasure().apply { setPath(rimPath, false) } }
    private val piece = Path()
    private val core = Stroke(max(1.5f, look.outlineWidth ?: 0f) * dp, cap = StrokeCap.Round, join = StrokeJoin.Round)
    private val soft = Stroke(6 * dp, cap = StrokeCap.Round, join = StrokeJoin.Round)
    private val catchLine = Stroke(1.5f * dp, join = StrokeJoin.Round)

    /** Along the outline, the point nearest the finger; -1 = not worked out for this press. */
    private var start = -1f
    private var spotlight: Brush? = null
    private var spotlightAt = Offset.Unspecified

    /** [o]'s light goes on here (the pad was laid out anew). */
    fun resume(o: LightSpot) {
        held = o.held; pressed = o.pressed; released = o.released; heat = o.heat; sent = o.sent
        if (o.rect == rect) finger = o.finger
    }

    fun press(at: Offset?) {
        val since = if (pressed > 0 && released > 0) ms(pressed, released) + 1 else HEAT_MS
        heat = min(1f, (if (pressed > 0) heat * exp(-since / HEAT_MS) else 0f) + 0.2f)
        held = true
        sent = 0
        pressed = SOON
        released = -1L
        finger = at ?: Offset.Unspecified
        start = -1f
    }

    fun release() {
        if (!held) return
        held = false
        released = SOON
    }

    fun stop() {
        held = false
        pressed = -1L
        released = -1L
    }

    /** Takes [now] for a press or lift that waits for its frame; whether it needs another. */
    fun tick(now: Long): Boolean {
        if (!lights) return false
        if (pressed == SOON) pressed = now
        if (released == SOON) released = now
        return runs(now)
    }

    fun runs(now: Long): Boolean = when {
        !lights || pressed < 0 -> false
        held -> ms(pressed, now) < max(lasts, RISE_MS) || look.backlight == Backlight.BEAT || more
        released < 0 -> true
        else -> ms(released, now) < lasts
    }

    fun onlyBeats(now: Long): Boolean = held && look.backlight == Backlight.BEAT && ms(pressed, now) >= lasts

    /** How lit it is now. */
    fun level(now: Long): Float {
        if (!lights || pressed < 0) return 0f
        if (held || released < 0) return lit(ms(pressed, now))
        // Even a tap shorter than the rise shows its whole light, then fades.
        return lit(max(ms(pressed, released), RISE_MS)) * fall(ms(released, now) / lasts)
    }

    private fun lit(t: Float): Float {
        val up = min(1f, (t + FIRST_MS) / RISE_MS)
        val settle = fall((t - RISE_MS) / lasts)
        val k = when (look.backlight) {
            Backlight.PULSE -> 0.42f + 0.58f * settle
            Backlight.WAVE, Backlight.SHAPE -> 0.35f + 0.35f * settle
            Backlight.BEAT -> 0.38f + 0.62f * max(settle, beat(t))
            else -> 0.6f
        }
        return up * k * (0.85f + 0.3f * heat)
    }

    /** Two swells close together, then a rest. */
    private fun beat(t: Float): Float {
        val x = t.mod(BEAT_MS) / BEAT_MS
        fun swell(at: Float, wide: Float) = exp(-((x - at) / wide).let { it * it })
        return max(swell(0.12f, 0.07f), 0.6f * swell(0.34f, 0.08f)) + swell(1.12f, 0.07f)
    }

    /** Its outline caught in someone else's [light]. */
    fun rim(scope: DrawScope, light: Brush, a: Float) = scope.drawPath(rimPath, light, alpha = (a * idle).coerceIn(0f, 1f), style = catchLine)

    fun edge(scope: DrawScope, now: Long, level: Float, push: Offset) = with(scope) {
        val effect = look.edgeLight ?: EdgeLight.NONE
        if (effect == EdgeLight.NONE) return@with
        // Its own fade: the backlight's settling is not the outline's.
        val fade = if (held || released < 0) 1f else fall(ms(released, now) / lasts)
        val on = min(1f, amount * 1.25f)
        val a = on * fade
        val t = ms(pressed, now) / (lasts * RUN_PART)
        when (effect) {
            EdgeLight.NONE -> Unit
            EdgeLight.RUN -> {
                val half = measure.length / 2
                val head = half * (1 - fall(t))
                if (t >= 1f) line(rimPath, a * EDGE_STAYS)
                else {
                    val from = start(push)
                    line(part(from - head, from + head), a * EDGE_STAYS)
                    // Bright heads with a tail that thins out behind them.
                    val tail = half * 0.3f
                    val bright = a * (1 - EDGE_STAYS * t)
                    for (i in 1..TAIL) {
                        val back = max(0f, head - tail * i / TAIL)
                        line(part(from + back, from + head), bright / TAIL)
                        line(part(from - head, from - back), bright / TAIL)
                    }
                }
            }
            EdgeLight.GLINT -> {
                val g = ms(pressed, now) / lasts
                if (g < 1f) {
                    val at = start(push) + measure.length * (g * g * (3 - 2 * g))
                    val strength = on * min(1f, (1 - g) * 3)
                    for (i in 1..TAIL) (measure.length * 0.13f * i / TAIL).let { w -> line(part(at - w, at + w), strength / TAIL) }
                }
            }
            EdgeLight.FLARE -> line(rimPath, a * (0.4f + 0.6f * fall(ms(pressed, now) / lasts)))
            EdgeLight.FOLLOW -> {
                val at = where(push)
                val light = spotlight?.takeIf { spotlightAt == at } ?: Brush.radialGradient(
                    0f to bright, 0.4f to color.copy(alpha = 0.7f), 1f to color.copy(alpha = 0.12f),
                    center = at, radius = max(max(rect.width, rect.height) * 0.75f, 24 * dp),
                ).also { spotlight = it; spotlightAt = at }
                val up = min(1f, (ms(pressed, now) + FIRST_MS) / RISE_MS)
                drawPath(rimPath, light, alpha = a * up * 0.3f, style = soft)
                drawPath(rimPath, light, alpha = a * up, style = core)
            }
        }
    }

    private fun DrawScope.line(p: Path, a: Float) {
        drawPath(p, color, alpha = (a * 0.28f).coerceIn(0f, 1f), style = soft)
        drawPath(p, bright, alpha = a.coerceIn(0f, 1f), style = core)
    }

    /** Where its light starts: under the finger, on a stick the side it is pushed to, else its top. */
    private fun where(push: Offset): Offset = when {
        stick && push.getDistanceSquared() > 0.01f -> rect.center + push / push.getDistance() * (rect.width / 2)
        !stick && finger != Offset.Unspecified -> finger
        else -> rect.topCenter
    }

    private fun start(push: Offset): Float {
        if (start >= 0f) return start
        val to = where(push)
        var best = Float.MAX_VALUE
        for (i in 0 until START_STEPS) {
            val d = measure.length * i / START_STEPS
            val away = (measure.getPosition(d) - to).getDistanceSquared()
            if (away < best) { best = away; start = d }
        }
        return max(0f, start)
    }

    /** The outline from [a] to [b] along it, over its end where need be. */
    private fun part(a: Float, b: Float): Path = piece.apply {
        reset()
        val length = measure.length
        val from = a.mod(length)
        val to = from + min(b - a, length)
        measure.getSegment(from, min(to, length), this, true)
        if (to > length) measure.getSegment(0f, to - length, this, true)
    }
}

private fun ms(from: Long, now: Long): Float = max(0L, now - from) / 1e6f

/** 1 to 0 as [x] goes 0 to 1, quick at first. */
private fun fall(x: Float): Float = (1 - x.coerceIn(0f, 1f)).let { it * it }

/** Light round something that reaches to [edge] (0..1) of it: a circle of radius [UNIT]. */
private fun softLight(c: Color, edge: Float): Brush = Brush.radialGradient(
    0f to c.copy(alpha = 0.62f), max(edge, 0.05f) to c.copy(alpha = 0.55f), edge + (1 - edge) * 0.3f to c.copy(alpha = 0.26f),
    edge + (1 - edge) * 0.62f to c.copy(alpha = 0.08f), 1f to c.copy(alpha = 0f),
    center = Offset.Zero, radius = UNIT,
)

/** The light others catch from something [own] px in radius at [at]. */
private fun nearLight(c: Color, at: Offset, own: Float, reach: Float): Brush {
    val r = own + reach
    val e = own / r
    return Brush.radialGradient(0f to c, max(e, 0.02f) to c, e + (1 - e) * 0.45f to c.copy(alpha = 0.35f), 1f to c.copy(alpha = 0f), center = at, radius = r)
}

/** The light behind the controls, in a layer of its own under them. */
@Composable
internal fun PadLightBehind(lights: PadLights, push: (String) -> Offset, modifier: Modifier = Modifier) {
    LaunchedEffect(lights, lights.wake) {
        var now = withFrameNanos { it }
        while (lights.tick(now)) {
            // A slow beat looks the same at a few dozen frames a second.
            if (lights.onlyBeats(now)) delay(BEAT_FRAME_MS)
            now = withFrameNanos { it }
        }
    }
    Canvas(modifier.graphicsLayer {}) { lights.behind(this, push) }
}

/** The light on the controls' outlines, over them. */
@Composable
internal fun PadLightOver(lights: PadLights, push: (String) -> Offset, modifier: Modifier = Modifier) =
    Canvas(modifier.graphicsLayer {}) { lights.over(this, push) }

/** Tells [lights] where the fingers are, before the pad's own handlers and consuming nothing. */
internal fun Modifier.lightTouches(lights: PadLights, enabled: Boolean): Modifier = if (!enabled) this else pointerInput(lights) {
    awaitPointerEventScope {
        while (true) for (c in awaitPointerEvent(PointerEventPass.Initial).changes) when {
            c.pressed && !c.previousPressed -> lights.down(c.id.value, c.position)
            !c.pressed && c.previousPressed -> lights.up(c.id.value)
            c.pressed && c.position != c.previousPosition -> lights.move(c.id.value, c.position)
        }
    }
}

/** A press or lift that takes the next frame's time. */
private const val SOON = Long.MIN_VALUE + 1

/** The radius lights are made at; they are drawn scaled from it. */
private const val UNIT = 256f
private const val GLOW_REACH_DP = 64f
private const val NEAR_DP = 130f
private const val NEAR_BOOST = 2.4f
private const val TOUCH_DP = 84f
private const val TOUCH_RISE_MS = 90f
private const val TOUCH_FADE_MS = 380f
private const val RISE_MS = 50f

/** The first frame is lit already: a press must not wait for its light. */
private const val FIRST_MS = 25f
private const val HEAT_MS = 900f
private const val BEAT_MS = 1100f
private const val BEAT_FRAME_MS = 24L

/** The part of the light's time it takes round the outline. */
private const val RUN_PART = 0.75f
private const val EDGE_STAYS = 0.5f
private const val TAIL = 4
private const val START_STEPS = 72
private const val STICK_REST = 0.35f
private const val WAVE_WIDE_DP = 42f
private const val WAVE_ALPHA = 0.4f
/** A wave's usual speed, dp a second (quick at first, slower as it fades). */
private const val WAVE_DP_S = 220f

/** When the next wave follows, and how often a held control sends one. */
private const val OLDER = 0.5f
private const val ECHO_MS = 130f
private const val ECHO_ALPHA = 0.7f
private const val AGAIN_MS = 900f
private const val AGAIN_ALPHA = 0.7f
private const val MAX_WAVES = 24
private const val SEEN = 0.01f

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
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

private val ButtonLook.sendsWaves get() = backlight == Backlight.WAVE || backlight == Backlight.SHAPE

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
    private val water = PadWaves()

    /** The waves a finger on the touchpad makes; null = none. */
    private var stirs: WaveLook? = null

    /** The water moves. */
    private var waving = false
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

    /** The pad's controls as they stand now, back first; lights that are on stay on. [touch] 0..1: the light under a touchpad finger, in [color]; it makes waves too where the pad's own look ([look]) does. */
    fun layout(places: List<LitPlace>, touch: Float, color: Color, density: Float, look: ButtonLook? = null) {
        val old = spots
        dp = density
        spots = places.associate { p -> p.control.id to LightSpot(p, density).also { s -> old[p.control.id]?.let(s::resume) } }
        touchLight = touch
        touchColor = color
        stirs = look?.takeIf { touch > 0f && it.sendsWaves }?.let { WaveLook.of(it, color) }
        water.layout(spots.mapValues { it.value.rect }, density)
        if (touch <= 0f) fingers.clear()
        moved++
        wake++
    }

    /** The controls that are pressed or on now. */
    fun held(ids: Set<String>) {
        if (ids == held) return
        for (id in ids) if (id !in held) spots[id]?.let { s ->
            s.press(fingers.values.firstOrNull { it.on == id }?.at)
            s.wave?.let { water.press(id, it, s.count, s.amount, s::outline) }
        }
        for (id in held) if (id !in ids) spots[id]?.release()
        held = ids
        wake++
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
        water.clear()
        held = emptySet()
        for (s in spots.values) s.stop()
        moved++
    }

    /** Something still moves or fades at [now]; what is over is dropped. */
    fun tick(now: Long): Boolean {
        var on = false
        for (s in spots.values) {
            if (s.tick(now)) on = true
            if (s.sendsMore(now)) s.wave?.let { water.press(s.id, it, 1, s.amount * AGAIN_HIGH, s::outline) }
        }
        val it = fingers.values.iterator()
        while (it.hasNext()) {
            val f = it.next()
            if (f.on != null) continue
            f.stirred { from -> stirs?.let { water.stir(it, from, f.at, touchLight * STIR_HIGH) } }
            if (f.landed < 0) f.landed = now
            if (f.released == SOON) f.released = now
            if (f.released >= 0 && ms(f.released, now) >= TOUCH_FADE_MS) it.remove()
            else if (f.released >= 0 || ms(f.landed, now) < TOUCH_RISE_MS) on = true
        }
        waving = water.tick(now)
        frame = now
        return on || waving
    }

    /** All that still moves is a held control's slow beat. */
    fun onlyBeats(now: Long): Boolean = !waving && fingers.values.none { it.on == null } && spots.values.none { it.runs(now) && !it.onlyBeats(now) }

    /** The light behind the controls. [push]: how a stick is pushed. */
    fun behind(scope: DrawScope, push: (String) -> Offset) = with(scope) {
        val now = read()
        water.resize(size)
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
        water.draw(this)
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
        water.caught { id, light, a -> spots[id]?.let { if (!it.held) it.rim(this, light, min(1f, a)) } }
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
        private var was = at

        /** It moved since the last frame, from there. */
        fun stirred(from: (Offset) -> Unit) {
            if (released < 0 && at != was) { from(was); was = at }
        }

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

    /** The waves it makes in the water behind the pad; null = none. */
    val wave: WaveLook? = if (lights && look.sendsWaves) WaveLook.of(look, color) else null

    /** What they leave from, x and y in dp: its own outline, or the circle in its middle. */
    fun outline(): FloatArray {
        val from = if (look.backlight == Backlight.SHAPE) rect else Rect(rect.center, min(rect.width, rect.height) / 2)
        val m = PathMeasure().apply { setPath(controlPath(if (from == rect) shape else TouchShape.CIRCLE, turn, look.rounding ?: 0f, from), false) }
        return FloatArray(2 * OUTLINE_POINTS).also { for (i in 0 until OUTLINE_POINTS) m.getPosition(m.length * i / OUTLINE_POINTS).let { p -> it[2 * i] = p.x / dp; it[2 * i + 1] = p.y / dp } }
    }
    val count = (look.waveCount ?: 1).coerceIn(1, ButtonLook.MAX_WAVES)
    private val more = wave != null && look.waveHold != false
    private var sent = 0

    /** Held long enough for one more wave; asked once a frame. */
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

/** How often a held control sends one more wave, and how high it and a finger's are, of a press's. */
private const val AGAIN_MS = 900f
private const val AGAIN_HIGH = 0.7f
private const val STIR_HIGH = 0.5f
private const val OUTLINE_POINTS = 96
private const val SEEN = 0.01f

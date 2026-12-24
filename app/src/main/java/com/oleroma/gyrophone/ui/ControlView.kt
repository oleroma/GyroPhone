package com.oleroma.gyrophone.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oleroma.gyrophone.core.model.ButtonLook
import com.oleroma.gyrophone.core.model.LabelStyle
import com.oleroma.gyrophone.core.model.LookDepth
import com.oleroma.gyrophone.core.model.LookFill
import com.oleroma.gyrophone.core.model.LookOutline
import com.oleroma.gyrophone.core.model.LookTint
import com.oleroma.gyrophone.core.model.PressEffect
import com.oleroma.gyrophone.core.model.TouchControl
import com.oleroma.gyrophone.core.model.TouchKind
import com.oleroma.gyrophone.core.model.TouchShape
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.min

/** A control's look with every level resolved, and the colour of what it sends ([com.oleroma.gyrophone.core.model.ActionColors]) and the app's [accent]. */
internal class ShownLook(val look: ButtonLook, action: Color?, val accent: Color) {
    /** Kept only where the look uses it, so a layer that sends something else leaves the others' looks equal. */
    val action: Color? = action.takeIf { look.tint == LookTint.ACTION }

    /** Equal looks share a painter: the pad works its looks out again whenever its mappings change. */
    override fun equals(other: Any?): Boolean = other is ShownLook && other.look == look && other.action == action && other.accent == accent
    override fun hashCode(): Int = 31 * look.hashCode() + accent.hashCode()

    /** The room its glow and effects need round it. */
    val outside: Dp = ControlPainter.outsideDp(look).dp

    /** It has a colour or a body of its own, so a stick gets a cap instead of the plain dot. */
    val styled: Boolean = ControlPainter.tintOf(look, action, accent) != null ||
        (look.depth ?: LookDepth.FLAT) != LookDepth.FLAT || (look.fill ?: LookFill.NONE) != LookFill.NONE

    /** A stick's base: a darker well its cap stands in. */
    val well: ButtonLook = if (!styled) look else look.copy(
        depth = if ((look.depth ?: LookDepth.FLAT) == LookDepth.FLAT) LookDepth.FLAT else LookDepth.SUNKEN,
        fillAlpha = (look.fillAlpha ?: 1f) * 0.35f, sink = 0f,
        press = look.press?.takeIf { it == PressEffect.PULSE || it == PressEffect.SWEEP } ?: PressEffect.NONE,
    )
}

/**
 * A pad control in play or edit mode, [shown] as its look says: lit in [selectedTint] while selected
 * (edit mode), else as it is [pressed] or [latched] now, labelled with what it sends now
 * ([liveLabel]) or its [label]. Those are read here (each through a derived state of its own), so a
 * press or lift recomposes only the controls it changes, not the pad. Its effects run only from a
 * press until they have faded, read while drawing: a control at rest costs no frames.
 *
 * It takes [ShownLook.outside] more on every side than its size, for what is drawn past its edge.
 */
@Composable
internal fun LiveControl(
    control: TouchControl,
    shown: ShownLook,
    editing: Boolean,
    label: String,
    selectedTint: Color?,
    pressed: () -> Boolean,
    latched: () -> Boolean,
    /** Its toggle sync's colour ([toggleSyncTints]): its outline, and its fill while on. */
    syncTint: Color? = null,
    liveLabel: () -> String?,
    widthDp: Dp,
    heightDp: Dp,
    knob: () -> Offset,
    knobRadiusPx: Float,
    /** Where the finger that pressed it landed, from its top left (px); null = not a finger. */
    spot: () -> Offset? = { null },
    modifier: Modifier = Modifier,
    /** Nothing covers it: its effects may run. */
    visible: Boolean = true,
) {
    val isPressed by remember(control.id, editing) { derivedStateOf { !editing && pressed() } }
    val isLatched by remember(control.id, editing) { derivedStateOf { !editing && latched() } }
    // The newest lambda: it holds the value bars of the last recomposition (none once "Show mappings on buttons" is off).
    val liveLabelNow by rememberUpdatedState(liveLabel)
    val live by remember(control.id, editing) { derivedStateOf { if (editing) null else liveLabelNow() } }
    val look = shown.look
    val held = isPressed || isLatched
    // Fresh after edit mode, which has no presses: an effect cut short by it must not stay lit.
    val times = remember(control.id, editing) { PressTimes() }
    var frame by remember(control.id) { mutableLongStateOf(0L) }
    val spotNow by rememberUpdatedState(spot)
    val state = remember(selectedTint, isPressed, isLatched, syncTint, look) {
        ControlState(
            lit = when {
                selectedTint != null -> selectedTint
                isPressed -> PRESSED_BY_LOOK
                isLatched -> syncTint ?: if (shown.styled || look.pressColor != null) PRESSED_BY_LOOK else LATCHED
                else -> null
            },
            rim = if (selectedTint == null && !held) syncTint?.copy(alpha = 0.8f) else null,
        )
    }
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    val painters = remember(shown, control.shape, control.turn, density) { PainterCache(shown, control, density) }
    if (ControlPainter.animates(look) && !editing && visible) {
        LaunchedEffect(held, painters) {
            val start = withFrameNanos { it }
            // Only a press or a lift starts an effect: a new look or size goes on from where it was.
            if (held && !times.down) times.press(start, spotNow() ?: Offset.Unspecified)
            else if (!held && times.down) times.released = start
            frame = start
            var now = start
            while (painters.last?.running(times, held, now) == true) {
                // Slow breathing looks the same at a few dozen frames a second.
                if (painters.last?.onlyBreathes(times, held, now) == true) delay(BREATH_FRAME_MS)
                now = withFrameNanos { it }
                frame = now
            }
        }
    }
    val stick = control.kind == TouchKind.STICK
    Box(
        modifier
            .padding(shown.outside)
            .size(widthDp, heightDp)
            .drawWithCache {
                val p = painters.of(size)
                val shownState = p?.let { state.over(it) }
                onDrawBehind { if (p != null && shownState != null) p.draw(this, shownState, times, frame) }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (stick) StickKnob(shown, state, knob, knobRadiusPx, widthDp, density)
        val sinks = (look.sink ?: 0f) > 0f
        // The label shrinks to fit (a circle's inside is narrower than its width), so a long one
        // ("Shift", "Ratchet") on a small key stays readable instead of ending in "…".
        val inset = labelInset(control, widthDp)
        val style = MaterialTheme.typography.labelLarge
        val showsLive = live != null
        val color = look.labelColor?.let(::argb) ?: when {
            look.fill == LookFill.DEEP -> if (held) Color.White else DEEP_LABEL
            shown.styled -> GpColor.text
            else -> Color.White
        }
        val labelStyle = remember(style, look, showsLive, held && look.fill == LookFill.DEEP) {
            val weight = if (showsLive || look.labelBold == true || (held && look.fill == LookFill.DEEP)) FontWeight.Bold else style.fontWeight
            if (look.labelStyle != LabelStyle.TECH) style.copy(fontWeight = weight)
            else style.copy(fontWeight = weight, fontFamily = GP_MONO, letterSpacing = 0.6.sp)
        }
        val largest = style.fontSize * (look.labelScale ?: 1f)
        BasicText(
            live ?: label,
            color = { if (showsLive) LIVE_LABEL_COLOR else color },
            maxLines = 1,
            overflow = TextOverflow.Clip,
            style = labelStyle,
            autoSize = TextAutoSize.StepBased(minFontSize = MIN_LABEL_SP.sp, maxFontSize = largest, stepSize = 0.5.sp),
            modifier = Modifier
                // On a dial stick's hub, and moves with it.
                .then(if (!stick || look.fill != LookFill.DEEP) Modifier else Modifier.graphicsLayer {
                    val k = knob()
                    translationX = k.x * knobRadiusPx; translationY = k.y * knobRadiusPx
                })
                .then(if (!sinks) Modifier else Modifier.graphicsLayer {
                    // Sinks with the body.
                    val k = 1f - (look.sink ?: 0f) * ButtonLook.MAX_SINK * (if (state.lit != null) 1f else 0f)
                    scaleX = k; scaleY = k
                })
                .padding(horizontal = inset),
        )
    }
}

/** Between two frames of a held control that only breathes. */
private const val BREATH_FRAME_MS = 24L

/** A control lit in its look's own press colour, which only its painter knows. */
private val PRESSED_BY_LOOK = Color(0x01020304)
private val LATCHED = Color(0xFF8FE39A)

private fun ControlState.over(p: ControlPainter): ControlState = if (lit == PRESSED_BY_LOOK) ControlState(p.pressColor, rim) else this

/** A control's painter, made again only when its size changes; none while it has no size (the pad is being laid out). */
private class PainterCache(private val shown: ShownLook, private val control: TouchControl, private val density: Float) {
    var last: ControlPainter? = null
        private set
    private var size = Size.Unspecified

    fun of(s: Size): ControlPainter? {
        if (s.isEmpty()) return null
        last?.takeIf { size == s }?.let { return it }
        // A stick is round whatever its shape says.
        val stick = control.kind == TouchKind.STICK
        val shape = if (stick) TouchShape.CIRCLE else control.shape
        size = s
        return ControlPainter(if (stick) shown.well else shown.look, shape, control.turn, s, density, shown.action, shown.accent).also { last = it }
    }
}

/** How far from its sides [c]'s label stays: the shapes narrower at the middle than their width leave less for it. */
private fun labelInset(c: TouchControl, width: Dp): Dp = when {
    c.kind == TouchKind.STICK || c.shape == TouchShape.CIRCLE -> width * 0.15f + 2.dp
    c.shape == TouchShape.DIAMOND || c.shape == TouchShape.TRIANGLE -> width * 0.24f
    c.shape == TouchShape.HEXAGON || c.shape == TouchShape.SLANT || c.shape == TouchShape.PILL -> width * 0.12f + 2.dp
    else -> 4.dp
}

/**
 * A stick's knob, at [knob] (read while drawing only, so stick motion recomposes nothing). With a look
 * of its own it is a cap in the same material, and the rim lights up on the side it is pushed to.
 */
@Composable
private fun StickKnob(shown: ShownLook, state: ControlState, knob: () -> Offset, radiusPx: Float, widthDp: Dp, density: Float) {
    if (!shown.styled) {
        val tint = state.lit?.takeIf { it != PRESSED_BY_LOOK } ?: if (state.lit != null) ControlPainter.PRESSED else state.rim ?: ControlPainter.REST_LINE
        Box(Modifier.size(widthDp / 2.5f).drawBehind {
            val k = knob()
            translate(k.x * radiusPx, k.y * radiusPx) { drawCircle(tint.copy(alpha = 0.6f)) }
        })
        return
    }
    if (shown.look.fill == LookFill.DEEP) {
        DeepKnob(shown, knob, radiusPx, widthDp, density)
        return
    }
    val cap = remember(shown) {
        val l = shown.look
        ShownLook(
            l.copy(
                fill = if ((l.fill ?: LookFill.NONE) == LookFill.NONE) LookFill.SOLID else l.fill,
                fillAlpha = maxOf(l.fillAlpha ?: 0f, CAP_ALPHA), outline = LookOutline.SOLID, glow = 0f, pressGlow = 0f, sink = 0f,
            ),
            shown.action, shown.accent,
        )
    }
    val times = remember { PressTimes() }
    // Kept over recompositions (each touch and lift): only another size or look makes them again.
    val caps = remember(cap, density) { CapCache(cap, density) }
    Box(
        // A layer of its own, so stick motion doesn't draw the base and label again.
        Modifier.size(widthDp).graphicsLayer {}.drawWithCache {
            val s = size.minDimension
            val painter = caps.of(s)
            val side = caps.side
            onDrawBehind {
                if (painter == null || side == null) return@onDrawBehind
                val k = knob()
                val push = min(1f, k.getDistance())
                if (push > 0.02f) {
                    val angle = atan2(k.y, k.x) * 180 / PI.toFloat()
                    val c = painter.pressColor
                    val w = s * 0.045f
                    drawArc(side, angle - LIT_SIDE, 2 * LIT_SIDE, true, alpha = push)
                    drawArc(c.copy(alpha = push), angle - LIT_SIDE, 2 * LIT_SIDE, false, Offset(w / 2, w / 2), Size(s - w, s - w), style = Stroke(w, cap = StrokeCap.Round))
                }
                translate(k.x * radiusPx + s / 2 - s / 4.8f, k.y * radiusPx + s / 2 - s / 4.8f) { painter.draw(this, AT_REST, times, 0L) }
            }
        },
    )
}

/**
 * A stick in the Dial look: a hub with a small reticle, and while it is pushed the slot of the ring on
 * that side lit as an action wheel's is, with a pointer on the hub.
 */
@Composable
private fun DeepKnob(shown: ShownLook, knob: () -> Offset, radiusPx: Float, widthDp: Dp, density: Float) {
    Box(
        Modifier.size(widthDp).graphicsLayer {}.drawWithCache {
            val r = size.minDimension / 2
            val hub = r * DEEP_HUB
            val dp = density
            val c = ControlPainter.tintOf(shown.look, shown.action, shown.accent) ?: shown.accent
            val slot = WheelPainter.segmentPath(hub + 6 * dp, r - 7 * dp, DEEP_SLOT, 4 * dp, 5 * dp)
            val slotFill = Brush.radialGradient(0.4f to c.copy(alpha = 0.06f), 1f to c.copy(alpha = 0.62f), center = Offset.Zero, radius = r)
            val bright = lerp(c, Color.White, 0.35f)
            val cap = Brush.radialGradient(0f to ControlPainter.DEEP_DARK, 0.7f to lerp(ControlPainter.DEEP_DARK, c, 0.08f), 1f to lerp(ControlPainter.DEEP_DARK, c, 0.3f), center = Offset.Zero, radius = hub)
            val hair = Stroke(dp)
            val pointer = androidx.compose.ui.graphics.Path().apply { moveTo(0f, -hub - 1.5f * dp); lineTo(-4f * dp, -hub + 5 * dp); lineTo(4f * dp, -hub + 5 * dp); close() }
            onDrawBehind {
                val k = knob()
                val push = min(1f, k.getDistance())
                translate(size.width / 2, size.height / 2) {
                    val turn = atan2(k.y, k.x) * 180 / PI.toFloat() + 90f
                    if (push > 0.04f) rotate(turn, Offset.Zero) {
                        drawPath(slot, slotFill, alpha = push)
                        drawPath(slot, bright.copy(alpha = push), style = Stroke(1.5f * dp))
                    }
                    translate(k.x * radiusPx, k.y * radiusPx) {
                        drawCircle(cap, hub, Offset.Zero)
                        drawCircle(if (push > 0.04f) bright else c.copy(alpha = 0.7f), hub, Offset.Zero, style = Stroke(1.25f * dp))
                        drawCircle(c.copy(alpha = 0.22f), hub - 4 * dp, Offset.Zero, style = hair)
                        for (i in 0 until 4) rotate(90f * i, Offset.Zero) { drawLine(c.copy(alpha = 0.6f), Offset(0f, -hub + 4 * dp), Offset(0f, -hub + 9 * dp), dp) }
                        if (push > 0.04f) rotate(turn, Offset.Zero) { drawPath(pointer, bright) }
                    }
                }
            }
        },
    )
}

/** The hub's radius of the stick's, and the degrees of ring a push lights. */
private const val DEEP_HUB = 0.4f
private const val DEEP_SLOT = 62f
private val DEEP_LABEL = Color(0xFFC6D2E0)

private val AT_REST = ControlState(null)

/** A stick cap's painter and the light on the side it is pushed to, made again only when the size changes. */
private class CapCache(private val cap: ShownLook, private val density: Float) {
    private var size = 0f
    private var painter: ControlPainter? = null
    var side: Brush? = null
        private set

    /** For a stick [s] px wide; null while it has no size. */
    fun of(s: Float): ControlPainter? {
        if (s == size) return painter
        size = s
        painter = if (s <= 0f) null else ControlPainter(cap.look, TouchShape.CIRCLE, 0, Size(s / 2.4f, s / 2.4f), density, cap.action, cap.accent)
        side = painter?.pressColor?.let { Brush.radialGradient(0.7f to it.copy(alpha = 0f), 1f to it.copy(alpha = 0.35f), radius = s / 2) }
        return painter
    }
}

/** A stick's cap is at least this solid, so it stands out of its base. */
private const val CAP_ALPHA = 0.3f

/** Half the angle of the rim a pushed stick lights up, degrees. */
private const val LIT_SIDE = 32f
private val LIVE_LABEL_COLOR = Color(0xFFFFE08A)

/** The smallest a control's label shrinks to. */
private const val MIN_LABEL_SP = 7f

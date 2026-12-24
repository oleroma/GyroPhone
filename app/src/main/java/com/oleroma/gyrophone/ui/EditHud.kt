package com.oleroma.gyrophone.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import com.oleroma.gyrophone.core.model.Guide
import com.oleroma.gyrophone.core.model.PadArea
import com.oleroma.gyrophone.core.model.PadBox
import com.oleroma.gyrophone.core.model.SnapGuides
import com.oleroma.gyrophone.core.model.ThumbReach
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** Edit mode's one accent: guides, brackets, what is picked. */
internal val HUD_ACCENT: Color get() = GpColor.accent
internal val HUD_PANEL = Color(0xF00C1118)
internal val HUD_TEXT = Color(0xFFDCE9F5)

/** How near (dp) a dragged edge sticks, and how far the finger pulls before it lets go. */
private const val STICK_DP = 4f
private const val RELEASE_DP = 9f

/** What edit mode draws over the controls while a finger drags, pinches or lassos. Set by the pad's edit gestures, read only while drawing. */
internal class EditHud {
    /** The moving box, what it lines up with, and whether its size changes too. */
    class Frame(val box: PadBox, val guides: List<Guide>, val sized: Boolean)

    var frame by mutableStateOf<Frame?>(null)
        private set
    var lasso by mutableStateOf<PadBox?>(null)

    /** This gesture's guides; null: snapping is off (or on the grid). */
    private var guides: SnapGuides? = null

    /** A drag or pinch starts; [others]: the boxes of what stays still, or null for no guides. */
    fun begin(others: List<PadBox>?, area: PadArea, pxPerDp: Float) {
        guides = others?.let { SnapGuides(it, area, STICK_DP * pxPerDp, RELEASE_DP * pxPerDp) }
    }

    fun move(box: PadBox, haptic: HapticFeedback): PadBox = guides?.let { g -> g.move(box).also { tick(g, haptic) } } ?: box

    fun stretch(box: PadBox, wide: Boolean, high: Boolean, haptic: HapticFeedback): PadBox =
        guides?.let { g -> g.stretch(box, wide, high).also { tick(g, haptic) } } ?: box

    fun zoom(box: PadBox, haptic: HapticFeedback): Float = guides?.let { g -> g.zoom(box).also { tick(g, haptic) } } ?: 1f

    private fun tick(g: SnapGuides, haptic: HapticFeedback) {
        if (g.caught) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    /** What moves is at [box] now. */
    fun show(box: PadBox, sized: Boolean) {
        frame = Frame(box, guides?.guides(box, sized) ?: emptyList(), sized)
    }

    fun end() {
        guides = null
        frame = null
        lasso = null
    }
}

/** A selected or picked thing's brackets; [key]: the one Same size and Copy look take from. */
internal class HudMark(val box: PadBox, val color: Color, val key: Boolean = false)

/** Over the controls: the brackets of [marks], and the guides, measures and lasso of the gesture going on ([hud]). */
@Composable
internal fun EditHudLayer(hud: EditHud, marks: List<HudMark>, reach: ThumbReach?, modifier: Modifier = Modifier) {
    val text = rememberTextMeasurer()
    Canvas(modifier.fillMaxSize()) {
        val frame = hud.frame
        for (m in marks) {
            brackets(m.box, m.color, OUTSET_DP * density)
            if (m.key) keyMark(m)
        }
        // Several picked: a faint frame round them all, which a drag from its inside moves.
        if (marks.size > 1 && frame == null) dashedBox(grown(PadBox.around(marks.map { it.box }), FRAME_OUTSET_DP * density), HUD_ACCENT.copy(alpha = 0.35f))
        frame?.let { f ->
            for (g in f.guides) when (g) {
                is Guide.Line -> guideLine(g)
                is Guide.Gap -> gap(g, text)
                is Guide.Same -> same(g, text)
            }
            middle(f.box)
            readout(f, text, reach)
        }
        hud.lasso?.let {
            drawRect(HUD_ACCENT.copy(alpha = 0.07f), Offset(it.left, it.top), Size(it.width, it.height))
            dashedBox(it, HUD_ACCENT.copy(alpha = 0.7f))
            brackets(it, HUD_ACCENT, 0f)
        }
    }
}

private const val OUTSET_DP = 4f
private const val FRAME_OUTSET_DP = 10f
private const val BRACKET_DP = 8f


/** One device pixel on a coarse screen, thin on a fine one. */
private fun DrawScope.hair(): Float = max(1f, 0.75f * density)

private fun grown(b: PadBox, by: Float) = PadBox(b.left - by, b.top - by, b.right + by, b.bottom + by)

/** Four corner brackets [outset] px outside [box]. */
internal fun DrawScope.brackets(box: PadBox, color: Color, outset: Float, leg: Float = BRACKET_DP * density) {
    val b = grown(box, outset)
    val l = minOf(leg, b.width / 3f, b.height / 3f)
    val path = Path().apply {
        moveTo(b.left, b.top + l); lineTo(b.left, b.top); lineTo(b.left + l, b.top)
        moveTo(b.right - l, b.top); lineTo(b.right, b.top); lineTo(b.right, b.top + l)
        moveTo(b.right, b.bottom - l); lineTo(b.right, b.bottom); lineTo(b.right - l, b.bottom)
        moveTo(b.left + l, b.bottom); lineTo(b.left, b.bottom); lineTo(b.left, b.bottom - l)
    }
    drawPath(path, color, style = Stroke(1.25f * density))
}

/** A small solid wedge in the bracket's corner. */
private fun DrawScope.keyMark(m: HudMark) {
    val b = grown(m.box, OUTSET_DP * density)
    val s = 6f * density
    drawPath(Path().apply { moveTo(b.left, b.top); lineTo(b.left + s, b.top); lineTo(b.left, b.top + s); close() }, m.color)
}

private fun DrawScope.dashedBox(b: PadBox, color: Color) = drawRect(
    color, Offset(b.left, b.top), Size(b.width, b.height),
    style = Stroke(hair(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f * density, 3f * density))),
)

/** A hairline on a dark edge, so it reads over any control; a middle's is a dash-dot centre line. */
private fun DrawScope.guideLine(g: Guide.Line) {
    val over = 10f * density
    val side = if (g.vertical) size.width else size.height
    val length = if (g.vertical) size.height else size.width
    val at = g.at.coerceIn(hair(), side - hair())
    val from = (g.from - over).coerceAtLeast(0f)
    val to = (g.to + over).coerceAtMost(length)
    fun p(along: Float) = if (g.vertical) Offset(at, along) else Offset(along, at)
    val dash = if (g.center) PathEffect.dashPathEffect(floatArrayOf(12f * density, 3f * density, 2f * density, 3f * density)) else null
    drawLine(Color.Black.copy(alpha = 0.45f), p(from), p(to), hair() + 2f)
    drawLine(HUD_ACCENT, p(from), p(to), hair(), pathEffect = dash)
    for (end in floatArrayOf(from, to)) cross(p(end), 2.5f * density, HUD_ACCENT)
}

private fun DrawScope.cross(at: Offset, r: Float, color: Color) {
    drawLine(color, at - Offset(r, r), at + Offset(r, r), hair())
    drawLine(color, at + Offset(-r, r), at + Offset(r, -r), hair())
}

/** The moving box's middle: a small plus. */
private fun DrawScope.middle(b: PadBox) {
    val r = 5f * density
    drawLine(HUD_ACCENT, Offset(b.centerX - r, b.centerY), Offset(b.centerX + r, b.centerY), hair())
    drawLine(HUD_ACCENT, Offset(b.centerX, b.centerY - r), Offset(b.centerX, b.centerY + r), hair())
}

/** A length between two ticks, with [tick] px each way. */
private fun DrawScope.span(across: Boolean, from: Float, to: Float, at: Float, tick: Float) {
    fun p(along: Float, off: Float) = if (across) Offset(along, at + off) else Offset(at + off, along)
    drawLine(HUD_ACCENT, p(from, 0f), p(to, 0f), hair())
    drawLine(HUD_ACCENT, p(from, -tick), p(from, tick), hair())
    drawLine(HUD_ACCENT, p(to, -tick), p(to, tick), hair())
}

private fun DrawScope.gap(g: Guide.Gap, text: TextMeasurer) {
    val tick = 7f * density
    val topLeft = if (g.across) Offset(g.from, g.at - tick) else Offset(g.at - tick, g.from)
    drawRect(HUD_ACCENT.copy(alpha = 0.16f), topLeft, if (g.across) Size(g.to - g.from, 2 * tick) else Size(2 * tick, g.to - g.from))
    span(g.across, g.from, g.to, g.at, tick)
    val mid = (g.from + g.to) / 2f
    val off = tick + 8f * density
    tag(dps(g.to - g.from), if (g.across) Offset(mid, g.at - off) else Offset(g.at + off + 4f * density, mid), text)
}

private fun DrawScope.same(g: Guide.Same, text: TextMeasurer) {
    val at = g.at + 9f * density
    span(g.across, g.from, g.to, at, 3f * density)
    val mid = (g.from + g.to) / 2f
    val off = 9f * density
    tag("= " + dps(g.to - g.from), if (g.across) Offset(mid, at + off) else Offset(at + off + 8f * density, mid), text)
}

private fun DrawScope.dps(px: Float): String = (abs(px) / density).roundToInt().toString()

private val TAG_STYLE = TextStyle(color = HUD_ACCENT, fontSize = 9.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium)
private val READOUT_STYLE = TAG_STYLE.copy(color = HUD_TEXT, fontSize = 10.sp, letterSpacing = 0.4.sp)

/** Small text on a dark plate, centred on [at], kept on the pad. */
private fun DrawScope.tag(label: String, at: Offset, text: TextMeasurer) {
    val t = text.measure(label, TAG_STYLE)
    val x = (at.x - t.size.width / 2f).coerceIn(0f, max(0f, size.width - t.size.width))
    val y = (at.y - t.size.height / 2f).coerceIn(0f, max(0f, size.height - t.size.height))
    val pad = 3f * density
    drawRect(HUD_PANEL.copy(alpha = 0.8f), Offset(x - pad, y), Size(t.size.width + 2 * pad, t.size.height.toFloat()))
    drawText(t, topLeft = Offset(x, y))
}

/** Where the moving box's middle is and how large it is (dp), on a plate above it (below, at the top of the pad). */
private fun DrawScope.readout(f: EditHud.Frame, text: TextMeasurer, reach: ThumbReach?) {
    val b = f.box
    val parts = listOfNotNull(
        "X ${dps(b.centerX)}  Y ${dps(b.centerY)}", "${dps(b.width)} × ${dps(b.height)}",
        reach?.of(b.centerX, b.centerY)?.label?.uppercase(),
    )
    val t = text.measure(parts.joinToString("   "), READOUT_STYLE)
    val padX = 9f * density
    val padY = 4f * density
    val w = t.size.width + 2 * padX
    val h = t.size.height + 2 * padY
    val away = 16f * density
    val x = (b.centerX - w / 2f).coerceIn(0f, max(0f, size.width - w))
    val y = (b.top - away - h).let { if (it >= 0f) it else (b.bottom + away).coerceAtMost(size.height - h) }
    val cut = 5f * density
    val plate = Path().apply {
        moveTo(x + cut, y); lineTo(x + w, y); lineTo(x + w, y + h - cut); lineTo(x + w - cut, y + h); lineTo(x, y + h); lineTo(x, y + cut); close()
    }
    drawPath(plate, HUD_PANEL)
    drawPath(plate, HUD_ACCENT.copy(alpha = 0.55f), style = Stroke(hair()))
    drawText(t, topLeft = Offset(x + padX, y + padY))
}

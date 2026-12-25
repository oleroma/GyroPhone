package com.oleroma.gyrophone.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import com.oleroma.gyrophone.core.model.ThumbReach
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/** Edit mode's Reach: under the controls, the band each thumb rests in and how far it can still stretch. */
@Composable
internal fun ReachLayer(reach: ThumbReach, modifier: Modifier = Modifier) {
    val text = rememberTextMeasurer()
    // A layer of its own: drawn once, not again with every drag step over it.
    Canvas(modifier.fillMaxSize().graphicsLayer { }) {
        thumb(reach, reach.leftX, 1f, text)
        thumb(reach, reach.rightX, -1f, text)
    }
}

private val REACH_TEXT = TextStyle(color = HUD_ACCENT.copy(alpha = 0.75f), fontSize = 8.sp, letterSpacing = 1.4.sp, fontFamily = FontFamily.Monospace)

private const val TICK_DEGREES = 5
private const val LONG_TICK_DEGREES = 15

/** One thumb's arcs; [way]: 1 opens to the right (the left thumb), -1 to the left. */
private fun DrawScope.thumb(reach: ThumbReach, x: Float, way: Float, text: TextMeasurer) {
    val pivot = Offset(x, reach.pivotY)
    val hair = max(1f, 0.75f * density)
    fun at(r: Float, degrees: Float): Offset {
        val a = degrees * PI.toFloat() / 180f
        return pivot + Offset(way * r * cos(a), r * sin(a))
    }
    fun ring(r: Float, color: Color, width: Float, dash: PathEffect? = null) = drawArc(
        color, if (way > 0f) -90f else 90f, 180f, false, pivot - Offset(r, r), Size(2 * r, 2 * r), style = Stroke(width, pathEffect = dash),
    )
    // The band a thumb rests in, with the arc through its middle to put buttons on.
    val middle = (reach.tucked + reach.easy) / 2f
    ring(middle, HUD_ACCENT.copy(alpha = 0.055f), reach.easy - reach.tucked)
    ring(reach.tucked, HUD_ACCENT.copy(alpha = 0.4f), hair)
    ring(middle, HUD_ACCENT.copy(alpha = 0.28f), hair, PathEffect.dashPathEffect(floatArrayOf(2f * density, 6f * density)))
    ring(reach.easy, HUD_ACCENT.copy(alpha = 0.6f), hair)
    ring(reach.stretch, HUD_ACCENT.copy(alpha = 0.32f), hair, PathEffect.dashPathEffect(floatArrayOf(7f * density, 5f * density)))
    for (d in -90..90 step TICK_DEGREES) {
        val long = d % LONG_TICK_DEGREES == 0
        val length = (if (long) 7f else 3.5f) * density
        drawLine(HUD_ACCENT.copy(alpha = if (long) 0.6f else 0.35f), at(reach.easy, d.toFloat()), at(reach.easy + length, d.toFloat()), hair)
    }
    label("EASY", at(reach.easy - 16f * density, LABEL_DEGREES), text, plate = false)
    label("STRETCH", at(reach.stretch, STRETCH_LABEL_DEGREES), text, plate = true)
}

/** Along the sweep where the labels sit: up and inwards, clear of the usual stick and buttons. */
private const val LABEL_DEGREES = -52f
private const val STRETCH_LABEL_DEGREES = -36f

/** [plate]: on the pad's background, where it breaks an arc's line. */
private fun DrawScope.label(label: String, at: Offset, text: TextMeasurer, plate: Boolean) {
    val t = text.measure(label, REACH_TEXT)
    val x = (at.x - t.size.width / 2f).coerceIn(0f, max(0f, size.width - t.size.width))
    val y = (at.y - t.size.height / 2f).coerceIn(0f, max(0f, size.height - t.size.height))
    if (plate) drawRect(PAD_BACKGROUND, Offset(x - 3f * density, y), Size(t.size.width + 6f * density, t.size.height.toFloat()))
    drawText(t, topLeft = Offset(x, y))
}

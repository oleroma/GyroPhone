package com.oleroma.gyrophone.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import com.oleroma.gyrophone.core.model.TouchControl
import com.oleroma.gyrophone.core.model.TouchKind
import com.oleroma.gyrophone.core.model.TouchShape
import com.oleroma.gyrophone.core.model.heightRatio
import com.oleroma.gyrophone.core.model.placeSize
import com.oleroma.gyrophone.core.model.placeX
import com.oleroma.gyrophone.core.model.placeY
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** A stick or a wheel of slots stands in a shallow well: its middle (px) and its radius. */
private class Well(val at: Offset, val radius: Float)

/**
 * The pad's background: a dark with some depth in the accent's light, and a soft shade
 * under each stick and each wheel of slots, as if it stood in a well. Drawn into a layer of its own once per layout and
 * colour, so touches and moving sticks never draw it again. [over] the gyro displays' layer it has only
 * the shade, and none in a display's box.
 */
@Composable
internal fun PadBackdrop(controls: List<TouchControl>, portrait: Boolean, accent: Color, modifier: Modifier = Modifier, over: Boolean = false) {
    Box(modifier.graphicsLayer {}.drawWithCache {
        val unit = size.minDimension
        val wells = wells(controls, portrait, size.width, size.height, unit)
        val light = Brush.radialGradient(
            0f to accent.copy(alpha = 0.045f), 0.55f to accent.copy(alpha = 0.015f), 1f to Color.Transparent,
            center = Offset(size.width / 2, -size.height * 0.15f), radius = size.maxDimension * 0.62f,
        )
        val shade = Brush.verticalGradient(0f to Color.Transparent, 0.55f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.2f))
        val shades = wells.map { Brush.radialGradient(0.6f to Color.Black.copy(alpha = 0.32f), 1f to Color.Transparent, center = it.at, radius = it.radius * WELL) }
        val boxes = Path().apply {
            if (over) for (c in controls) if (c.kind == TouchKind.DISPLAY) {
                val half = Offset(c.placeSize(portrait) * unit / 2, c.placeSize(portrait) * unit / 2 * c.heightRatio)
                val at = Offset(c.placeX(portrait) * size.width, c.placeY(portrait) * size.height)
                addRect(Rect(at - half, at + half))
            }
        }
        onDrawBehind {
            if (!over) {
                drawRect(light)
                drawRect(shade)
            }
            clipPath(boxes, ClipOp.Difference) {
                for ((i, r) in wells.withIndex()) drawCircle(shades[i], r.radius * WELL, r.at)
            }
        }
    })
}

/** How far a well's shade goes, of its radius. */
private const val WELL = 1.45f

private fun wells(controls: List<TouchControl>, portrait: Boolean, w: Float, h: Float, unit: Float): List<Well> = buildList {
    for (c in controls) if (c.kind == TouchKind.STICK) add(Well(Offset(c.placeX(portrait) * w, c.placeY(portrait) * h), c.placeSize(portrait) * unit / 2))
    // Four slots, one each way, round one spot.
    val slots = controls.filter { it.shape == TouchShape.SEGMENT && it.kind == TouchKind.BUTTON }
    for (up in slots.filter { it.turn == 0 }) {
        val half = up.placeSize(portrait) * unit / 2
        val at = Offset(up.placeX(portrait) * w, up.placeY(portrait) * h + half * 0.93f)
        val others = slots.count { it !== up && (Offset(it.placeX(portrait) * w, it.placeY(portrait) * h) - at).getDistance() < half * 1.4f }
        if (others >= 2) add(Well(at, half * 1.48f))
    }
}

package com.oleroma.gyrophone.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import com.oleroma.gyrophone.core.engine.WaveField
import com.oleroma.gyrophone.core.model.ButtonLook
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** How a control's waves are, sizes in dp; controls whose waves are alike share one [WaveField], where theirs meet. [near]: how much others' outlines catch them. */
internal data class WaveLook(val color: Color, val width: Float, val soft: Float, val speed: Float, val reach: Float, val near: Float) {
    /** From crest to crest: a crest and the trough behind it. */
    val length get() = 2 * width

    companion object {
        /** The usual speed, dp a second. */
        private const val DP_S = 220f

        fun of(look: ButtonLook, color: Color) = WaveLook(
            color, (look.waveWidth ?: 1f).coerceIn(ButtonLook.MIN_WAVE_WIDTH, ButtonLook.MAX_WAVE_WIDTH), (look.waveSoft ?: 0f).coerceIn(0f, 1f),
            DP_S * (look.waveSpeed ?: 1f).coerceIn(ButtonLook.MIN_WAVE_SPEED, ButtonLook.MAX_WAVE_SPEED),
            (look.waveReach ?: 1).coerceIn(ButtonLook.MIN_WAVE_REACH, ButtonLook.MAX_WAVE_REACH).toFloat(), look.lightNear ?: 0f,
        )
    }
}

/**
 * The water behind the pad (a [WaveField] for each [WaveLook] in use): a press moves its control's shape up
 * and down in it. It moves on on a thread of its own, a frame behind; the main thread only hands
 * over what was pressed and shows the last picture. Main thread only.
 */
internal class PadWaves {
    /** Dp. */
    private var size = Size.Zero
    private var dp = 1f
    private var sheets: List<Sheet> = emptyList()

    /** The controls that catch the waves: which, and five points of each (dp). */
    private var ids: List<String> = emptyList()
    private var points = FloatArray(0)
    private var last = -1L

    /** The water thread is at work on the sheets: they are its own until it is done. */
    @Volatile private var busy = false

    private class Sheet(val look: WaveLook, size: Size) {
        val cell = max((look.width / CELLS).coerceIn(MIN_CELL, MAX_CELL), sqrt(size.width * size.height / MOST_CELLS))
        val color = SolidColor(look.color)
        val picture = WavePicture(max(1, ceil(size.width / cell).toInt()), max(1, ceil(size.height / cell).toInt()))

        /** What was pressed since the water thread last looked, and the controls it has the shape of. */
        var orders = ArrayList<Sheet.() -> Unit>()
        val known = HashSet<String>()

        // The water thread's while [busy].
        val field = WaveField(picture.cols, picture.rows, cell, look.speed, look.reach, look.length)
        val plates = HashMap<String, WaveField.Plate>()
        val pixels = IntArray(picture.cols * picture.rows)
        var heights = FloatArray(0)
        var ended = true

        // The main thread's.
        var shown = FloatArray(0)
        var still = true
        var drawn = false
    }

    /** The pad's controls ([places], px) and size. What moves now stops: its water had other edges. */
    fun layout(places: Map<String, Rect>, density: Float) {
        dp = density
        ids = places.keys.toList()
        points = FloatArray(ids.size * POINTS.size)
        var k = 0
        for (r in places.values) for (i in POINTS.indices step 2) {
            points[k++] = (r.center.x + POINTS[i] * r.width / 2) / dp
            points[k++] = (r.center.y + POINTS[i + 1] * r.height / 2) / dp
        }
        clear()
    }

    /** The pad is [px] large. */
    fun resize(px: Size) {
        if (px / dp == size) return
        size = px / dp
        clear()
    }

    fun clear() {
        sheets = emptyList()
    }

    /** A press on control [id], whose outline is [outline] (x, y in dp): [count] waves, [high] at first. */
    fun press(id: String, look: WaveLook, count: Int, high: Float, outline: () -> FloatArray) {
        val s = sheet(look) ?: return
        // Its plate is cut from the outline on the water thread, once.
        val xy = if (s.known.add(id)) outline() else null
        s.orders += {
            if (xy != null) plates[id] = field.plate(xy)
            plates[id]?.let { field.press(it, high, count, look.length / look.speed) }
        }
    }

    /** A finger moved from [from] to [to] (px) through the water: the faster, the more it pushes, up to [high]. */
    fun stir(look: WaveLook, from: Offset, to: Offset, high: Float) {
        val s = sheet(look) ?: return
        val by = high * min(1f, (to - from).getDistance() / dp / STIR_DP)
        s.orders += { field.push(to.x / dp, to.y / dp, look.width * STIR_WIDE, by) }
    }

    private fun sheet(look: WaveLook): Sheet? {
        if (size.minDimension < 1f) return null
        return sheets.firstOrNull { it.look == look } ?: Sheet(look, size).also { sheets = sheets.takeLast(MAX_SHEETS - 1) + it }
    }

    /** Takes the water thread's last picture and lets it go on to [now] (ns). False once all is still. */
    fun tick(now: Long): Boolean {
        if (busy) return true
        for (s in sheets) {
            if (!s.drawn) continue
            s.picture.set(s.pixels)
            s.shown = s.heights.copyInto(if (s.shown.size == s.heights.size) s.shown else FloatArray(s.heights.size))
            s.still = s.ended
            s.drawn = false
        }
        val todo = sheets.filter { !it.still || it.orders.isNotEmpty() }
        if (todo.isEmpty()) {
            last = -1L
            return false
        }
        val passed = if (last < 0) FIRST_S else (now - last) / 1e9f
        last = now
        val orders = todo.map { s -> s.orders.also { s.orders = ArrayList() } }
        val at = points
        for (s in todo) { s.still = false; s.drawn = true }
        busy = true
        thread.execute {
            try {
                for ((k, s) in todo.withIndex()) s.run {
                    for (o in orders[k]) o()
                    field.advance(passed)
                    field.picture(pixels, look.length / (2 * PI.toFloat()))
                    if (heights.size != at.size / POINTS.size) heights = FloatArray(at.size / POINTS.size)
                    for (i in heights.indices) {
                        var most = 0f
                        for (j in POINTS.indices step 2) most = max(most, field.at(at[i * POINTS.size + j], at[i * POINTS.size + j + 1]))
                        heights[i] = most
                    }
                    ended = field.still
                }
            } finally {
                busy = false
            }
        }
        return true
    }

    fun draw(scope: DrawScope) {
        for (s in sheets) if (!s.still) s.picture.draw(scope, s.cell * dp, s.look.color, s.look.soft)
    }

    /** What control outlines catch of the waves passing them: [light] gets the control, the colour and how much. */
    fun caught(light: (String, SolidColor, Float) -> Unit) {
        for (s in sheets) if (!s.still && s.look.near > 0f) for (i in s.shown.indices) if (s.shown[i] > SEEN) light(ids[i], s.color, s.look.near * s.shown[i])
    }

    companion object {
        /** A cell is this part of a wave's width, within these (dp), and so large that there are never more than this many. */
        private const val CELLS = 5f
        private const val MIN_CELL = 2f
        private const val MAX_CELL = 5f
        private const val MOST_CELLS = 80_000f

        /** At most so many kinds of waves at once: a new one takes the oldest's place. */
        private const val MAX_SHEETS = 3

        /** The first frame's step: a press shows at once. */
        private const val FIRST_S = 0.012f

        /** A finger this fast (dp a frame) pushes with all it has, over this part of a wave's width. */
        private const val STIR_DP = 6f
        private const val STIR_WIDE = 0.7f
        private const val SEEN = 0.02f

        /** Where a control catches the waves: its middle and its four sides (of half its size). */
        private val POINTS = floatArrayOf(0f, 0f, -1f, 0f, 1f, 0f, 0f, -1f, 0f, 1f)

        /** Where the water moves on. */
        var thread: Executor = Executors.newSingleThreadExecutor { Thread(it, "gp-waves").apply { priority = Thread.NORM_PRIORITY - 1; isDaemon = true } }
    }
}

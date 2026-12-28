package com.oleroma.gyrophone.core.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The surface of a sheet of water of [cols] × [rows] cells, each [cell] wide, on which waves run
 * [speed] a second and fade out over about [reach]: the wave equation stepped through time, so
 * waves cross and add up, bend round what stands in them and come back weaker from the edges.
 * Made for waves about [length] from crest to crest; far longer swells sink back, so none is left standing. Heights are about -1..1. Lengths are all in one unit (the pad's: dp), times in seconds. One thread at a time.
 */
class WaveField(val cols: Int, val rows: Int, val cell: Float, val speed: Float, reach: Float, length: Float) {
    /** A row with the cell past each edge. */
    private val w = cols + 2
    private var now = FloatArray(w * (rows + 2))
    private var was = FloatArray(w * (rows + 2))

    /** One step's time, as long as stays stable. */
    private val step = COURANT * cell / speed
    private val keep = exp(-LOSS * COURANT * cell / reach)
    private val sink = (2 * PI.toFloat() * COURANT * cell / (SWELL * length)).let { it * it }
    private var owed = 0f
    private val driven = ArrayList<Drive>()

    /** Nothing moves any more that could be seen. */
    var still = true
        private set

    /** The cells a shape covers, and how much of each: what a press moves up and down. */
    class Plate internal constructor(internal val cells: IntArray, internal val cover: FloatArray)

    private class Drive(val plate: Plate, val high: Float, val count: Int, val each: Float, var t: Float)

    /** The plate inside the closed outline [xy] (x, y of each point). */
    fun plate(xy: FloatArray): Plate {
        var x0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
        for (i in xy.indices step 2) {
            x0 = min(x0, xy[i]); x1 = max(x1, xy[i]); y0 = min(y0, xy[i + 1]); y1 = max(y1, xy[i + 1])
        }
        val cells = ArrayList<Int>()
        val cover = ArrayList<Float>()
        for (r in max(0, floor(y0 / cell).toInt())..min(rows - 1, floor(y1 / cell).toInt()))
            for (c in max(0, floor(x0 / cell).toInt())..min(cols - 1, floor(x1 / cell).toInt())) {
                var n = 0
                for (k in 0 until SUB * SUB) if (inside(xy, (c + (k % SUB + 0.5f) / SUB) * cell, (r + (k / SUB + 0.5f) / SUB) * cell)) n++
                if (n > 0) { cells += (r + 1) * w + c + 1; cover += n / (SUB * SUB).toFloat() }
            }
        return Plate(cells.toIntArray(), cover.toFloatArray())
    }

    private fun inside(xy: FloatArray, x: Float, y: Float): Boolean {
        var on = false
        var j = xy.size - 2
        for (i in xy.indices step 2) {
            if (xy[i + 1] > y != xy[j + 1] > y && x < (xy[j] - xy[i]) * (y - xy[i + 1]) / (xy[j + 1] - xy[i + 1]) + xy[i]) on = !on
            j = i
        }
        return on
    }

    /** [plate] goes up and down [count] times, [each] seconds a time and [high] at first: that many waves leave its edge. */
    fun press(plate: Plate, high: Float, count: Int, each: Float) {
        driven.removeAll { it.plate === plate }
        driven += Drive(plate, high, count, each, 0f)
        still = false
    }

    /** Pushes the water down by [high] round ([x], [y]), over about [radius]: a finger moving through it. */
    fun push(x: Float, y: Float, radius: Float, high: Float) {
        val n = ceil(2 * radius / cell).toInt()
        val c0 = floor(x / cell).toInt()
        val r0 = floor(y / cell).toInt()
        for (r in max(0, r0 - n)..min(rows - 1, r0 + n)) for (c in max(0, c0 - n)..min(cols - 1, c0 + n)) {
            val dx = (c + 0.5f) * cell - x
            val dy = (r + 0.5f) * cell - y
            val by = high * exp(-(dx * dx + dy * dy) / (radius * radius))
            val i = (r + 1) * w + c + 1
            now[i] -= by; was[i] -= by
        }
        still = false
    }

    /** Lets [seconds] pass. */
    fun advance(seconds: Float) {
        owed += min(seconds, MAX_ADVANCE)
        while (owed >= step) { owed -= step; one() }
        if (driven.isNotEmpty()) return
        var most = 0f
        for (v in now) most = max(most, abs(v))
        if (most < SEEN) { now.fill(0f); was.fill(0f); still = true }
    }

    private fun one() {
        edges()
        val a = now
        val b = was
        val k = COURANT * COURANT / 6 * keep
        val mid = (2 - sink) * keep - 20 * k
        val back = keep * keep
        for (r in 1..rows) {
            val o = r * w
            // Of all eight neighbours, so waves run as fast aslant as they do straight.
            for (i in o + 1..o + cols) b[i] = mid * a[i] - back * b[i] +
                k * (4 * (a[i - 1] + a[i + 1] + a[i - w] + a[i + w]) + a[i - w - 1] + a[i - w + 1] + a[i + w - 1] + a[i + w + 1])
        }
        now = b
        was = a
        for (d in driven) {
            d.t += step
            val v = d.high * beat(d.t / d.each, d.count)
            for (j in d.plate.cells.indices) { val i = d.plate.cells[j]; b[i] += (v - b[i]) * d.plate.cover[j] }
        }
        driven.removeAll { it.t >= it.each * it.count }
    }

    /** The cells past the edges: a wave runs out there as if the water went on, and only [BOUNCE] of it comes back. */
    private fun edges() {
        for (r in 1..rows) { edge(r * w, r * w + 1); edge(r * w + cols + 1, r * w + cols) }
        for (c in 0 until w) { edge(c, w + c); edge((rows + 1) * w + c, rows * w + c) }
    }

    /** Cell [past] the edge, next to [last]: what [last] was a step ago has come so far (Mur's open edge), and part of what stands there turns back. */
    private fun edge(past: Int, last: Int) {
        val open = was[last] + (COURANT - 1) / (COURANT + 1) * (now[last] - was[past])
        now[past] = open + (now[last] - open) * BOUNCE
    }

    /** How high the water is at ([x], [y]). */
    fun at(x: Float, y: Float): Float {
        val c = floor(x / cell).toInt()
        val r = floor(y / cell).toInt()
        return if (c in 0 until cols && r in 0 until rows) between((r + 1) * w + c + 1, owed / step) else 0f
    }

    /** Between the last two steps, so the waves move evenly however the frames fall. */
    private fun between(i: Int, part: Float) = was[i] + (now[i] - was[i]) * part

    /**
     * The surface as a picture, one opaque ARGB pixel a cell: red its height, green and blue its slope
     * to the right and down, each -1..1 as 1..255 with 128 flat. A slope is times [slope] (a wave of length L and height 1 is at most
     * 1 steep with L / 2π).
     */
    fun picture(out: IntArray, slope: Float) {
        edges()
        val part = owed / step
        val s = slope / (2 * cell)
        for (r in 0 until rows) for (c in 0 until cols) {
            val i = (r + 1) * w + c + 1
            val x = (between(i + 1, part) - between(i - 1, part)) * s
            val y = (between(i + w, part) - between(i - w, part)) * s
            out[r * cols + c] = 0xFF shl 24 or (byte(between(i, part)) shl 16) or (byte(x) shl 8) or byte(y)
        }
    }

    private fun byte(v: Float): Int = 128 + (v.coerceIn(-1f, 1f) * 127).toInt()

    companion object {
        /** Cells a wave runs in one step. */
        private const val COURANT = 0.6f

        /** How much smaller a wave is after its reach (e to the minus this), besides what it loses by spreading. */
        private const val LOSS = 1.6f
        private const val BOUNCE = 0.35f
        /** Waves this many times as long as usual no longer run. */
        private const val SWELL = 6f
        private const val SEEN = 0.012f
        private const val MAX_ADVANCE = 0.05f
        private const val SUB = 3

        /** Each wave of a press is this much smaller than the one before it. */
        private const val NEXT = 0.8f

        /** A plate's height at [x] waves into a press of [count]: starting and ending gently. */
        fun beat(x: Float, count: Int): Float {
            if (x <= 0f || x >= count) return 0f
            var high = 1f
            repeat(x.toInt()) { high *= NEXT }
            val soft = min(1f, min(x, count - x) * 4)
            return high * soft * (2 - soft) * sin(2 * PI.toFloat() * x)
        }
    }
}

package com.oleroma.gyrophone.core

import com.oleroma.gyrophone.core.engine.WaveField
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

class WaveFieldTest {
    private fun field(reach: Float = 400f) = WaveField(200, 100, 3f, 220f, reach, 28f)

    private fun circle(x: Float, y: Float, r: Float) = FloatArray(96) { val a = it / 2 * 2 * Math.PI.toFloat() / 48; if (it % 2 == 0) x + r * cos(a) else y + r * sin(a) }

    private fun WaveField.pressAt(x: Float, y: Float, count: Int = 1) = press(plate(circle(x, y, 20f)), 1f, count, 28f / 220f)

    /** When the water at (x, y) was deepest (the dip behind the first crest), and how deep, over [s] seconds. */
    private fun WaveField.dip(x: Float, y: Float, s: Float): Pair<Float, Float> {
        var best = 0f to 0f
        for (i in 1..(s * 250).toInt()) {
            advance(0.004f)
            val h = -at(x, y)
            if (h > best.second) best = i * 0.004f to h
        }
        return best
    }

    @Test
    fun aWaveRunsAtItsSpeedTheSameWayRoundInEveryDirection() {
        val near = field().apply { pressAt(150f, 150f) }.dip(210f, 150f, 0.6f)
        val far = field().apply { pressAt(150f, 150f) }.dip(320f, 150f, 0.9f)
        assertEquals(110f / 220f, far.first - near.first, 0.04f)
        val aslant = field().apply { pressAt(150f, 150f) }.dip(150f + 60f * 0.7071f, 150f + 60f * 0.7071f, 0.6f)
        assertEquals(near.first, aslant.first, 0.02f)
        assertEquals(near.second, aslant.second, 0.1f)
        assertTrue(far.second < near.second)
    }

    @Test
    fun wavesCrossAndAddUp() {
        fun height(vararg from: Float): Float {
            val f = field()
            for (x in from) f.pressAt(x, 150f)
            var most = 0f
            repeat(150) { f.advance(0.004f); most = max(most, f.at(200f, 150f)) }
            return most
        }
        assertEquals(2 * height(130f), height(130f, 270f), 0.05f)
    }

    @Test
    fun aPressSendsAsManyWavesAsItsCount() {
        val f = field()
        f.pressAt(150f, 150f, 3)
        var crests = 0
        var up = false
        repeat(300) {
            f.advance(0.004f)
            val h = f.at(230f, 150f)
            if (!up && h > 0.15f) { up = true; crests++ } else if (h < 0f) up = false
        }
        assertEquals(3, crests)
    }

    @Test
    fun onlyLittleComesBackFromTheEdge() {
        val f = field()
        f.pressAt(100f, 150f)
        val out = f.dip(40f, 150f, 0.4f)
        val back = f.dip(40f, 150f, 0.4f)
        assertTrue("$back of $out", back.second in 0.02f..0.5f * out.second)
    }

    @Test
    fun theWaterComesToRestAndStaysThere() {
        for (reach in listOf(40f, 200f, 500f)) {
            val f = field(reach)
            f.pressAt(150f, 150f, 6)
            f.push(300f, 100f, 14f, 0.5f)
            assertTrue(!f.still)
            var s = 0f
            while (!f.still && s < 12f) {
                f.advance(0.016f); s += 0.016f
                assertTrue(abs(f.at(150f, 150f)) < 3f)
            }
            assertTrue("reach $reach still moves", f.still)
        }
    }

    @Test
    fun aPictureOfStillWaterIsFlatAndAShapeAtTheEdgeIsCut() {
        val f = field()
        val out = IntArray(200 * 100)
        f.picture(out, 5f)
        assertTrue(out.all { it == 0xFF808080.toInt() })
        // Half off the pad: no cell past the edge is touched.
        f.press(f.plate(circle(0f, 0f, 20f)), 1f, 2, 0.1f)
        repeat(20) { f.advance(0.016f) }
        f.push(-5f, 400f, 14f, 1f)
        f.picture(out, 5f)
        assertTrue(out.any { it != 0xFF808080.toInt() })
    }
}

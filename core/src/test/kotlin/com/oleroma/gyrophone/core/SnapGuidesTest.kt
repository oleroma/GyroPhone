package com.oleroma.gyrophone.core

import com.oleroma.gyrophone.core.model.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SnapGuidesTest {
    private val area = PadArea(1000f, 500f)
    private fun box(l: Float, t: Float, w: Float, h: Float) = PadBox(l, t, l + w, t + h)
    private fun guides(vararg others: PadBox) = SnapGuides(others.toList(), area, stick = 4f, release = 8f)

    @Test
    fun aDragSticksToAnEdgeAndLetsGoWhenPulled() {
        val g = guides(box(100f, 50f, 80f, 80f))
        // 6 away: free. 3 away: on the edge (a tick once). 7 away: still held. 9: free again.
        assertEquals(106f, g.move(box(106f, 200f, 40f, 40f)).left, 0.01f)
        assertFalse(g.caught)
        assertEquals(100f, g.move(box(103f, 200f, 40f, 40f)).left, 0.01f)
        assertTrue(g.caught)
        assertEquals(100f, g.move(box(107f, 200f, 40f, 40f)).left, 0.01f)
        assertFalse(g.caught)
        assertEquals(109f, g.move(box(109f, 200f, 40f, 40f)).left, 0.01f)
    }

    @Test
    fun middlesAndThePadsMiddleLineUp() {
        val g = guides(box(100f, 50f, 80f, 80f))
        assertEquals(140f, g.move(box(112f, 200f, 60f, 60f)).centerX, 0.01f)
        val m = guides().move(box(472f, 223f, 60f, 60f))
        assertEquals(500f, m.centerX, 0.01f)
        assertEquals(250f, m.centerY, 0.01f)
        assertEquals(
            listOf(Guide.Line(true, 500f, 0f, 500f, true), Guide.Line(false, 250f, 0f, 1000f, true)),
            guides().guides(m, false),
        )
    }

    @Test
    fun aLineRunsThroughEverythingOnIt() {
        val g = guides(box(100f, 50f, 80f, 80f), box(100f, 400f, 40f, 40f))
        val lines = g.guides(box(100f, 200f, 60f, 60f), false)
        assertEquals(listOf(Guide.Line(true, 100f, 50f, 440f, false)), lines)
    }

    @Test
    fun aSameSizedOneInLineIsShownOnceByItsMiddle() {
        val lines = guides(box(100f, 50f, 60f, 60f)).guides(box(100f, 200f, 60f, 60f), false)
        assertEquals(listOf(Guide.Line(true, 130f, 50f, 260f, true)), lines)
    }

    @Test
    fun aMiddleWinsOverAnEdgeAboutAsNear() {
        // Its top edge is a little nearer than its middle, with a size a little off.
        val m = guides(box(100f, 50f, 60f, 60f)).move(box(300f, 52f, 62f, 62f))
        assertEquals(80f, m.centerY, 0.01f)
    }

    @Test
    fun gapsMatchBetweenAndAlongARow() {
        // Between two: 300 free, 60 wide -> 120 on each side.
        val between = guides(box(100f, 200f, 50f, 50f), box(450f, 200f, 70f, 50f))
        val b = between.move(box(273f, 190f, 60f, 60f))
        assertEquals(270f, b.left, 0.01f)
        assertEquals(2, between.guides(b, false).count { it is Guide.Gap })
        // The next in a row with gaps of 30.
        val row = guides(box(100f, 200f, 50f, 50f), box(180f, 200f, 50f, 50f))
        val r = row.move(box(262f, 180f, 91f, 91f))
        assertEquals(260f, r.left, 0.01f)
        val gaps = row.guides(r, false).filterIsInstance<Guide.Gap>()
        assertEquals(setOf(230f to 260f, 150f to 180f), gaps.map { it.from to it.to }.toSet())
        // One in another row has no say.
        assertEquals(262f, row.move(box(262f, 400f, 91f, 31f)).left, 0.01f)
    }

    @Test
    fun aStretchedEdgeSticksAloneAndTheOtherSideStays() {
        val g = guides(box(100f, 50f, 300f, 80f))
        val s = g.stretch(box(150f, 200f, 247f, 60f), wide = true, high = false)
        assertEquals(150f, s.left, 0.01f)
        assertEquals(400f, s.right, 0.01f)
        assertEquals(60f, s.height, 0.01f)
    }

    @Test
    fun aSizeMatchesAnothersAndIsShown() {
        val g = guides(box(100f, 50f, 120f, 80f))
        val s = g.stretch(box(600f, 200f, 116f, 63f), wide = true, high = false)
        assertEquals(120f, s.width, 0.01f)
        assertEquals(658f, s.centerX, 0.01f)
        assertEquals(2, g.guides(s, true).count { it is Guide.Same })
        // A round one: one scale for both ways, about its middle.
        val b = box(600f, 300f, 77f, 77f)
        assertEquals(80f, 77f * g.zoom(b), 0.01f)
        assertEquals(1f, g.zoom(box(600f, 300f, 60f, 60f)), 0f)
    }
}

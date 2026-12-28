package com.oleroma.gyrophone.core

import com.oleroma.gyrophone.core.model.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random

class ControlArrangeTest {
    private val area = PadArea(860f, 390f)
    private val reach = ThumbReach(area, 5.5f)

    private fun button(id: String, x: Float, y: Float, size: Float = 0.15f, group: String? = null, shape: TouchShape = TouchShape.CIRCLE, aspect: Float = 1f) =
        TouchControl(id, TouchKind.BUTTON, id, x, y, size, shape, aspect = aspect, group = group)

    private fun List<TouchControl>.boxOf(id: String, a: PadArea = area) = a.box(first { it.id == id })
    private fun run(cs: List<TouchControl>, op: ArrangeOp, ids: List<String> = cs.map { it.id }) = ControlArrange.arrange(cs, ids, op, reach)

    @Test
    fun alignsEdgesAndMiddlesOfUnlikeSizes() {
        val cs = listOf(button("a", 0.2f, 0.3f, 0.2f), button("b", 0.5f, 0.6f, 0.1f), button("c", 0.9f, 0.9f))
        val ab = listOf("a", "b")
        run(cs, ArrangeOp.LEFT, ab).let { assertEquals(it.boxOf("a").left, it.boxOf("b").left, 0.01f) }
        run(cs, ArrangeOp.RIGHT, ab).let { assertEquals(it.boxOf("a").right, it.boxOf("b").right, 0.01f) }
        run(cs, ArrangeOp.TOP, ab).let { assertEquals(it.boxOf("a").top, it.boxOf("b").top, 0.01f) }
        run(cs, ArrangeOp.BOTTOM, ab).let { assertEquals(it.boxOf("a").bottom, it.boxOf("b").bottom, 0.01f) }
        run(cs, ArrangeOp.CENTER, ab).let { assertEquals(it.boxOf("a").centerX, it.boxOf("b").centerX, 0.01f) }
        run(cs, ArrangeOp.MIDDLE, ab).let { assertEquals(it.boxOf("a").centerY, it.boxOf("b").centerY, 0.01f) }
        // Those not picked, and the other orientation, stay.
        val out = run(cs, ArrangeOp.LEFT, ab)
        assertEquals(cs[2], out[2])
        assertEquals(cs.map { it.placement(true) }, out.map { it.placement(true) })
    }

    @Test
    fun aGroupMovesAsOneAndAloneItsMembersAreArranged() {
        val cs = listOf(button("a", 0.2f, 0.3f, group = "g"), button("b", 0.3f, 0.5f, group = "g"), button("c", 0.6f, 0.8f))
        val out = run(cs, ArrangeOp.BOTTOM)
        assertEquals(out.boxOf("b").bottom, out.boxOf("c").bottom, 0.01f)
        assertEquals(cs[1].y - cs[0].y, out[1].y - out[0].y, 0.001f)
        val alone = run(cs, ArrangeOp.BOTTOM, listOf("a", "b"))
        assertEquals(alone.boxOf("a").bottom, alone.boxOf("b").bottom, 0.01f)
        assertFalse(ControlArrange.can(cs, listOf("a", "b", "c"), ArrangeOp.SPREAD_ACROSS))
    }

    @Test
    fun spacesOutWithEqualGaps() {
        val cs = listOf(button("a", 0.1f, 0.3f), button("b", 0.8f, 0.5f, 0.3f), button("c", 0.2f, 0.4f, 0.2f), button("d", 0.3f, 0.4f, 0.1f))
        val out = run(cs, ArrangeOp.SPREAD_ACROSS)
        val order = listOf("a", "c", "d", "b").map { out.boxOf(it) }
        val gaps = order.zipWithNext { l, r -> r.left - l.right }
        gaps.forEach { assertEquals(gaps[0], it, 0.05f) }
        assertEquals(cs[0], out[0])
        assertEquals(cs[1], out[1])
        assertEquals(cs.map { it.y }, out.map { it.y })
    }

    @Test
    fun sameSizeTakesTheFirstPicked() {
        val cs = listOf(button("a", 0.2f, 0.3f, 0.2f), button("p", 0.5f, 0.5f, 0.3f, shape = TouchShape.PILL, aspect = 0.5f), button("q", 0.7f, 0.5f, 0.1f, shape = TouchShape.SQUARE))
        val byPill = run(cs, ArrangeOp.SAME_SIZE, listOf("p", "a", "q"))
        assertEquals(0.3f, byPill[2].size, 0.0001f)
        assertEquals(0.5f, byPill[2].aspect, 0.0001f)
        assertEquals(0.15f, byPill[0].size, 0.0001f)
        val byRound = run(cs, ArrangeOp.SAME_SIZE, listOf("a", "p"))
        assertEquals(0.2f, byRound[1].size, 0.0001f)
        assertEquals(1f, byRound[1].aspect, 0.0001f)
    }

    @Test
    fun fourMakeADiamondThatDoesNotTouch() {
        val cs = listOf(button("y", 0.8f, 0.4f), button("a", 0.81f, 0.6f), button("x", 0.76f, 0.52f), button("b", 0.86f, 0.5f))
        val out = run(cs, ArrangeOp.CIRCLE)
        val cx = out.map { area.box(it).centerX }.average().toFloat()
        val cy = out.map { area.box(it).centerY }.average().toFloat()
        assertEquals(cx, out.boxOf("y").centerX, 0.05f)
        assertEquals(cx, out.boxOf("a").centerX, 0.05f)
        assertEquals(cy, out.boxOf("x").centerY, 0.05f)
        assertTrue(out.boxOf("y").centerY < cy && out.boxOf("b").centerX > cx)
        val radii = out.map { hypot(area.box(it).centerX - cx, area.box(it).centerY - cy) }
        radii.forEach { assertEquals(radii[0], it, 0.05f) }
        for (i in out) for (j in out) if (i.id < j.id) {
            val a = area.box(i)
            val b = area.box(j)
            assertTrue(hypot(a.centerX - b.centerX, a.centerY - b.centerY) > a.width)
        }
        // Pressed again it stays.
        val again = run(out, ArrangeOp.CIRCLE)
        out.zip(again).forEach { (a, b) -> assertEquals(a.x, b.x, 0.001f) }
    }

    @Test
    fun anArcKeepsOneDistanceFromItsThumb() {
        for (right in listOf(false, true)) {
            val cs = listOf(0.12f to 0.2f, 0.2f to 0.4f, 0.24f to 0.7f).mapIndexed { i, (x, y) -> button("b$i", if (right) 1f - x else x, y) }
            val out = run(cs, ArrangeOp.ARC)
            val px = if (right) reach.rightX else reach.leftX
            val r = out.map { hypot(area.box(it).centerX - px, area.box(it).centerY - reach.pivotY) }
            r.forEach { assertEquals(r[0], it, 0.1f) }
            // Along the sweep in the order they were.
            assertTrue(out[0].y < out[1].y && out[1].y < out[2].y)
            assertTrue(abs(out[0].x - cs[0].x) < 0.15f)
        }
    }

    @Test
    fun mirrorGoesToTheOtherHalfAndAGroupKeepsItsInside() {
        val cs = listOf(button("a", 0.2f, 0.3f), button("l", 0.1f, 0.8f, group = "g"), button("r", 0.3f, 0.8f, 0.1f, group = "g"))
        val out = run(cs, ArrangeOp.MIRROR)
        assertEquals(0.8f, out[0].x, 0.001f)
        assertEquals(cs[2].x - cs[1].x, out[2].x - out[1].x, 0.001f)
        assertTrue(out[1].x > 0.5f)
        run(out, ArrangeOp.MIRROR).zip(cs).forEach { (a, b) -> assertEquals(b.x, a.x, 0.001f) }
    }

    @Test
    fun nothingEverLeavesThePad() {
        val rnd = Random(7)
        repeat(300) { round ->
            val a = if (round % 2 == 0) area else area.turned
            val cs = List(2 + rnd.nextInt(8)) { i ->
                button(
                    "b$i", rnd.nextFloat(), rnd.nextFloat(), 0.06f + rnd.nextFloat() * 0.4f, if (rnd.nextInt(4) == 0) "g" else null,
                    if (rnd.nextBoolean()) TouchShape.CIRCLE else TouchShape.SQUARE, 0.4f + rnd.nextFloat(),
                ).let { it.copy(portrait = Placement(it.x, it.y, it.size)) }
            }.let { ControlGroups.tidy(Workspace("w", "w", touchControls = it)).touchControls }
            for (op in ArrangeOp.entries) {
                val out = ControlArrange.arrange(cs, cs.map { it.id }, op, ThumbReach(a, 5.5f))
                assertEquals(cs.map { it.id }, out.map { it.id })
                if (!ControlArrange.can(cs, cs.map { it.id }, op)) continue
                for (c in out) {
                    val b = a.box(c)
                    val sizeStays = op == ArrangeOp.SAME_SIZE || c.placeSize(a.portrait) == cs.first { it.id == c.id }.placeSize(a.portrait)
                    assertTrue(sizeStays)
                    // The first of Same size is only the measure.
                    if (op == ArrangeOp.SAME_SIZE && c.id == cs[0].id) continue
                    val grouped = c.group != null && op != ArrangeOp.SAME_SIZE
                    val unit = if (grouped) PadBox.around(out.filter { it.group == c.group }.map(a::box)) else b
                    if (unit.width <= a.width) assertTrue("$op $b", unit.left >= -0.1f && unit.right <= a.width + 0.1f)
                    if (unit.height <= a.height) assertTrue("$op $b", unit.top >= -0.1f && unit.bottom <= a.height + 0.1f)
                }
            }
        }
    }
}

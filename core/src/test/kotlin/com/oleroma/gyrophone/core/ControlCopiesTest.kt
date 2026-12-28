package com.oleroma.gyrophone.core

import com.oleroma.gyrophone.core.model.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ControlCopiesTest {
    private val area = PadArea(860f, 390f)
    private fun button(id: String, x: Float, y: Float) = TouchControl(id, TouchKind.BUTTON, id, x, y)
    private fun key(id: String) = Mapping(InputSource.Touch(id), OutputTarget.Pad(GamepadButton.A))

    @Test
    fun copiesKeepTheirMappingsGroupAndPlaceToEachOther() {
        val cs = listOf(
            button("btn1", 0.2f, 0.8f).copy(group = "g1", sizeSync = null), button("btn2", 0.3f, 0.9f).copy(group = "g1"),
            button("btn3", 0.7f, 0.2f).copy(sizeSync = "s1"), button("btn4", 0.8f, 0.2f).copy(sizeSync = "s1"),
        )
        val ws = Workspace("w", "w", touchControls = cs, mappings = cs.map { key(it.id) })
        val (out, ids) = ControlCopies.duplicate(ws, listOf("btn1", "btn2"), setOf("btn5"), area)
        assertEquals(listOf("btn6", "btn7"), ids)
        val (a, b) = out.touchControls.takeLast(2)
        assertEquals("g2", a.group)
        assertEquals("g2", b.group)
        assertEquals(0.1f, b.x - a.x, 0.001f)
        assertTrue(a.x > 0.2f && a.y < 0.8f)
        assertEquals(1, out.mappings.count { it.source == InputSource.Touch("btn6") })
        assertEquals(cs, out.touchControls.take(4))
        // A synced one's copy is on its own.
        assertNull(ControlCopies.duplicate(ws, listOf("btn3", "btn4"), emptySet(), area).first.touchControls.last().sizeSync)
    }

    @Test
    fun copiesOfAFullPadStillShowBesideTheirOriginals() {
        val cs = listOf(button("a", 0.05f, 0.1f), button("b", 0.95f, 0.9f))
        val (out, _) = ControlCopies.duplicate(Workspace("w", "w", touchControls = cs), listOf("a", "b"), emptySet(), area)
        cs.zip(out.touchControls.takeLast(2)).forEach { (o, c) -> assertTrue(kotlin.math.abs(o.x - c.x) > 0.02f) }
    }

    @Test
    fun deleteTakesTheMappingsAndALoneGroup() {
        val cs = listOf(button("a", 0.2f, 0.8f).copy(group = "g1"), button("b", 0.3f, 0.9f).copy(group = "g1"), button("c", 0.4f, 0.9f))
        val out = ControlCopies.delete(Workspace("w", "w", touchControls = cs, mappings = cs.map { key(it.id) }), listOf("a", "c"))
        assertEquals(listOf("b"), out.touchControls.map { it.id })
        assertNull(out.touchControls[0].group)
        assertEquals(1, out.mappings.size)
    }

    @Test
    fun aPastedLookBringsTheShapeButOnlyToButtons() {
        val look = ButtonLook(color = 0xFF112233)
        val from = button("a", 0.2f, 0.8f).copy(look = look, shape = TouchShape.ARROW, turn = 3)
        val stick = TouchControl("s", TouchKind.STICK, "", 0.5f, 0.5f)
        val display = TouchControl("d", TouchKind.DISPLAY, "", 0.5f, 0.5f)
        val ws = Workspace("w", "w", touchControls = listOf(from, button("b", 0.4f, 0.4f), stick, display))
        val copied = CopiedLook.of(from)
        assertNotNull(copied)
        val out = ControlCopies.pasteLook(ws, listOf("b", "s", "d"), copied!!).touchControls
        assertEquals(Triple(look, TouchShape.ARROW, 3), Triple(out[1].look, out[1].shape, out[1].turn))
        assertEquals(look, out[2].look)
        assertEquals(TouchShape.CIRCLE, out[2].shape)
        assertEquals(display, out[3])
        assertNull(CopiedLook.of(display))
        // From a stick only the look goes over.
        assertEquals(TouchShape.ARROW, ControlCopies.pasteLook(ws, listOf("a"), CopiedLook.of(stick)!!).touchControls[0].shape)
    }

    @Test
    fun tapsNearASmallControlFindIt() {
        val small = button("s", 0.5f, 0.5f).copy(size = 0.06f) // 23 px
        val big = button("b", 0.7f, 0.5f).copy(size = 0.3f)
        val cs = listOf(small, big)
        assertEquals("s", EditPicking.near(cs, 430f + 20f, 195f, area, 44f)?.id)
        assertNull(EditPicking.near(cs, 430f + 24f, 195f, area, 44f))
        assertNull(EditPicking.near(cs, area.box(big).right + 2f, 195f, area, 44f))
    }

    @Test
    fun aLassoTakesMiddlesAndWholeGroups() {
        val cs = listOf(button("a", 0.2f, 0.2f).copy(group = "g"), button("b", 0.9f, 0.9f).copy(group = "g"), button("c", 0.5f, 0.2f))
        assertEquals(setOf("a", "b"), EditPicking.inside(cs, PadBox.between(300f, 150f, 0f, 0f), area))
    }

    @Test
    fun tapsInSelectWalkThroughOverlappingControls() {
        val cs = listOf(button("a", 0.5f, 0.5f), button("b", 0.5f, 0.5f), button("c", 0.1f, 0.1f))
        val under = cs.take(2)
        var picked = setOf("c")
        val seen = List(3) { EditPicking.tapped(cs, picked, under).also { picked = it } }
        assertEquals(listOf(setOf("c", "a"), setOf("c", "b"), setOf("c")), seen)
    }
}

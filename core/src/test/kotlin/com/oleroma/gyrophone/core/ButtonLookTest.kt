package com.oleroma.gyrophone.core

import com.oleroma.gyrophone.core.model.ButtonLook
import com.oleroma.gyrophone.core.model.LightPreset
import com.oleroma.gyrophone.core.model.LookField
import com.oleroma.gyrophone.core.model.LookFill
import com.oleroma.gyrophone.core.model.LookTheme
import com.oleroma.gyrophone.core.model.PressEffect
import com.oleroma.gyrophone.core.model.ShapeOutline
import com.oleroma.gyrophone.core.model.TouchControl
import com.oleroma.gyrophone.core.model.TouchKind
import com.oleroma.gyrophone.core.model.TouchShape
import com.oleroma.gyrophone.core.model.contains
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ButtonLookTest {
    private fun button(shape: TouchShape, turn: Int = 0, aspect: Float = 1f) =
        TouchControl("b", TouchKind.BUTTON, "", 0.5f, 0.5f, size = 0.2f, shape = shape, turn = turn, aspect = aspect)

    /** [dx], [dy] px from the middle of a 200 px wide button on a 1000 × 1000 px pad, without slop. */
    private fun TouchControl.hit(dx: Float, dy: Float) = contains(500 + dx, 500 + dy, 1000f, 1000f, 1f, false)

    @Test
    fun aLookFollowsTheLevelAboveFieldByField() {
        val workspace = ButtonLook(fill = LookFill.HATCH, glow = 0.4f)
        val own = ButtonLook(glow = 0f)
        val shown = own.over(workspace).over(ButtonLook.BUILT_IN)
        assertEquals(LookFill.HATCH, shown.fill)
        assertEquals("0 is a choice, not a gap", 0f, shown.glow)
        assertEquals(ButtonLook.BUILT_IN.press, shown.press)
        assertEquals(PressEffect.SCAN, own.over(workspace.copy(press = PressEffect.SCAN)).over(ButtonLook.BUILT_IN).press)
    }

    @Test
    fun everyFieldCanBeSetTakenAndReset() {
        val names = ButtonLook::class.java.declaredFields.filterNot { java.lang.reflect.Modifier.isStatic(it.modifiers) }
        assertEquals("LookField lists every field", names.size, LookField.entries.size)
        val all = LookTheme.entries.fold(ButtonLook.BUILT_IN) { r, t -> t.look.over(r) }.copy(
            color = 1, color2 = 2, outlineColor = 3, pressColor = 4, labelColor = 5, sliderColor = 6, sliderColor2 = 7, lightColor = 8,
        )
        for (f in LookField.entries) {
            assertTrue("$f", f.isSet(all))
            assertTrue("$f", f.isSet(f.take(ButtonLook.NOTHING, all)))
            assertFalse("$f", f.isSet(f.reset(all)))
        }
        assertEquals(ButtonLook.NOTHING, LookField.entries.fold(all) { r, f -> f.reset(r) })
    }

    @Test
    fun aLightPresetChangesOnlyTheLight() {
        val own = ButtonLook(fill = LookFill.HATCH, lightColor = 5, waveCount = 4, waveWidth = 20f, waveSoft = 1f, waveSpeed = 2f, waveReach = 300, waveHold = false)
        for (p in LightPreset.entries) {
            val set = p.over(own)
            assertTrue("$p", p.matches(set.over(ButtonLook.BUILT_IN)))
            assertEquals("$p", own, LookField.LIGHT.fold(set) { r, f -> f.reset(r) })
            assertEquals("$p", 1, LightPreset.entries.count { it.matches(set) })
        }
        assertTrue(LightPreset.ALIVE.matches(ButtonLook.BUILT_IN))
    }

    @Test
    fun aSavedLookKeepsOnlyWhatItSets() {
        val look = ButtonLook(fill = LookFill.EDGE, glow = 0.5f)
        val text = Json.encodeToString(ButtonLook.serializer(), look)
        assertEquals("""{"fill":"EDGE","glow":0.5}""", text)
        assertEquals(look, Json.decodeFromString(ButtonLook.serializer(), text))
    }

    @Test
    fun aTouchLandsOnWhatIsDrawn() {
        val diamond = button(TouchShape.DIAMOND)
        assertTrue(diamond.hit(0f, -95f))
        assertFalse("beside its point", diamond.hit(70f, -70f))
        val cut = button(TouchShape.CHAMFER)
        assertFalse("the cut corner, top left", cut.hit(-95f, -95f))
        assertTrue("the whole corner, top right", cut.hit(95f, -95f))
        val turned = button(TouchShape.CHAMFER, turn = 1)
        assertTrue(turned.hit(-95f, -95f))
        assertFalse(turned.hit(95f, -95f))
        val pill = button(TouchShape.PILL, aspect = 0.5f)
        assertTrue(pill.hit(95f, 0f))
        assertFalse(pill.hit(95f, 45f))
    }

    @Test
    fun anArrowTurnsClockwise() {
        // Its point: up, right, down, left. The two corners beside the point are off the arrow.
        val beside = listOf(80f to -95f, 95f to 80f, -80f to 95f, -95f to -80f)
        for (turn in 0..3) assertFalse("turn $turn", button(TouchShape.ARROW, turn).hit(beside[turn].first, beside[turn].second))
        assertTrue(button(TouchShape.ARROW, 1).hit(95f, 0f))
    }

    @Test
    fun cornersAreCutAsMuchOnALongControl() {
        val p = ShapeOutline.corners(TouchShape.CHAMFER, 0, 300f, 100f)
        // The top left cut: from the top edge down to the left one, as far each way.
        assertEquals(p[0] + 300f, p[p.size - 1] + 100f, 0.01f)
    }

    @Test
    fun everyShapeHoldsItsMiddleAndStaysInItsBox() {
        for (s in TouchShape.entries) for (turn in 0..3) {
            val b = button(s, turn, 0.6f)
            assertTrue("$s", b.hit(0f, 0f))
            assertFalse("$s", b.hit(105f, 0f))
            assertFalse("$s", b.hit(0f, if (s.rect) 65f else 105f))
        }
    }
}

package com.oleroma.gyrophone.core

import com.oleroma.gyrophone.core.model.ActionUses
import com.oleroma.gyrophone.core.model.CheckKind
import com.oleroma.gyrophone.core.model.GamepadButton
import com.oleroma.gyrophone.core.model.How
import com.oleroma.gyrophone.core.model.InputSource
import com.oleroma.gyrophone.core.model.MapOptions
import com.oleroma.gyrophone.core.model.Mapping
import com.oleroma.gyrophone.core.model.MappingCheck
import com.oleroma.gyrophone.core.model.MappingChecks
import com.oleroma.gyrophone.core.model.MappingSet
import com.oleroma.gyrophone.core.model.OutputTarget
import com.oleroma.gyrophone.core.model.StickAxis
import com.oleroma.gyrophone.core.model.SurfaceInput
import com.oleroma.gyrophone.core.model.TouchControl
import com.oleroma.gyrophone.core.model.TouchKind
import com.oleroma.gyrophone.core.model.Workspace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The mapping editor's hints ([MappingChecks]): each real problem, and none where there is none. */
class MappingChecksTest {
    private val b = TouchControl("b", TouchKind.BUTTON, "Jump", 0.5f, 0.5f)
    private val other = TouchControl("o", TouchKind.BUTTON, "Reload", 0.2f, 0.5f)
    private val touch = InputSource.Touch("b")
    private fun on(i: SurfaceInput) = InputSource.Surface(1, i, "b")
    private val a = OutputTarget.Pad(GamepadButton.A)
    private val r = OutputTarget.Key(0x15)

    private fun checks(ms: List<Mapping>, set: Int = 0, c: TouchControl = b, sets: List<MappingSet> = listOf(MappingSet(1, "Aim"))): List<MappingCheck> {
        val w = Workspace("w", "w", touchControls = listOf(c, other), mappings = ms, sets = sets)
        val all = ms.filter { it.source != InputSource.Touch("o") }
        return MappingChecks.of(w, c, set, all.filter { it.set == set }, all, ActionUses.of(w)) { 300 }
    }

    private fun kinds(ms: List<Mapping>, set: Int = 0) = checks(ms, set).map { it.kind }

    @Test
    fun aPlainButtonHasNoHints() = assertEquals(emptyList<CheckKind>(), kinds(listOf(Mapping(touch, a), Mapping(on(SurfaceInput.LONG_PRESS), r))))

    @Test
    fun nothingMapped() {
        assertEquals(listOf(CheckKind.NOTHING_MAPPED), kinds(emptyList()))
        assertEquals(listOf(CheckKind.NOTHING_MAPPED), kinds(listOf(Mapping(touch, OutputTarget.NoOutput))))
    }

    @Test
    fun aTapWaitsOnlyForADifferentDoubleTap() {
        val tap = Mapping(on(SurfaceInput.TAP), a)
        val found = checks(listOf(tap, Mapping(on(SurfaceInput.DOUBLE_TAP), r)))
        assertEquals(CheckKind.TAP_WAITS, found.single().kind)
        assertEquals(touch, found.single().source)
        assertTrue("300 ms" in found.single().text)
        assertEquals(emptyList<CheckKind>(), kinds(listOf(tap, Mapping(on(SurfaceInput.DOUBLE_TAP), a))))
        // Another How is something different.
        assertEquals(listOf(CheckKind.TAP_WAITS), kinds(listOf(tap, Mapping(on(SurfaceInput.DOUBLE_TAP), a, options = MapOptions(how = How.REPEAT)))))
        // A long press never delays a tap, and On touch waits for nothing.
        assertEquals(emptyList<CheckKind>(), kinds(listOf(tap, Mapping(on(SurfaceInput.LONG_PRESS), r))))
        assertEquals(emptyList<CheckKind>(), kinds(listOf(Mapping(touch, a), Mapping(on(SurfaceInput.DOUBLE_TAP), r))))
    }

    @Test
    fun aSwitchedLayerNeedsAWayBack() {
        val go = Mapping(touch, OutputTarget.Layer(1))
        val found = checks(listOf(go)).single()
        assertEquals(CheckKind.NO_WAY_BACK, found.kind)
        assertEquals(listOf(Mapping(touch, OutputTarget.LayerBack, 1)), found.fix)
        assertEquals(emptyList<CheckKind>(), kinds(listOf(go) + found.fix))
        // From any other control too, and while held it comes back by itself.
        assertEquals(emptyList<CheckKind>(), kinds(listOf(go, Mapping(InputSource.Touch("o"), OutputTarget.Layer(0), 1))))
        assertEquals(emptyList<CheckKind>(), kinds(listOf(Mapping(touch, OutputTarget.Layer(1, whileHeld = true)))))
    }

    @Test
    fun anOverrideGoesWhenPressedAgainUnlessItsInputIsCovered() {
        val go = Mapping(touch, OutputTarget.Layer(1, override = true))
        assertEquals(emptyList<CheckKind>(), kinds(listOf(go)))
        val covered = checks(listOf(go, Mapping(touch, a, 1))).single()
        assertEquals(CheckKind.NO_WAY_BACK, covered.kind)
        assertTrue(covered.fix.isEmpty())
    }

    @Test
    fun aLayerNothingSwitchesOnCantFire() {
        assertEquals(listOf(CheckKind.CANT_FIRE), kinds(listOf(Mapping(touch, a, 1)), set = 1))
        assertEquals(emptyList<CheckKind>(), kinds(listOf(Mapping(touch, a, 1), Mapping(InputSource.Touch("o"), OutputTarget.Layer(1, whileHeld = true))), set = 1))
    }

    @Test
    fun aFlickSticksDirectionsSendNothing() {
        val s = TouchControl("b", TouchKind.STICK, "Look", 0.5f, 0.5f, flick = true)
        val m = Mapping(InputSource.TouchStick("b", StickAxis.X), a)
        assertEquals(listOf(CheckKind.CANT_FIRE), checks(listOf(m), c = s).map { it.kind })
        assertEquals(emptyList<CheckKind>(), checks(listOf(m), c = s.copy(flick = false)).map { it.kind })
    }

    @Test
    fun sameActionOnAnotherControl() {
        val found = checks(listOf(Mapping(touch, r), Mapping(InputSource.Touch("o"), r))).single()
        assertEquals(CheckKind.ALSO_ELSEWHERE, found.kind)
        assertEquals("Also mapped elsewhere: R on Reload", found.text)
        // In another layer it is no double.
        assertEquals(emptyList<CheckKind>(), kinds(listOf(Mapping(touch, r), Mapping(InputSource.Touch("o"), r, 1), Mapping(InputSource.Touch("o"), OutputTarget.Layer(1, whileHeld = true)))))
    }
}

package com.oleroma.gyrophone.core

import com.oleroma.gyrophone.core.engine.TryRun
import com.oleroma.gyrophone.core.model.AndroidKey
import com.oleroma.gyrophone.core.model.GamepadAxis
import com.oleroma.gyrophone.core.model.GamepadButton
import com.oleroma.gyrophone.core.model.InputSource
import com.oleroma.gyrophone.core.model.Mapping
import com.oleroma.gyrophone.core.model.MappingSet
import com.oleroma.gyrophone.core.model.OutputTarget
import com.oleroma.gyrophone.core.model.StickAxis
import com.oleroma.gyrophone.core.model.SurfaceInput
import com.oleroma.gyrophone.core.model.TouchControl
import com.oleroma.gyrophone.core.model.TouchKind
import com.oleroma.gyrophone.core.model.Workspace
import com.oleroma.gyrophone.core.model.WorkspaceDefaults
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The mapping editor's Try it ([TryRun]): what it shows is what the engine would send. */
class TryRunTest {
    private var ms = 1_000L
    private val b = TouchControl("b", TouchKind.BUTTON, "", 0.1f, 0.9f, 0.2f)
    private fun on(i: SurfaceInput) = InputSource.Surface(1, i, "b")
    private val a = OutputTarget.Pad(GamepadButton.A)
    private val r = OutputTarget.Key(0x15)

    private fun run(vararg m: Mapping, c: TouchControl = b, set: Int = 0): TryRun {
        val w = Workspace("w", "w", touchControls = listOf(c), mappings = m.toList(), sets = listOf(MappingSet(1)))
        return TryRun.touch(w, WorkspaceDefaults.builtin, c, m.toList(), 400f, 100f, 1f, 8f, set) { ms * 1_000_000 }
    }

    /** Frames until [until], 10 ms apart. */
    private fun TryRun.runTo(until: Long) {
        while (ms < until) { ms += 10; step() }
    }

    private fun TryRun.barsOf(t: OutputTarget) = bars.filter { it.target == t }

    @Test
    fun heldOutputLastsFromTouchToLift() {
        val t = run(Mapping(InputSource.Touch("b"), a))
        t.down(1, 200f, 200f)
        assertEquals(mapOf<OutputTarget, Float>(a to 1f), t.now)
        t.runTo(1_200)
        t.up(1, 200f, 200f)
        t.runTo(1_300)
        val bar = t.barsOf(a).single()
        assertEquals(1_000L, bar.start / 1_000_000)
        assertTrue(bar.end / 1_000_000 in 1_200..1_220)
        assertEquals(1, t.fingers.size)
    }

    @Test
    fun aWaitingTapAndALongPressAreMarkedWhenTheyFire() {
        val t = run(Mapping(on(SurfaceInput.TAP), a), Mapping(on(SurfaceInput.DOUBLE_TAP), r), Mapping(on(SurfaceInput.LONG_PRESS), r))
        t.down(1, 200f, 200f); t.runTo(1_100); t.up(1, 200f, 200f)
        t.runTo(1_300)
        assertTrue(t.barsOf(a).isEmpty())
        t.runTo(1_500)
        assertEquals("Tap", t.marks.single().label)
        assertTrue(t.marks.single().at / 1_000_000 in 1_400..1_420)
        t.runTo(3_000)
        t.down(2, 200f, 200f); t.runTo(3_600)
        assertEquals("Long press", t.marks.last().label)
        assertTrue(t.marks.last().at / 1_000_000 in 3_300..3_320)
        assertEquals(setOf<OutputTarget>(r), t.now.keys)
    }

    @Test
    fun aFingerBesideTheControlDoesNothing() {
        val t = run(Mapping(InputSource.Touch("b"), a), Mapping(InputSource.Surface(1, SurfaceInput.TAP), r))
        t.down(1, 20f, 20f); t.runTo(1_050); t.up(1, 20f, 20f); t.runTo(1_600)
        assertTrue(t.bars.isEmpty())
    }

    @Test
    fun aStickShowsHowFarAndWhichWay() {
        val s = b.copy(kind = TouchKind.STICK)
        val t = run(Mapping(InputSource.TouchStick("b", StickAxis.X), OutputTarget.PadAxis(GamepadAxis.LX)), c = s)
        t.down(1, 200f, 200f); t.move(1, 175f, 200f); t.step()
        assertEquals(0.5f, t.now.getValue(OutputTarget.PadAxis(GamepadAxis.LX, -1f)), 0.02f)
        t.up(1, 175f, 200f); t.runTo(1_100)
        assertTrue(t.now.isEmpty())
    }

    @Test
    fun phoneActionsOnlyShow() {
        val t = run(Mapping(InputSource.Touch("b"), OutputTarget.BlackScreen), Mapping(InputSource.Touch("b"), OutputTarget.Layer(1)))
        t.down(1, 200f, 200f)
        assertEquals(1, t.barsOf(OutputTarget.BlackScreen).size)
        assertEquals(1, t.layer)
    }

    @Test
    fun itRestsWhenNothingHappens() {
        val t = run(Mapping(InputSource.Touch("b"), a))
        t.down(1, 200f, 200f)
        assertTrue(t.active())
        t.up(1, 200f, 200f)
        t.runTo(3_000)
        assertFalse(t.active())
    }

    @Test
    fun aPhysicalKeyGoesThroughItsDevicesMappings() {
        val key = InputSource.Key(AndroidKey.BUTTON_A)
        val m = listOf(Mapping(key, r))
        val t = TryRun.physical(Workspace("w", "w"), m, m) { ms * 1_000_000 }
        t.press(key, true)
        assertEquals(setOf<OutputTarget>(r), t.now.keys)
        t.runTo(1_100)
        t.press(key, false); t.runTo(1_200)
        assertTrue(t.now.isEmpty())
    }

    @Test
    fun startsInTheLayerEdited() {
        val t = run(Mapping(InputSource.Touch("b"), a), Mapping(InputSource.Touch("b"), r, set = 1), set = 1)
        assertEquals(1, t.layer)
        t.down(1, 200f, 200f)
        assertEquals(setOf<OutputTarget>(r), t.now.keys)
    }
}

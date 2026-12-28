package com.oleroma.gyrophone.core

import com.oleroma.gyrophone.core.hid.HidUsage
import com.oleroma.gyrophone.core.model.AxisHalf
import com.oleroma.gyrophone.core.model.ControlSummary
import com.oleroma.gyrophone.core.model.GamepadAxis
import com.oleroma.gyrophone.core.model.GamepadButton
import com.oleroma.gyrophone.core.model.How
import com.oleroma.gyrophone.core.model.InputSource
import com.oleroma.gyrophone.core.model.MapOptions
import com.oleroma.gyrophone.core.model.Mapping
import com.oleroma.gyrophone.core.model.MappingSet
import com.oleroma.gyrophone.core.model.MouseMotion
import com.oleroma.gyrophone.core.model.OutputTarget
import com.oleroma.gyrophone.core.model.StickAxis
import com.oleroma.gyrophone.core.model.SurfaceInput
import org.junit.Assert.assertEquals
import org.junit.Test

/** The plain sentences of what a control does ([ControlSummary]). */
class ControlSummaryTest {
    private val touch = InputSource.Touch("b")
    private fun on(i: SurfaceInput, fingers: Int = 1) = InputSource.Surface(fingers, i, "b")
    private fun key(c: Char) = OutputTarget.Key(0x04 + (c - 'A'))

    @Test
    fun tellsEachWhenInOrder() {
        val ms = listOf(
            Mapping(on(SurfaceInput.SWIPE_UP), key('R')),
            Mapping(on(SurfaceInput.LONG_PRESS), OutputTarget.Key(HidUsage.LEFT_CTRL)),
            Mapping(on(SurfaceInput.LONG_PRESS), key('C')),
            Mapping(on(SurfaceInput.TAP), key('E')),
            Mapping(touch, OutputTarget.Pad(GamepadButton.A)),
        )
        assertEquals("Touch: A while held. Tap: E. Long press: Left Ctrl + C while held. Quick swipe up: R.", ControlSummary.of(ms))
    }

    @Test
    fun saysHow() {
        fun of(o: MapOptions?, s: InputSource = touch) = ControlSummary.of(listOf(Mapping(s, key('C'), options = o)))
        assertEquals("Touch: C on, again for off.", of(MapOptions(how = How.TOGGLE)))
        assertEquals("Touch: C on, again for off or after 2.5 s.", of(MapOptions(how = How.TOGGLE, endsAfterMs = 2500)))
        assertEquals("Double tap: C ×3.", of(MapOptions(how = How.REPEAT, repeat = 3), on(SurfaceInput.DOUBLE_TAP)))
        assertEquals("Touch: C once after 200 ms.", of(MapOptions(how = How.ONCE, startDelayMs = 200)))
        // At a lift there is nothing to hold.
        assertEquals("Tap: C.", of(MapOptions(how = How.ONCE), on(SurfaceInput.TAP)))
    }

    @Test
    fun turnsAndLayers() {
        val turn = MapOptions(cycle = true)
        assertEquals(
            "Touch: in turn 1, 2.",
            ControlSummary.of(listOf(Mapping(touch, OutputTarget.Key(0x1E), options = turn), Mapping(touch, OutputTarget.Key(0x1F), options = turn))),
        )
        assertEquals(
            "Touch: layer Aim while held.",
            ControlSummary.of(listOf(Mapping(touch, OutputTarget.Layer(2, whileHeld = true))), listOf(MappingSet(2, "Aim"))),
        )
    }

    @Test
    fun directionsAndAxesShareASentence() {
        fun way(a: StickAxis, h: AxisHalf, c: Char) = Mapping(InputSource.TouchStick("s", a, h), key(c))
        assertEquals(
            "Up, left, down, right: W, A, S, D.",
            ControlSummary.of(listOf(
                way(StickAxis.Y, AxisHalf.NEGATIVE, 'W'), way(StickAxis.X, AxisHalf.NEGATIVE, 'A'),
                way(StickAxis.Y, AxisHalf.POSITIVE, 'S'), way(StickAxis.X, AxisHalf.POSITIVE, 'D'),
            )),
        )
        assertEquals(
            "Stick: the left stick.",
            ControlSummary.of(listOf(
                Mapping(InputSource.TouchStick("s", StickAxis.X), OutputTarget.PadAxis(GamepadAxis.LX)),
                Mapping(InputSource.TouchStick("s", StickAxis.Y), OutputTarget.PadAxis(GamepadAxis.LY)),
            )),
        )
        assertEquals(
            "2-finger slide: moves the mouse.",
            ControlSummary.of(listOf(
                Mapping(on(SurfaceInput.MOTION_X, 2), OutputTarget.MouseAxis(MouseMotion.MOVE_X)),
                Mapping(on(SurfaceInput.MOTION_Y, 2), OutputTarget.MouseAxis(MouseMotion.MOVE_Y)),
            )),
        )
    }

    @Test
    fun nothingSaysNothing() {
        assertEquals("", ControlSummary.of(listOf(Mapping(touch, OutputTarget.NoOutput))))
    }
}

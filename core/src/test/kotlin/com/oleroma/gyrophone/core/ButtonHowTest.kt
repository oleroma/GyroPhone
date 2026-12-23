package com.oleroma.gyrophone.core

import com.oleroma.gyrophone.core.model.AxisHalf
import com.oleroma.gyrophone.core.model.AndroidAxis
import com.oleroma.gyrophone.core.model.AndroidKey
import com.oleroma.gyrophone.core.model.ButtonHow
import com.oleroma.gyrophone.core.model.How
import com.oleroma.gyrophone.core.model.InputSource
import com.oleroma.gyrophone.core.model.KeyTiming
import com.oleroma.gyrophone.core.model.MapOptions
import com.oleroma.gyrophone.core.model.Mapping
import com.oleroma.gyrophone.core.model.MouseButton
import com.oleroma.gyrophone.core.model.MouseMotion
import com.oleroma.gyrophone.core.model.OutputTarget
import com.oleroma.gyrophone.core.model.TouchControl
import com.oleroma.gyrophone.core.model.TouchKind
import com.oleroma.gyrophone.core.model.Workspace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A button's How: its chips without their own follow it, where they can. */
class ButtonHowTest {
    private val press = InputSource.Touch("b")
    private val click = OutputTarget.Mouse(MouseButton.LEFT)

    private fun ws(how: How?) = Workspace(
        "w", "W", touchControls = listOf(TouchControl("b", TouchKind.BUTTON, "B", 0.5f, 0.5f, how = how, repeat = 3)),
    )

    @Test fun chipsWithoutTheirOwnFollowTheButton() {
        val tap = Mapping(InputSource.TouchTap("b"), click)
        val out = ButtonHow.touch(ws(How.TOGGLE), listOf(tap))
        assertEquals(How.TOGGLE, out[0].options!!.mode)
        // On its plain press a chip follows the button's own state instead (the engine presses it while the button is on).
        assertNull(ButtonHow.touch(ws(How.TOGGLE), listOf(Mapping(press, click)))[0].options)
        assertEquals(mapOf(Mapping(press, click) to "b"), ButtonHow.stateChips(ws(How.TOGGLE), listOf(Mapping(press, click), tap)))
        val rep = ButtonHow.touch(ws(How.REPEAT), listOf(Mapping(press, click)))
        assertEquals(How.REPEAT, rep[0].options!!.mode)
        assertEquals(3, rep[0].options!!.repeat)
    }

    @Test fun aChipsOwnHowWins() {
        val own = Mapping(press, click, options = MapOptions(how = How.HELD))
        assertEquals(How.HELD, ButtonHow.touch(ws(How.TOGGLE), listOf(own))[0].options!!.mode)
    }

    @Test fun heldButtonsAndOtherButtonsChangeNothing() {
        val m = Mapping(press, click)
        assertNull(ButtonHow.touch(ws(null), listOf(m))[0].options)
        val other = Mapping(InputSource.TouchTap("x"), click)
        assertNull(ButtonHow.touch(ws(How.TOGGLE), listOf(other))[0].options)
    }

    @Test fun analogChipsStayHeld() {
        val move = Mapping(press, OutputTarget.MouseAxis(MouseMotion.MOVE_X))
        assertNull(ButtonHow.touch(ws(How.TOGGLE), listOf(move))[0].options)
    }

    @Test fun physicalKeysFollowTheirOwnHow() {
        val w = Workspace("w", "W", keyTimings = listOf(KeyTiming(96, how = How.ONCE)))
        val out = ButtonHow.keys(w, listOf(Mapping(InputSource.Key(96), click), Mapping(InputSource.Key(97), click)))
        assertEquals(How.ONCE, out[0].options!!.mode)
        assertNull(out[1].options)
    }

    @Test fun aDpadDirectionATriggerAndABackButtonFollowTheirHowHoweverTheyCome() {
        val w = Workspace("w", "W", keyTimings = listOf(
            KeyTiming(AndroidKey.DPAD_UP, how = How.TOGGLE), KeyTiming(AndroidKey.BUTTON_L2, how = How.ONCE), KeyTiming(AndroidKey.BUTTON_C, how = How.ONCE),
        ))
        fun how(s: InputSource) = ButtonHow.keys(w, listOf(Mapping(s, click))).single().options?.mode
        assertEquals(How.TOGGLE, how(InputSource.Axis(AndroidAxis.HAT_Y, AxisHalf.NEGATIVE)))
        assertNull(how(InputSource.Axis(AndroidAxis.HAT_Y, AxisHalf.POSITIVE)))
        assertEquals(How.ONCE, how(InputSource.Axis(AndroidAxis.LTRIGGER)))
        assertEquals(How.ONCE, how(InputSource.Axis(AndroidAxis.BRAKE)))
        assertNull(how(InputSource.Axis(AndroidAxis.RTRIGGER)))
        assertEquals(How.ONCE, how(InputSource.Key(AndroidKey.BUTTON_1)))
    }
}

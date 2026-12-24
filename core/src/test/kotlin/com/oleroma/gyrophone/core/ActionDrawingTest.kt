package com.oleroma.gyrophone.core

import com.oleroma.gyrophone.core.model.ActionDrawing
import com.oleroma.gyrophone.core.model.ActionPage
import com.oleroma.gyrophone.core.model.ActionUses
import com.oleroma.gyrophone.core.model.AndroidKey
import com.oleroma.gyrophone.core.model.AttachedPad
import com.oleroma.gyrophone.core.model.Describe
import com.oleroma.gyrophone.core.model.DevicePresets
import com.oleroma.gyrophone.core.model.PhysicalDevice
import com.oleroma.gyrophone.core.model.DrawnAction
import com.oleroma.gyrophone.core.model.GamepadAxis
import com.oleroma.gyrophone.core.model.GamepadButton
import com.oleroma.gyrophone.core.model.InputSource
import com.oleroma.gyrophone.core.model.Mapping
import com.oleroma.gyrophone.core.model.OutputTarget
import com.oleroma.gyrophone.core.model.StickAxis
import com.oleroma.gyrophone.core.model.SurfaceInput
import com.oleroma.gyrophone.core.model.TouchControl
import com.oleroma.gyrophone.core.model.TouchKind
import com.oleroma.gyrophone.core.model.Workspace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The mapping editor's drawings ([ActionDrawing]) and what is already used ([ActionUses]). */
class ActionDrawingTest {
    private fun group(name: String) = Describe.targetGroups.first { it.first == name }.second

    private fun overlaps(a: DrawnAction, b: DrawnAction): Boolean {
        val e = 0.01f
        return a.x + a.w > b.x + e && b.x + b.w > a.x + e && a.y + a.h > b.y + e && b.y + b.h > a.y + e
    }

    private fun assertNeat(p: ActionPage) {
        for (s in p.spots) assertTrue("${p.label} ${s.label} inside", s.x >= 0f && s.y >= 0f && s.x + s.w <= p.cols + 0.01f && s.y + s.h <= p.rows + 0.01f)
        for ((i, a) in p.spots.withIndex()) for (b in p.spots.drop(i + 1)) assertTrue("${p.label}: ${a.label} on ${b.label}", !overlaps(a, b))
    }

    @Test
    fun everyKeyIsOnEachKeyboardOnce() {
        val keys = (group("Keyboard") + group("Media")).toSet()
        for (board in listOf(ActionDrawing.wideKeyboard(), ActionDrawing.narrowKeyboard())) {
            val drawn = board.flatMap { it.spots }.map { it.target }
            assertEquals(drawn.size, drawn.toSet().size)
            assertEquals(emptySet<OutputTarget>(), keys - drawn.toSet())
            board.forEach(::assertNeat)
        }
    }

    @Test
    fun controllerAndMouseHoldEveryOutput() {
        val pad = ActionDrawing.controller(axes = false)
        assertNeat(pad)
        assertEquals((group("Gamepad buttons") + group("Gamepad sticks & triggers")).toSet(), pad.spots.map { it.target }.toSet())
        assertEquals("Y inv", ActionDrawing.controller(axes = true).spots.first { it.target == OutputTarget.PadAxis(GamepadAxis.LY, -1f) }.label)
        assertNeat(ActionDrawing.mouse)
        assertEquals((group("Mouse") + group("Mouse motion")).toSet(), ActionDrawing.mouse.spots.map { it.target }.toSet())
    }

    @Test
    fun usesNameWhatSendsAnOutput() {
        val key = OutputTarget.Key(0x15)
        val w = Workspace(
            "w", "w",
            touchControls = listOf(TouchControl("a", TouchKind.BUTTON, "Reload", 0.1f, 0.1f), TouchControl("s", TouchKind.STICK, "Move", 0.2f, 0.2f)),
            mappings = listOf(
                Mapping(InputSource.Touch("a"), OutputTarget.Pad(GamepadButton.A)),
                Mapping(InputSource.Surface(1, SurfaceInput.LONG_PRESS, "a"), key),
                Mapping(InputSource.Surface(1, SurfaceInput.TAP), key),
                Mapping(InputSource.TouchStick("s", StickAxis.X), OutputTarget.PadAxis(GamepadAxis.LX)),
                Mapping(InputSource.Touch("a"), OutputTarget.NoOutput, set = 1),
            ),
        )
        val u = ActionUses.of(w)
        assertEquals(listOf("Reload · Long press", "Touchpad · Tap"), u.of(key).map { it.label })
        assertEquals(listOf("Touchpad"), u.others(key, "a"))
        // A whole axis is both its ways.
        assertEquals(listOf("Move"), u.others(OutputTarget.PadAxis(GamepadAxis.LX, -1f), null))
        assertTrue(u.of(OutputTarget.NoOutput).isEmpty())
    }

    @Test
    fun aDeviceSendingItselfIsNoUse() {
        val plain = DevicePresets.standardOf(PhysicalDevice.CONTROLLER)
        val key = InputSource.Key(AndroidKey.BUTTON_A)
        assertEquals(emptyList<ActionUses.Use>(), ActionUses.of(Workspace("w", "w", pads = listOf(AttachedPad("p", mappings = plain)))).of(OutputTarget.Pad(GamepadButton.A)))
        val remapped = ActionUses.of(Workspace("w", "w", pads = listOf(AttachedPad("p", mappings = listOf(Mapping(key, OutputTarget.Pad(GamepadButton.B)))))))
        assertEquals(1, remapped.of(OutputTarget.Pad(GamepadButton.B)).size)
    }
}

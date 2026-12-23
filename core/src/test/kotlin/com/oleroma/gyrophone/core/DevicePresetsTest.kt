package com.oleroma.gyrophone.core

import com.oleroma.gyrophone.core.model.DevicePreset
import com.oleroma.gyrophone.core.model.KeyTiming
import com.oleroma.gyrophone.core.model.How
import com.oleroma.gyrophone.core.engine.MappingEngine
import com.oleroma.gyrophone.core.engine.PadDevice
import com.oleroma.gyrophone.core.hid.HidUsage
import com.oleroma.gyrophone.core.hid.MouseState
import com.oleroma.gyrophone.core.model.AndroidAxis
import com.oleroma.gyrophone.core.model.AndroidKey
import com.oleroma.gyrophone.core.model.ButtonGesture
import com.oleroma.gyrophone.core.model.DevicePresets
import com.oleroma.gyrophone.core.model.GamepadButton
import com.oleroma.gyrophone.core.model.InputSource
import com.oleroma.gyrophone.core.model.Mapping
import com.oleroma.gyrophone.core.model.MouseButton
import com.oleroma.gyrophone.core.model.MouseMotion
import com.oleroma.gyrophone.core.model.OutputTarget
import com.oleroma.gyrophone.core.model.PhysicalLayouts
import com.oleroma.gyrophone.core.model.Profile
import com.oleroma.gyrophone.core.model.Workspace
import com.oleroma.gyrophone.core.model.WorkspaceMappings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Device presets: pinned by workspaces, mapping any pad, a keyboard and a mouse. */
class DevicePresetsTest {
    private val pad = PadDevice(id = 1, vendorId = 0x1234, productId = 1, name = "Some pad")
    private val keyboard = PadDevice(id = 2, vendorId = 0, productId = 0, name = "Keyboard", keyboard = true)
    private val mouse = PadDevice(id = 3, vendorId = 0, productId = 0, name = "Mouse", mouse = true)
    private val phone = PadDevice(id = 4, vendorId = 0, productId = 0, name = "Phone", phone = true)
    private val A = 1 shl GamepadButton.A.bit

    private fun engine(pinned: Boolean, change: (com.oleroma.gyrophone.core.model.DevicePreset) -> com.oleroma.gyrophone.core.model.DevicePreset = { it }): MappingEngine {
        val preset = change(DevicePresets.standard("preset1", "Preset 1"))
        val set = Profile(
            "t", "t", listOf(Workspace("w", "w", devicePreset = if (pinned) "preset1" else null)),
            devicePresets = listOf(preset),
        )
        return MappingEngine(WorkspaceMappings.resolve(set))
    }

    @Test fun anyPadUsesThePinnedPreset() {
        val e = engine(pinned = true)
        e.setKey(pad, AndroidKey.BUTTON_A, true)
        assertEquals(A, e.snapshot().gamepad.buttons)
    }

    @Test fun withNoPresetDevicesDoNothing() {
        val e = engine(pinned = false)
        assertEquals(false, e.setKey(pad, AndroidKey.BUTTON_A, true))
        e.setKey(keyboard, 29, true)
        e.setKey(mouse, AndroidKey.MOUSE_LEFT, true)
        e.mouseMove(mouse, 10f, 0f)
        val s = e.snapshot()
        assertEquals(0, s.gamepad.buttons)
        assertTrue(s.keyboard.keys.isEmpty())
        assertEquals(MouseState(), s.mouse)
    }

    @Test fun theStandardKeyboardTypesTheSameKeys() {
        val e = engine(pinned = true)
        e.setKey(keyboard, 29, true) // A
        assertEquals(listOf(0x04), e.snapshot().keyboard.keys)
    }

    @Test fun mouseButtonsWheelAndMovementGoThrough() {
        val e = engine(pinned = true)
        e.setKey(mouse, AndroidKey.MOUSE_RIGHT, true)
        e.setKey(mouse, AndroidKey.MOUSE_WHEEL_UP, true)
        e.setKey(mouse, AndroidKey.MOUSE_WHEEL_UP, false)
        e.mouseMove(mouse, 3.5f, -2f)
        e.mouseMove(mouse, 0.5f, 0f)
        val s = e.snapshot().mouse
        assertEquals(1 shl MouseButton.RIGHT.bit, s.buttons)
        assertEquals(MouseState.WHEEL_UNIT, s.wheel)
        assertEquals(4, s.dx)
        assertEquals(-2, s.dy)
    }

    @Test fun mouseMovementCanScrollAndButtonsHaveGestures() {
        val e = engine(pinned = true) { p ->
            p.copy(
                mouse = listOf(
                    Mapping(InputSource.Axis(AndroidAxis.MOUSE_Y), OutputTarget.MouseAxis(MouseMotion.WHEEL)),
                    Mapping(InputSource.KeyGesture(AndroidKey.MOUSE_BACK, ButtonGesture.LONG_PRESS), OutputTarget.Pad(GamepadButton.A)),
                ),
            )
        }
        e.mouseMove(mouse, 0f, -MappingEngine.MOUSE_COUNTS_PER_NOTCH)
        assertEquals(MouseState.WHEEL_UNIT, e.snapshot().mouse.wheel)
        e.setKey(mouse, AndroidKey.MOUSE_BACK, true)
        assertEquals(0, e.snapshot().gamepad.buttons)
    }

    @Test fun everyDrawnKeyIsMappedByTheStandardKeyboard() {
        val drawn = PhysicalLayouts.keyboardRows.flatten().mapNotNull { it.code }
        val mapped = DevicePresets.standardKeyboard().map { (it.source as InputSource.Key).keyCode }.toSet()
        assertTrue(mapped.containsAll(drawn))
        // Keys the drawing has no place for still reach the PC.
        for (code in listOf(85, 87, 88, 24, 25, 164)) assertTrue("keycode $code", code in mapped)
        for (row in PhysicalLayouts.keyboardRows) {
            assertTrue(row.sumOf { it.width.toDouble() } <= PhysicalLayouts.KEYBOARD_UNITS + 0.001)
        }
    }

    @Test fun theRockerTurnsThePcVolumeEvenWithNoPreset() {
        for (pinned in listOf(true, false)) {
            val e = engine(pinned)
            assertTrue(e.setKey(phone, AndroidKey.VOLUME_UP, true))
            assertEquals(listOf(HidUsage.VOLUME_UP), e.snapshot().keyboard.keys)
            e.setKey(phone, AndroidKey.VOLUME_UP, false)
            e.setKey(phone, AndroidKey.VOLUME_DOWN, true)
            assertEquals(listOf(HidUsage.VOLUME_DOWN), e.snapshot().keyboard.keys)
        }
    }

    @Test fun aMappedRockerKeyKeepsItsMappingAndTheOtherStaysVolume() {
        val e = engine(pinned = true) {
            it.copy(phone = listOf(Mapping(InputSource.KeyGesture(AndroidKey.VOLUME_UP, ButtonGesture.LONG_PRESS), OutputTarget.Key(0x04))))
        }
        e.setKey(phone, AndroidKey.VOLUME_UP, true)
        assertTrue(e.snapshot().keyboard.keys.isEmpty())
        e.setKey(phone, AndroidKey.VOLUME_UP, false)
        e.setKey(phone, AndroidKey.VOLUME_DOWN, true)
        assertEquals(listOf(HidUsage.VOLUME_DOWN), e.snapshot().keyboard.keys)
    }

    @Test fun theRockerIsNotAKeyboardKeyAndAKeyboardIsNotTheRocker() {
        // The rocker's Volume up remapped: a keyboard's Volume up still does what the keyboard maps.
        val e = engine(pinned = true) {
            it.copy(phone = listOf(Mapping(InputSource.Key(AndroidKey.VOLUME_UP), OutputTarget.Key(0x04))))
        }
        e.setKey(keyboard, AndroidKey.VOLUME_UP, true)
        assertEquals(listOf(HidUsage.VOLUME_UP), e.snapshot().keyboard.keys)
    }

    @Test fun aKeyboardsMediaKeysReachThePc() {
        val e = engine(pinned = true)
        e.setKey(keyboard, 85, true) // KEYCODE_MEDIA_PLAY_PAUSE, not in the drawing
        assertEquals(listOf(HidUsage.PLAY_PAUSE), e.snapshot().keyboard.keys)
    }

    @Test fun storedSetsKeepTheirOwnPhoneMappingsOnly() {
        val set = Profile("t", "t", listOf(Workspace("w", "w")), devicePresets = listOf(DevicePresets.standard("p", "P").copy(phone = emptyList())))
        val resolved = WorkspaceMappings.resolve(set)
        assertEquals(DevicePresets.standardPhone(), resolved.devicePresets.single().phone)
        assertEquals(DevicePresets.standardPhone(), resolved.workspaces.single().phone)
        assertTrue(WorkspaceMappings.store(resolved).workspaces.single().phone.isEmpty())
    }

    @Test
    fun resettingTimesKeepsEachKeysHow() {
        val p = DevicePreset("p", "P", timings = listOf(
            KeyTiming(1, longPressMs = 200), KeyTiming(2, doubleTapMs = 200, how = How.REPEAT, repeat = 3), KeyTiming(3, how = How.TOGGLE),
        ))
        assertEquals(listOf(KeyTiming(2, how = How.REPEAT, repeat = 3), KeyTiming(3, how = How.TOGGLE)), p.withoutTimes().timings)
    }
}

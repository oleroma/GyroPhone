package com.oleroma.gyrophone.core

import com.oleroma.gyrophone.core.model.BindableInput
import com.oleroma.gyrophone.core.model.Bindings
import com.oleroma.gyrophone.core.model.ButtonHow
import com.oleroma.gyrophone.core.model.DialSettings
import com.oleroma.gyrophone.core.model.InputSource
import com.oleroma.gyrophone.core.model.Mapping
import com.oleroma.gyrophone.core.model.MappingPresets
import com.oleroma.gyrophone.core.model.MappingProfiles
import com.oleroma.gyrophone.core.model.OutputTarget
import com.oleroma.gyrophone.core.model.ProfileJson
import com.oleroma.gyrophone.core.model.SlideMode
import com.oleroma.gyrophone.core.model.SpinWay
import com.oleroma.gyrophone.core.model.TouchControl
import com.oleroma.gyrophone.core.model.TouchKind
import com.oleroma.gyrophone.core.model.WheelFire
import com.oleroma.gyrophone.core.model.WheelSettings
import com.oleroma.gyrophone.core.model.Workspace
import com.oleroma.gyrophone.core.model.WorkspaceMappings
import com.oleroma.gyrophone.core.model.slideInputs
import com.oleroma.gyrophone.core.model.wheelLabels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Action wheels and dials as settings and mappings: saving, copying, listing. */
class SlideInputsModelTest {
    private val button = TouchControl("b", TouchKind.BUTTON, "B", 0.5f, 0.5f)
    private val wheel = button.copy(
        slide = SlideMode.WHEEL,
        wheel = WheelSettings(5, center = true, delayMs = 0, fire = WheelFire.POINTING, tick = false, names = mapOf(-1 to "Mid", 2 to "Heal")),
    )
    private val slot = InputSource.WheelSlot("b", 2)
    private val spin = InputSource.Spin("b", SpinWay.COUNTER)
    private fun key(s: InputSource, k: Int = 4) = Mapping(s, OutputTarget.Key(k))
    private fun workspace(c: TouchControl, vararg ms: Mapping) = Workspace(id = "w", name = "w", touchControls = listOf(c), mappings = ms.toList())

    @Test
    fun theySurviveSaving() {
        val c = wheel.copy(dial = DialSettings(60, tick = false))
        val p = ProfileJson.normalize(single(workspace(c, key(slot), key(spin), key(InputSource.WheelSlot("b", WheelSettings.CENTER)))))
        val back = ProfileJson.decode(ProfileJson.encode(p)).workspaces.single()
        assertEquals(c, back.touchControls.single())
        assertEquals(p.workspaces.single().mappings, back.mappings)
    }

    @Test
    fun aButtonWithoutThemHasNone() {
        assertEquals(SlideMode.OFF, button.slide)
        assertTrue(slideInputs(button).isEmpty())
        val text = """{"id":"p","name":"p","workspaces":[{"id":"w","name":"w","touchControls":[{"id":"b","kind":"BUTTON","label":"B","x":0.5,"y":0.5}]}]}"""
        assertEquals(button, ProfileJson.decode(text).workspaces.single().touchControls.single())
    }

    @Test
    fun aBuildThatDoesNotKnowAnInputSkipsOnlyItsMapping() {
        val text = ProfileJson.encode(single(workspace(wheel, key(slot), key(InputSource.Touch("b")))))
        assertTrue("wheel_slot" in text)
        val old = ProfileJson.decodeLenient(text.replace("wheel_slot", "from_the_future"))
        assertNotNull(old)
        assertEquals(listOf(key(InputSource.Touch("b"))), old!!.profile.workspaces.single().mappings)
    }

    @Test
    fun onlyTheModeInUseHasCards() {
        fun sources(c: TouchControl) = slideInputs(c).map { it.sources.single() }
        assertEquals((0..4).map { InputSource.WheelSlot("b", it) } + InputSource.WheelSlot("b", -1), sources(wheel))
        assertEquals(SpinWay.entries.map { InputSource.Spin("b", it) }, sources(wheel.copy(slide = SlideMode.DIAL)))
        val all = Bindings.touchInputs(wheel).flatMap { it.sources }
        assertEquals(all.size, all.toSet().size)
        assertTrue(all.containsAll(sources(wheel)))
    }

    @Test
    fun slotNamesSayWhereTheyAre() {
        assertEquals("Slot 1 ↑", WheelSettings.slotName(0, 8))
        assertEquals("Slot 3 →", WheelSettings.slotName(2, 8))
        assertEquals("Slot 4 ←", WheelSettings.slotName(3, 4))
        assertEquals("Slot 12 ↖", WheelSettings.slotName(11, 12).also { assertFalse('?' in it) })
        assertEquals("Middle slot", WheelSettings.slotName(-1, 8))
    }

    @Test
    fun aSlotShowsItsNameElseWhatItDoes() {
        val ms = listOf(key(InputSource.WheelSlot("b", 0)), key(slot, 5), key(InputSource.WheelSlot("b", 1)), key(InputSource.WheelSlot("b", 1), 6))
        assertEquals(listOf("A", "A + C", "Heal", "", "", "Mid"), wheelLabels(wheel, ms))
        assertEquals("B", wheelLabels(wheel.copy(wheel = wheel.wheel.named(2, "")), ms)[2])
        assertEquals("Up", wheel.wheel.named(0, "Up").names[0])
    }

    @Test
    fun theyBelongToTheirButton() {
        for (s in listOf(slot, spin)) assertEquals("b", MappingProfiles.touchId(s))
        assertEquals(key(slot.copy(id = "c")), WorkspaceMappings.rekey(key(slot), "b", "c"))
        assertEquals(key(spin.copy(id = "c")), WorkspaceMappings.rekey(key(spin), "b", "c"))
    }

    @Test
    fun presetsKeepTheSlotForAButtonAndFitAnyCardForOne() {
        assertEquals(InputSource.WheelSlot("", 2), MappingPresets.slot(slot, keepFingers = true))
        assertEquals(MappingPresets.slot(slot), MappingPresets.slot(InputSource.WheelSlot("x", 6)))
        assertEquals(MappingPresets.slot(spin), MappingPresets.slot(InputSource.Spin("x", SpinWay.CLOCKWISE)))
        val w = workspace(wheel)
        val put = MappingPresets.applySettings(button.copy(id = "c"), wheel, MappingPresets.BUTTON_SETTINGS, w)
        assertEquals(SlideMode.WHEEL, put.slide)
        assertEquals(wheel.wheel, put.wheel)
    }

    @Test
    fun aSlotTakesItsButtonsHow() {
        assertEquals("b", ButtonHow.ownerOf(slot))
        assertEquals("b", ButtonHow.ownerOf(spin))
    }

    @Test
    fun aSlotIsEditedLikeAnyInput() {
        val input = BindableInput("s", listOf(slot))
        val ms = Bindings.addTarget(listOf(key(InputSource.WheelSlot("b", 1))), input, OutputTarget.Key(9))
        assertEquals(listOf<OutputTarget>(OutputTarget.Key(9)), Bindings.targets(ms, input))
        assertEquals(2, ms.size)
        assertEquals(1, Bindings.removeTarget(ms, input, OutputTarget.Key(9)).size)
    }
}

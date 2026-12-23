package com.oleroma.gyrophone.core

import com.oleroma.gyrophone.core.model.AxisRange
import com.oleroma.gyrophone.core.model.Bindings
import com.oleroma.gyrophone.core.model.ChipEdit
import com.oleroma.gyrophone.core.model.EditHistory
import com.oleroma.gyrophone.core.model.GyroSettings
import com.oleroma.gyrophone.core.model.HeldButton
import com.oleroma.gyrophone.core.model.How
import com.oleroma.gyrophone.core.model.InputSource
import com.oleroma.gyrophone.core.model.MapOptions
import com.oleroma.gyrophone.core.model.Mapping
import com.oleroma.gyrophone.core.model.MappingPreset
import com.oleroma.gyrophone.core.model.MappingPresets
import com.oleroma.gyrophone.core.model.MappingSet
import com.oleroma.gyrophone.core.model.NamedSens
import com.oleroma.gyrophone.core.model.OutputTarget
import com.oleroma.gyrophone.core.model.PresetChip
import com.oleroma.gyrophone.core.model.PresetLevel
import com.oleroma.gyrophone.core.model.Profile
import com.oleroma.gyrophone.core.model.SliderOverride
import com.oleroma.gyrophone.core.model.TouchControl
import com.oleroma.gyrophone.core.model.TouchKind
import com.oleroma.gyrophone.core.model.Workspace
import com.oleroma.gyrophone.core.model.withSets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** The mapping editor's rules: Undo one step at a time, and what a dropped chip or a preset's chip is. */
class MappingEditTest {
    private val press = InputSource.Touch("b")
    private val start = Profile(
        "p", "p",
        workspaces = listOf(Workspace("a", "A", touchControls = listOf(TouchControl("b", TouchKind.BUTTON, "b", 0.5f, 0.5f)))),
        corners = emptyList(),
    )

    private fun Profile.edit(change: (Workspace) -> Workspace) = updateWorkspace(0, change)
    private fun Profile.control(change: (TouchControl) -> TouchControl) = edit { w -> w.copy(touchControls = w.touchControls.map(change)) }
    private fun Profile.map(key: Int) = edit { it.copy(mappings = it.mappings + Mapping(press, OutputTarget.Key(key))) }

    @Test fun undoTakesBackOneChangeAtATimeWhateverItWas() {
        val held = HeldButton("CONTROLLER:a", listOf(InputSource.Key(96)))
        val states = listOf(
            start,
            start.map(4),
            start.map(4).control { it.copy(label = "Aim") },
            start.map(4).control { it.copy(label = "Aim", how = How.TOGGLE) }.map(5),
            start.map(4).edit { it.copy(sets = listOf(MappingSet(1)), heldButtons = listOf(held)) },
            start.map(4).edit { it.withSets(emptyList(), 1) },
        )
        var h = states.drop(1).fold(EditHistory(states.first())) { r, p -> r.record(p) }
        for (p in states.dropLast(1).reversed()) {
            h = h.back()!!
            assertEquals(p, h.now)
        }
        assertNull(h.back())
        for (p in states.drop(1)) {
            h = h.forward()!!
            assertEquals(p, h.now)
        }
        assertNull(h.forward())
        // A new change after an undo ends what could be redone.
        assertNull(h.back()!!.record(start.map(9)).forward())
    }

    @Test fun undoLeavesTheCardOrderAsItIsArranged() {
        val h = EditHistory(start).record(start.map(4))
        val arranged = start.map(4).control { it.copy(cardOrder = listOf("x"), customOrder = listOf("x")) }
        // Arranging cards is no step.
        assertSame(h, h.record(arranged))
        val back = EditHistory.restored(h.back()!!.now, arranged)
        assertEquals(emptyList<Mapping>(), back.workspaces[0].mappings)
        assertEquals(listOf("x"), back.workspaces[0].touchControls.single().cardOrder)
    }

    @Test fun aNewSliderChipStartsWithARangeAroundWhatItChanges() {
        val gyro = GyroSettings(sensitivity = 10f)
        assertEquals(AxisRange(8f, 12f), ChipEdit.startRange(OutputTarget.GyroSens(), gyro, 2f))
        assertEquals(AxisRange(8f, 12f), ChipEdit.startRange(OutputTarget.GyroSens(named = 3), gyro, 2f))
        assertEquals(AxisRange(1.6f, 2.4f), ChipEdit.startRange(OutputTarget.TouchSens(), gyro, 2f))
        assertEquals(ChipEdit.TAP_TIME_RANGE, ChipEdit.startRange(OutputTarget.TapTime, gyro, 2f))
        assertNull(ChipEdit.startRange(OutputTarget.Key(4), gyro, 2f))
    }

    @Test fun aChipFollowingItsButtonComparesByTheButtonsHow() {
        val follows = Bindings.Entry(OutputTarget.Key(4), null)
        val toggles = Bindings.Entry(OutputTarget.Key(4), MapOptions(how = How.TOGGLE))
        assertEquals(ChipEdit.shapeOn(toggles, press, How.HELD, 1).first, ChipEdit.shapeOn(follows, press, How.TOGGLE, 1).first)
        assertNotEquals(ChipEdit.shapeOn(toggles, press, null, 1), ChipEdit.shapeOn(follows, press, null, 1))
    }

    @Test fun aPresetBringsItsNamedSensitivityByName() {
        val (w, id) = NamedSens.add(Workspace("a", "A"), touch = false)
        val a = NamedSens.rename(w, id, "Aim").copy(sliders = listOf(SliderOverride(OutputTarget.GyroSens(named = id), 7f)))
        val chip = PresetChip(InputSource.Touch(""), OutputTarget.GyroSens(named = id), null, AxisRange(1f, 2f), perDp = 0.3f)
        val saved = MappingPresets.decode(MappingPresets.encode(listOf(MappingPreset("1", "P", PresetLevel.CHIP, chip.slot, listOf(chip)).withSens(a))))!!.single()
        val b = NamedSens.add(Workspace("b", "B"), touch = false).first
        val brought = MappingPresets.bring(b, saved.chips, saved.control, saved.namedSens, saved.sensValues)
        val aim = brought.workspace.namedSens.single { it.name == "Aim" }.id
        assertNotEquals(id, aim)
        assertEquals(chip.copy(target = OutputTarget.GyroSens(named = aim)), brought.chips.single())
        assertEquals(7f, brought.workspace.sliders.single().value)
    }
}

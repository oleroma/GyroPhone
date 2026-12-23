package com.oleroma.gyrophone.core

import com.oleroma.gyrophone.core.engine.MappingEngine
import com.oleroma.gyrophone.core.model.AxisRange
import com.oleroma.gyrophone.core.model.ButtonGyro
import com.oleroma.gyrophone.core.model.ButtonLibrary
import com.oleroma.gyrophone.core.model.ControlGroups
import com.oleroma.gyrophone.core.model.ControlSizing
import com.oleroma.gyrophone.core.model.FingerAxis
import com.oleroma.gyrophone.core.model.GlobalControls
import com.oleroma.gyrophone.core.model.GyroDisplay
import com.oleroma.gyrophone.core.model.GyroDisplayKind
import com.oleroma.gyrophone.core.model.GyroSettings
import com.oleroma.gyrophone.core.model.HapticFeel
import com.oleroma.gyrophone.core.model.HapticEdge
import com.oleroma.gyrophone.core.model.How
import com.oleroma.gyrophone.core.model.InputSource
import com.oleroma.gyrophone.core.model.InheritCard
import com.oleroma.gyrophone.core.model.MapOptions
import com.oleroma.gyrophone.core.model.Mapping
import com.oleroma.gyrophone.core.model.MappingPresets
import com.oleroma.gyrophone.core.model.MappingSet
import com.oleroma.gyrophone.core.model.MotionAxis
import com.oleroma.gyrophone.core.model.MouseMotion
import com.oleroma.gyrophone.core.model.MoveSlot
import com.oleroma.gyrophone.core.model.NamedSens
import com.oleroma.gyrophone.core.model.Orientation
import com.oleroma.gyrophone.core.model.OutputTarget
import com.oleroma.gyrophone.core.model.Profile
import com.oleroma.gyrophone.core.model.SensLink
import com.oleroma.gyrophone.core.model.SliderOverride
import com.oleroma.gyrophone.core.model.SurfaceInput
import com.oleroma.gyrophone.core.model.SurfaceSettings
import com.oleroma.gyrophone.core.model.ToggleRule
import com.oleroma.gyrophone.core.model.TouchControl
import com.oleroma.gyrophone.core.model.TouchKind
import com.oleroma.gyrophone.core.model.TouchShape
import com.oleroma.gyrophone.core.model.TouchpadSettings
import com.oleroma.gyrophone.core.model.Workspace
import com.oleroma.gyrophone.core.model.WorkspaceDefaults
import com.oleroma.gyrophone.core.model.WorkspaceMappings
import com.oleroma.gyrophone.core.model.YawAxis
import com.oleroma.gyrophone.core.model.withSets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What global, library and copied buttons share between workspaces, and settings that must survive an edit elsewhere. */
class SharedSettingsTest {
    private fun button(id: String) = TouchControl(id, TouchKind.BUTTON, id, 0.5f, 0.5f)
    private fun Workspace.control(id: String) = touchControls.single { it.id == id }
    private fun Workspace.sens(name: String) = namedSens.single { it.name == name }.id

    private fun profile(a: Workspace, b: Workspace) = Profile("p", "p", workspaces = listOf(a, b), navButtons = true, corners = emptyList())

    private fun edit(p: Profile, index: Int, change: (Workspace) -> Workspace): Profile = GlobalControls.sync(p, p.updateWorkspace(index, change))

    private fun chip(id: String, sens: Int) = Mapping(InputSource.Touch(id), OutputTarget.GyroSens(named = sens), range = AxisRange(1f, 2f))

    // Item 23

    @Test fun deletingALayerLeavesAGlobalButtonsMappingsWhereAnotherWorkspaceHasThatLayer() {
        val one = listOf(MappingSet(1, "Aim"))
        val a = Workspace("a", "A", sets = one, touchControls = listOf(button("g")), mappings = listOf(Mapping(InputSource.Touch("g"), OutputTarget.Key(4), set = 1)))
        val p = GlobalControls.makeGlobal(profile(a, Workspace("b", "B", sets = one)), 0, "g")
        val after = edit(p, 0) { it.withSets(emptyList(), 1) }
        assertEquals(1, after.workspaces[1].mappings.single().set)
        // No workspace has it any more: its mappings go.
        val gone = edit(after, 1) { it.withSets(emptyList(), 1) }
        assertTrue(gone.workspaces.all { it.mappings.isEmpty() })
    }

    // Item 24

    @Test fun aGlobalButtonKeepsItsNamedSensitivityInEveryWorkspace() {
        val (a, aim) = NamedSens.add(Workspace("a", "A"), touch = false)
        val (b, other) = NamedSens.add(Workspace("b", "B"), touch = false)
        assertEquals(aim, other) // the same number, another sensitivity
        val first = NamedSens.rename(a, aim, "Aim").copy(
            touchControls = listOf(button("g").copy(gyro = listOf(ButtonGyro(yawLink = SensLink(SensLink.named(aim)))))),
            mappings = listOf(chip("g", aim)),
            sliders = listOf(SliderOverride(OutputTarget.GyroSens(named = aim), 6f)),
        )
        val p = GlobalControls.makeGlobal(profile(first, NamedSens.rename(b, other, "Slow")), 0, "g")
        val there = p.workspaces[1].sens("Aim")
        assertNotEquals(other, there)
        assertEquals(chip("g", there), p.workspaces[1].mappings.single())
        assertEquals(SensLink.named(there), p.workspaces[1].control("g").gyro.single().yawLink!!.from)
        assertEquals(6f, p.workspaces[1].sliders.single().value)

        // Renamed there and then edited here: still the same one, none added.
        val renamed = edit(p, 1) { NamedSens.rename(it, there, "Mine") }
        val moved = edit(renamed, 0) { w -> w.copy(touchControls = w.touchControls.map { it.copy(x = 0.9f) }) }
        assertEquals(0.9f, moved.workspaces[1].control("g").x)
        assertEquals(listOf("Slow", "Mine"), moved.workspaces[1].namedSens.map { it.name })
        assertEquals(chip("g", there), moved.workspaces[1].mappings.single())

        // Deleted here: the other workspace keeps its own, and a later edit there brings none back here.
        val deleted = edit(moved, 0) { NamedSens.delete(it, aim) }
        assertEquals(chip("g", there), deleted.workspaces[1].mappings.single())
        val later = edit(deleted, 1) { w -> w.copy(touchControls = w.touchControls.map { it.copy(x = 0.1f) }) }
        assertEquals(0.1f, later.workspaces[0].control("g").x)
        assertTrue(later.workspaces[0].namedSens.isEmpty())
        // Deleted in both: its chip goes.
        assertTrue(edit(later, 1) { NamedSens.delete(it, there) }.workspaces.all { it.mappings.isEmpty() })
    }

    @Test fun aLibraryButtonBringsItsNamedSensitivity() {
        val (w, id) = NamedSens.add(Workspace("a", "A"), touch = false)
        val a = NamedSens.rename(w, id, "Aim").copy(touchControls = listOf(button("x")), mappings = listOf(chip("x", id)))
        val saved = ButtonLibrary.decode(ButtonLibrary.encode(listOf(ButtonLibrary.save(a, a.control("x"), emptyList()))))!!.single()
        val b = NamedSens.add(Workspace("b", "B"), touch = false).first
        val added = ButtonLibrary.addTo(b, saved, "y") { it }
        assertEquals(chip("y", added.sens("Aim")), added.mappings.single())
        // Added again: the same one.
        assertEquals(2, ButtonLibrary.addTo(added, saved, "z") { it }.namedSens.size)
    }

    // Items 24 and 34

    @Test fun copiedMappingsUseTheNamedSensitivityByNameAndKeepALayersSettings() {
        val (w, id) = NamedSens.add(Workspace("a", "A"), touch = false)
        fun layer(name: String, sens: Float) = MappingSet(1, name, Workspace("", "", gyro = GyroSettings(sensitivity = sens), ownSettings = setOf(WorkspaceDefaults.gyroKey("sensitivity"))))
        val source = NamedSens.rename(w, id, "Aim").copy(sets = listOf(layer("Theirs", 30f)), touchControls = listOf(button("x")), mappings = listOf(chip("x", id)))
        val target = NamedSens.add(Workspace("b", "B", sets = listOf(layer("Mine", 5f))), touch = false).first
        val c = WorkspaceMappings.copy(target, source, withButtons = true).workspace
        assertEquals(id, c.sens("Sens 1"))
        assertEquals(c.sens("Aim"), (c.mappings.single { it.target is OutputTarget.GyroSens }.target as OutputTarget.GyroSens).named)
        assertEquals("Theirs", c.sets.single().name)
        assertEquals(5f, c.sets.single().settings!!.gyro.sensitivity)
    }

    // Item 25

    @Test fun groupingAGlobalButtonTiesItToNothingInOtherWorkspaces() {
        val own = listOf(button("l1").copy(group = "g1"), button("l2").copy(group = "g1"))
        val toggles = listOf(button("t1"), button("t2")).map { it.copy(how = How.TOGGLE, toggleSync = "t1") }
        var p = profile(
            Workspace("a", "A", touchControls = listOf(button("g").copy(how = How.TOGGLE), button("h").copy(how = How.TOGGLE), button("x").copy(how = How.TOGGLE))),
            Workspace("b", "B", touchControls = own + toggles),
        )
        p = GlobalControls.makeGlobal(GlobalControls.makeGlobal(p, 0, "g"), 0, "h")
        val grouped = edit(edit(p, 0) { ControlGroups.group(it, listOf("g", "x")) }) { it }
        assertEquals(setOf("g", "x"), ControlGroups.unitOf(grouped.workspaces[0].touchControls, "g"))
        assertEquals(setOf("g"), ControlGroups.unitOf(grouped.workspaces[1].touchControls, "g"))
        val synced = edit(p, 0) { ControlGroups.syncToggles(it, listOf("g", "x"), ToggleRule.FLIP) }
        assertNull(synced.workspaces[1].control("g").toggleSync)
        // Two global ones go together everywhere, apart from what is there.
        val both = edit(p, 0) { ControlGroups.syncToggles(it, listOf("g", "h"), ToggleRule.NEVER_BOTH) }
        val there = both.workspaces[1]
        assertEquals(there.control("g").toggleSync, there.control("h").toggleSync)
        assertNotEquals(there.control("t1").toggleSync, there.control("g").toggleSync)
        assertEquals(ToggleRule.NEVER_BOTH, there.control("g").toggleRule)
        // A new workspace gets the tie too, and taking it apart does so in all.
        val more = GlobalControls.sync(both, both.copy(workspaces = both.workspaces + Workspace("c", "C")))
        assertTrue(more.workspaces[2].control("g").toggleSync != null)
        val apart = edit(more, 1) { ControlGroups.unsyncToggles(it, listOf("g")) }
        assertTrue(apart.workspaces.all { it.control("g").toggleSync == null && it.control("h").toggleSync == null })
        assertEquals("t1", apart.workspaces[1].control("t1").toggleSync)
    }

    private fun edit(p: Profile, change: (Profile) -> Profile): Profile = GlobalControls.sync(p, change(p))

    @Test fun makingASyncedButtonGlobalLeavesItsSyncInItsWorkspace() {
        val pair = listOf(button("g"), button("x")).map { it.copy(sizeSync = "s1") }
        val others = listOf(button("l1"), button("l2")).map { it.copy(sizeSync = "s1") }
        val p = GlobalControls.makeGlobal(profile(Workspace("a", "A", touchControls = pair), Workspace("b", "B", touchControls = others)), 0, "g")
        assertEquals("s1", p.workspaces[0].control("g").sizeSync)
        assertNull(p.workspaces[1].control("g").sizeSync)
    }

    // Items 26 and 27

    @Test fun setOrientationKeepsItsAxisAndLevelsTheDisplaysInTheDraft() {
        val display = TouchControl("d", TouchKind.DISPLAY, "", 0.5f, 0.5f, display = GyroDisplay(kind = GyroDisplayKind.entries.first { it.pose }, rest = listOf(1f, 0f, 0f, 0f)))
        val p = GlobalControls.makeGlobal(profile(Workspace("a", "A", touchControls = listOf(display), ownSettings = emptySet()), Workspace("b", "B", ownSettings = emptySet())), 0, "d")
        val up = listOf(0f, 1f, 0f)
        val set = Orientation.set(p, 1, YawAxis.SCREEN_Y, 0f, up)
        assertEquals(YawAxis.SCREEN_Y, set.workspaces[1].gyro.yawAxis)
        assertEquals(p.workspaces[0].gyro, set.workspaces[0].gyro)
        assertTrue(set.workspaces.all { it.control("d").display!!.levelUp == up && it.control("d").display!!.rest == null })
        // Its own from now on: the Defaults no longer change it.
        assertTrue(WorkspaceDefaults.gyroKey("yawAxis") in set.workspaces[1].ownSettings!!)
    }

    // Item 36

    private fun List<TouchControl>.of(id: String) = single { it.id == id }

    @Test fun theSizeSlidersSizeSyncedAndGroupedControlsToo() {
        val round = button("r").copy(size = 0.2f, sizeSync = "s", x = 0.2f)
        val wide = button("q").copy(size = 0.4f, shape = TouchShape.SQUARE, aspect = 0.5f, sizeSync = "s")
        val synced = ControlSizing.resize(listOf(round, wide, button("o").copy(size = 0.2f)), "q", 0.5f, 0.2f, portrait = false, padWidth = 2f, padHeight = 1f)
        assertEquals(0.3f, synced.of("r").size, 1e-4f)
        assertEquals(0.2f, synced.of("r").x, 1e-4f)
        assertEquals(0.4f, synced.of("q").aspect, 1e-4f)
        assertEquals(0.2f, synced.of("o").size, 1e-4f)

        val left = button("l").copy(size = 0.2f, x = 0.3f, group = "g")
        val right = button("m").copy(size = 0.2f, x = 0.5f, group = "g")
        val twice = ControlSizing.resize(listOf(left, right), "l", 0.4f, 0.4f, portrait = false, padWidth = 2f, padHeight = 1f)
        assertEquals(listOf(0.4f, 0.4f), twice.map { it.size })
        assertEquals(0.2f, twice.of("l").x, 1e-4f)
        assertEquals(0.6f, twice.of("m").x, 1e-4f)
        // As far as the smallest member allows.
        val small = ControlSizing.resize(listOf(left, right.copy(size = 0.1f)), "l", 0.06f, 0.06f, portrait = false, padWidth = 2f, padHeight = 1f)
        assertEquals(TouchControl.MIN_SIZE, small.of("m").size, 1e-4f)
        assertEquals(0.12f, small.of("l").size, 1e-4f)
    }

    // Item 31

    @Test fun aButtonPresetBringsEverySetting() {
        val from = button("a").copy(
            how = How.TOGGLE, repeat = 3, initialOn = true, endsOnLetGo = true, endsAfterMs = 500, endsOnNextInput = true, endsOnSame = true,
            inherit = setOf(InheritCard(1, SurfaceInput.TAP)), haptics = HapticFeel(strength = 200), hapticEdge = HapticEdge.entries.last(),
        )
        val to = button("b")
        val got = MappingPresets.applySettings(to, from, MappingPresets.BUTTON_SETTINGS, Workspace("w", "w"))
        assertEquals(from.copy(id = to.id, label = to.label), got)
        // A plain button's preset makes a Toggle one plain again.
        assertNull(MappingPresets.applySettings(from, button("a"), MappingPresets.BUTTON_SETTINGS, Workspace("w", "w")).how)
        val stick = TouchControl("s", TouchKind.STICK, "s", 0f, 0f)
        val flick = MappingPresets.applySettings(stick, stick.copy(flick = true, outerRing = 0.7f), MappingPresets.BUTTON_SETTINGS, Workspace("w", "w"))
        assertTrue(flick.flick)
        assertEquals(0.7f, flick.outerRing)
    }

    // Item 33

    @Test fun deletingANamedSensitivityKeepsALayersValue() {
        val (w, id) = NamedSens.add(Workspace("w", "w", gyro = GyroSettings(sensitivity = 16f)), touch = false)
        val layer = MappingSet(1, "", Workspace("", "", gyro = GyroSettings(yawLink = SensLink(SensLink.named(id))), ownSettings = setOf(WorkspaceDefaults.gyroKey("yawLink"))))
        val before = w.copy(sets = listOf(layer), sliders = listOf(SliderOverride(OutputTarget.GyroSens(named = id), 4f)))
        val after = NamedSens.delete(before, id)
        assertEquals(4f, WorkspaceDefaults.overlay(after, after.sets.single()).gyro.sensitivityOf(MotionAxis.YAW), 0f)
        assertEquals(setOf(WorkspaceDefaults.gyroKey("yawSensitivity")), WorkspaceDefaults.layerOwn(after.sets.single()))
    }

    // Item 35

    /** The counts a 60 dp slide on button "b" moves the mouse, with Touch sensitivity slider [target] at [value]. */
    private fun slide(surface: SurfaceSettings, target: OutputTarget, value: Float): Int {
        var now = 0L
        val moves = listOf(SurfaceInput.MOTION_X to MouseMotion.MOVE_X, SurfaceInput.MOTION_Y to MouseMotion.MOVE_Y)
        val w = Workspace(
            "w", "w",
            touchControls = listOf(button("b").copy(surface = surface), button("s")),
            mappings = moves.map { (i, o) -> Mapping(InputSource.Surface(1, i, id = "b"), OutputTarget.MouseAxis(o)) } +
                Mapping(InputSource.Finger("s", FingerAxis.Y), target, range = AxisRange(0f, 10f)),
            touchpad = TouchpadSettings(sensitivity = 1f, acceleration = 0f, inertia = false),
            namedSens = listOf(NamedSens(1, "Sens 1", touch = true)),
        )
        val e = MappingEngine(single(w)) { now }
        e.setFinger("s", 0.5f, value / 10f)
        e.snapshot()
        e.buttonDown(1, "b", 0f, 0f)
        var sum = 0
        for (i in 1..30) {
            now += 10_000_000
            e.buttonMove(1, i * 2f, 0f)
            sum += e.snapshot().mouse.dx
        }
        return sum
    }

    @Test fun aButtonsMoveFollowsTheTouchSensitivitySliderUnlessItHasItsOwn() {
        val all = OutputTarget.TouchSens()
        val base = slide(SurfaceSettings(), all, 1f)
        assertTrue(base > 0)
        assertEquals(4f, slide(SurfaceSettings(), all, 4f) / base.toFloat(), 0.2f)
        assertEquals(base, slide(SurfaceSettings(sensitivity = 1f), all, 4f))
        val named = OutputTarget.TouchSens(named = 1)
        val follows = SurfaceSettings(moves = TouchpadSettings(moves = null).withMove(MoveSlot.X1) { it.copy(link = SensLink(SensLink.named(1))) }.moves)
        assertEquals(4f, slide(follows, named, 4f) / base.toFloat(), 0.2f)
        assertEquals(base, slide(SurfaceSettings(), named, 4f))
    }
}

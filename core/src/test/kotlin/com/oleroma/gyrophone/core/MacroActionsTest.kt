package com.oleroma.gyrophone.core

import com.oleroma.gyrophone.core.engine.MappingEngine
import com.oleroma.gyrophone.core.engine.PadDevice
import com.oleroma.gyrophone.core.hid.HidState
import com.oleroma.gyrophone.core.hid.HidUsage
import com.oleroma.gyrophone.core.model.AndroidAxis
import com.oleroma.gyrophone.core.model.AttachedPad
import com.oleroma.gyrophone.core.model.Bindings
import com.oleroma.gyrophone.core.model.ChipEdit
import com.oleroma.gyrophone.core.model.Describe
import com.oleroma.gyrophone.core.model.DeviceMatch
import com.oleroma.gyrophone.core.model.Direction
import com.oleroma.gyrophone.core.model.GamepadButton
import com.oleroma.gyrophone.core.model.GyroSettings
import com.oleroma.gyrophone.core.model.InputSource
import com.oleroma.gyrophone.core.model.MapOptions
import com.oleroma.gyrophone.core.model.Mapping
import com.oleroma.gyrophone.core.model.MappingSet
import com.oleroma.gyrophone.core.model.MouseButton
import com.oleroma.gyrophone.core.model.MouseMotion
import com.oleroma.gyrophone.core.model.OutputTarget
import com.oleroma.gyrophone.core.model.ProfileJson
import com.oleroma.gyrophone.core.model.SequenceRecorder
import com.oleroma.gyrophone.core.model.SequenceStep
import com.oleroma.gyrophone.core.model.SequenceTimeline
import com.oleroma.gyrophone.core.model.StepKind
import com.oleroma.gyrophone.core.model.StickAxis
import com.oleroma.gyrophone.core.model.StickCurve
import com.oleroma.gyrophone.core.model.StickSpeed
import com.oleroma.gyrophone.core.model.StickTuning
import com.oleroma.gyrophone.core.model.TextTyping
import com.oleroma.gyrophone.core.model.TouchControl
import com.oleroma.gyrophone.core.model.TouchKind
import com.oleroma.gyrophone.core.model.Workspace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

private const val MS = 1_000_000L
private const val W = 0x1A
private const val E = 0x08
private const val Q = 0x14

/** Sticks moving the mouse, camera turns, sequences, typed text and Cycle's start over, on a fake clock. */
class MacroActionsTest {
    private var now = 1_000 * MS

    /** What the PC sees: each snapshot's time (ms since the start) with its output. */
    private class Seen(val ms: Long, val s: HidState)

    private val seen = ArrayList<Seen>()
    private val t0 = now

    private fun key(u: Int) = OutputTarget.Key(u)
    private fun tap(t: OutputTarget, ms: Int = 50) = SequenceStep(StepKind.TAP, t, ms)
    private fun press(t: OutputTarget) = SequenceStep(StepKind.PRESS, t)
    private fun release(t: OutputTarget) = SequenceStep(StepKind.RELEASE, t)
    private fun wait(ms: Int) = SequenceStep(StepKind.WAIT, ms = ms)
    private fun seq(vararg s: SequenceStep, stop: Boolean = false) = OutputTarget.Sequence(s.toList(), stop)

    private fun workspace(vararg m: Mapping, gyro: GyroSettings = GyroSettings(), sticks: Map<String, StickTuning> = emptyMap()) = Workspace(
        id = "w", name = "w", gyro = gyro, sets = listOf(MappingSet(1)), stickTunings = sticks,
        touchControls = listOf("a", "b", "c", "d").map { TouchControl(it, TouchKind.BUTTON, it, 0.5f, 0.5f) } +
            TouchControl("s", TouchKind.STICK, "", 0.5f, 0.5f, deadzone = 0.1f),
        mappings = m.filter { it.source !is InputSource.Axis },
        pads = listOf(AttachedPad("p", DeviceMatch(1, 2), mappings = m.filter { it.source is InputSource.Axis })),
    )

    private fun engine(w: Workspace) = MappingEngine(single(w)) { now }
    private fun engine(vararg m: Mapping, gyro: GyroSettings = GyroSettings()) = engine(workspace(*m, gyro = gyro))
    private fun on(id: String, t: OutputTarget, o: MapOptions? = null, set: Int = 0) = Mapping(InputSource.Touch(id), t, set, o)

    private fun MappingEngine.snap(): HidState = snapshot().also { seen.add(Seen((now - t0) / MS, it)) }

    /** Runs the pump for [ms]: a snapshot now, then whenever the engine asks for one. */
    private fun MappingEngine.run(ms: Long) {
        val end = now + ms * MS
        snap()
        while (true) {
            val d = touchpadDeadlineNanos()
            if (d > end) break
            assertTrue("asked for a snapshot in the past again and again", d > now)
            now = d
            snap()
        }
        now = end
    }

    private fun MappingEngine.click(id: String) {
        setTouch(id, true); snap(); setTouch(id, false)
    }

    private val HidState.down get() = allKeys.toSet() + (0 until 8).filter { keyboard.modifiers and (1 shl it) != 0 }.map { HidUsage.LEFT_CTRL + it }

    /** Each change of the keys held: "at: keys". */
    private fun keyLog(): List<Pair<Long, Set<Int>>> {
        val out = ArrayList<Pair<Long, Set<Int>>>()
        for (s in seen) if (s.s.down != (out.lastOrNull()?.second ?: emptySet<Int>())) out.add(s.ms to s.s.down)
        return out
    }

    private val totalX get() = seen.sumOf { it.s.mouse.dx }
    private val totalY get() = seen.sumOf { it.s.mouse.dy }

    // ---- Sticks ----

    private fun stick(axis: StickAxis, motion: MouseMotion, s: StickSpeed? = null, scale: Float = 1f) =
        Mapping(InputSource.TouchStick("s", axis), OutputTarget.MouseAxis(motion, scale, s))

    @Test fun aPushedStickMovesTheMouseByTime() {
        val e = engine(stick(StickAxis.X, MouseMotion.MOVE_X, StickSpeed(countsPerS = 1000f)))
        e.setTouchStick("s", 1f, 0f)
        e.run(1000)
        assertEquals(1000.0, totalX.toDouble(), 5.0)
        e.setTouchStick("s", 0f, 0f)
        seen.clear()
        e.run(1000)
        assertEquals(0, totalX)
        // At rest nothing wakes the pump.
        assertEquals(Long.MAX_VALUE, e.touchpadDeadlineNanos())
    }

    @Test fun itMovesAtOnceAndAsFarHoweverOftenItIsSent() {
        for (every in listOf(1L, 3L, 7L, 16L)) {
            seen.clear()
            val e = engine(stick(StickAxis.X, MouseMotion.MOVE_X, StickSpeed(countsPerS = 1000f)))
            e.setTouchStick("s", 1f, 0f)
            e.snap()
            assertTrue("no wait for the first step", totalX > 0)
            repeat((960 / every).toInt()) { now += every * MS; e.snap() }
            assertEquals("every $every ms", (960 / every * every).toDouble(), totalX.toDouble(), 5.0)
        }
    }

    @Test fun slowMotionAddsUpFromPartsOfACount() {
        val e = engine(stick(StickAxis.X, MouseMotion.MOVE_X, StickSpeed(countsPerS = 10f)))
        e.setTouchStick("s", 1f, 0f)
        e.run(10_000)
        assertEquals(100.0, totalX.toDouble(), 1.0)
    }

    @Test fun theDeadzoneIsRest() {
        val e = engine(stick(StickAxis.X, MouseMotion.MOVE_X))
        e.setTouchStick("s", 0.09f, 0f)
        e.run(2000)
        assertEquals(0, totalX)
    }

    @Test fun aPadStickWithoutTuningDoesNotDrift() {
        val pad = PadDevice(id = 1, vendorId = 1, productId = 2, name = "Pad")
        val m = Mapping(InputSource.Axis(AndroidAxis.Z), OutputTarget.MouseAxis(MouseMotion.MOVE_X, stick = StickSpeed(countsPerS = 1000f)))
        val e = engine(workspace(m))
        e.setAxis(pad, AndroidAxis.Z, 0.06f)
        e.run(2000)
        assertEquals(0, totalX)
        e.setAxis(pad, AndroidAxis.Z, -1f)
        e.run(500)
        assertEquals(-500.0, totalX.toDouble(), 5.0)
    }

    @Test fun aFlickStickMovesItsOwnWayOnly() {
        val pad = PadDevice(id = 1, vendorId = 1, productId = 2, name = "Pad")
        val m = Mapping(InputSource.Axis(AndroidAxis.Z), OutputTarget.MouseAxis(MouseMotion.MOVE_X))
        val e = engine(workspace(m, gyro = GyroSettings(gameCountsPer360 = 3600f), sticks = mapOf("rs" to StickTuning(flick = true))))
        e.setAxis(pad, AndroidAxis.Z, 1f)
        e.run(1000)
        assertEquals(900, totalX)
    }

    @Test fun withTheGameKnownTheSpeedIsInDegrees() {
        val e = engine(stick(StickAxis.X, MouseMotion.MOVE_X, StickSpeed(degPerS = 90f)), gyro = GyroSettings(gameCountsPer360 = 7200f))
        e.setTouchStick("s", 1f, 0f)
        e.run(1000)
        assertEquals(1800.0, totalX.toDouble(), 9.0)
    }

    @Test fun stickGyroAndTouchpadMotionAddUp() {
        val e = engine(stick(StickAxis.X, MouseMotion.MOVE_X, StickSpeed(countsPerS = 1000f)))
        e.setTouchStick("s", 1f, 0f)
        e.snap()
        repeat(100) { now += 4 * MS; e.addMouseMotion(-3, 2, fromGyro = true); e.snap() }
        assertEquals(400.0 - 300.0, totalX.toDouble(), 5.0)
        assertEquals(200, totalY)
    }

    @Test fun theCurveShapesThePushNotTheDirection() {
        val s = StickSpeed(countsPerS = 1000f, curve = StickCurve.SOFT)
        val e = engine(stick(StickAxis.X, MouseMotion.MOVE_X, s), stick(StickAxis.Y, MouseMotion.MOVE_Y, s))
        // 0.55 past a 0.1 deadzone is half way: a quarter of the speed, at the same angle.
        e.setTouchStick("s", 0.55f * 0.8f, 0.55f * 0.6f)
        e.run(1000)
        assertEquals(200.0, totalX.toDouble(), 3.0)
        assertEquals(150.0, totalY.toDouble(), 3.0)
    }

    @Test fun aStickScrollsNaturallyAndReverses() {
        val s = StickSpeed(notchesPerS = 10f)
        val e = engine(stick(StickAxis.Y, MouseMotion.WHEEL, s), stick(StickAxis.X, MouseMotion.HWHEEL, s, scale = -1f))
        e.setTouchStick("s", 0f, -1f)
        e.run(1000)
        assertEquals(1200.0, seen.sumOf { it.s.mouse.wheel }.toDouble(), 6.0)
        seen.clear()
        e.setTouchStick("s", 1f, 0f)
        e.run(1000)
        assertEquals(-1200.0, seen.sumOf { it.s.mouse.hwheel }.toDouble(), 6.0)
    }

    @Test fun tiltMovesTheMouse() {
        val e = engine(Mapping(InputSource.Tilt(StickAxis.X), OutputTarget.MouseAxis(MouseMotion.MOVE_X, stick = StickSpeed(countsPerS = 1000f))))
        e.setTilt(0.5f, 0f)
        e.run(1000)
        assertEquals(500.0, totalX.toDouble(), 3.0)
    }

    @Test fun afterAStallTheMouseDoesNotJump() {
        val e = engine(stick(StickAxis.X, MouseMotion.MOVE_X, StickSpeed(countsPerS = 1000f)))
        e.setTouchStick("s", 1f, 0f)
        e.run(100)
        seen.clear()
        now += 3000 * MS
        e.snap()
        assertTrue(totalX in 1..10)
    }

    @Test fun aLayerWithoutTheMappingStopsTheMouse() {
        val e = engine(stick(StickAxis.X, MouseMotion.MOVE_X), on("a", OutputTarget.Layer(1)))
        e.setTouchStick("s", 1f, 0f)
        e.run(100)
        e.setTouch("a", true)
        seen.clear()
        e.run(500)
        assertEquals(0, totalX)
    }

    @Test fun onlySticksAndTiltAreOfferedMouseSpeed() {
        val inputs = Bindings.touchInputs(TouchControl("s", TouchKind.STICK, "", 0.5f, 0.5f)) + Bindings.motionInputs() +
            Bindings.touchInputs(TouchControl("a", TouchKind.BUTTON, "", 0.5f, 0.5f))
        assertEquals(setOf("X axis", "Y axis", "Tilt sideways", "Tilt forward and back"), inputs.filter { it.mouseSpeed }.map { it.label }.toSet())
        fun offers(speed: Boolean) = Describe.pickerGroups(analog = true, swipe = false, mouseSpeed = speed).any { g -> g.second.any { it is OutputTarget.MouseAxis } }
        assertTrue(offers(true))
        assertFalse(offers(false))
    }

    // ---- Turns ----

    private val game = GyroSettings(gameCountsPer360 = 10_909f)

    @Test fun aTurnGoesAtOnceWithItsPress() {
        val e = engine(on("a", OutputTarget.Turn(180f)), gyro = GyroSettings(gameCountsPer360 = 3600f))
        e.setTouch("a", true)
        assertEquals(1800, e.snapshot().mouse.dx)
        e.run(1000) // held: once
        assertEquals(0, totalX)
    }

    @Test fun turnsComeBackToWhereTheyBegan() {
        val e = engine(on("a", OutputTarget.Turn(90f)), on("b", OutputTarget.Turn(90f, Direction.LEFT, overMs = 200)), gyro = game)
        repeat(4) { e.click("a"); e.run(50) }
        assertTrue(abs(totalX - 10_909) <= 1)
        repeat(4) { e.click("b"); e.run(300) }
        assertTrue(abs(totalX) <= 1)
    }

    @Test fun aTimedTurnIsEvenAndTwoAddUp() {
        val e = engine(on("a", OutputTarget.Turn(90f, Direction.UP, overMs = 200)), gyro = GyroSettings(gameCountsPer360 = 3600f))
        e.click("a")
        e.run(100)
        assertEquals(-450.0, totalY.toDouble(), 20.0)
        e.click("a")
        e.run(400)
        assertEquals(-1800, totalY)
        assertEquals(Long.MAX_VALUE, e.touchpadDeadlineNanos())
    }

    @Test fun withoutTheGameATurnDoesNothing() {
        val e = engine(on("a", OutputTarget.Turn(180f)))
        e.click("a")
        e.run(100)
        assertEquals(0, totalX)
    }

    @Test fun resetEndsATurn() {
        val e = engine(on("a", OutputTarget.Turn(90f, overMs = 1000)), gyro = game)
        e.click("a")
        e.run(100)
        e.reset()
        seen.clear()
        e.run(2000)
        assertEquals(0, totalX)
    }

    // ---- Sequences ----

    @Test fun aSequencePlaysOnceInTime() {
        val e = engine(on("a", seq(tap(key(E), 60), wait(100), press(key(W)), wait(200), release(key(W)))))
        e.setTouch("a", true)
        e.run(3000) // held all along: never again
        assertEquals(listOf(0L to setOf(E), 60L to emptySet(), 160L to setOf(W), 360L to emptySet<Int>()), keyLog())
        assertEquals(Long.MAX_VALUE, e.touchpadDeadlineNanos())
    }

    @Test fun letGoDoesNotStopItUnlessItSaysSo() {
        val steps = arrayOf(press(key(W)), wait(500), tap(key(E)))
        val e = engine(on("a", seq(*steps)), on("b", seq(*steps, stop = true)))
        e.click("a")
        e.run(1000)
        assertEquals(listOf(setOf(W), setOf(W, E), emptySet<Int>()), keyLog().map { it.second })
        seen.clear()
        e.setTouch("b", true)
        e.run(200)
        e.setTouch("b", false)
        e.run(1000)
        assertEquals(listOf(setOf(W), emptySet<Int>()), keyLog().map { it.second })
        assertEquals(200L, keyLog()[1].first - keyLog()[0].first)
    }

    @Test fun pressedAgainWhileItPlaysDoesNothingAndAfterItPlaysAgain() {
        val e = engine(on("a", seq(tap(key(E)), wait(200), tap(key(Q)))))
        e.click("a"); e.run(100)
        e.click("a"); e.run(500)
        assertEquals(2, keyLog().count { it.second.isNotEmpty() })
        e.click("a"); e.run(500)
        assertEquals(4, keyLog().count { it.second.isNotEmpty() })
    }

    @Test fun twoSequencesHoldTheSameKeyUntilTheLastLetsGo() {
        val e = engine(
            on("a", seq(press(key(W)), wait(300), release(key(W)), wait(400))), on("b", seq(press(key(W)), wait(500))),
            on("c", key(W)),
        )
        e.click("a"); e.run(100)
        e.click("b"); e.run(300) // a let go of W at 300
        assertEquals(setOf(W), seen.last().s.down)
        e.setTouch("c", true); e.run(300) // b ended at 600: the button holds it
        assertEquals(setOf(W), seen.last().s.down)
        assertEquals(1, keyLog().size)
        e.setTouch("c", false); e.snap()
        assertEquals(emptySet<Int>(), seen.last().s.down)
    }

    @Test fun theSameKeyTwiceIsTwoPresses() {
        val e = engine(on("a", seq(tap(key(E), 0), tap(key(E), 0))))
        e.click("a")
        e.run(1000)
        assertEquals(listOf(0L to setOf(E), 40L to emptySet(), 80L to setOf(E), 120L to emptySet<Int>()), keyLog())
    }

    @Test fun aLatePumpStillShowsEveryPress() {
        val e = engine(on("a", seq(tap(key(E)), tap(key(Q)), tap(key(W)))))
        e.setTouch("a", true)
        repeat(30) { e.snap(); now += 130 * MS }
        val shown = keyLog().map { it.second }
        assertTrue(shown.containsAll(listOf(setOf(E), setOf(Q), setOf(W))))
        assertEquals(emptySet<Int>(), shown.last())
    }

    @Test fun buttonsClicksAndTheWheelPlayToo() {
        val e = engine(on("a", seq(tap(OutputTarget.Mouse(MouseButton.BACK)), tap(OutputTarget.Pad(GamepadButton.A)), tap(OutputTarget.Wheel(-1)), tap(OutputTarget.SideWheel(1)))))
        e.click("a")
        e.run(500)
        assertEquals(1, seen.map { it.s.mouse.buttons }.distinct().count { it == 1 shl MouseButton.BACK.bit })
        assertTrue(seen.any { it.s.gamepad.buttons == 1 })
        assertEquals(-120, seen.sumOf { it.s.mouse.wheel })
        assertEquals(120, seen.sumOf { it.s.mouse.hwheel })
        assertEquals(0, seen.last().s.mouse.buttons)
    }

    @Test fun whatIsLeftDownIsLetGoAtTheEnd() {
        val e = engine(on("a", seq(press(key(W)), press(OutputTarget.Mouse(MouseButton.LEFT)))))
        e.click("a")
        assertEquals(setOf(W), seen.last().s.down)
        e.run(500)
        assertEquals(40L, keyLog().last().first)
        assertEquals(0, seen.last().s.mouse.buttons)
    }

    @Test fun layerWorkspaceAndResetLetEverythingGo() {
        val long = seq(press(key(W)), wait(5000))
        val layer = on("b", OutputTarget.Layer(1))
        fun started() = engine(on("a", long), layer).also { it.click("a"); it.run(100); assertEquals(setOf(W), seen.last().s.down) }
        val stops = listOf<(MappingEngine) -> Unit>({ it.setTouch("b", true) }, { it.reset() }, { it.workspaceIndex = 1 })
        for (stop in stops) {
            val e = started()
            stop(e)
            e.run(100)
            assertEquals(emptySet<Int>(), seen.last().s.down)
            assertEquals(Long.MAX_VALUE, e.touchpadDeadlineNanos())
        }
    }

    @Test fun aButtonThatChangesTheLayerAndPlaysKeepsPlaying() {
        val e = engine(on("a", seq(press(key(W)), wait(300))), on("a", OutputTarget.Layer(1)))
        e.click("a")
        e.run(200)
        assertEquals(setOf(W), seen.last().s.down)
    }

    @Test fun aLayerHoldSequenceStillSeesItsButtonLetGo() {
        val e = engine(on("a", seq(press(key(W)), wait(5000), stop = true)), on("a", OutputTarget.Layer(1, whileHeld = true)))
        e.setTouch("a", true); e.run(200)
        assertEquals(setOf(W), seen.last().s.down)
        e.setTouch("a", false); e.run(100)
        assertEquals(emptySet<Int>(), seen.last().s.down)
    }

    @Test fun stepsAndTimeAreLimited() {
        val e = engine(on("a", OutputTarget.Sequence(List(40) { wait(10) } + tap(key(E)))), on("b", OutputTarget.Sequence(listOf(press(key(W))) + List(20) { wait(5000) })))
        e.click("a"); e.run(2000)
        assertTrue(keyLog().isEmpty())
        val from = (now - t0) / MS
        e.click("b"); e.run(60_000)
        assertEquals(from + SequenceStep.MAX_TOTAL_MS, keyLog().last().first)
    }

    // ---- Text ----

    /** Reads the keys sent as a US keyboard would with the companion's order: new keys go down before old ones, and Shift, come up. */
    private fun read(): String {
        val out = StringBuilder()
        var was = emptySet<Int>()
        for (s in seen) {
            val now = s.s.down
            // A space is one with Shift too.
            val shift = (HidUsage.LEFT_SHIFT in now || HidUsage.LEFT_SHIFT in was) && key(0x2C).usage !in now
            for (u in now - was) if (!HidUsage.isModifier(u)) {
                out.append(ALL.first { c -> TextTyping.type(c.toString(), emptyMap()).steps.let { st -> st.any { it.target == key(u) } && st.any { it.target == key(HidUsage.LEFT_SHIFT) } == shift } })
            }
            was = now
        }
        return out.toString()
    }

    @Test fun textArrivesAsTyped() {
        val text = "Hello, WORLD! gg (100%) \"a+b\" ~x_Y"
        val e = engine(on("a", OutputTarget.TypeText(text, enter = true)))
        e.click("a")
        e.run(20_000)
        assertEquals(text + "\n", read())
        assertEquals(emptySet<Int>(), seen.last().s.down)
    }

    @Test fun charactersWithoutAKeyAreReported() {
        val t = TextTyping.type("a→é€!", emptyMap())
        assertEquals("→é€", t.missing)
        assertEquals("", t.unsure)
        assertEquals(2, t.steps.count { it.kind == StepKind.TAP })
    }

    @Test fun thePcsLayoutFindsItsOwnKeys() {
        val italian = mapOf(0x04 to "A", 0x2D to "'", 0x2F to "È", 0x38 to "-", 0x31 to "Ù", 0x1E to "1")
        val t = TextTyping.type("aè-'1?", italian)
        assertEquals("", t.missing)
        assertEquals("?", t.unsure)
        assertEquals(listOf(0x04, 0x2F, 0x38, 0x2D, 0x1E), t.steps.filter { it.kind == StepKind.TAP }.map { (it.target as OutputTarget.Key).usage }.take(5))
    }

    // ---- Cycle ----

    @Test fun cycleStartsOverAfterAWhileIdle() {
        val o = MapOptions(cycle = true, cycleResetMs = 2000)
        val e = engine(on("a", key(E), o), on("a", key(Q), o), on("a", key(W), o))
        fun next(idle: Long): Set<Int> {
            seen.clear(); e.click("a"); e.run(idle)
            return seen.first().s.down
        }
        assertEquals(listOf(setOf(E), setOf(Q), setOf(W), setOf(E), setOf(Q)), List(5) { next(500) })
        now += 2000 * MS
        assertEquals(setOf(E), next(500))
        assertEquals(setOf(Q), next(500))
    }

    @Test fun cycleResetIsTheWholeActions() {
        val a = Bindings.touchInputs(TouchControl("a", TouchKind.BUTTON, "", 0.5f, 0.5f)).first { InputSource.Touch("a") in it.sources }
        val o = MapOptions(cycle = true)
        val ms = listOf(on("a", key(E), o), on("a", key(Q)), on("a", key(W), o), on("b", key(W), o))
        val set = ChipEdit.withCycleReset(ms, a, 3000)
        assertEquals(listOf(3000, null, 3000, 0), set.map { it.options?.cycleResetMs })
        assertEquals(3000, ChipEdit.cycleReset(set, a))
    }

    // ---- Saving and the editor's helpers ----

    @Test fun theyAreSavedAndOlderBuildsLeaveOutOnlyThem() {
        val macros = listOf(
            seq(press(key(W)), tap(OutputTarget.Pad(GamepadButton.A)), wait(100), stop = true).copy(name = "Combo"),
            OutputTarget.TypeText("gg", enter = true), OutputTarget.Turn(45.5f, Direction.UP, 120), OutputTarget.SideWheel(1),
        )
        val stick = stick(StickAxis.X, MouseMotion.MOVE_X, StickSpeed(degPerS = 300f, curve = StickCurve.SOFT))
        val p = single(workspace(*macros.map { on("a", it) }.toTypedArray(), on("b", key(E)), stick))
        val text = ProfileJson.encode(p)
        assertEquals(p, ProfileJson.decode(text))
        var older = text
        for (n in listOf("sequence", "type_text", "turn", "side_wheel")) older = older.replace("\"type\": \"$n\"", "\"type\": \"newer_$n\"")
        val read = ProfileJson.decodeLenient(older)!!
        assertEquals(4, read.dropped)
        assertEquals(listOf(on("b", key(E)), stick), read.profile.workspaces.single().mappings)
    }

    @Test fun anOldStickMappingHasNoSpeedOfItsOwn() {
        val old = OutputTarget.MouseAxis(MouseMotion.MOVE_X)
        assertFalse("\"stick\"" in ProfileJson.encode(single(workspace(Mapping(InputSource.TouchStick("s", StickAxis.X), old)))))
    }

    @Test fun recordingMakesTapsAndWaits() {
        val r = SequenceRecorder()
        val shift = key(HidUsage.LEFT_SHIFT)
        r.press("e", key(E), 1000); r.release("e", 1063)
        r.press("s", shift, 1300); r.press("q", key(Q), 1402); r.press("pc q", key(Q), 1410); r.release("pc q", 1412); r.release("q", 1450); r.release("s", 1452)
        r.press("w", OutputTarget.Wheel(1), 1552); r.press("g", OutputTarget.GyroPause, 1600); r.press("n", null, 1610); r.release("w", 1700); r.release("x", 1700)
        assertEquals(
            listOf(tap(key(E), 60), wait(240), press(shift), wait(100), tap(key(Q), 50), release(shift), wait(100), tap(OutputTarget.Wheel(1), 0)),
            r.steps(),
        )
    }

    @Test fun keysPressedTogetherAreAComboOfSteps() {
        val ctrl = key(HidUsage.LEFT_CTRL)
        assertEquals(listOf(press(ctrl), tap(key(E)), release(ctrl)), SequenceStep.combo(listOf(ctrl, key(E))))
        assertEquals(listOf(tap(key(E))), SequenceStep.combo(listOf(key(E))))
    }

    @Test fun aStickSpeedGoesToBothAxesOfItsStickOnly() {
        val s = StickSpeed(degPerS = 400f)
        val z = Mapping(InputSource.Axis(AndroidAxis.Z), OutputTarget.MouseAxis(MouseMotion.MOVE_X))
        val rz = Mapping(InputSource.Axis(AndroidAxis.RZ), OutputTarget.MouseAxis(MouseMotion.MOVE_Y, scale = -1f))
        val left = Mapping(InputSource.Axis(AndroidAxis.Y), OutputTarget.MouseAxis(MouseMotion.MOVE_Y))
        val wheel = Mapping(InputSource.Axis(AndroidAxis.RZ), OutputTarget.MouseAxis(MouseMotion.WHEEL))
        val x = stick(StickAxis.X, MouseMotion.MOVE_X)
        val y = stick(StickAxis.Y, MouseMotion.MOVE_Y)
        val all = listOf(z, rz, left, wheel, x, y)
        fun speeds(m: Mapping) = ChipEdit.withStickSpeed(all, m.source, m.target as OutputTarget.MouseAxis, s).map { (it.target as OutputTarget.MouseAxis).stick }
        assertEquals(listOf(s, s, null, null, null, null), speeds(z))
        assertEquals(listOf(null, null, null, null, s, s), speeds(y))
        assertEquals(-1f, (ChipEdit.withStickSpeed(all, z.source, z.target as OutputTarget.MouseAxis, s)[1].target as OutputTarget.MouseAxis).scale)
    }

    @Test fun theTimelineShowsWhatIsDownWhen() {
        val t = SequenceTimeline.of(listOf(press(key(W)), wait(100), tap(key(E), 50), wait(50), release(key(W)), press(key(Q)), wait(30)))
        assertEquals(230, t.totalMs)
        assertEquals(
            listOf(SequenceTimeline.Bar(key(W), 0, 200), SequenceTimeline.Bar(key(E), 100, 150), SequenceTimeline.Bar(key(Q), 200, 230)), t.bars,
        )
        assertFalse(t.tooLong)
        assertTrue(SequenceTimeline.of(List(8) { wait(5000) }).tooLong)
    }

    @Test fun emptyOnesAreSetUpFirst() {
        assertTrue(ChipEdit.needsSetup(OutputTarget.Sequence()) && ChipEdit.needsSetup(OutputTarget.TypeText()))
        assertFalse(ChipEdit.needsSetup(OutputTarget.Turn()))
        for (t in Describe.allTargets) {
            assertNotNull(Describe.target(t)); assertTrue(Describe.shortTarget(t).isNotBlank())
        }
        assertEquals("W › E › Q…", Describe.shortTarget(seq(press(key(W)), tap(key(E)), wait(5), release(key(W)), tap(key(Q)), tap(key(E)))))
    }

    private companion object {
        val ALL: List<Char> = (' '..'~').toList() + '\n'
    }
}

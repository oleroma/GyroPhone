package com.oleroma.gyrophone.core

import com.oleroma.gyrophone.core.engine.HapticSink
import com.oleroma.gyrophone.core.engine.JogDial
import com.oleroma.gyrophone.core.engine.MappingEngine
import com.oleroma.gyrophone.core.hid.MouseState
import com.oleroma.gyrophone.core.model.DialSettings
import com.oleroma.gyrophone.core.model.HapticFeel
import com.oleroma.gyrophone.core.model.How
import com.oleroma.gyrophone.core.model.InputSource
import com.oleroma.gyrophone.core.model.MapOptions
import com.oleroma.gyrophone.core.model.Mapping
import com.oleroma.gyrophone.core.model.MappingSet
import com.oleroma.gyrophone.core.model.OutputTarget
import com.oleroma.gyrophone.core.model.SlideMode
import com.oleroma.gyrophone.core.model.SpinWay
import com.oleroma.gyrophone.core.model.SurfaceInput
import com.oleroma.gyrophone.core.model.TouchControl
import com.oleroma.gyrophone.core.model.TouchKind
import com.oleroma.gyrophone.core.model.Workspace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/** A touch button that is a dial: its steps, and how each fires what it maps. */
class JogDialTest {
    private val MS = 1_000_000L
    private val NEXT = 0x04
    private val PREV = 0x05
    private val TAP = 0x06
    private var t = 0L

    // ---- The dial alone: centre (100, 100), half size 100 ----

    private fun dial(steps: Int = 24) = JogDial(DialSettings(steps)).apply { pxPerDp = 1f }
    private fun px(degrees: Float, r: Float, c: Float = 100f) = c + r * sin(Math.toRadians(degrees.toDouble())).toFloat()
    private fun py(degrees: Float, r: Float, c: Float = 100f) = c - r * cos(Math.toRadians(degrees.toDouble())).toFloat()
    private fun JogDial.downAt(degrees: Float, r: Float = 80f) = down(1, px(degrees, r), py(degrees, r), 100f, 100f, 100f)
    private fun JogDial.to(degrees: Float, r: Float = 80f) = move(1, px(degrees, r), py(degrees, r))

    /** Turns from [from] to [to] degrees in moves of [by]; the steps. */
    private fun JogDial.turn(from: Float, to: Float, by: Float): Int {
        var sum = 0
        val n = (kotlin.math.abs(to - from) / by).toInt()
        for (i in 1..n) sum += to(from + (to - from) * i / n)
        return sum
    }

    @Test
    fun aFullTurnIsItsStepsBothWaysAcrossTheWrap() {
        for (steps in listOf(6, 24, 37, 72)) for (by in listOf(1f, 7f, 50f, 120f)) {
            val d = dial(steps)
            d.downAt(350f)
            assertEquals("$steps by $by", steps, d.turn(350f, 710f, by))
            assertEquals("$steps back by $by", -steps, d.turn(710f, 350f, by))
        }
    }

    @Test
    fun stepsPerTurnAreKeptInRange() {
        val d = dial(1000)
        d.downAt(0f)
        assertEquals(DialSettings.MAX_STEPS, d.turn(0f, 360f, 5f))
    }

    @Test
    fun aRestingFingerTurnsNothingButItsFirstMoveCountsWhole() {
        val d = dial(72)
        d.downAt(0f)
        assertEquals(0, d.to(3f)); assertEquals(0, d.to(-3f)); assertEquals(0, d.to(2f))
        assertEquals(false, d.claimed)
        assertEquals(2, d.to(10.5f))
        assertTrue(d.claimed)
    }

    @Test
    fun jitterOnAStepDoesNotFireAgain() {
        val d = dial(24)
        d.downAt(0f)
        assertEquals(1, d.to(15.5f))
        for (i in 0 until 10) { assertEquals(0, d.to(14f)); assertEquals(0, d.to(16f)) }
        assertEquals(-1, d.to(0f))
    }

    @Test
    fun theMiddleIsDead() {
        val d = dial(24)
        d.downAt(0f)
        assertEquals(1, d.to(15.5f))
        // Straight through the middle to the other side: no turn.
        assertEquals(0, d.to(15.5f, 10f)); assertEquals(0, d.to(195.5f, 10f)); assertEquals(0, d.to(195.5f, 80f))
        assertEquals(1, d.to(211f))
        // Landing in the middle, the dial starts where the finger leaves it.
        d.up(1)
        d.downAt(90f, 5f)
        assertEquals(0, d.to(90f, 80f))
        assertEquals(1, d.to(105.5f))
    }

    @Test
    fun aSecondFingerIsIgnored() {
        val d = dial()
        d.downAt(0f)
        d.down(2, 100f, 180f, 100f, 100f, 100f)
        assertEquals(0, d.move(2, 180f, 100f))
        assertEquals(6, d.turn(0f, 90f, 10f))
        d.up(2)
        assertTrue(d.touched)
    }

    @Test
    fun theDialStaysWhereItWasLeft() {
        val d = dial()
        d.downAt(0f); d.turn(0f, 90f, 10f); d.up(1)
        d.downAt(200f)
        assertEquals(90f, d.position, 0.1f)
        d.turn(200f, 170f, 10f)
        assertEquals(60f, d.position, 0.1f)
    }

    // ---- On the pad: centre (500, 250), half size 50 ----

    private val ticks = ArrayList<HapticFeel>()

    private fun spin(way: SpinWay, target: OutputTarget, options: MapOptions? = null, set: Int = 0) =
        Mapping(InputSource.Spin("b", way), target, set, options)

    private val scroll = listOf(spin(SpinWay.CLOCKWISE, OutputTarget.Wheel(1)), spin(SpinWay.COUNTER, OutputTarget.Wheel(-1)))
    private val keys = listOf(spin(SpinWay.CLOCKWISE, OutputTarget.Key(NEXT)), spin(SpinWay.COUNTER, OutputTarget.Key(PREV)))
    private val tap = Mapping(InputSource.Surface(1, SurfaceInput.TAP, "b"), OutputTarget.Key(TAP))

    private fun engine(ms: List<Mapping>, dial: DialSettings = DialSettings(), ws: (Workspace) -> Workspace = { it }): MappingEngine {
        val b = TouchControl("b", TouchKind.BUTTON, "", 0.5f, 0.5f, size = 0.2f, slide = SlideMode.DIAL, dial = dial)
        return MappingEngine(single(ws(Workspace(id = "w", name = "w", touchControls = listOf(b), mappings = ms)))) { t }.apply {
            touchpadPxPerDp = 1f; touchpadMinPulseNanos = 10 * MS
            setPadArea(1000f, 500f, false)
            hapticSink = HapticSink { l, _, _ -> ticks.addAll(l) }
        }
    }

    private fun MappingEngine.land(degrees: Float) = buttonDown(1, "b", px(degrees, 40f, 500f), py(degrees, 40f, 250f))
    private fun MappingEngine.turn(from: Float, to: Float, by: Float) {
        val n = (kotlin.math.abs(to - from) / by).toInt()
        for (i in 1..n) (from + (to - from) * i / n).let { buttonMove(1, px(it, 40f, 500f), py(it, 40f, 250f)) }
    }

    /** Presses in order over the snapshots of the next [ms]. */
    private fun MappingEngine.presses(ms: Int): List<Int> {
        val seen = ArrayList<Int>()
        var was = emptySet<Int>()
        repeat(ms) {
            val now = snapshot().keyboard.keys.toSet()
            seen.addAll(now - was); was = now
            t += MS
        }
        return seen
    }

    @Test
    fun scrollFollowsEveryStepInTheNextSnapshot() {
        val e = engine(scroll)
        e.land(0f)
        // One and a half turns between two snapshots.
        e.turn(0f, 540f, 40f)
        assertEquals(36 * MouseState.WHEEL_UNIT, e.snapshot().mouse.wheel)
        assertEquals(0, e.snapshot().mouse.wheel)
        e.turn(180f, 90f, 10f)
        assertEquals(-6 * MouseState.WHEEL_UNIT, e.snapshot().mouse.wheel)
        e.buttonUp(1)
        t += 1000 * MS
        assertEquals(0, e.snapshot().mouse.wheel)
    }

    @Test
    fun aKeyIsPressedOncePerStepHoweverFastTheSpin() {
        val e = engine(keys)
        e.land(0f); e.turn(0f, 360f, 45f); e.buttonUp(1)
        assertEquals(List(24) { NEXT }, e.presses(1000))
        assertEquals(Long.MAX_VALUE, e.touchpadDeadlineNanos())
    }

    @Test
    fun turningBackPlaysInOrder() {
        val e = engine(keys)
        e.land(0f); e.turn(0f, 45f, 5f); e.turn(45f, 15f, 5f)
        assertEquals(listOf(NEXT, NEXT, NEXT, PREV, PREV), e.presses(400))
    }

    @Test
    fun stepsNothingSentDoNotPlayLater() {
        val e = engine(keys)
        e.land(0f); e.turn(0f, 360f, 10f); e.buttonUp(1)
        t += 10_000 * MS
        e.land(0f); e.turn(0f, 15f, 5f)
        assertEquals(listOf(NEXT), e.presses(400))
    }

    @Test
    fun aStepsHowKeepsEveryStep() {
        val slow = MapOptions(how = How.REPEAT, repeat = 2, startDelayMs = 15, endDelayMs = 5)
        val e = engine(listOf(spin(SpinWay.CLOCKWISE, OutputTarget.Key(NEXT), slow)))
        e.land(0f); e.turn(0f, 75f, 5f)
        assertEquals(List(10) { NEXT }, e.presses(3000))
    }

    @Test
    fun aScrollWithAHowGoesOncePerStepToo() {
        val e = engine(listOf(spin(SpinWay.CLOCKWISE, OutputTarget.Wheel(1), MapOptions(startDelayMs = 20))))
        e.land(0f); e.turn(0f, 75f, 5f)
        var sum = 0
        repeat(2000) { sum += e.snapshot().mouse.wheel; t += MS }
        assertEquals(5 * MouseState.WHEEL_UNIT, sum)
    }

    @Test
    fun aTapStaysTheButtonsTapAndATurnIsNone() {
        val e = engine(keys + tap)
        e.land(0f); e.presses(40); e.buttonUp(1)
        assertEquals(listOf(TAP), e.presses(100))
        e.land(0f); e.turn(0f, 16f, 4f); e.presses(40); e.buttonUp(1)
        assertTrue(TAP !in e.presses(100))
    }

    @Test
    fun aLayerChangingMidTurnChangesWhatTheNextStepDoes() {
        val toLayer = spin(SpinWay.COUNTER, OutputTarget.Layer(1, override = true))
        val other = spin(SpinWay.CLOCKWISE, OutputTarget.Wheel(-1), set = 1)
        val e = engine(listOf(scroll[0], toLayer, other)) { it.copy(sets = listOf(MappingSet(1))) }
        e.land(90f); e.turn(90f, 105.5f, 5f)
        assertEquals(MouseState.WHEEL_UNIT, e.snapshot().mouse.wheel)
        e.turn(105.5f, 90f, 5f)
        assertEquals(listOf(1), e.layers.overrides)
        e.turn(90f, 105.5f, 5f)
        assertEquals(-MouseState.WHEEL_UNIT, e.snapshot().mouse.wheel)
    }

    @Test
    fun stepsStillWaitingNeverPressWhatAnotherLayerMaps() {
        val toLayer = Mapping(InputSource.Touch("o"), OutputTarget.Layer(1, override = true))
        val other = spin(SpinWay.CLOCKWISE, OutputTarget.Key(TAP), set = 1)
        val e = engine(keys + toLayer + other) {
            it.copy(sets = listOf(MappingSet(1)), touchControls = it.touchControls + TouchControl("o", TouchKind.BUTTON, "", 0.1f, 0.1f))
        }
        e.land(0f); e.turn(0f, 360f, 45f); e.buttonUp(1); e.presses(30)
        e.buttonDown(2, "o", 100f, 50f)
        assertTrue(TAP !in e.presses(1000))
        e.buttonUp(2)
        // The next turn plays the layer's.
        e.land(0f); e.turn(0f, 15f, 5f)
        assertEquals(listOf(TAP), e.presses(200))
    }

    @Test
    fun stepsTickAtMostOncePerSnapshot() {
        val e = engine(scroll)
        e.land(0f); e.turn(0f, 15.5f, 5f); e.snapshot()
        assertEquals(1, ticks.size)
        e.turn(15.5f, 90f, 5f); e.snapshot(); e.snapshot()
        assertEquals(2, ticks.size)
        ticks.clear()
        val quiet = engine(scroll, DialSettings(tick = false))
        quiet.land(0f); quiet.turn(0f, 90f, 5f); quiet.snapshot()
        assertEquals(0, ticks.size)
    }

    @Test
    fun theMarkerFollowsTheFinger() {
        val e = engine(scroll)
        assertEquals(-1f, e.dialNow("b"), 0.01f)
        e.land(0f); e.turn(0f, -90f, 10f)
        assertEquals(270f, e.dialNow("b"), 0.1f)
        e.buttonUp(1)
        assertEquals(-271f, e.dialNow("b"), 0.1f)
    }
}

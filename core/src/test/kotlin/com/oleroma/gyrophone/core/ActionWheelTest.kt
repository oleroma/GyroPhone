package com.oleroma.gyrophone.core

import com.oleroma.gyrophone.core.engine.ActionWheel
import com.oleroma.gyrophone.core.engine.MappingEngine
import com.oleroma.gyrophone.core.engine.WheelGeometry
import com.oleroma.gyrophone.core.model.HapticFeel
import com.oleroma.gyrophone.core.model.How
import com.oleroma.gyrophone.core.model.InputSource
import com.oleroma.gyrophone.core.model.MapOptions
import com.oleroma.gyrophone.core.model.Mapping
import com.oleroma.gyrophone.core.model.MappingSet
import com.oleroma.gyrophone.core.model.OutputTarget
import com.oleroma.gyrophone.core.model.SlideMode
import com.oleroma.gyrophone.core.model.SurfaceInput
import com.oleroma.gyrophone.core.model.TouchControl
import com.oleroma.gyrophone.core.model.TouchKind
import com.oleroma.gyrophone.core.model.WheelFire
import com.oleroma.gyrophone.core.model.WheelSettings
import com.oleroma.gyrophone.core.model.Workspace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/** A touch button's action wheel: where its slots are, and how its touches fire them. */
class ActionWheelTest {
    private val MS = 1_000_000L
    private val NONE = ActionWheel.NONE
    private val CENTER = WheelSettings.CENTER

    private val PRESS = 0x20
    private val TAP = 0x21
    private val LONG = 0x22
    private val MIDDLE = 0x23

    private var t = 0L
    private val out = FloatArray(5)
    private val ticks = ArrayList<HapticFeel>()

    private fun slotKey(slot: Int) = 0x04 + slot
    private fun slot(i: Int) = Mapping(InputSource.WheelSlot("b", i), OutputTarget.Key(slotKey(i)))
    private fun surface(i: SurfaceInput, key: Int) = Mapping(InputSource.Surface(1, i, "b"), OutputTarget.Key(key))

    private val eight = (0 until 8).map(::slot)
    private val tap = surface(SurfaceInput.TAP, TAP)
    private val long = surface(SurfaceInput.LONG_PRESS, LONG)

    private fun engine(
        ms: List<Mapping> = eight, wheel: WheelSettings = WheelSettings(delayMs = 100),
        control: (TouchControl) -> TouchControl = { it }, ws: (Workspace) -> Workspace = { it },
    ): MappingEngine {
        val b = control(TouchControl("b", TouchKind.BUTTON, "", 0.5f, 0.5f, slide = SlideMode.WHEEL, wheel = wheel))
        val w = ws(Workspace(id = "w", name = "w", touchControls = listOf(b), mappings = ms))
        return MappingEngine(single(w)) { t }.apply {
            touchpadPxPerDp = 1f; touchpadMinPulseNanos = 10 * MS
            setPadArea(1000f, 500f, false)
            hapticSink = com.oleroma.gyrophone.core.engine.HapticSink { l, _, _ -> ticks.addAll(l) }
        }
    }

    private fun MappingEngine.keys(): Set<Int> = snapshot().keyboard.keys.toSet()
    private fun MappingEngine.pointed() = wheelNow("b", out)

    /** Every key of the snapshots over the next [ms]. */
    private fun MappingEngine.keysFor(ms: Int): List<Int> {
        val seen = ArrayList<Int>()
        var was = emptySet<Int>()
        repeat(ms) {
            val now = keys()
            seen.addAll(now - was); was = now
            t += MS
        }
        return seen
    }

    private fun MappingEngine.toward(degrees: Float, r: Float, p: Long = 1, x: Float = 500f, y: Float = 250f) {
        val a = Math.toRadians(degrees.toDouble())
        buttonMove(p, x + r * sin(a).toFloat(), y - r * cos(a).toFloat())
    }

    /** The finger rests on the button until the wheel is open. */
    private fun MappingEngine.open(x: Float = 500f, y: Float = 250f) {
        buttonDown(1, "b", x, y); keys(); t += 100 * MS; keys()
        assertEquals(CENTER, pointed())
    }

    // ---- Geometry ----

    @Test
    fun anglesAreClockwiseFromTheTop() {
        assertEquals(0f, WheelGeometry.angle(0f, -1f), 0.001f)
        assertEquals(90f, WheelGeometry.angle(1f, 0f), 0.001f)
        assertEquals(180f, WheelGeometry.angle(0f, 1f), 0.001f)
        assertEquals(270f, WheelGeometry.angle(-1f, 0f), 0.001f)
        assertEquals(-20f, WheelGeometry.wrap(340f), 0.001f)
        assertEquals(20f, WheelGeometry.wrap(-340f), 0.001f)
    }

    @Test
    fun everySlotIsCentredOnItsDirectionForEveryCount() {
        for (n in WheelSettings.MIN_SLOTS..WheelSettings.MAX_SLOTS) {
            val width = 360f / n
            for (i in 0 until n) for (off in listOf(-0.49f, 0f, 0.49f)) {
                val a = (i * width + off * width + 360f) % 360f
                assertEquals("$n slots at $a", i, WheelGeometry.slotAt(a, n))
            }
        }
    }

    @Test
    fun theFirstSlotSpansTheWrap() {
        assertEquals(0, WheelGeometry.slotAt(359.9f, 8))
        assertEquals(0, WheelGeometry.slotAt(22f, 8))
        assertEquals(7, WheelGeometry.slotAt(337f, 8))
    }

    @Test
    fun aPointedSlotKeepsALittleMoreThanItsShare() {
        assertEquals(1, WheelGeometry.slotAt(23f, 8))
        assertEquals(0, WheelGeometry.slotAt(23f, 8, current = 0))
        assertEquals(1, WheelGeometry.slotAt(27f, 8, current = 0))
        assertEquals(0, WheelGeometry.slotAt(336f, 8, current = 0))
        assertEquals(7, WheelGeometry.slotAt(332f, 8, current = 0))
    }

    @Test
    fun theReachShrinksTowardANearEdgeOnly() {
        fun reach(dx: Float, dy: Float) = WheelGeometry.reach(990f, 250f, dx, dy, 1000f, 500f, 26f, 4f)
        assertEquals(5f, reach(1f, 0f), 0.001f)
        assertEquals(26f, reach(-1f, 0f), 0.001f)
        assertEquals(26f, reach(0f, 1f), 0.001f)
        assertEquals(4f, WheelGeometry.reach(1000f, 250f, 1f, 0f, 1000f, 500f, 26f, 4f), 0.001f)
        assertEquals(26f, WheelGeometry.reach(1000f, 250f, 1f, 0f, 0f, 0f, 26f, 4f), 0.001f)
    }

    @Test
    fun theDrawingStaysOnThePad() {
        assertEquals(118f, WheelGeometry.drawnAt(5f, 118f, 1000f), 0f)
        assertEquals(882f, WheelGeometry.drawnAt(999f, 118f, 1000f), 0f)
        assertEquals(400f, WheelGeometry.drawnAt(400f, 118f, 1000f), 0f)
        assertEquals(100f, WheelGeometry.drawnAt(5f, 118f, 200f), 0f)
    }

    // ---- Firing ----

    @Test
    fun lettingGoOnASlotPressesItOnce() {
        for (i in 0 until 8) {
            t = 0L
            val e = engine()
            e.open()
            e.toward(i * 45f, 60f)
            assertEquals(i, e.pointed())
            assertEquals(emptySet<Int>(), e.keys())
            e.buttonUp(1)
            assertEquals(NONE, e.pointed())
            assertEquals(i, out[4].toInt())
            assertEquals(listOf(slotKey(i)), e.keysFor(60))
        }
    }

    @Test
    fun aPressWaitsForASnapshotHoweverLate() {
        val e = engine()
        e.open(); e.toward(90f, 60f); e.buttonUp(1)
        t += 200 * MS
        assertEquals(setOf(slotKey(2)), e.keys())
        t += 10 * MS
        assertEquals(emptySet<Int>(), e.keys())
    }

    @Test
    fun aPressNothingSentIsDroppedByTheNextTouch() {
        val e = engine()
        e.buttonDown(1, "b", 500f, 250f); t += 100 * MS; e.toward(90f, 60f); e.buttonUp(1)
        t += 5000 * MS
        e.buttonDown(1, "b", 500f, 250f)
        assertEquals(emptySet<Int>(), e.keys())
    }

    @Test
    fun lettingGoInTheMiddleCancels() {
        val e = engine(eight + tap + long)
        e.open()
        e.toward(90f, 60f); e.keys()
        e.toward(0f, 0f)
        assertEquals(CENTER, e.pointed())
        e.buttonUp(1)
        assertEquals(NONE, out.let { e.pointed(); it[4].toInt() })
        assertEquals(emptyList<Int>(), e.keysFor(60))
    }

    @Test
    fun theMiddleSlotFiresWhenOnButNotForATap() {
        val middle = Mapping(InputSource.WheelSlot("b", CENTER), OutputTarget.Key(MIDDLE))
        val on = engine(eight + middle + tap, WheelSettings(center = true, delayMs = 0))
        on.buttonDown(1, "b", 500f, 250f); t += 50 * MS; on.buttonUp(1)
        assertEquals(listOf(TAP), on.keysFor(60))
        on.buttonDown(1, "b", 500f, 250f); on.keys(); t += 400 * MS; on.keys(); on.buttonUp(1)
        assertEquals(listOf(MIDDLE), on.keysFor(60))
        val off = engine(eight + middle, WheelSettings(center = false, delayMs = 0))
        off.buttonDown(1, "b", 500f, 250f); off.keys(); t += 400 * MS; off.keys(); off.buttonUp(1)
        assertEquals(emptyList<Int>(), off.keysFor(60))
    }

    @Test
    fun aQuickTapIsStillTheButtonsTap() {
        for (delay in listOf(0, 100)) {
            t = 0L
            val e = engine(eight + tap, WheelSettings(delayMs = delay))
            e.buttonDown(1, "b", 500f, 250f); e.keys(); t += 50 * MS
            e.buttonMove(1, 503f, 252f); e.buttonUp(1)
            assertEquals("delay $delay", listOf(TAP), e.keysFor(60))
        }
    }

    @Test
    fun theOpenWheelTakesTheTouchFromTheButtonsLongPress() {
        val e = engine(eight + tap + long + Mapping(InputSource.Touch("b"), OutputTarget.Key(PRESS)))
        e.open()
        // The button itself stays pressed while the wheel is open.
        val held = e.keysFor(1000)
        assertEquals(listOf(PRESS), held)
        e.buttonUp(1)
        assertTrue(LONG !in e.keysFor(60))
    }

    @Test
    fun anUnmappedSlotAndAWheelWithoutMappingsDoNothing() {
        val e = engine(listOf(slot(0), tap))
        e.open(); e.toward(180f, 60f); e.buttonUp(1)
        assertEquals(emptyList<Int>(), e.keysFor(60))
        val none = engine(listOf(tap, long))
        none.buttonDown(1, "b", 500f, 250f); none.keys(); t += 100 * MS; none.keys()
        assertEquals(NONE, none.pointed())
        assertTrue(LONG in none.keysFor(1000))
    }

    @Test
    fun theWheelOpensWhereTheFingerIsAfterTheDelay() {
        val e = engine()
        e.buttonDown(1, "b", 500f, 250f); e.keys(); t += 50 * MS
        e.buttonMove(1, 508f, 250f)
        assertEquals(NONE, e.pointed())
        assertEquals(100 * MS, e.touchpadDeadlineNanos())
        t += 50 * MS; e.keys()
        assertEquals(CENTER, e.pointed())
        assertEquals(508f, out[0], 0f)
    }

    @Test
    fun aFlickBeforeTheDelayPointsAtOnce() {
        val e = engine()
        e.buttonDown(1, "b", 500f, 250f); e.keys(); t += 20 * MS
        e.buttonMove(1, 540f, 250f)
        assertEquals(2, e.pointed())
        assertEquals(500f, out[0], 0f)
        e.buttonUp(1)
        assertEquals(listOf(slotKey(2)), e.keysFor(60))
    }

    @Test
    fun aButtonWithSwipesOfItsOwnKeepsThemBeforeTheDelay() {
        val e = engine(eight + surface(SurfaceInput.SWIPE_RIGHT, PRESS))
        e.buttonDown(1, "b", 500f, 250f); e.keys()
        val seen = HashSet<Int>()
        for (x in 1..6) { t += 5 * MS; e.buttonMove(1, 500f + 20 * x, 250f); seen += e.keys() }
        assertEquals(NONE, e.pointed())
        e.buttonUp(1)
        assertEquals(setOf(PRESS), seen + e.keysFor(60))
        // Held first, the same way is the wheel's.
        e.open(); e.toward(90f, 60f); e.buttonUp(1)
        assertEquals(listOf(slotKey(2)), e.keysFor(60))
    }

    @Test
    fun aSecondFingerNeverMovesOrFiresTheWheel() {
        val e = engine()
        e.open(); e.toward(90f, 60f)
        e.buttonDown(2, "b", 480f, 250f); e.toward(270f, 80f, p = 2); e.keys()
        assertEquals(2, e.pointed())
        e.buttonUp(2)
        assertEquals(emptyList<Int>(), e.keysFor(60))
        assertEquals(2, e.pointed())
        e.buttonUp(1)
        assertEquals(listOf(slotKey(2)), e.keysFor(60))
    }

    @Test
    fun aCancelledTouchFiresNothing() {
        val e = engine()
        e.open(); e.toward(90f, 60f); e.buttonCancel(1)
        assertEquals(NONE, e.pointed())
        assertEquals(emptyList<Int>(), e.keysFor(60))
    }

    @Test
    fun atTheEdgeEveryDirectionStillMeansTheSame() {
        val e = engine()
        e.open(x = 985f, y = 10f)
        e.buttonMove(1, 995f, 10f)
        assertEquals(2, e.pointed())
        e.buttonMove(1, 985f, 1f)
        assertEquals(0, e.pointed())
        e.buttonMove(1, 985f, 60f)
        assertEquals(4, e.pointed())
        e.buttonMove(1, 935f, 60f)
        assertEquals(5, e.pointed())
    }

    // ---- While pointing ----

    private val pointing = WheelSettings(delayMs = 0, fire = WheelFire.POINTING)

    @Test
    fun whilePointingHoldsTheSlotUnderTheFinger() {
        val e = engine(wheel = pointing)
        e.buttonDown(1, "b", 500f, 250f); e.keys()
        e.toward(90f, 60f)
        assertEquals(setOf(slotKey(2)), e.keys())
        t += 300 * MS
        assertEquals(setOf(slotKey(2)), e.keys())
        e.toward(135f, 60f)
        assertEquals(setOf(slotKey(3)), e.keys())
        e.toward(0f, 0f)
        assertEquals(emptySet<Int>(), e.keys())
        e.toward(180f, 60f); e.keys(); t += 50 * MS; e.keys()
        e.buttonUp(1)
        assertEquals(emptySet<Int>(), e.keys())
    }

    @Test
    fun whilePointingAQuickFlickStillPresses() {
        val e = engine(wheel = pointing)
        e.buttonDown(1, "b", 500f, 250f); e.toward(90f, 60f); e.buttonUp(1)
        assertEquals(listOf(slotKey(2)), e.keysFor(60))
    }

    @Test
    fun whilePointingAnEventFiresOncePerVisit() {
        val e = engine(listOf(Mapping(InputSource.WheelSlot("b", 2), OutputTarget.Wheel(1)), slot(4)), pointing)
        e.buttonDown(1, "b", 500f, 250f); e.toward(90f, 60f)
        var turned = e.snapshot().mouse.wheel
        val one = turned
        assertTrue(one > 0)
        t += 5 * MS; e.buttonUp(1)
        repeat(50) { turned += e.snapshot().mouse.wheel; t += MS }
        assertEquals(one, turned)
    }

    // ---- With the rest of the mappings ----

    @Test
    fun aSlotsHowIsItsOwn() {
        val twice = slot(2).copy(options = MapOptions(how = How.REPEAT, repeat = 2))
        val e = engine(listOf(twice))
        e.open(); e.toward(90f, 60f); e.buttonUp(1)
        assertEquals(listOf(slotKey(2), slotKey(2)), e.keysFor(400))
    }

    @Test
    fun aLayerTheButtonHoldsStillCountsAsTheFingerLetsGo() {
        val held = Mapping(InputSource.Touch("b"), OutputTarget.Layer(1, override = true, whileHeld = true))
        val other = slot(2).copy(target = OutputTarget.Key(PRESS), set = 1)
        val e = engine(eight + held + other, ws = { it.copy(sets = listOf(MappingSet(1))) })
        e.open(); e.toward(90f, 60f); e.keys(); e.buttonUp(1)
        assertEquals(listOf(PRESS), e.keysFor(60))
        assertEquals(emptyList<Int>(), e.layers.overrides)
        // A slot the layer leaves alone falls through to Base.
        e.open(); e.toward(180f, 60f); e.keys(); e.buttonUp(1)
        assertEquals(listOf(slotKey(4)), e.keysFor(60))
    }

    @Test
    fun theLayerItsButtonHoldsCanBeTheOnlyOneWithSlots() {
        val held = Mapping(InputSource.Touch("b"), OutputTarget.Layer(1, override = true, whileHeld = true))
        val e = engine(eight.map { it.copy(set = 1) } + held, ws = { it.copy(sets = listOf(MappingSet(1))) })
        e.open(); e.toward(90f, 60f); e.keys(); e.buttonUp(1)
        assertEquals(listOf(slotKey(2)), e.keysFor(60))
        assertEquals(Long.MAX_VALUE, e.touchpadDeadlineNanos())
    }

    @Test
    fun aLayerChangingWhileTheWheelIsOpenChangesWhatItFires() {
        val toLayer = Mapping(InputSource.Touch("o"), OutputTarget.Layer(1, override = true))
        val other = slot(2).copy(target = OutputTarget.Key(PRESS), set = 1)
        val e = engine(eight + toLayer + other, ws = {
            it.copy(sets = listOf(MappingSet(1)), touchControls = it.touchControls + TouchControl("o", TouchKind.BUTTON, "", 0.1f, 0.1f))
        })
        e.open(); e.toward(90f, 60f); e.keys()
        e.buttonDown(2, "o", 100f, 50f); e.keys(); t += 20 * MS; e.buttonUp(2); e.keys()
        assertEquals(2, e.pointed())
        e.buttonUp(1)
        assertEquals(listOf(PRESS), e.keysFor(60))
    }

    @Test
    fun aSlotCanSwitchLayersAndTheNextWheelUsesIt() {
        val toLayer = Mapping(InputSource.WheelSlot("b", 0), OutputTarget.Layer(1, override = true))
        val other = slot(2).copy(target = OutputTarget.Key(PRESS), set = 1)
        val e = engine(listOf(toLayer, slot(2), other), ws = { it.copy(sets = listOf(MappingSet(1))) })
        e.open(); e.toward(0f, 60f); e.buttonUp(1); e.keysFor(60)
        assertEquals(listOf(1), e.layers.overrides)
        e.open(); e.toward(90f, 60f); e.buttonUp(1)
        assertEquals(listOf(PRESS), e.keysFor(60))
    }

    @Test
    fun eachNewSlotTicksOnceWithTheButtonsFeel() {
        val feel = HapticFeel(strength = 33)
        val e = engine(control = { it.copy(haptics = feel) })
        e.open()
        assertEquals(emptyList<HapticFeel>(), ticks)
        e.toward(90f, 60f); e.keys(); e.toward(92f, 60f); e.keys()
        assertEquals(listOf(feel), ticks)
        e.toward(135f, 60f); e.keys()
        assertEquals(2, ticks.size)
        e.toward(0f, 0f); e.keys()
        assertEquals("the middle is quiet", 2, ticks.size)
        ticks.clear()
        val quiet = engine(wheel = WheelSettings(delayMs = 100, tick = false))
        quiet.open(); quiet.toward(90f, 60f); quiet.keys()
        assertEquals(emptyList<HapticFeel>(), ticks)
    }
}

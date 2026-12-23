package com.oleroma.gyrophone.core

import com.oleroma.gyrophone.core.engine.PadTouchUi
import com.oleroma.gyrophone.core.engine.PadTouches
import com.oleroma.gyrophone.core.engine.TouchStep
import com.oleroma.gyrophone.core.engine.TouchTarget
import com.oleroma.gyrophone.core.model.InputSource
import com.oleroma.gyrophone.core.model.Mapping
import com.oleroma.gyrophone.core.model.NavCorners
import com.oleroma.gyrophone.core.model.OutputTarget
import com.oleroma.gyrophone.core.model.TouchAreaKind
import com.oleroma.gyrophone.core.model.TouchControl
import com.oleroma.gyrophone.core.model.TouchKind
import com.oleroma.gyrophone.core.model.Workspace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where play-mode fingers go on a 1000 x 500 pad (unit 500 px: a 0.2 control is 100 px across). */
class PadTouchesTest {
    private val log = ArrayList<String>()
    private val buttonFingers = HashSet<Long>()
    private var chord = false

    private val engine = object : TouchTarget {
        override fun touchpadDown(pointer: Long, x: Float, y: Float, eventNanos: Long) { log += "pad down $pointer ${n(x)},${n(y)}" }
        override fun touchpadMove(pointer: Long, x: Float, y: Float, eventNanos: Long) { log += "pad move $pointer ${n(x)},${n(y)}" }
        override fun touchpadUp(pointer: Long) { log += "pad up $pointer" }
        override fun touchpadCancel(pointer: Long) { log += "pad cancel $pointer" }
        override fun touchpadCancelAll() { log += "pad cancel all" }
        override fun buttonDown(pointer: Long, id: String, x: Float, y: Float, eventNanos: Long) { log += "button down $pointer $id" }
        override fun buttonMove(pointer: Long, x: Float, y: Float, eventNanos: Long) { log += "button move $pointer ${n(x)},${n(y)}" }
        override fun buttonUp(pointer: Long) { log += "button up $pointer" }
        override fun buttonCancel(pointer: Long) { log += "button cancel $pointer" }
        override fun setTouchStick(id: String, x: Float, y: Float) { log += "stick $id ${n(x)},${n(y)}" }
        override fun setTouchArea(id: String, kind: TouchAreaKind, held: Boolean) { log += "area $id $kind $held" }
        override fun touchAreaCancel(id: String, kind: TouchAreaKind) { log += "area $id $kind cancelled" }
    }

    private val ui = object : PadTouchUi {
        override fun swipeDown(pointer: Long, control: TouchControl, x: Float, y: Float) { log += "ui swipe down $pointer ${control.id}" }
        override fun swipeMove(pointer: Long, x: Float, y: Float) { log += "ui swipe move $pointer" }
        override fun swipeUp(pointer: Long) { log += "ui swipe up $pointer" }
        override fun swipesClear() { log += "ui swipes clear" }
        override fun stickHeld(id: String) { log += "ui stick held $id" }
        override fun stickMoved(id: String, x: Float, y: Float) { log += "ui stick $id ${n(x)},${n(y)}" }
        override fun stickReleased(id: String) { log += "ui stick released $id" }
        override fun curveDown(pointer: Long, control: TouchControl, left: Float, top: Float, right: Float, bottom: Float, x: Float, y: Float, at: Long) {
            log += "ui curve down $pointer ${control.id} [${n(left)},${n(top)} ${n(right)},${n(bottom)}]"
        }
        override fun curveMove(pointer: Long, x: Float, y: Float) { log += "ui curve move $pointer" }
        override fun curveUp(pointer: Long, at: Long, cancelled: Boolean) { log += "ui curve up $pointer $cancelled" }
        override fun curvesCancelAll() { log += "ui curves cancel all" }
        override fun padFingers(count: Int) { log += "ui pad fingers $count" }
        override fun systemTookTouch() { log += "ui system took touch" }
        override fun zonesChanged() { log += "ui zones changed" }
        override fun cornerTapped(id: String) { log += "ui corner tapped $id" }
    }

    private fun n(v: Float) = "%.2f".format(java.util.Locale.ROOT, v).removeSuffix(".00")

    private val button = TouchControl("a", TouchKind.BUTTON, "A", 0.2f, 0.5f, size = 0.2f)
    private val stick = TouchControl("s", TouchKind.STICK, "S", 0.8f, 0.5f, size = 0.2f)
    private val zone = TouchControl("z", TouchKind.BUTTON, "Z", 0.5f, 0.5f, size = 0.2f, zoneInterrupt = true, zoneResume = true)
    private val curve = TouchControl("c", TouchKind.CURVE, "C", 0.5f, 0.15f, size = 0.1f)
    private val prev = TouchControl(NavCorners.PREV, TouchKind.FULLSCREEN, "←", 0.05f, 0.1f, size = 0.08f)
    private val next = TouchControl(NavCorners.NEXT, TouchKind.FULLSCREEN, "→", 0.95f, 0.1f, size = 0.08f)

    private fun touches(controls: List<TouchControl>, mappings: List<Mapping> = emptyList()) = PadTouches(
        Workspace("w", "W", touchControls = controls, mappings = mappings), listOf(prev, next),
        1000f, 500f, touchSlop = 8f, engine = engine, ui = ui, buttonFingers = buttonFingers,
    ) { chord }

    private fun area(id: String, kind: TouchAreaKind) = Mapping(InputSource.TouchArea(id, kind), OutputTarget.NoOutput)

    private fun PadTouches.move(p: Long, x: Float, y: Float) = change(p, x, y, TouchStep.MOVED, at = 0)
    private fun PadTouches.lift(p: Long, x: Float, y: Float, cancelled: Boolean = false) =
        change(p, x, y, if (cancelled) TouchStep.PALM else TouchStep.LIFTED, at = 0)

    private fun takeLog(): List<String> = log.toList().also { log.clear() }

    @Test fun aFingerOnNothingIsATouchpadFinger() {
        val t = touches(listOf(button))
        t.down(1, 500f, 100f, 0)
        t.move(1, 520f, 110f)
        t.lift(1, 520f, 110f)
        assertEquals(listOf("pad down 1 500,100", "pad move 1 520,110", "pad up 1"), takeLog())
        t.down(2, 500f, 100f, 0)
        t.lift(2, 500f, 100f, cancelled = true)
        assertEquals(listOf("pad down 2 500,100", "pad cancel 2"), takeLog())
        assertEquals(0, t.padFingerCount)
    }

    @Test fun aButtonGetsItsFingerAndItsOutsideFollows() {
        val t = touches(listOf(button), listOf(area("a", TouchAreaKind.OUTSIDE)))
        t.down(1, 200f, 250f, 0)
        assertTrue(1L in buttonFingers)
        t.move(1, 210f, 250f)
        t.move(1, 400f, 250f) // off the button
        t.lift(1, 400f, 250f)
        assertEquals(
            listOf(
                "button down 1 a", "ui swipe down 1 a",
                "button move 1 210,250", "ui swipe move 1",
                "button move 1 400,250", "ui swipe move 1", "area a OUTSIDE true",
                "ui swipe up 1", "button up 1", "area a OUTSIDE false",
            ),
            takeLog(),
        )
        assertTrue(buttonFingers.isEmpty())
    }

    @Test fun aStickIsHeldByItsFirstFingerAndDeflectsWithinTheCircle() {
        val t = touches(listOf(stick), listOf(area("s", TouchAreaKind.HELD)))
        t.down(1, 825f, 250f, 0)
        t.move(1, 1000f, 250f) // past the edge: clamped
        // A second finger on a held stick works nothing (not the touchpad either).
        t.down(2, 800f, 250f, 0)
        t.lift(2, 800f, 250f)
        t.lift(1, 1000f, 250f)
        assertEquals(
            listOf(
                "ui stick held s", "area s HELD true", "stick s 0.50,0", "ui stick s 0.50,0",
                "stick s 1,0", "ui stick s 1,0",
                "stick s 0,0", "ui stick released s", "area s HELD false",
            ),
            takeLog(),
        )
    }

    @Test fun anInterruptingZoneStopsATouchpadFingerAndGivesItBack() {
        val t = touches(listOf(zone), listOf(area("z", TouchAreaKind.ZONE)))
        t.down(1, 300f, 250f, 0)
        t.move(1, 500f, 250f) // into the zone
        t.move(1, 700f, 250f) // out again
        t.lift(1, 700f, 250f)
        assertEquals(
            listOf(
                "pad down 1 300,250",
                "pad move 1 500,250", "area z ZONE true", "ui zones changed", "pad cancel 1", "ui pad fingers 0",
                "area z ZONE false", "ui zones changed", "pad down 1 700,250", "ui pad fingers 1",
                "pad up 1",
            ),
            takeLog(),
        )
    }

    @Test fun aZoneOnlyButtonLetsTheFingerThroughToWhatIsUnder() {
        val t = touches(listOf(zone), listOf(area("z", TouchAreaKind.ZONE)))
        // Landing in the zone: the finger is a touchpad finger, stopped at once by the interrupting zone.
        t.down(1, 500f, 250f, 0)
        assertEquals(
            listOf("pad down 1 500,250", "area z ZONE true", "ui zones changed", "pad cancel 1", "ui pad fingers 0"),
            takeLog(),
        )
    }

    @Test fun aCornerTapStepsUnlessItDriftedOrTheChordFired() {
        val t = touches(emptyList())
        t.down(1, 50f, 50f, 0)
        assertEquals(setOf(NavCorners.PREV), t.cornersHeld())
        t.lift(1, 55f, 50f)
        assertEquals(listOf("ui corner tapped ${NavCorners.PREV}"), takeLog())
        t.down(2, 50f, 50f, 0)
        t.lift(2, 300f, 300f) // slid off
        chord = true
        t.down(3, 950f, 50f, 0)
        t.lift(3, 950f, 50f)
        assertEquals(emptyList<String>(), takeLog())
    }

    @Test fun aCurveFrameKeepsItsFingers() {
        val t = touches(listOf(curve, button))
        t.down(1, 500f, 75f, 0)
        t.move(1, 510f, 75f)
        t.change(1, 510f, 75f, TouchStep.TAKEN, at = 0)
        assertEquals(listOf("ui curve down 1 c [475,50 525,100]", "ui curve move 1", "ui curve up 1 true"), takeLog())
    }

    @Test fun aSharingControlBehindGetsAFingerOfItsOwn() {
        val small = TouchControl("b", TouchKind.BUTTON, "B", 0.2f, 0.5f, size = 0.1f)
        val behind = button.copy(sharesTouches = true)
        val t = touches(listOf(behind, small))
        t.down(1, 200f, 250f, 0)
        t.lift(1, 200f, 250f)
        val shared = 1L + (1L shl 40)
        assertEquals(
            listOf(
                "button down $shared a", "button down 1 b", "ui swipe down 1 b",
                "button up $shared", "ui swipe up 1", "button up 1",
            ),
            takeLog(),
        )
    }

    @Test fun theSystemTakingTheTouchLetsEverythingGo() {
        val t = touches(listOf(button))
        t.down(1, 500f, 100f, 0)
        t.down(2, 600f, 100f, 0)
        t.down(3, 200f, 250f, 0)
        takeLog()
        t.systemCancel()
        assertEquals(
            listOf("ui system took touch", "pad cancel all", "button cancel 3", "ui swipes clear", "ui curves cancel all"),
            takeLog(),
        )
        assertTrue(buttonFingers.isEmpty())
        assertEquals(0, t.padFingerCount)
    }

    @Test
    fun aPalmCancelsTheAreasItHeld() {
        val p = touches(listOf(stick), listOf(area("s", TouchAreaKind.HELD)))
        p.down(1, 800f, 250f, at = 0); takeLog()
        p.lift(1, 800f, 250f, cancelled = true)
        assertTrue("area s HELD cancelled" in takeLog())
        p.down(2, 800f, 250f, at = 0); takeLog()
        p.lift(2, 800f, 250f)
        assertTrue("area s HELD false" in takeLog())
    }
}

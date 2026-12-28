package com.oleroma.gyrophone.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.oleroma.gyrophone.core.engine.ActionWheel
import com.oleroma.gyrophone.core.engine.WheelGeometry
import com.oleroma.gyrophone.core.model.DialSettings
import com.oleroma.gyrophone.core.model.InputSource
import com.oleroma.gyrophone.core.model.Mapping
import com.oleroma.gyrophone.core.model.SlideMode
import com.oleroma.gyrophone.core.model.TouchControl
import com.oleroma.gyrophone.core.model.WheelFire
import com.oleroma.gyrophone.core.model.WheelSettings
import com.oleroma.gyrophone.core.model.wheelLabels
import kotlin.math.hypot
import kotlin.math.roundToInt

private typealias ControlUpdate = ((TouchControl) -> TouchControl) -> Unit

/** Off / Action wheel / Dial, and a line on what the chosen one does. */
@Composable
internal fun SlideModeChips(control: TouchControl, update: ControlUpdate) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (m in SlideMode.entries) SelectChip(m.label, control.slide == m) { if (control.slide != m) update { it.copy(slide = m) } }
    }
    Hint(
        when (control.slide) {
            SlideMode.OFF -> "Action wheel: hold the button and slide to one of up to ${WheelSettings.MAX_SLOTS} actions. " +
                "Dial: turn a finger round the button, step by step, for scrolling, volume or weapons."
            SlideMode.WHEEL -> "Hold the button, slide toward a slot and let go. Let go in the middle to cancel. " +
                "A quick tap still does the button's Tap."
            SlideMode.DIAL -> "Turn a finger round the button's middle: every step fires once. A quick tap still does the button's Tap."
        },
    )
}

/** The button's wheel and dial settings: which one it has, then that one's. */
@Composable
internal fun WheelDialSettings(control: TouchControl, key: String, update: ControlUpdate) {
    SlideModeChips(control, update)
    when (control.slide) {
        SlideMode.OFF -> Unit
        SlideMode.WHEEL -> WheelRows(control.wheel, key) { w -> update { it.copy(wheel = w(it.wheel)) } }
        SlideMode.DIAL -> DialRows(control.dial, key) { d -> update { it.copy(dial = d(it.dial)) } }
    }
}

@Composable
private fun WheelRows(wheel: WheelSettings, key: String, update: ((WheelSettings) -> WheelSettings) -> Unit) {
    val d = WheelSettings()
    OverrideSlider(
        key + "slots", "Slots %.0f", wheel.count.toFloat(), WheelSettings.MIN_SLOTS.toFloat()..WheelSettings.MAX_SLOTS.toFloat(), 1f,
        wheel.slots != d.slots, { update { it.copy(slots = d.slots) } },
        "The first slot is at the top, the others follow clockwise. Slots taken away keep their mappings.",
    ) { v -> update { it.copy(slots = v.roundToInt()) } }
    OverrideSwitch(
        "Middle slot", "Letting go in the middle fires a slot of its own instead of cancelling. A quick tap never does.",
        wheel.center, wheel.center != d.center, { update { it.copy(center = d.center) } },
    ) { on -> update { it.copy(center = on) } }
    MsOverride(
        key + "delay", "Opens after", wheel.delayMs, 0..WheelSettings.MAX_DELAY_MS, wheel.delayMs != d.delayMs,
        { update { it.copy(delayMs = d.delayMs) } },
        hint = "How long to hold before it opens; 0 = as you touch. On a button without swipes, a quick flick opens it sooner.",
    ) { ms -> update { it.copy(delayMs = ms) } }
    OverrideRow(
        "Fires", wheel.fire != d.fire, { update { it.copy(fire = d.fire) } },
        hint = "On release: the slot you let go on. While pointing: a slot is held for as long as you point at it.",
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (f in WheelFire.entries) SelectChip(f.label, wheel.fire == f) { update { it.copy(fire = f) } }
        }
    }
    OverrideSwitch("Haptic tick", TICK_HINT + "as you reach another slot.", wheel.tick, wheel.tick != d.tick, { update { it.copy(tick = d.tick) } }) { on ->
        update { it.copy(tick = on) }
    }
}

@Composable
private fun DialRows(dial: DialSettings, key: String, update: ((DialSettings) -> DialSettings) -> Unit) {
    val d = DialSettings()
    OverrideSlider(
        key + "steps", "Steps per turn %.0f", dial.count.toFloat(), DialSettings.MIN_STEPS.toFloat()..DialSettings.MAX_STEPS.toFloat(), 1f,
        dial.steps != d.steps, { update { it.copy(steps = d.steps) } }, "How often a full turn fires.",
    ) { v -> update { it.copy(steps = v.roundToInt()) } }
    OverrideSwitch("Haptic tick", TICK_HINT + "on every step.", dial.tick, dial.tick != d.tick, { update { it.copy(tick = d.tick) } }) { on ->
        update { it.copy(tick = on) }
    }
}

/** A slot card's ⚙: its own label. [maps]: what the wheel shows without one. */
@Composable
internal fun SlotSettings(control: TouchControl, slot: Int, maps: String, update: ControlUpdate) {
    val saved = control.wheel.names[slot].orEmpty()
    var name by remember(control.id, slot, saved) { mutableStateOf(saved) }
    val updateNow by rememberUpdatedState(update)
    val savedNow by rememberUpdatedState(saved)

    // Saved once, when done with: typing is one Undo step.
    fun save() {
        val n = name.trim()
        if (n != savedNow) updateNow { it.copy(wheel = it.wheel.named(slot, n)) }
    }
    DisposableEffect(control.id, slot) { onDispose { save() } }
    val focus = LocalFocusManager.current
    OverrideRow(
        "Label", saved.isNotEmpty(), { name = ""; update { it.copy(wheel = it.wheel.named(slot, "")) } },
        hint = "What the wheel shows on this slot. Empty: what it maps.",
    ) {
        OutlinedTextField(
            value = name, onValueChange = { name = it.take(MAX_NAME) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            placeholder = { Text(maps.ifEmpty { "Nothing mapped" }) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { save(); focus.clearFocus() }),
        )
    }
}

/**
 * The mapping editor's "Wheel & dial" list header: what the button has, and its wheel as the pad draws
 * it with the mappings [ms], whose slots pick their card ([onSlot]; [selected] is lit).
 */
@Composable
internal fun WheelDialHeader(control: TouchControl, ms: List<Mapping>, look: com.oleroma.gyrophone.core.model.ButtonLook, selected: InputSource?, onSlot: (InputSource) -> Unit, update: ControlUpdate) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SlideModeChips(control, update)
        when (control.slide) {
            SlideMode.OFF -> Unit
            SlideMode.WHEEL -> Box(Modifier.fillMaxWidth(), Alignment.Center) {
                WheelPicker(control, ms, look, (selected as? InputSource.WheelSlot)?.slot, onSlot)
            }
            SlideMode.DIAL -> Box(Modifier.fillMaxWidth(), Alignment.Center) {
                Canvas(Modifier.size(DIAL_DP.dp)) { dialRing(control.dial.count, -1f, slideAccent(look)) }
            }
        }
        if (control.slide != SlideMode.OFF) Hint("More in the button's Settings, under \"Wheel and dial\".")
    }
}

/** The wheel as the pad draws it; a tap on a slot picks it. */
@Composable
private fun WheelPicker(control: TouchControl, ms: List<Mapping>, look: com.oleroma.gyrophone.core.model.ButtonLook, picked: Int?, onSlot: (InputSource) -> Unit) {
    val density = LocalDensity.current.density
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val outer = PICKER_RADIUS_DP * density
    val mark = remember(control, ms, look) { wheelMarks(listOf(control), { ms }, { look }).single() }
    val painter = remember(mark, density) { WheelPainter(mark, outer, density, measurer) }
    val pick by rememberUpdatedState(onSlot)
    Canvas(
        Modifier.size((2 * (PICKER_RADIUS_DP + PICKER_MARGIN_DP)).dp).pointerInput(control.id, mark.count, mark.center) {
            detectTapGestures { p ->
                val dx = p.x - size.width / 2f
                val dy = p.y - size.height / 2f
                val r = hypot(dx, dy)
                val slot = when {
                    r > outer + PICKER_MARGIN_DP * density -> return@detectTapGestures
                    r >= outer * WheelPainter.INNER_SHARE -> WheelGeometry.slotAt(WheelGeometry.angle(dx, dy), mark.count)
                    mark.center -> WheelSettings.CENTER
                    else -> return@detectTapGestures
                }
                pick(InputSource.WheelSlot(control.id, slot))
            }
        },
    ) {
        painter.draw(this, center, picked ?: ActionWheel.NONE, Offset.Zero, 1f)
    }
}

/** What slot [slot] of [control]'s wheel shows without a label of its own, with the mappings [ms]. */
internal fun slotMaps(control: TouchControl, slot: Int, ms: List<Mapping>): String {
    val i = control.wheel.shown.indexOf(slot)
    return if (i < 0) "" else wheelLabels(control.copy(wheel = control.wheel.copy(names = emptyMap())), ms)[i]
}

private const val TICK_HINT = "The phone ticks (this button's Haptics feel) "
private const val MAX_NAME = 24
private const val PICKER_RADIUS_DP = 112f
private const val PICKER_MARGIN_DP = 18f
private const val DIAL_DP = 120

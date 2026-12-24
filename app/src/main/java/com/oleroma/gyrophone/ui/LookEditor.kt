package com.oleroma.gyrophone.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.oleroma.gyrophone.core.model.ActionColors
import com.oleroma.gyrophone.core.model.Backlight
import com.oleroma.gyrophone.core.model.ButtonLook
import com.oleroma.gyrophone.core.model.EdgeLight
import com.oleroma.gyrophone.core.model.FingerAxis
import com.oleroma.gyrophone.core.model.GamepadButton
import com.oleroma.gyrophone.core.model.HoldEffect
import com.oleroma.gyrophone.core.model.LabelStyle
import com.oleroma.gyrophone.core.model.LookDepth
import com.oleroma.gyrophone.core.model.LightPreset
import com.oleroma.gyrophone.core.model.LookField
import com.oleroma.gyrophone.core.model.LookFill
import com.oleroma.gyrophone.core.model.LookOutline
import com.oleroma.gyrophone.core.model.LookTheme
import com.oleroma.gyrophone.core.model.LookTint
import com.oleroma.gyrophone.core.model.OutputTarget
import com.oleroma.gyrophone.core.model.PressEffect
import com.oleroma.gyrophone.core.model.SliderFill
import com.oleroma.gyrophone.core.model.SliderHandle
import com.oleroma.gyrophone.core.model.TouchControl
import com.oleroma.gyrophone.core.model.TouchKind
import com.oleroma.gyrophone.core.model.ShapeOutline
import com.oleroma.gyrophone.core.model.TouchShape
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** What a [LookEditor] shows at a time, so its sample stays in view above the rows. */
private enum class LookPart(val label: String) { COLOUR("Colour"), FILL("Fill"), EDGE("Edge"), PRESS("Press"), LIGHT("Light"), LABEL("Label"), SLIDER("Slider") }

/**
 * One level's look: [own] over [parent]'s (resolved down to [ButtonLook.BUILT_IN]), changed through
 * [onChange], each call one edit. [sample] is the control shown, or null for a workspace's or the
 * Defaults' look, which shows a few. [accent]: the app's.
 */
internal class LookLevel(
    val own: ButtonLook,
    val parent: ButtonLook,
    val parentName: String,
    val key: String,
    val sample: TouchControl? = null,
    val action: Color = Color(ActionColors.of(OutputTarget.Pad(GamepadButton.A)).toInt()),
    val onChange: (ButtonLook) -> Unit,
) {
    val eff: ButtonLook = own.over(parent)
}

/**
 * The Look settings of [level]: a live sample to press, ready themes, then every part of the look in
 * groups picked by a row of tabs. What the level sets itself is highlighted, with a ↺ back to [LookLevel.parentName]'s.
 */
@Composable
internal fun LookEditor(level: LookLevel, first: Int = 0) {
    val accent = GpColor.accent
    var part by rememberSaveable { mutableStateOf(LookPart.entries[first]) }
    // A slider's value while it is dragged shows in the sample; the edit itself comes at its end.
    var live by remember(level.own, level.parent) { mutableStateOf<ButtonLook?>(null) }
    val shown = live ?: level.eff
    val searching = LocalSettingsQuery.current.isNotEmpty()
    NotSearching {
        LookSample(level.sample, shown, level.action, accent)
        ThemeRow(level, accent)
    }
    val rows = LookRows(level) { live = it }
    if (searching) LookPart.entries.forEach { rows.Part(it) }
    else {
        val scroll = rememberScrollState()
        Row(Modifier.fillMaxWidth().moreFade(scroll).horizontalScroll(scroll)) {
            for (p in LookPart.entries) GpTab(p.label, p == part, { part = p })
        }
        rows.Part(part)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(enabled = level.own != ButtonLook.NOTHING, onClick = { level.onChange(ButtonLook.NOTHING) }) {
                Text("↺ Follow ${level.parentName} in all of it")
            }
        }
    }
}

/** The control as the pad draws it, pressed while a finger is on it, beside a slider in the same look. */
@Composable
private fun LookSample(sample: TouchControl?, look: ButtonLook, action: Color, accent: Color) {
    val shown = remember(look, action, accent) { ShownLook(look, action, accent) }
    val stage = remember { SampleStage() }
    val controls = @Composable { for (c in if (sample == null) SAMPLES else listOf(sample)) SampleControl(c, shown, stage) }
    val slider = @Composable {
        val moved = remember { mutableStateOf(0.62f) }
        Canvas(
            Modifier.size(150.dp, 44.dp).pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    moved.value = (down.position.x / size.width).coerceIn(0f, 1f)
                    while (true) {
                        val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) break
                        moved.value = (c.position.x / size.width).coerceIn(0f, 1f)
                        c.consume()
                    }
                }
            },
        ) {
            val mk = ValueMark("sample", 0f, 0f, size.width, size.height, round = false, false, shape = TouchShape.SQUARE, look = look)
            sliderSample(mk, FingerAxis.X, moved.value, accent)
            ControlPainter(look.copy(fill = LookFill.NONE, depth = LookDepth.FLAT, glow = 0f), TouchShape.SQUARE, 0, size, density, action, accent)
                .draw(this, ControlState(null), PressTimes(), 0L)
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 6.dp).gpPanel()) {
        // The three samples and the slider don't fit beside each other on a narrow screen: the slider goes under them.
        val stacked = sample == null && maxWidth < SAMPLES_WIDE
        PadLightBehind(stage.lights, stage.push, Modifier.matchParentSize().clipToBounds().onGloballyPositioned { stage.at = it })
        val gap = Arrangement.spacedBy(if (stacked) 8.dp else 20.dp, Alignment.CenterHorizontally)
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().height(SAMPLE_DP.dp), gap, Alignment.CenterVertically) {
                controls()
                if (!stacked) slider()
            }
            if (stacked) Box(Modifier.padding(bottom = 12.dp)) { slider() }
        }
        PadLightOver(stage.lights, stage.push, Modifier.matchParentSize().clipToBounds())
    }
}

/** The samples' own light, as on the pad: where each sample stands and what is pressed. */
private class SampleStage {
    val lights = PadLights()

    /** The stage itself; it may be placed after the samples on it. */
    var at: LayoutCoordinates? = null
        set(v) {
            field = v
            relay()
        }
    private class Sample(val control: TouchControl, val shown: ShownLook, val me: LayoutCoordinates, val density: Float)
    private val samples = LinkedHashMap<String, Sample>()
    private var places: Map<String, LitPlace> = emptyMap()
    private val sticks = mutableStateMapOf<String, Offset>()
    val push = { id: String -> sticks[id] ?: Offset.Zero }

    fun place(c: TouchControl, shown: ShownLook, me: LayoutCoordinates, density: Float) {
        samples[c.id] = Sample(c, shown, me, density)
        relay()
    }

    private fun relay() {
        val stage = at?.takeIf { it.isAttached } ?: return
        val now = samples.values.filter { it.me.isAttached }.associate { s ->
            s.control.id to LitPlace(s.control, stage.localBoundingBoxOf(s.me, clipBounds = false).deflate(s.shown.outside.value * s.density), s.shown)
        }
        if (now.size == places.size && now.all { (id, p) -> places[id]?.let { it.rect == p.rect && it.shown == p.shown && it.control == p.control } == true }) return
        places = now
        val s = samples.values.firstOrNull() ?: return
        lights.layout(now.values.toList(), 0f, s.shown.accent, s.density)
    }

    fun down(id: String, at: Offset, stick: Offset?) {
        val r = places[id]?.rect ?: return
        lights.down(0, r.topLeft + at)
        if (stick != null) sticks[id] = stick
        lights.held(setOf(id))
    }

    fun move(id: String, at: Offset, stick: Offset?) {
        places[id]?.let { lights.move(0, it.rect.topLeft + at) }
        if (stick != null) sticks[id] = stick
    }

    fun up() {
        lights.up(0)
        lights.held(emptySet())
        sticks.clear()
    }
}

@Composable
private fun SampleControl(c: TouchControl, shown: ShownLook, stage: SampleStage) {
    var down by remember { mutableStateOf(false) }
    var spot by remember { mutableStateOf<Offset?>(null) }
    val stick = c.kind == TouchKind.STICK
    val density = LocalDensity.current.density
    val shownNow by rememberUpdatedState(shown)
    // As large as fits, in its own proportions.
    val ratio = if (stick || !c.shape.rect) 1f else c.aspect
    val k = min(1f, min(SAMPLE_SIZE_DP / ratio, SAMPLE_WIDE_DP) / SAMPLE_SIZE_DP)
    val w = (SAMPLE_SIZE_DP * max(k, if (ratio < 1f) min(SAMPLE_WIDE_DP / SAMPLE_SIZE_DP, 1 / ratio) else k)).coerceAtMost(SAMPLE_WIDE_DP).dp
    val h = (w * ratio).coerceAtMost(SAMPLE_SIZE_DP.dp)
    LiveControl(
        c, shown, editing = false, label = c.label.ifBlank { if (stick) "L" else "A" }, selectedTint = null,
        pressed = { down }, latched = { false }, liveLabel = { null }, widthDp = w, heightDp = h,
        knob = { spot?.takeIf { down && stick } ?: Offset.Zero }, knobRadiusPx = 40f, spot = { spot },
        modifier = Modifier.onGloballyPositioned { stage.place(c, shown, it, density) }.pointerInput(stick) {
            awaitEachGesture {
                val pad = shownNow.outside.toPx()
                fun place(p: Offset) = if (stick) Offset(
                    ((p.x / size.width - 0.5f) * 2).coerceIn(-1f, 1f), ((p.y / size.height - 0.5f) * 2).coerceIn(-1f, 1f),
                ) else p - Offset(pad, pad)
                val e = awaitFirstDown()
                spot = place(e.position)
                down = true
                stage.down(c.id, e.position - Offset(pad, pad), spot.takeIf { stick })
                try {
                    // Follows the finger until it lifts or the page scrolls.
                    while (true) {
                        val f = awaitPointerEvent().changes.firstOrNull { it.id == e.id } ?: break
                        if (!f.pressed || f.isConsumed) break
                        if (stick) spot = place(f.position)
                        stage.move(c.id, f.position - Offset(pad, pad), spot.takeIf { stick })
                    }
                } finally {
                    down = false
                    stage.up()
                }
            }
        },
    )
}

/** The ready looks, each drawn in the level's own colour. A tap makes it this level's look, keeping a colour and a light picked here. */
@Composable
private fun ThemeRow(level: LookLevel, accent: Color) {
    val kept = remember(level.own) { colourOf(level.own) }
    val light = remember(level.own) { KEPT_LIGHT.fold(ButtonLook.NOTHING) { r, f -> f.take(r, level.own) } }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (t in LookTheme.entries) {
            val look = remember(t, kept, light, level.parent) { light.over(explicit(withColour(t.look, kept), level.parent)) }
            val eff = remember(look, level.parent) { look.over(level.parent) }
            val picked = level.own == look
            Column(
                Modifier
                    .clickable(role = Role.RadioButton) { level.onChange(look) }
                    .semantics { selected = picked }
                    .border(1.dp, if (picked) GpColor.accent else GpColor.hairline, GpShape.chip)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Canvas(Modifier.size(64.dp, 44.dp)) {
                    val inset = 8.dp.toPx()
                    val s = Size(size.width - 2 * inset, size.height - 2 * inset)
                    drawContext.transform.translate(inset, inset)
                    val action = level.action
                    ControlPainter(eff, TouchShape.SQUARE, 0, s, density, action, accent).draw(this, ControlState(null), PressTimes(), 0L)
                    drawContext.transform.translate(-inset, -inset)
                }
                Text(t.label, style = MaterialTheme.typography.labelMedium, color = if (picked) GpColor.accentText else GpColor.textDim)
            }
        }
    }
}

/** What a ready look leaves as it is: the light is chosen apart. */
private val KEPT_LIGHT = LookField.ALL_LIGHT

/** Only the colour choice of [look]; none when it came with a theme. */
private fun colourOf(look: ButtonLook): ButtonLook =
    if (LookTheme.entries.any { it.look.tint != null && it.look.tint == look.tint && it.look.color == look.color }) ButtonLook.NOTHING
    else ButtonLook(tint = look.tint, color = look.color)

private fun withColour(theme: ButtonLook, colour: ButtonLook): ButtonLook =
    if (theme.tint != null || colour == ButtonLook.NOTHING) theme else theme.copy(tint = colour.tint, color = colour.color)

/** [theme] as a level sets it: with the built-in value of each field it leaves open but the level above has changed. */
private fun explicit(theme: ButtonLook, parent: ButtonLook): ButtonLook = LookField.entries.fold(theme) { r, f ->
    when {
        f in KEPT_LIGHT || f.isSet(r) || f == LookField.TINT || f == LookField.COLOR || f.same(parent, ButtonLook.BUILT_IN) -> r
        else -> f.take(r, ButtonLook.BUILT_IN)
    }
}

/** The rows of one look level, by part. */
private class LookRows(private val level: LookLevel, private val live: (ButtonLook?) -> Unit) {
    private val eff get() = level.eff
    private fun set(change: (ButtonLook) -> ButtonLook) = level.onChange(change(level.own))
    private fun own(vararg f: LookField) = f.any { it.isSet(level.own) }
    private fun reset(vararg f: LookField): () -> Unit = { level.onChange(f.fold(level.own) { l, x -> x.reset(l) }) }

    @Composable
    fun Part(p: LookPart) {
        when (p) {
            LookPart.COLOUR -> Colour()
            LookPart.FILL -> Fill()
            LookPart.EDGE -> Edge()
            LookPart.PRESS -> Press()
            LookPart.LIGHT -> Light()
            LookPart.LABEL -> Label()
            LookPart.SLIDER -> SliderPart()
        }
    }

    @Composable
    private fun Colour() {
        Choice("Colour from", LookTint.entries, eff.tint, LookField.TINT, { it.label }) { t ->
            set { it.copy(tint = t, color = if (t == LookTint.OWN && eff.color == null) GpColor.accent.long else it.color) }
        }
        when (eff.tint) {
            LookTint.OWN -> ColourRow("Colour", eff.color, LookField.COLOR, null) { c -> set { it.copy(tint = LookTint.OWN, color = c) } }
            LookTint.ACTION -> Hint("Each control takes the colour of what it sends: A green, B red, X blue, Y yellow, and one for keys, mouse, gyro and layers.")
            else -> Hint("The workspace's Colour, or without one the app's: App, Colour.")
        }
        ColourRow("Second colour", eff.color2, LookField.COLOR2, "a darker shade") { c -> set { it.copy(color2 = c) } }
    }

    @Composable
    private fun Fill() {
        Choice("Fill", LookFill.entries, eff.fill, LookField.FILL, { it.label }) { f -> set { it.copy(fill = f) } }
        if (eff.fill != LookFill.NONE) Percent("Strength", eff.fillAlpha, LookField.FILL_ALPHA) { l, v -> l.copy(fillAlpha = v) }
        if (eff.fill == LookFill.LINEAR) Amount("Direction %.0f°", eff.fillAngle?.toFloat(), 0f..355f, 5f, LookField.FILL_ANGLE) { l, v -> l.copy(fillAngle = v.roundToInt()) }
        Choice("Depth", LookDepth.entries, eff.depth, LookField.DEPTH, { it.label }) { d -> set { it.copy(depth = d) } }
        if (eff.depth != LookDepth.FLAT) Percent("Depth", eff.depthAmount, LookField.DEPTH_AMOUNT) { l, v -> l.copy(depthAmount = v) }
    }

    @Composable
    private fun Edge() {
        Choice("Edge", LookOutline.entries, eff.outline, LookField.OUTLINE, { it.label }) { o -> set { it.copy(outline = o) } }
        if (eff.outline != LookOutline.NONE) {
            Amount("Thickness %.2f dp", eff.outlineWidth, ButtonLook.MIN_OUTLINE_DP..ButtonLook.MAX_OUTLINE_DP, 0.25f, LookField.OUTLINE_WIDTH) { l, v -> l.copy(outlineWidth = v) }
            ColourRow("Edge colour", eff.outlineColor, LookField.OUTLINE_COLOR, "the main colour") { c -> set { it.copy(outlineColor = c) } }
        }
        Percent("Rounded corners", eff.rounding, LookField.ROUNDING) { l, v -> l.copy(rounding = v) }
        Percent("Glow", eff.glow, LookField.GLOW) { l, v -> l.copy(glow = v) }
    }

    @Composable
    private fun Press() {
        Choice("When pressed", PressEffect.entries, eff.press, LookField.PRESS, { it.label }) { p -> set { it.copy(press = p) } }
        Hint("Press the sample above to see it. The mapping always fires first: an effect never delays it.")
        if (eff.press != PressEffect.NONE) Amount(
            "Lasts %.0f ms", eff.pressMs?.toFloat(), ButtonLook.MIN_PRESS_MS.toFloat()..ButtonLook.MAX_PRESS_MS.toFloat(), 20f, LookField.PRESS_MS,
        ) { l, v -> l.copy(pressMs = v.roundToInt()) }
        Choice("While held", HoldEffect.entries, eff.hold, LookField.HOLD, { it.label }) { h -> set { it.copy(hold = h) } }
        Percent("Glow when pressed", eff.pressGlow, LookField.PRESS_GLOW) { l, v -> l.copy(pressGlow = v) }
        Percent("Sinks in", eff.sink, LookField.SINK) { l, v -> l.copy(sink = v) }
        ColourRow("Pressed colour", eff.pressColor, LookField.PRESS_COLOR, "a lighter main colour") { c -> set { it.copy(pressColor = c) } }
    }

    @Composable
    private fun Light() {
        val every = LookField.LIGHT.toTypedArray()
        Searchable("Light", *LightPreset.entries.map { it.label }.toTypedArray()) {
            OverrideRow("Light", own(*every), reset(*every)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (p in LightPreset.entries) FilterChip(selected = p.matches(eff), onClick = { set(p::over) }, label = { Text(p.label) })
                }
            }
        }
        Hint("Press the samples above to see it. It runs only while something is pressed or fading, and never delays a mapping.")
        Choice("Light on the edge", EdgeLight.entries, eff.edgeLight, LookField.EDGE_LIGHT, { it.label }) { e -> set { it.copy(edgeLight = e) } }
        Choice("Backlight", Backlight.entries, eff.backlight, LookField.BACKLIGHT, { it.label }) { b -> set { it.copy(backlight = b) } }
        if (eff.backlight == Backlight.WAVE || eff.backlight == Backlight.SHAPE) {
            Amount("Waves per press: %.0f", eff.waveCount?.toFloat(), 1f..ButtonLook.MAX_WAVES.toFloat(), 1f, LookField.WAVE_COUNT) { l, v -> l.copy(waveCount = v.roundToInt()) }
            Amount(
                "Width of the waves %.0f dp", eff.waveWidth, ButtonLook.MIN_WAVE_WIDTH..ButtonLook.MAX_WAVE_WIDTH, 1f, LookField.WAVE_WIDTH,
            ) { l, v -> l.copy(waveWidth = v) }
            Percent("Softness of the waves", eff.waveSoft, LookField.WAVE_SOFT) { l, v -> l.copy(waveSoft = v) }
            Percent("Speed of the waves", eff.waveSpeed, LookField.WAVE_SPEED, ButtonLook.MIN_WAVE_SPEED * 100..ButtonLook.MAX_WAVE_SPEED * 100, 10f) { l, v -> l.copy(waveSpeed = v) }
            Amount(
                "Distance of the waves %.0f dp", eff.waveReach?.toFloat(), ButtonLook.MIN_WAVE_REACH.toFloat()..ButtonLook.MAX_WAVE_REACH.toFloat(), 20f, LookField.WAVE_REACH,
            ) { l, v -> l.copy(waveReach = v.roundToInt()) }
            OverrideSwitch("More waves while held", null, eff.waveHold != false, own(LookField.WAVE_HOLD), reset(LookField.WAVE_HOLD)) { b -> set { it.copy(waveHold = b) } }
        }
        Percent("Brightness", eff.lightAmount, LookField.LIGHT_AMOUNT) { l, v -> l.copy(lightAmount = v) }
        Percent("Lights up its neighbours", eff.lightNear, LookField.LIGHT_NEAR) { l, v -> l.copy(lightNear = v) }
        Amount("Lasts %.0f ms", eff.lightMs?.toFloat(), ButtonLook.MIN_LIGHT_MS.toFloat()..ButtonLook.MAX_LIGHT_MS.toFloat(), 50f, LookField.LIGHT_MS) { l, v -> l.copy(lightMs = v.roundToInt()) }
        if (level.sample == null) Percent("Under a finger on the touchpad", eff.touchLight, LookField.TOUCH_LIGHT) { l, v -> l.copy(touchLight = v) }
        ColourRow("Light colour", eff.lightColor, LookField.LIGHT_COLOR, "the control's own colour") { c -> set { it.copy(lightColor = c) } }
    }

    @Composable
    private fun Label() {
        Choice("Lettering", LabelStyle.entries, eff.labelStyle, LookField.LABEL_STYLE, { it.label }) { s -> set { it.copy(labelStyle = s) } }
        Amount("Size × %.1f", eff.labelScale, ButtonLook.MIN_LABEL_SCALE..ButtonLook.MAX_LABEL_SCALE, 0.1f, LookField.LABEL_SCALE) { l, v -> l.copy(labelScale = v) }
        OverrideSwitch("Bold", null, eff.labelBold == true, own(LookField.LABEL_BOLD), reset(LookField.LABEL_BOLD)) { b -> set { it.copy(labelBold = b) } }
        ColourRow("Label colour", eff.labelColor, LookField.LABEL_COLOR, "white") { c -> set { it.copy(labelColor = c) } }
    }

    @Composable
    private fun SliderPart() {
        Choice("Slider", SliderFill.entries, eff.slider, LookField.SLIDER, { it.label }) { s -> set { it.copy(slider = s) } }
        Hint("How a Position slider on a button fills up to its value.")
        Choice("Marker", SliderHandle.entries, eff.sliderHandle, LookField.SLIDER_HANDLE, { it.label }) { h -> set { it.copy(sliderHandle = h) } }
        ColourRow("Slider colour", eff.sliderColor, LookField.SLIDER_COLOR, "the app's slider colour") { c -> set { it.copy(sliderColor = c) } }
        ColourRow("Colour at full", eff.sliderColor2, LookField.SLIDER_COLOR2, "a lighter shade") { c -> set { it.copy(sliderColor2 = c) } }
        OverrideSwitch("Scale marks", null, eff.sliderTicks != false, own(LookField.SLIDER_TICKS), reset(LookField.SLIDER_TICKS)) { b -> set { it.copy(sliderTicks = b) } }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun <T> Choice(title: String, all: List<T>, now: T?, field: LookField, name: (T) -> String, onPick: (T) -> Unit) =
        Searchable(title, *all.map(name).toTypedArray()) {
            OverrideRow(title, own(field), reset(field)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (x in all) FilterChip(selected = x == now, onClick = { onPick(x) }, label = { Text(name(x)) })
                }
            }
        }

    @Composable
    private fun Percent(
        title: String, value: Float?, field: LookField, range: ClosedFloatingPointRange<Float> = 0f..100f, step: Float = 5f, put: (ButtonLook, Float) -> ButtonLook,
    ) = Amount("$title %.0f%%", (value ?: 0f) * 100, range, step, field) { l, v -> put(l, v / 100) }

    @Composable
    private fun Amount(
        format: String, value: Float?, range: ClosedFloatingPointRange<Float>, step: Float, field: LookField, put: (ButtonLook, Float) -> ButtonLook,
    ) = OverrideSlider(
        level.key + field, format, value ?: range.start, range, step, own(field), reset(field),
        onLive = { v -> live(v?.let { put(eff, it) }) },
    ) { v -> set { put(it, v) } }

    /** [unset]: what it is while no level names a colour; null = one is always named. */
    @Composable
    private fun ColourRow(title: String, now: Long?, field: LookField, unset: String?, onPick: (Long) -> Unit) = OverrideRow(title, own(field), reset(field)) {
        if (now == null && unset != null) Hint("Now $unset.")
        ColourSwatches(title, now, onPick)
    }
}

private val Color.long: Long get() = toArgb().toLong() and 0xFFFFFFFFL

/** Ready colours that sit well on the dark pad, and a last one that opens the full picker. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColourSwatches(title: String, now: Long?, onPick: (Long) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    val pick by rememberUpdatedState(onPick)
    val own = now != null && COLOURS.none { it.first == now }
    FlowRow(Modifier.padding(vertical = 2.dp)) {
        for ((c, name) in COLOURS) SwatchButton(argb(c), name, c == now) { pick(c) }
        SwatchButton(if (own) argb(now!!) else null, "Any colour", own) { picking = true }
    }
    if (picking) ColorPickerDialog(
        title, argb(now ?: GpColor.accent.long), onPick = { c -> picking = false; pick(c.long) }, onDismiss = { picking = false },
    )
}

/** A rounded square of [color], or a + for null; framed while [on]. */
@Composable
private fun SwatchButton(color: Color?, name: String, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(GpDim.touch).clickable(role = Role.RadioButton, onClick = onClick).semantics { contentDescription = name; selected = on; role = Role.RadioButton },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(28.dp)) {
            val corner = CornerRadius(8.dp.toPx())
            if (color != null) drawRoundRect(color, cornerRadius = corner)
            else {
                drawRoundRect(GpColor.edge, cornerRadius = corner, style = Stroke(1.dp.toPx()))
                val c = center
                val r = 5.dp.toPx()
                drawLine(GpColor.text, c - Offset(r, 0f), c + Offset(r, 0f), 1.5f.dp.toPx())
                drawLine(GpColor.text, c - Offset(0f, r), c + Offset(0f, r), 1.5f.dp.toPx())
            }
            if (on) {
                val o = 4.dp.toPx()
                drawRoundRect(GpColor.text, Offset(-o, -o), Size(size.width + 2 * o, size.height + 2 * o), CornerRadius(8.dp.toPx() + o), style = Stroke(1.5f.dp.toPx()))
            }
        }
    }
}

private val COLOURS = listOf(
    0xFF63C7DCL to "Ice", 0xFF4D9DFFL to "Blue", 0xFF8F8CFFL to "Violet", 0xFFD07BFFL to "Magenta", 0xFFFF6FA3L to "Rose", 0xFFFF5A5AL to "Red",
    0xFFFF8A3DL to "Orange", 0xFFFFC04DL to "Amber", 0xFFD8F05AL to "Lime", 0xFF5CE68AL to "Green", 0xFF3FE0C0L to "Teal", 0xFFE8EEF4L to "White",
)

/** A shape's picture in the shape picker, and what a tap on it does. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ShapePicker(control: TouchControl, onControlChange: (TouchControl) -> Unit) = Searchable("Shape", *TouchShape.entries.map { it.label }.toTypedArray(), "turn rotate") {
    val current by rememberUpdatedState(control)
    Column {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (s in TouchShape.entries) {
                val on = control.shape == s
                Box(
                    Modifier
                        .size(52.dp, GpDim.touch)
                        .clickable(role = Role.RadioButton) { onControlChange(current.shaped(s)) }
                        .semantics { contentDescription = s.label; selected = on }
                        .gpGlass(GpShape.chip, on),
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.size(if (s == TouchShape.CIRCLE) 26.dp else 32.dp, 26.dp)) {
                        val p = controlPath(s, if (on) control.turn else 0, 0.12f, androidx.compose.ui.geometry.Rect(Offset.Zero, size))
                        drawPath(p, if (on) GpColor.accentText else GpColor.textDim, style = Stroke(1.5f.dp.toPx()))
                    }
                }
            }
        }
        if (control.shape.turns) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(control.shape.label, Modifier.width(96.dp), style = MaterialTheme.typography.bodyMedium, color = GpColor.textDim)
            TextButton(onClick = { onControlChange(current.turned()) }) { Text("↻ Turn 90°") }
        }
    }
}

private const val QUARTERS = 4

/** In shape [s]; a wheel slot takes the proportions four of them close a circle with. */
private fun TouchControl.shaped(s: TouchShape): TouchControl =
    if (s == TouchShape.SEGMENT && shape != s) copy(shape = s, aspect = ShapeOutline.SEGMENT_ASPECT, turn = 0) else copy(shape = s)

/** Turned a quarter; a wheel slot lies down or stands up with it. */
private fun TouchControl.turned(): TouchControl {
    val next = copy(turn = (turn + 1).mod(QUARTERS))
    return if (shape == TouchShape.SEGMENT) next.copy(size = size * aspect, portrait = portrait?.let { it.copy(size = it.size * aspect) }, aspect = 1 / aspect) else next
}
private const val SAMPLE_DP = 124
/** From this width all the samples stand in one row. */
private val SAMPLES_WIDE = 500.dp
private const val SAMPLE_SIZE_DP = 64f
private const val SAMPLE_WIDE_DP = 120f

/** What a workspace's or the Defaults' look is shown on. */
private val SAMPLES = listOf(
    TouchControl("sampleStick", TouchKind.STICK, "L", 0f, 0f),
    TouchControl("sampleRound", TouchKind.BUTTON, "A", 0f, 0f),
    TouchControl("sampleKey", TouchKind.BUTTON, "RT", 0f, 0f, shape = TouchShape.SQUARE, aspect = 0.5f),
)

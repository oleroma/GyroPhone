package com.oleroma.gyrophone.core.net

import com.oleroma.gyrophone.core.model.ButtonLook
import com.oleroma.gyrophone.core.model.HoldEffect
import com.oleroma.gyrophone.core.model.LabelStyle
import com.oleroma.gyrophone.core.model.LookDepth
import com.oleroma.gyrophone.core.model.LookFill
import com.oleroma.gyrophone.core.model.LookOutline
import com.oleroma.gyrophone.core.model.LookTint
import com.oleroma.gyrophone.core.model.PressEffect
import com.oleroma.gyrophone.core.model.SliderFill
import com.oleroma.gyrophone.core.model.SliderHandle
import com.oleroma.gyrophone.core.model.TouchShape
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

/**
 * A control's shape and [look] (every level resolved), for the PC's phone overlay to draw it as the pad
 * does. [action] is the colour of what it sends (ARGB), used by [LookTint.ACTION] alone.
 */
data class OverlaySkin(val shape: TouchShape, val turn: Int, val look: ButtonLook, val action: Long? = null)

/**
 * The looks' part of a layout blob, after its controls; older PCs stop before it, and a layout without
 * looks has none. Little endian: u8 [SECTION]; u8 [VERSION]; u16 one dp (pad px × 100); u32 the app's
 * accent colour (ARGB); u8 look count, per look u8 its length and that many bytes ([encodeLook]; a newer
 * phone may add to its end); then per control, in the layout's order, u8 shape ([TouchShape] ordinal, + 64
 * per quarter turn) and u8 look index ([NO_LOOK]: drawn as before looks). Controls that look the same
 * share one look, so a pad in one style sends it once.
 */
object OverlayLooks {
    const val SECTION = 0x4C
    const val VERSION = 1
    const val NO_LOOK = 0xFF

    private const val QUARTERS = 4
    private const val TURN_UNIT = 64
    private const val WIDTH_SCALE = 20f
    private const val PRESS_MS_UNIT = 10

    // A look's flags: on / off settings, how it is tinted, then which colours follow it, in this order.
    private const val BOLD = 1
    private const val TICKS = 2
    /** Its main colour is its own ([LookTint.OWN]), not the accent or its action's. */
    private const val OWN = 4
    private const val COLORS_FROM = 3

    /** [l]'s looks, or null when no control has one. */
    fun encode(l: OverlayLayout, controls: List<OverlayControl>): ByteArray? {
        if (controls.all { it.skin == null }) return null
        val looks = LinkedHashMap<List<Byte>, Int>()
        val used = controls.map { c -> c.skin?.let { s -> looks.getOrPut(encodeLook(s).asList()) { looks.size } } ?: NO_LOOK }
        val out = ByteArrayOutputStream()
        out.u8(SECTION); out.u8(VERSION)
        out.u16((l.dp * 100f).roundToInt().coerceIn(0, 0xFFFF))
        out.u32(l.accent.toLong())
        out.u8(looks.size)
        for (b in looks.keys) { out.u8(b.size); out.write(b.toByteArray()) }
        controls.forEachIndexed { i, c ->
            out.u8(c.skin?.let { it.shape.ordinal + TURN_UNIT * it.turn.mod(QUARTERS) } ?: 0)
            out.u8(used[i])
        }
        return out.toByteArray()
    }

    /**
     * One look: u16 flags (1 bold label, 2 slider scale, 4 its main colour is its own; 8, 16… the colours
     * below are there); u8 fill, outline, depth, press, hold, label style, slider, slider handle (their
     * enums' ordinals); u8 fill opacity, rounding, depth, glow, pressed glow, sink (0..255 = 0..1); u16 fill
     * angle; u8 outline width (dp × 20); u8 press time (10 ms); u8 label size (× 100); then u32 (ARGB) for
     * each colour there: main, second, outline, pressed, label, slider, slider's end. No main colour on an
     * [OWN] look: plain white lines.
     */
    private fun encodeLook(s: OverlaySkin): ByteArray {
        val k = s.look
        val d = ButtonLook.BUILT_IN
        val tint = k.tint ?: LookTint.ACCENT
        val main = when (tint) {
            LookTint.ACCENT -> null
            LookTint.OWN -> k.color
            LookTint.ACTION -> s.action
        }
        val colors = listOf(main, k.color2, k.outlineColor, k.pressColor, k.labelColor, k.sliderColor, k.sliderColor2)
        var flags = (if (k.labelBold == true) BOLD else 0) or (if (k.sliderTicks != false) TICKS else 0) or (if (tint == LookTint.OWN) OWN else 0)
        colors.forEachIndexed { i, c -> if (c != null) flags = flags or (1 shl (COLORS_FROM + i)) }
        val out = ByteArrayOutputStream()
        out.u16(flags)
        out.u8((k.fill ?: LookFill.NONE).ordinal)
        out.u8((k.outline ?: LookOutline.SOLID).ordinal)
        out.u8((k.depth ?: LookDepth.FLAT).ordinal)
        out.u8((k.press ?: PressEffect.NONE).ordinal)
        out.u8((k.hold ?: HoldEffect.STEADY).ordinal)
        out.u8((k.labelStyle ?: LabelStyle.PLAIN).ordinal)
        out.u8((k.slider ?: SliderFill.CLASSIC).ordinal)
        out.u8((k.sliderHandle ?: SliderHandle.LINE).ordinal)
        out.unit(k.fillAlpha ?: 1f)
        out.unit(k.rounding ?: 0f)
        out.unit(k.depthAmount ?: 0.5f)
        out.unit(k.glow ?: 0f)
        out.unit(k.pressGlow ?: 0f)
        out.unit(k.sink ?: 0f)
        out.u16((k.fillAngle ?: d.fillAngle!!).mod(360))
        out.u8(((k.outlineWidth ?: 2f) * WIDTH_SCALE).roundToInt().coerceIn(0, 255))
        out.u8(((k.pressMs ?: d.pressMs!!) / PRESS_MS_UNIT).coerceIn(1, 255))
        out.u8(((k.labelScale ?: 1f) * 100f).roundToInt().coerceIn(1, 255))
        for (c in colors) if (c != null) out.u32(c)
        return out.toByteArray()
    }

    private fun ByteArrayOutputStream.u8(v: Int) = write(v and 0xFF)
    private fun ByteArrayOutputStream.u16(v: Int) { u8(v); u8(v shr 8) }
    private fun ByteArrayOutputStream.u32(v: Long) { u16(v.toInt()); u16((v shr 16).toInt()) }
    private fun ByteArrayOutputStream.unit(v: Float) = u8((v.coerceIn(0f, 1f) * 255f).roundToInt())
}

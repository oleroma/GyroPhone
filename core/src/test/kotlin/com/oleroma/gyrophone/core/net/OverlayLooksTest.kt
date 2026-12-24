package com.oleroma.gyrophone.core.net

import com.oleroma.gyrophone.core.model.ButtonLook
import com.oleroma.gyrophone.core.model.HoldEffect
import com.oleroma.gyrophone.core.model.LabelStyle
import com.oleroma.gyrophone.core.model.LookDepth
import com.oleroma.gyrophone.core.model.LookFill
import com.oleroma.gyrophone.core.model.LookOutline
import com.oleroma.gyrophone.core.model.LookTheme
import com.oleroma.gyrophone.core.model.PressEffect
import com.oleroma.gyrophone.core.model.ShapeOutline
import com.oleroma.gyrophone.core.model.SliderFill
import com.oleroma.gyrophone.core.model.SliderHandle
import com.oleroma.gyrophone.core.model.TouchShape
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.float
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/** The looks' part of a layout blob against overlay-looks-v1.json, which the companion's OverlayLooksTests read too. */
class OverlayLooksTest {
    private val vectors: JsonObject = Json.parseToJsonElement(
        javaClass.getResource("/protocol/v1/overlay-looks-v1.json")!!.readText(),
    ).jsonObject

    private fun control(id: String, skin: OverlaySkin?) = OverlayControl(id, OverlayControl.BUTTON, false, 0.25f, 0.5f, 0.1f, 0.2f, id, 1f, skin)

    private fun look(t: LookTheme) = t.look.over(ButtonLook.BUILT_IN)

    private fun layout(vararg c: OverlayControl) = OverlayLayout(2400, 1080, "Main", "", c.toList(), dp = 2.75f, accent = 0xFF35E0D0.toInt())

    private val sample = layout(
        control("a", OverlaySkin(TouchShape.HEXAGON, 1, look(LookTheme.HUD))),
        control("b", null),
        control("c", OverlaySkin(TouchShape.CHAMFER, 3, look(LookTheme.HUD))),
        control("d", OverlaySkin(TouchShape.CIRCLE, 0, look(LookTheme.TITAN))),
        control("e", OverlaySkin(TouchShape.PILL, 0, look(LookTheme.ACTION), 0xFFE5484D)),
    )

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    @Test fun blob() = assertEquals(vectors.getValue("blob").jsonPrimitive.content, OverlayFeed.encodeLayout(sample).hex())

    /** The wire carries ordinals: a value put in the middle of one of these would change what older PCs draw. */
    @Test fun ordinals() {
        val lists = mapOf(
            "shapes" to TouchShape.entries, "fills" to LookFill.entries, "outlines" to LookOutline.entries, "depths" to LookDepth.entries,
            "presses" to PressEffect.entries, "holds" to HoldEffect.entries, "labels" to LabelStyle.entries,
            "sliders" to SliderFill.entries, "handles" to SliderHandle.entries,
        )
        val enums = vectors.getValue("enums").jsonObject
        assertEquals(enums.keys, lists.keys)
        for ((k, v) in lists) assertEquals(k, enums.getValue(k).jsonArray.map { it.jsonPrimitive.content }, v.map { it.name })
    }

    /** Every shape's corners at every turn, in a 200 × 100 box. */
    @Test fun corners() {
        val at = vectors.getValue("corners").jsonObject
        for (s in TouchShape.entries) for (t in 0 until 4) {
            val mine = ShapeOutline.corners(s, t, 100f, 50f)
            val theirs = (at.getValue("${s.name}/$t") as JsonArray).map { it.jsonPrimitive.float }
            assertEquals(theirs.size, mine.size)
            for (i in mine.indices) assertEquals(theirs[i], mine[i], 0.001f)
        }
    }

    @Test fun plainLayoutsCarryNoLooks() {
        val plain = layout(control("a", null))
        assertEquals(OverlayFeed.encodeLayout(plain).size, OverlayFeed.encodeLayout(plain.copy(dp = 0f, accent = 0)).size)
        val dressed = OverlayFeed.encodeLayout(layout(control("a", OverlaySkin(TouchShape.SQUARE, 0, look(LookTheme.HUD)))))
        // The part older PCs read is the same.
        assertEquals(OverlayFeed.encodeLayout(plain).hex(), dressed.hex().take(OverlayFeed.encodeLayout(plain).size * 2))
    }

    /** A pad in one style sends its look once: 20 controls cost under a piece. */
    @Test fun sharedLooksAreSentOnce() {
        val skin = OverlaySkin(TouchShape.SQUARE, 0, look(LookTheme.HUD))
        val dressed = layout(*Array(20) { control("c$it", skin.copy(shape = TouchShape.entries[it % 11])) })
        val plain = dressed.copy(controls = dressed.controls.map { it.copy(skin = null) })
        val more = OverlayFeed.encodeLayout(dressed).size - OverlayFeed.encodeLayout(plain).size
        assertEquals(9 + 1 + 21 + 2 * 20, more)
        assertTrue(more < OverlayFeed.PIECE_DATA)
    }
}

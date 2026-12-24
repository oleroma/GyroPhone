package com.oleroma.gyrophone.core

import com.oleroma.gyrophone.core.model.GyroDisplay
import com.oleroma.gyrophone.core.model.GyroDisplayColor
import com.oleroma.gyrophone.core.model.GyroDisplayKind
import org.junit.Test
import org.junit.Assert.assertEquals

class GyroDisplayAccentTest {
    private val accent = 0xFFFFB03AL

    @Test
    fun `match app colour recolours only plain lines left unset and keeps how see-through they are`() {
        val d = GyroDisplay(GyroDisplayKind.BALL, matchApp = true)
        assertEquals(0x99FFB03AL, d.color(GyroDisplayColor.BALL_LINES, accent))
        assertEquals(GyroDisplayColor.BALL_POLE.default, d.color(GyroDisplayColor.BALL_POLE, accent))
        val own = d.copy(colors = mapOf(GyroDisplayColor.BALL_LINES.key to 0xFF112233L))
        assertEquals(0xFF112233L, own.color(GyroDisplayColor.BALL_LINES, accent))
    }

    @Test
    fun `off, every colour is the display's own`() {
        val d = GyroDisplay(GyroDisplayKind.DISK)
        for (c in GyroDisplayColor.of(d.kind)) assertEquals(d.color(c), d.color(c, accent))
    }
}

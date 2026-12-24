package com.oleroma.gyrophone.core

import com.oleroma.gyrophone.core.model.BuiltinProfiles
import org.junit.Test
import org.junit.Assert.assertTrue

class TopRowTest {
    /** The pad's top row ends 48 dp down; a phone held sideways is at least 400 dp high. */
    @Test
    fun noReadyControlLiesUnderTheTopRow() {
        val row = 48f / 400f
        for (ws in listOf(BuiltinProfiles.controllerWorkspace, BuiltinProfiles.wasdWorkspace, BuiltinProfiles.dialWorkspace())) {
            for (c in ws.touchControls) {
                val top = c.y - c.size * c.aspect.coerceAtMost(1f) / 2f
                assertTrue("${ws.name}: ${c.label} starts at $top", top >= row)
            }
        }
    }
}

package com.oleroma.gyrophone.core

import com.oleroma.gyrophone.core.engine.Ease
import org.junit.Assert.assertEquals
import org.junit.Test

class EaseTest {
    @Test fun risesOverUpAndFallsOverDown() {
        assertEquals(0.25f, Ease.toward(0f, 1f, dt = 30f, upMs = 120f, downMs = 600f), 1e-6f)
        assertEquals(0.95f, Ease.toward(1f, 0f, dt = 30f, upMs = 120f, downMs = 600f), 1e-6f)
    }

    @Test fun neverOvershoots() {
        assertEquals(1f, Ease.toward(0.9f, 1f, dt = 100f, upMs = 120f, downMs = 120f))
        assertEquals(0f, Ease.toward(0.1f, 0f, dt = 100f, upMs = 120f, downMs = 120f))
    }

    @Test fun withoutTimeItIsThereAtOnce() {
        assertEquals(1f, Ease.toward(0f, 1f, dt = 0f, upMs = 120f, downMs = 120f))
        assertEquals(0f, Ease.toward(1f, 0f, dt = 16f, upMs = 120f, downMs = 0f))
    }
}

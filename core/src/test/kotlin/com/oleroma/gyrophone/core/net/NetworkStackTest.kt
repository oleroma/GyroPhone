package com.oleroma.gyrophone.core.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkStackTest {
    private val nets = NetworkStack<String, Int>(0)

    @Test fun losingASecondNetworkGoesBackToTheFirst() {
        assertTrue(nets.available("home"))
        nets.update("home", 1)
        assertTrue(nets.available("other"))
        assertEquals(0, nets.state)
        nets.update("home", 2) // still followed while the other one is in use
        assertEquals(0, nets.state)
        assertTrue(nets.lost("other"))
        assertEquals("home", nets.current)
        assertEquals(2, nets.state)
    }

    @Test fun losingANetworkNotInUseChangesNothing() {
        nets.available("home")
        nets.available("other")
        assertFalse(nets.lost("home"))
        assertEquals("other", nets.current)
        assertTrue(nets.lost("other"))
        assertNull(nets.current)
        assertEquals(0, nets.state)
    }

    @Test fun aLostNetworksLateNewsIsIgnored() {
        nets.available("home")
        nets.lost("home")
        nets.update("home", 5)
        assertNull(nets.current)
        assertTrue(nets.available("home"))
        assertEquals(0, nets.state)
        assertFalse(nets.available("home"))
    }
}

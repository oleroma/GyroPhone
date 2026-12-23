package com.oleroma.gyrophone.core.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress

class LinkRoutesTest {
    private val lan = InetSocketAddress("192.168.1.20", Wire.PORT)
    private val hotspot = InetSocketAddress("192.168.43.255", Wire.PORT)

    @Test fun aPcThatExitedOnTheCableIsLookedForOnWifi() {
        assertTrue(LinkRoutes.looksOnWifi(SessionStatus.HOST_EXITED))
        assertTrue(LinkRoutes.looksOnWifi(SessionStatus.FORGOTTEN))
        assertTrue(LinkRoutes.looksOnWifi(null))
        // In play nothing else is read or sent.
        assertFalse(LinkRoutes.looksOnWifi(SessionStatus.LIVE))
        assertFalse(LinkRoutes.looksOnWifi(SessionStatus.HOST_SILENT))
    }

    @Test fun onlyTheSessionsOwnExitedPcTakesItBackToWifi() {
        assertTrue(LinkRoutes.returnsToWifi(SessionStatus.HOST_EXITED, samePc = true))
        assertFalse(LinkRoutes.returnsToWifi(SessionStatus.HOST_EXITED, samePc = false))
        // A session just starting on the cable stays there, though the PC answers on Wi-Fi too.
        assertFalse(LinkRoutes.returnsToWifi(SessionStatus.CONNECTING, samePc = true))
        assertFalse(LinkRoutes.returnsToWifi(SessionStatus.LIVE, samePc = true))
    }

    @Test fun aQrCodesPacketsReachAPcOnTheHotspot() {
        val targets = LinkRoutes.qrTargets(listOf(lan), hotspot)
        assertEquals(listOf(lan, hotspot), targets)
        assertEquals(listOf(LinkVia.WIFI, LinkVia.SIDE), targets.map { LinkRoutes.qrVia(it, hotspot) })
        assertEquals(listOf(lan), LinkRoutes.qrTargets(listOf(lan), null))
        assertEquals(LinkVia.WIFI, LinkRoutes.qrVia(lan, null))
    }
}

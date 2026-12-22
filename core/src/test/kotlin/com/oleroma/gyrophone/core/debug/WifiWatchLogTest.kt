package com.oleroma.gyrophone.core.debug

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull

class WifiWatchLogTest {
    private val ch108 = WifiReading(rssiDbm = -37, txMbps = 866, rxMbps = 780, freqMhz = 5540)
    private val ch36 = WifiReading(rssiDbm = -40, txMbps = 1200, rxMbps = null, freqMhz = 5180)

    @Test
    fun readingText() {
        assertEquals("5 GHz ch 108 -37 dBm · send 866 / receive 780 Mbps", ch108.text())
        assertEquals("5 GHz ch 36 -40 dBm · send 1200 / receive ? Mbps", ch36.text())
        assertEquals("2.4 GHz ch 1", WifiReading(null, null, null, 2412).text())
        assertEquals("6 GHz ch 5", WifiReading.placeText(5975))
        assertEquals("5000 MHz", WifiReading.placeText(5000))
    }

    @Test
    fun firstReadingIsQuietThenChangesAreNoted() {
        val lines = mutableListOf<String>()
        val log = WifiWatchLog { lines += it }
        assertEquals(ch108.text(), log.reading(ch108))
        log.reading(ch108.copy(rssiDbm = -45, txMbps = 173))
        assertEquals(emptyList<String>(), lines)
        log.reading(ch36)
        assertEquals(listOf("wifi channel changed: 5 GHz ch 108 → 5 GHz ch 36 (roam, or the router moved)"), lines)
    }

    @Test
    fun leavingAndRejoining() {
        val lines = mutableListOf<String>()
        val log = WifiWatchLog { lines += it }
        assertNull(log.reading(null))
        log.reading(ch108)
        assertNull(log.reading(null))
        log.reading(ch36)
        assertEquals(listOf("wifi: joined " + ch108.text(), "wifi: left the network", "wifi: joined " + ch36.text()), lines)
    }

    @Test
    fun scansNoteTheGapSinceTheLast() {
        val lines = mutableListOf<String>()
        val log = WifiWatchLog { lines += it }
        log.scanDone(1_000_000_000L)
        log.reading(ch108)
        log.scanDone(13_250_000_000L)
        assertEquals(listOf("wifi scan finished", "wifi scan finished · 12.3 s since the last · on 5 GHz ch 108"), lines)
        assertEquals(2, log.scanCount)
    }
}

package com.oleroma.gyrophone.core.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HostActionTest {
    private val known = AnnounceFlags.PAIRED_WITH_YOU
    private val open = AnnounceFlags.PAIRING_OPEN

    @Test fun aPcThatForgotThePhoneIsOfferedForPairingAgain() {
        assertEquals(HostAction.PAIR, HostAction.of(open, paired = true, KeyStatus.NONE))
        assertEquals(HostAction.OPEN_PAIRING, HostAction.of(0, paired = true, KeyStatus.NONE))
        assertEquals(HostAction.CONNECT_BY_KEY, HostAction.of(0, paired = true, KeyStatus.READY))
        assertTrue(HostAction.forgotPhone(open, paired = true))
        assertFalse(HostAction.forgotPhone(known, paired = true))
        assertFalse(HostAction.forgotPhone(open, paired = false))
    }

    @Test fun aWorkingPairingConnects() {
        assertEquals(HostAction.CONNECT, HostAction.of(known or open, paired = true, KeyStatus.READY))
        assertEquals(HostAction.CONNECT_BY_KEY, HostAction.of(open, paired = false, KeyStatus.READY))
        assertEquals(HostAction.PAIR, HostAction.of(open, paired = false, KeyStatus.PC_LACKS_PHONE))
        assertEquals(HostAction.OPEN_PAIRING, HostAction.of(0, paired = false, KeyStatus.NONE))
    }
}

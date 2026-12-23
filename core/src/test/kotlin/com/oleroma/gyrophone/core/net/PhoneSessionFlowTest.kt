package com.oleroma.gyrophone.core.net

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress

class PhoneSessionFlowTest {
    private val phoneId = ByteArray(16) { it.toByte() }
    private val hostId = ByteArray(16) { (0x10 + it).toByte() }
    private val pairKey = ByteArray(32) { 0x5A }
    private val pcAddr = InetSocketAddress("192.168.1.20", Wire.PORT)
    private val bcast = listOf(InetSocketAddress("255.255.255.255", Wire.PORT), InetSocketAddress("192.168.1.255", Wire.PORT))
    private val buf = ByteArray(Wire.MAX_DATAGRAM)

    private fun flow(addr: InetSocketAddress? = pcAddr) =
        PhoneSessionFlow(phoneId, PairedHost(hostId, "PC", pairKey, addr), { bcast }, random = CountingRandom())

    private fun sends(out: List<PhoneSessionFlow.Out>) = out.filterIsInstance<PhoneSessionFlow.Out.Send>()
    private fun hellos(out: List<PhoneSessionFlow.Out>): List<Hello> = sends(out).mapNotNull {
        val p = WireCodec.decodePlain(it.bytes, it.bytes.size)
        if (p is Hello) {
            assertTrue(Crypto.verifyTrailingMac(pairKey, it.bytes, it.bytes.size))
            p
        } else null
    }
    private fun discovers(out: List<PhoneSessionFlow.Out>) =
        sends(out).filter { WireCodec.decodePlain(it.bytes, it.bytes.size) is Discover }

    private fun welcome(nP: ByteArray, sid: Int, key: ByteArray = pairKey): ByteArray {
        val n = WireCodec.encodeWelcome(
            Welcome(sid, hostId, nP, ByteArray(16) { 0x33 }, OutputMode.XBOX360, HostFlags.VIGEM_OK, 20), key, buf,
        )
        return buf.copyOf(n)
    }

    private fun PhoneSessionFlow.deliver(bytes: ByteArray, now: Long, from: InetSocketAddress = pcAddr) =
        onDatagram(bytes, bytes.size, from, now)

    private fun hostSealed(p: WirePacket, s: LiveSession, seq: Int): ByteArray {
        val keys = SessionKeys.derive(pairKey, lastNp!!, ByteArray(16) { 0x33 }, s.sessionId)
        val plain = ByteArray(Wire.MAX_DATAGRAM)
        val n = WireCodec.encodeSealedPlain(p, plain)
        val header = ByteArray(12).also { WireCodec.writeHeader(it, WireCodec.sealedTypeOf(p), s.sessionId, seq) }
        val out = ByteArray(Wire.MAX_DATAGRAM)
        return out.copyOf(SessionCipher(keys.kHP, Wire.DIR_H2P).seal(header, plain, n, out))
    }

    private var lastNp: ByteArray? = null

    private fun goLive(f: PhoneSessionFlow, sid: Int = 0x11223344, now: Long = 0): LiveSession {
        val h = hellos(f.connect(now)).single()
        lastNp = h.nP
        val out = f.deliver(welcome(h.nP, sid), now + 5)
        val live = out.filterIsInstance<PhoneSessionFlow.Out.Live>().single().session!!
        assertEquals(SessionStatus.LIVE, f.status)
        return live
    }

    @Test fun helloRetryAndDiscoveryCadence() {
        val f = flow()
        val helloTimes = ArrayList<Long>()
        val discoverTimes = ArrayList<Long>()
        val nonces = HashSet<String>()
        var t = 0L
        var out = f.connect(0)
        while (true) {
            hellos(out).forEach { helloTimes.add(t); nonces.add(it.nP.hex()) }
            if (discovers(out).isNotEmpty()) { assertEquals(2, discovers(out).size); discoverTimes.add(t) }
            t += 10
            if (t > 3000) break
            out = f.onTick(t)
        }
        assertEquals(listOf(0L, 100, 200, 400, 800, 1800, 2800), helloTimes)
        assertEquals(listOf(500L, 1500, 2500), discoverTimes)
        assertEquals(1, nonces.size) // one nP per connect attempt
        assertEquals(SessionStatus.DISCOVERING, f.status)
    }

    @Test fun unknownAddressDiscoversFirstThenHellosTheAnnouncer() {
        val f = flow(addr = null)
        val out = f.connect(0)
        assertTrue(hellos(out).isEmpty())
        assertEquals(2, discovers(out).size)
        val announcer = InetSocketAddress("10.0.0.7", Wire.PORT)
        val n = WireCodec.encodeAnnounce(Announce(1, hostId, AnnounceFlags.PAIRED_WITH_YOU, "PC"), buf)
        val reply = f.deliver(buf.copyOf(n), 30, announcer)
        // An ANNOUNCE is unauthenticated: a HELLO target, not yet an address to remember.
        assertTrue(reply.none { it is PhoneSessionFlow.Out.HostAddress })
        assertEquals(announcer, sends(reply).single().addr)
        assertEquals(1, hellos(reply).size)
        // ANNOUNCEs of other PCs are surfaced but do not redirect HELLO.
        val m = WireCodec.encodeAnnounce(Announce(1, ByteArray(16), 0, "Other"), buf)
        val other = f.deliver(buf.copyOf(m), 40, InetSocketAddress("10.0.0.9", Wire.PORT))
        assertTrue(sends(other).isEmpty())
        assertEquals(announcer, f.hostAddr)
        // The WELCOME from there confirms it.
        val welcomed = f.deliver(welcome(hellos(reply).single().nP, 9), 50, announcer)
        assertEquals(PhoneSessionFlow.Out.HostAddress(announcer), welcomed.filterIsInstance<PhoneSessionFlow.Out.HostAddress>().single())
    }

    @Test fun aSpoofedAnnounceIsNeverRemembered() {
        val f = flow()
        val live = goLive(f)
        val fake = InetSocketAddress("192.168.1.66", Wire.PORT)
        val n = WireCodec.encodeAnnounce(Announce(1, hostId, AnnounceFlags.PAIRED_WITH_YOU, "PC"), buf)
        assertTrue(f.deliver(buf.copyOf(n), 10, fake).none { it is PhoneSessionFlow.Out.HostAddress })
        // With no attempt running it is not even a HELLO target: the address stays the PC's.
        assertEquals(pcAddr, f.hostAddr)
        val out = f.deliver(hostSealed(Pong(1, 2, 3), live, 1), 20)
        assertTrue(out.none { it is PhoneSessionFlow.Out.HostAddress })
        assertEquals(pcAddr, f.hostAddr)
    }

    @Test fun welcomeGoesLiveWithDerivedKeys() {
        val f = flow()
        val live = goLive(f)
        assertEquals(0x11223344, live.sessionId)
        val expected = SessionKeys.derive(pairKey, lastNp!!, ByteArray(16) { 0x33 }, 0x11223344)
        assertArrayEquals(expected.kPH, live.kPH)
        assertEquals(OutputMode.XBOX360, live.outputMode)
        assertTrue(hellos(f.onTick(1000)).isEmpty()) // retries stopped
    }

    @Test fun welcomeWithMismatchedEchoOrBadMacIsIgnored() {
        val f = flow()
        val h = hellos(f.connect(0)).single()
        val wrongEcho = h.nP.copyOf().also { it[0] = (it[0] + 1).toByte() }
        assertTrue(f.deliver(welcome(wrongEcho, 5), 10).isEmpty())
        assertTrue(f.deliver(welcome(h.nP, 5, key = ByteArray(32)), 10).isEmpty())
        val tampered = welcome(h.nP, 5).also { it[61] = 0 }
        assertTrue(f.deliver(tampered, 10).isEmpty())
        assertNull(f.live)
        assertNotNull(f.deliver(welcome(h.nP, 5), 10).filterIsInstance<PhoneSessionFlow.Out.Live>().singleOrNull())
    }

    @Test fun errorIsAdvisory() {
        val f = flow()
        val live = goLive(f)
        val n = WireCodec.encodeError(ErrorPacket(ErrorCode.NOT_PAIRED), buf)
        val out = f.deliver(buf.copyOf(n), 100)
        assertTrue(out.none { it is PhoneSessionFlow.Out.Live })
        assertSame(live, f.live)
        assertEquals(SessionStatus.LIVE, f.status)

        // SESSION_UNKNOWN from the PC after a quiet moment: a new HELLO with a fresh nP while the old session keeps sending.
        val m = WireCodec.encodeError(ErrorPacket(ErrorCode.SESSION_UNKNOWN), buf)
        val retry = hellos(f.deliver(buf.copyOf(m), 600)).single()
        assertFalse(retry.nP.contentEquals(lastNp!!))
        assertSame(live, f.live)
    }

    @Test fun sessionUnknownCountsOnlyFromTheQuietPcAndRarely() {
        val f = flow()
        val live = goLive(f)
        val m = WireCodec.encodeError(ErrorPacket(ErrorCode.SESSION_UNKNOWN), buf)
        val err = buf.copyOf(m)
        // Another address: ignored.
        assertTrue(hellos(f.deliver(err, 600, InetSocketAddress("192.168.1.66", Wire.PORT))).isEmpty())
        // The PC was heard just now: ignored.
        f.deliver(hostSealed(Pong(1, 2, 3), live, 1), 700)
        assertTrue(hellos(f.deliver(err, 900)).isEmpty())
        // Quiet a moment: a new HELLO, whose WELCOME replaces the session.
        val h = hellos(f.deliver(err, 1200)).single()
        lastNp = h.nP
        val next = f.deliver(welcome(h.nP, 0x55667788), 1210).filterIsInstance<PhoneSessionFlow.Out.Live>().single().session!!
        // Again soon after, even from the PC after a quiet moment: ignored until HOST_SILENT_MS passed.
        assertTrue(hellos(f.deliver(err, 2000)).isEmpty())
        assertTrue(hellos(f.deliver(err, 1200L + Wire.HOST_SILENT_MS)).size == 1)
        assertSame(next, f.live)
    }

    @Test fun notPairedFromAnotherAddressIsIgnoredWhileConnecting() {
        val f = flow()
        f.connect(0)
        val n = WireCodec.encodeError(ErrorPacket(ErrorCode.NOT_PAIRED), buf)
        f.deliver(buf.copyOf(n), 10, InetSocketAddress("192.168.1.66", Wire.PORT))
        assertEquals(SessionStatus.CONNECTING, f.status)
    }

    @Test fun notPairedIsReportedWhileConnecting() {
        val f = flow()
        f.connect(0)
        val n = WireCodec.encodeError(ErrorPacket(ErrorCode.NOT_PAIRED), buf)
        f.deliver(buf.copyOf(n), 10)
        assertEquals(SessionStatus.NOT_PAIRED, f.status)
        assertTrue(f.isRunning) // the key is kept and retries go on
    }

    @Test fun notPairedStaysThroughDiscoveryTicks() {
        val f = flow()
        f.connect(0)
        val n = WireCodec.encodeError(ErrorPacket(ErrorCode.NOT_PAIRED), buf)
        f.deliver(buf.copyOf(n), 10)
        var t = 10L
        while (t < 2600) { t += 10; f.onTick(t) }
        assertEquals(SessionStatus.NOT_PAIRED, f.status)
    }

    @Test fun rekeyRunsANewHelloAndSwapsSessions() {
        val f = flow()
        val old = goLive(f)
        old.rekeyRequested = true
        val h = hellos(f.onTick(50)).single()
        assertFalse(h.nP.contentEquals(lastNp!!))
        assertSame(old, f.live)
        lastNp = h.nP
        val next = f.deliver(welcome(h.nP, 0x55667788), 60).filterIsInstance<PhoneSessionFlow.Out.Live>().single().session!!
        assertNotEquals(old.sessionId, next.sessionId)
        assertFalse(next.rekeyRequested)
    }

    @Test fun reconnectAfterNetworkChangeRunsAFreshHelloAndKeepsTheLiveSession() {
        val f = flow()
        val old = goLive(f)
        val h = hellos(f.reconnect(100)).single()
        assertFalse(h.nP.contentEquals(lastNp!!))
        assertSame(old, f.live)
        assertEquals(SessionStatus.LIVE, f.status)
        lastNp = h.nP
        val next = f.deliver(welcome(h.nP, 0x55667788), 110).filterIsInstance<PhoneSessionFlow.Out.Live>().single().session!!
        assertEquals(0x55667788, next.sessionId)
        assertTrue(flow().reconnect(0).isEmpty()) // not running: nothing to do
    }

    @Test fun movingToUsbHellosThereWithoutRememberingTheAddress() {
        val f = flow()
        val old = goLive(f)
        val usb = InetSocketAddress("192.168.42.129", Wire.PORT)
        val out = f.moveTo(usb, 100)
        val send = sends(out).single()
        assertEquals(usb, send.addr)
        assertTrue(out.none { it is PhoneSessionFlow.Out.HostAddress })
        assertSame(old, f.live)
        lastNp = hellos(out).single().nP
        val next = f.deliver(welcome(lastNp!!, 0x0A0B0C0D), 105, from = usb)
        assertTrue(next.none { it is PhoneSessionFlow.Out.HostAddress })
        assertEquals(usb, next.filterIsInstance<PhoneSessionFlow.Out.Live>().single().session!!.hostAddr)
    }

    @Test fun theOldLinksPacketsDuringAMoveKeepItOnTheNewLink() {
        val f = flow()
        val old = goLive(f)
        val oldNp = lastNp
        val usb = InetSocketAddress("192.168.42.129", Wire.PORT)
        // The PC went quiet on Wi-Fi first: the silence ends with a packet that still comes that way.
        f.onTick(3010)
        assertEquals(SessionStatus.HOST_SILENT, f.status)
        val moveNp = hellos(f.moveTo(usb, 3100)).single().nP
        lastNp = oldNp
        val got = f.deliver(hostSealed(Pong(1, 2, 3), old, 1), 3150)
        assertTrue(got.none { it is PhoneSessionFlow.Out.HostAddress })
        assertEquals(SessionStatus.LIVE, f.status)
        assertEquals(usb, f.hostAddr)
        // The attempt to the new link goes on: its HELLOs still go there, and its WELCOME is taken.
        val retry = hellos(f.onTick(3200)).single()
        assertTrue(retry.nP.contentEquals(moveNp))
        lastNp = moveNp
        val next = f.deliver(welcome(moveNp, 0x0A0B0C0D), 3350, from = usb)
        assertEquals(usb, next.filterIsInstance<PhoneSessionFlow.Out.Live>().single().session!!.hostAddr)
    }

    // The PC's Windows hotspot: the phone joins it while its session runs to the PC's router address, which
    // still answers through the hotspot's internet sharing. The session must move to the PC's hotspot address.
    private val hotspotPc = InetSocketAddress("192.168.137.1", Wire.PORT)
    private var onHotspot = false
    private fun hotspotFlow() = PhoneSessionFlow(
        phoneId, PairedHost(hostId, "PC", pairKey, pcAddr), { bcast }, random = CountingRandom(),
        onLink = { !onHotspot || it.address.hostAddress!!.startsWith("192.168.137.") },
    )
    private fun announce(): ByteArray =
        buf.copyOf(WireCodec.encodeAnnounce(Announce(1, hostId, AnnounceFlags.PAIRED_WITH_YOU, "PC"), buf))

    @Test fun onThePcsHotspotALiveSessionLeavesTheDetour() {
        val f = hotspotFlow()
        val old = goLive(f)
        onHotspot = true
        assertEquals(bcast.size, discovers(f.preferDirect()).size)
        val out = f.deliver(announce(), 100, hotspotPc)
        val h = hellos(out).single()
        assertEquals(hotspotPc, sends(out).single().addr)
        assertSame(old, f.live) // input keeps flowing the old way meanwhile
        lastNp = h.nP
        val next = f.deliver(welcome(h.nP, 0x0A0B0C0D), 110, from = hotspotPc)
        assertEquals(hotspotPc, next.filterIsInstance<PhoneSessionFlow.Out.Live>().single().session!!.hostAddr)
        assertEquals(PhoneSessionFlow.Out.HostAddress(hotspotPc), next.filterIsInstance<PhoneSessionFlow.Out.HostAddress>().single())
        // Direct now: nothing more to look for, and the detour address no longer takes the session back.
        assertTrue(f.preferDirect().isEmpty())
        assertTrue(sends(f.deliver(announce(), 120, pcAddr)).isEmpty())
        assertEquals(hotspotPc, f.hostAddr)
    }

    @Test fun joiningThePcsHotspotDiscoversAtOnceAndTheDetoursWelcomeCantWin() {
        val f = hotspotFlow()
        goLive(f)
        onHotspot = true
        val out = f.reconnect(100)
        val first = hellos(out).single()
        assertEquals(bcast.size, discovers(out).size)
        val moved = hellos(f.deliver(announce(), 103, hotspotPc)).single()
        assertFalse(moved.nP.contentEquals(first.nP))
        // The PC's answer to the first HELLO comes back through the detour: too late.
        assertTrue(f.deliver(welcome(first.nP, 0x01020304), 105).none { it is PhoneSessionFlow.Out.Live })
        lastNp = moved.nP
        val next = f.deliver(welcome(moved.nP, 0x0A0B0C0D), 108, from = hotspotPc)
        assertEquals(hotspotPc, next.filterIsInstance<PhoneSessionFlow.Out.Live>().single().session!!.hostAddr)
    }

    @Test fun repeatedAnnouncesDuringTheMoveDontRestartIt() {
        val f = hotspotFlow()
        goLive(f)
        onHotspot = true
        val h = hellos(f.deliver(announce(), 100, hotspotPc)).single()
        val again = f.deliver(announce(), 101, hotspotPc)
        assertTrue(hellos(again).none { !it.nP.contentEquals(h.nP) })
    }

    @Test fun movingBackToAnOldAddressFindsThePcsNewOne() {
        val f = flow(addr = null)
        val newAddr = InetSocketAddress("192.168.1.77", Wire.PORT)
        f.connect(0)
        // Back on Wi-Fi with no session left: the PC's remembered address there is no longer its own.
        f.moveTo(pcAddr, 100)
        // Another scan's answer may have come the old way: it doesn't count.
        assertTrue(hellos(f.deliver(announce(), 200, newAddr)).isEmpty())
        assertEquals(pcAddr, f.hostAddr)
        var reqId: Int? = null
        var t = 100L
        while (reqId == null && t < 2000) {
            t += 10
            reqId = sends(f.onTick(t)).firstNotNullOfOrNull { (WireCodec.decodePlain(it.bytes, it.bytes.size) as? Discover)?.reqId }
        }
        val answer = buf.copyOf(WireCodec.encodeAnnounce(Announce(reqId!!, hostId, AnnounceFlags.PAIRED_WITH_YOU, "PC"), buf))
        val out = f.deliver(answer, t + 5, newAddr)
        assertEquals(newAddr, sends(out).single().addr)
        lastNp = hellos(out).single().nP
        val next = f.deliver(welcome(lastNp!!, 0x0A0B0C0D), t + 10, from = newAddr)
        assertEquals(SessionStatus.LIVE, f.status)
        assertEquals(PhoneSessionFlow.Out.HostAddress(newAddr), next.filterIsInstance<PhoneSessionFlow.Out.HostAddress>().single())
    }

    @Test fun movingBackWithNoAddressDiscoversAtOnce() {
        val f = flow()
        goLive(f)
        val out = f.moveTo(null, 100)
        assertTrue(hellos(out).isEmpty())
        assertEquals(bcast.size, discovers(out).size)
    }

    @Test fun hostSilentStartsANewHelloAndStatusRecovers() {
        val f = flow()
        val live = goLive(f)
        val status = hostSealed(HostStatus(1, 1000, 0, -1, -1, 0, 1, 1), live, 1)
        val got = f.deliver(status, 2000).filterIsInstance<PhoneSessionFlow.Out.Received>().single()
        assertTrue(got.packet is HostStatus)
        assertTrue(f.onTick(4999).isEmpty())
        val out = f.onTick(5000)
        assertEquals(SessionStatus.HOST_SILENT, f.status)
        assertEquals(1, hellos(out).size)
        assertSame(live, f.live)
        f.deliver(hostSealed(Pong(1, 2, 3), live, 2), 5100)
        assertEquals(SessionStatus.LIVE, f.status)
        assertTrue(hellos(f.onTick(5200)).isEmpty())
    }

    @Test fun aSilentHostEndsTheSessionAfterTheTimeout() {
        val f = flow()
        goLive(f)
        f.onTick(Wire.HOST_SILENT_MS.toLong() + 5)
        assertEquals(SessionStatus.HOST_SILENT, f.status)
        assertTrue(f.onTick(Wire.SESSION_TIMEOUT_MS.toLong() + 4).none { it is PhoneSessionFlow.Out.Live })
        val out = f.onTick(Wire.SESSION_TIMEOUT_MS.toLong() + 5)
        assertTrue(out.contains(PhoneSessionFlow.Out.Live(null)))
        assertNull(f.live)
        assertFalse(KeyTakeover.isUp(f.status))
        assertTrue(f.isRunning) // HELLOs go on
        var t = Wire.SESSION_TIMEOUT_MS.toLong() + 5
        var hellos = 0
        while (t < Wire.SESSION_TIMEOUT_MS + 3000L) { t += 10; hellos += hellos(f.onTick(t)).size }
        assertTrue(hellos > 0)
    }

    @Test fun aNewerHostsVersionErrorIsShown() {
        val f = flow()
        f.connect(0)
        val n = WireCodec.encodeError(ErrorPacket(ErrorCode.VERSION, 2), buf)
        val err = buf.copyOf(n).also { it[2] = 2 } // the newer host's own version
        assertEquals(WireCodec.BAD_VERSION, WireCodec.classify(err, err.size))
        f.deliver(err, 10)
        assertEquals(SessionStatus.VERSION_MISMATCH, f.status)
    }

    @Test fun sealedReplayAndForeignSessionAreDropped() {
        val f = flow()
        val live = goLive(f)
        val pong = hostSealed(Pong(1, 2, 3), live, 7)
        assertEquals(1, f.deliver(pong, 10).count { it is PhoneSessionFlow.Out.Received })
        assertTrue(f.deliver(pong, 11).none { it is PhoneSessionFlow.Out.Received })
        val other = hostSealed(Pong(1, 2, 3), live, 8).also { it[4] = 0 } // sid changed
        assertTrue(f.deliver(other, 12).isEmpty())
    }

    @Test fun authenticatedPacketsMoveTheEndpoint() {
        val f = flow()
        val live = goLive(f)
        val moved = InetSocketAddress("192.168.1.21", Wire.PORT)
        val out = f.deliver(hostSealed(Rumble(1, 2), live, 1), 10, moved)
        assertEquals(moved, live.hostAddr)
        assertTrue(out.contains(PhoneSessionFlow.Out.HostAddress(moved)))
    }

    @Test fun hostByeReplacedEndsTheSession() {
        val f = flow()
        val live = goLive(f)
        val out = f.deliver(hostSealed(HostBye(HostByeReason.REPLACED), live, 1), 10)
        assertTrue(out.contains(PhoneSessionFlow.Out.Live(null)))
        assertEquals(SessionStatus.REPLACED, f.status)
        assertFalse(f.isRunning)
    }

    @Test fun hostByeExitKeepsReconnecting() {
        val f = flow()
        val live = goLive(f)
        val out = f.deliver(hostSealed(HostBye(HostByeReason.EXIT), live, 1), 10)
        assertEquals(SessionStatus.HOST_EXITED, f.status)
        assertTrue(out.contains(PhoneSessionFlow.Out.Live(null)))
        assertEquals(1, hellos(f.onTick(20)).size)
    }

    @Test fun helloOffsets() {
        assertEquals(listOf(0L, 100, 200, 400, 800, 1800, 2800), (0..6).map { PhoneSessionFlow.helloOffsetMs(it) })
    }
}

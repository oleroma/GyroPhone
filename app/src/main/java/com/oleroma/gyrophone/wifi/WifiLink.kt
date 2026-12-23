package com.oleroma.gyrophone.wifi

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import com.oleroma.gyrophone.core.engine.MappingEngine
import com.oleroma.gyrophone.core.hid.HidUsage
import com.oleroma.gyrophone.core.net.Announce
import com.oleroma.gyrophone.core.net.AnnounceFlags
import com.oleroma.gyrophone.core.net.ByeReason
import com.oleroma.gyrophone.core.net.Caps
import com.oleroma.gyrophone.core.net.ClockSync
import com.oleroma.gyrophone.core.net.Crypto
import com.oleroma.gyrophone.core.net.Discover
import com.oleroma.gyrophone.core.net.EnrollResult
import com.oleroma.gyrophone.core.net.HostAction
import com.oleroma.gyrophone.core.net.HostFlags
import com.oleroma.gyrophone.core.net.HostStatus
import com.oleroma.gyrophone.core.net.LinkPath
import com.oleroma.gyrophone.core.net.LinkRoutes
import com.oleroma.gyrophone.core.net.LinkVia
import com.oleroma.gyrophone.core.net.Rumble
import com.oleroma.gyrophone.core.net.HostStatusFlags
import com.oleroma.gyrophone.core.net.HostStatusFlags2
import com.oleroma.gyrophone.core.net.KeyLabels
import com.oleroma.gyrophone.core.net.KeyPairing
import com.oleroma.gyrophone.core.net.KeyStatus
import com.oleroma.gyrophone.core.net.KeyTakeover
import com.oleroma.gyrophone.core.net.LinkInfo
import com.oleroma.gyrophone.core.net.LinkInfoFlags
import com.oleroma.gyrophone.core.net.LiveSession
import com.oleroma.gyrophone.core.net.MotionFeed
import com.oleroma.gyrophone.core.net.OutputMode
import com.oleroma.gyrophone.core.net.OverlayFeed
import com.oleroma.gyrophone.core.net.PressStamp
import com.oleroma.gyrophone.core.net.TestMode
import com.oleroma.gyrophone.core.net.PcPress
import com.oleroma.gyrophone.core.net.PcPresses
import com.oleroma.gyrophone.core.net.TestModeFlags
import com.oleroma.gyrophone.core.net.PcGyroFeed
import com.oleroma.gyrophone.core.net.PacketType
import com.oleroma.gyrophone.core.net.PairFailure
import com.oleroma.gyrophone.core.net.PairState
import com.oleroma.gyrophone.core.net.PairedHost
import com.oleroma.gyrophone.core.net.PairingMath
import com.oleroma.gyrophone.core.net.PhonePairingFlow
import com.oleroma.gyrophone.core.net.NetAddresses
import com.oleroma.gyrophone.core.net.PhoneSessionFlow
import com.oleroma.gyrophone.core.net.Pong
import com.oleroma.gyrophone.core.net.PubKeyFile
import com.oleroma.gyrophone.core.net.QrEnrollFlow
import com.oleroma.gyrophone.core.net.QrInvite
import com.oleroma.gyrophone.core.net.QrPairing
import com.oleroma.gyrophone.core.net.SessionStatus
import com.oleroma.gyrophone.core.net.Wire
import com.oleroma.gyrophone.core.net.WireCodec
import com.oleroma.gyrophone.core.net.getI32
import com.oleroma.gyrophone.link.LinkState
import com.oleroma.gyrophone.link.LinkStats
import com.oleroma.gyrophone.link.OutputLink
import com.oleroma.gyrophone.link.TransportKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.nio.ByteBuffer
import java.nio.channels.DatagramChannel
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** A PC that answered DISCOVER within the last [Wire.HOST_EXPIRY_MS]. */
data class DiscoveredHost(
    val hostIdHex: String,
    val name: String,
    val address: String,
    val port: Int,
    val flags: Int,
    /** This phone holds a pairing key for it. */
    val paired: Boolean,
    /** Key file pairing with it, from this phone's key DISCOVERs. */
    val keyStatus: KeyStatus = KeyStatus.NONE,
    /** Seen only on the USB cable so far: [address] is the cable's, not the PC's on Wi-Fi. */
    val viaUsb: Boolean = false,
) {
    /** What to offer for it. */
    val action: HostAction get() = HostAction.of(flags, paired, keyStatus)
    /** This phone holds a pairing for it, but the PC has none any more. */
    val forgotPhone: Boolean get() = HostAction.forgotPhone(flags, paired)
    val vigemOk: Boolean get() = flags and AnnounceFlags.VIGEM_OK != 0
    val busy: Boolean get() = flags and AnnounceFlags.BUSY != 0
}

/** QR code pairing with [hostName]: what to show, and whether it is over (and worked). */
data class QrPairView(val hostName: String, val message: String, val finished: Boolean = false, val ok: Boolean = false)

/** What the pairing dialog shows: the PC's name and where the attempt is. */
data class PairingView(val hostName: String, val state: PairState)

/**
 * Wi-Fi transport to the GyroPhone companion on a Windows PC (UDP, wire protocol v1).
 *
 * One unconnected socket carries everything. The `gp-wifi-rx` thread owns all protocol state:
 * it receives with a 50 ms timeout, drives [PhonePairingFlow] and [PhoneSessionFlow], runs
 * discovery and executes UI commands from a queue, so no flow is touched from two threads. A
 * queued command wakes it out of its receive wait at once ([wakeRx]). [WifiPump] sends input on
 * the live session. [stop] returns at once; the threads wind down on `gp-wifi-stop`.
 */
class WifiLink(context: Context, private val engine: MappingEngine) : OutputLink {
    override val kind = TransportKind.WIFI

    private val appContext = context.applicationContext
    val store = WifiPairingStore(appContext)
    /** Key file pairing: this phone's key and the PC keys it trusts. */
    val keys = PhoneKeys(appContext, ::phoneName)
    private val locks = WifiLocks(appContext)
    private val binder = WifiNetworkBinder(appContext, { post { onNetworkChanged() } }, { post { preferDirect() } })
    private val pump = WifiPump(engine)

    /** The PC's phone overlay: its data is gathered and sent while the PC's HOST_STATUS asks for it. */
    val overlay = OverlayFeed()

    /** "Use PC controller for gyro ratchet": the gyro's samples and the controller's gyro buttons for a PC that runs the gyro. */
    val pcGyro = PcGyroFeed()

    /** The raw motion for the PC's DualShock 4 or DualSense (its gyro and accelerometer), sent while its pad is one. */
    val motion = MotionFeed()

    /** Press and release input times for "Measure buttons" (PRESS_TIME); the input code notes each edge. */
    val pressStamp: PressStamp get() = pump.pressStamp

    /**
     * "Press a key" listens: the PC is told (CAPTURE every second, and off when it ends), reads its
     * keyboard, mouse and controllers meanwhile, and sends what is held ([onPcPresses]).
     */
    var pressCapture: Boolean
        get() = pump.capturing
        set(v) {
            if (pump.capturing == v) return
            pump.capturing = v
            pump.wake.run()
        }

    /** No input can be sent now (the pad left with "Only while the pad is open"): keepalives slow down ([WifiPump.idle]). */
    var inputIdle: Boolean
        get() = pump.idle
        set(v) {
            pump.idle = v
        }

    /** What is held on the PC while [pressCapture] (CAPTURED); empty when the session ends. Called on the link's thread. */
    @Volatile var onPcPresses: ((List<PcPress>) -> Unit)? = null

    private val _linkTest = MutableStateFlow(false)
    /** The PC runs a Link test (TEST_MODE): the pump sends fake input, the pad shows a note. */
    val linkTest: StateFlow<Boolean> = _linkTest

    private val _keysOverlay = MutableStateFlow(false)
    /** The PC has a Keys overlay open (TEST_MODE OVERLAY_KEYS): the attached pad's keys are read for it ([com.oleroma.gyrophone.runtime.PadKeysWatch]). */
    val keysOverlay: StateFlow<Boolean> = _keysOverlay

    /** The PC's TEST_MODE flags; 0 without a session. */
    @Volatile private var testMode = 0
        set(v) {
            field = v
            pump.pressTimes = v and TestModeFlags.PRESS_TIMES != 0
            pump.linkTest = v and TestModeFlags.LINK_TEST != 0
            pump.phoneStats = v and TestModeFlags.PHONE_STATS != 0
            _linkTest.value = v and TestModeFlags.LINK_TEST != 0
            overlay.keysWanted = v and TestModeFlags.OVERLAY_KEYS != 0
            _keysOverlay.value = v and TestModeFlags.OVERLAY_KEYS != 0
            // A Save on the PC: its counter changed since the last TEST_MODE that had one.
            val save = if (v and TestModeFlags.PHONE_STATS != 0) (v and TestModeFlags.DIAG_SAVE_MASK) shr TestModeFlags.DIAG_SAVE_SHIFT else -1
            if (save >= 0 && pcSaves >= 0 && save != pcSaves) onPcSave?.invoke()
            pcSaves = save
        }

    /** The PC's Diagnostics save counter last seen (-1: none yet, or the PC's Diagnostics off). */
    @Volatile private var pcSaves = -1

    /** Diagnostics: the PC switched its Diagnostics (true on or false off); on the receive thread. */
    @Volatile var onPcDiagnostics: ((Boolean) -> Unit)? = null

    /** Diagnostics: Save was pressed on the PC; on the receive thread. */
    @Volatile var onPcSave: (() -> Unit)? = null
    private val accessory = AccessoryBridge(appContext).also { pump.direct = it }

    private val _state = MutableStateFlow<LinkState>(LinkState.Off)
    override val state: StateFlow<LinkState> = _state

    private val _found = MutableStateFlow<List<DiscoveredHost>>(emptyList())
    /** PCs on this network, refreshed by DISCOVER every second while not connected. */
    val found: StateFlow<List<DiscoveredHost>> = _found

    private val _nothingFound = MutableStateFlow(false)
    /** True after 3 s of discovery without a single ANNOUNCE. */
    val nothingFound: StateFlow<Boolean> = _nothingFound

    private val _pairing = MutableStateFlow<PairingView?>(null)
    /** The pairing attempt for the dialog; null when there is none. Cleared by [dismissPair]. */
    val pairing: StateFlow<PairingView?> = _pairing

    private val _notice = MutableStateFlow<String?>(null)
    /** A one-off problem with the last UI action (bad address, unreadable key), or null. */
    val notice: StateFlow<String?> = _notice

    private val _currentHostId = MutableStateFlow<String?>(null)
    /** The paired PC the session runs for (connecting or connected), or null. */
    val currentHostId: StateFlow<String?> = _currentHostId

    /** Paired PCs, most recently used first. */
    val paired: StateFlow<List<StoredHost>> get() = store.hosts

    private val prefs = appContext.getSharedPreferences("gyrophone_wifi", Context.MODE_PRIVATE)
    private val _autoConnect = MutableStateFlow(prefs.getBoolean(KEY_AUTO_CONNECT, true))
    /** Connect by key without a tap while GyroPhone is on screen (never from the background). */
    val autoConnect: StateFlow<Boolean> = _autoConnect

    /** The last PC's KEY_LABELS, kept so key names follow its layout while no PC is connected. */
    private var keyLabels: KeyLabels? = prefs.getString(KEY_PC_KEY_LABELS, null)?.let { stored ->
        val v = stored.split(',').mapNotNull { it.toIntOrNull() }
        if (v.size != 1 + KeyLabels.USAGES.size) null else KeyLabels(v[0], v.drop(1).toIntArray())
    }.also { if (it != null) HidUsage.pcLabels = it.labels() }

    private fun onKeyLabels(p: KeyLabels) {
        if (p == keyLabels) return
        keyLabels = p
        HidUsage.pcLabels = p.labels()
        prefs.edit().putString(KEY_PC_KEY_LABELS, (listOf(p.layout) + p.chars.toList()).joinToString(",")).apply()
    }

    fun setAutoConnect(on: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_CONNECT, on).apply()
        _autoConnect.value = on
    }

    private val _qrPairing = MutableStateFlow<QrPairView?>(null)
    /** The last QR code pairing, or null. Cleared by [dismissQr]. */
    val qrPairing: StateFlow<QrPairView?> = _qrPairing

    private val _pairedByKey = MutableStateFlow(false)
    /** The current session uses key file pairing. */
    val pairedByKey: StateFlow<Boolean> = _pairedByKey

    /** Max STATE rate (250, 500 or 1000 Hz). */
    var rateHz: Int = Wire.DEFAULT_RATE_HZ
        set(value) {
            field = value
            pump.rateHz = value
            post { session?.maxRateHz = value }
        }

    @Volatile private var running = false
    /** The socket in use: [wifiSocket], or [usbSocket] while the PC is reached over USB. */
    @Volatile private var socket: DatagramSocket? = null
    private var wifiSocket: DatagramSocket? = null

    // USB (rx thread): the direct cable or the tether found, a non-blocking probe that looks for the
    // PC on it, the PC's address there, and the socket once the session uses it.
    private var usb: UsbTetherInfo? = null
    private var usbProbe: DatagramChannel? = null
    private val usbProbeBuf: ByteBuffer = ByteBuffer.allocate(Wire.MAX_DATAGRAM)
    private var usbHostId: String? = null
    private var usbHostAddr: InetSocketAddress? = null
    private var usbSocket: DatagramSocket? = null
    @Volatile private var usbActive = false
    /** Over USB, but the pump stays on Wi-Fi until the USB session's WELCOME. */
    private var usbPending = false
    /** The PC's Wi-Fi address when the session moved to USB, to HELLO it there again on the way back. */
    private var wifiHostAddr: InetSocketAddress? = null
    /** A USB cable to a computer is in (USB_STATE), or unknown: only then is USB looked for each second. */
    @Volatile private var usbCabled = true
    private val usbStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // The user allowed GyroPhone to use the accessory: open the cable now, not at the next check.
            if (intent.action == AccessoryBridge.ACTION_PERMISSION) {
                checkUsbNow()
                return
            }
            val cabled = intent.getBooleanExtra(EXTRA_USB_CONNECTED, true)
            if (cabled != usbCabled) {
                usbCabled = cabled
                post { retryCable() } // look at once, and a new plug-in tries the cable again
            }
        }
    }
    /**
     * The interfaces Android tethers now (its sticky TETHER_STATE_CHANGED), or null before one came: the phone's
     * hotspot is one of them, so a second Wi-Fi client interface is never taken for it ([UsbTether.find]).
     */
    @Volatile private var tethered: Set<String>? = null
    private val tetherReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            tethered = tetheredOf(intent)
        }
    }
    /** The session runs over the direct cable (accessory mode), not tethering. */
    @Volatile private var usbDirect = false
    /** The session runs over the phone's own Wi-Fi hotspot, with the PC joined to it. */
    @Volatile private var usbHotspot = false
    /** The session runs over a wired Ethernet adapter on the phone. */
    @Volatile private var usbEthernet = false
    private var nextUsbCheckMs = 0L
    private var nextUsbProbeMs = 0L
    /** When the direct cable first showed with no PC answering on it yet (0: not now), across its reopens. */
    private var cableQuietSinceMs = 0L
    /**
     * The direct cable got no answer (the companion's cable switch is off): left alone, tethering or the hotspot
     * used instead, until it is tried again ([retryCable]): plugged in again, the accessory attached again, the
     * PC's HOST_STATUS saying its cable switch is on, or the user connecting. Never on a timer.
     */
    private var cableRefused = false
    /** The PC's last HOST_STATUS had [HostStatusFlags2.USB_DIRECT]. */
    private var pcCableOn = false
    private var usbSilentSinceMs = 0L
    /** USB failed (the PC went silent there): Wi-Fi until then. */
    private var usbBackoffUntilMs = 0L
    private var rxThread: Thread? = null
    private val commands = ConcurrentLinkedQueue<Runnable>()
    /** A wake datagram is on its way to the rx thread; it clears this before it runs the queue. */
    private val wakePending = AtomicBoolean(false)
    /** Sends the wake datagrams, so no caller (the UI thread) touches the network itself. */
    private val waker = Executors.newSingleThreadExecutor { Thread(it, "gp-wifi-wake").apply { isDaemon = true } }
    /** The waker's own socket; waker thread only. */
    private var wakeSocket: DatagramSocket? = null
    /** The last [stop]'s wind-down; [start] waits for it, so the old threads never meet the new ones. */
    @Volatile private var stopThread: Thread? = null

    // Rx-thread state.
    private var session: PhoneSessionFlow? = null
    private var sessionHostId: String? = null
    private var sessionHostName = ""
    // Volatile: the Diagnostics file server reads it ([logFileKey]).
    @Volatile private var live: LiveSession? = null
    private var pairFlow: PhonePairingFlow? = null
    /** The way to the PC [pairFlow] pairs with: the one it was found on. */
    private var pairVia = LinkVia.WIFI
    private val clock = ClockSync()
    private val foundSeen = HashMap<String, Long>()
    private val foundMap = LinkedHashMap<String, DiscoveredHost>()
    private val manualTargets = LinkedHashSet<InetSocketAddress>()
    /** The [manualTargets] a QR code added, dropped again once that pairing is over. */
    private val qrTargets = HashSet<InetSocketAddress>()
    /** Where the next key DISCOVER round starts in the trusted keys, when there are more than one round names. */
    private var keyRound = 0
    private var nextScanMs = 0L
    private var scanStartMs = 0L
    private var lastAnnounceMs = 0L
    private var nextRefreshMs = 0L
    private val txBuf = ByteArray(Wire.MAX_DATAGRAM)
    /** DISCOVER reqId -> hex key id of the trusted PC key it named ("" for none), this round and the last. */
    private var keyReqs = HashMap<Int, String>()
    private var lastKeyReqs = HashMap<Int, String>()
    /** Host id -> (trusted key id or "" -> status) from the latest key ANNOUNCEs. */
    private val keyAnswers = HashMap<String, HashMap<String, KeyStatus>>()
    /** Host ids the user disconnected from while this link runs: no key auto-connect to them. */
    private val keyUserStopped = HashSet<String>()
    private var sessionKeyId: String? = null
    /** How long the current session flow has been down, so a stuck one can give way to a key session. */
    private val takeover = KeyTakeover()
    private var qrFlow: QrEnrollFlow? = null
    /** The PC key a QR code just added: connect to that PC as soon as it answers, auto-connect or not. */
    private var qrConnectKeyId: String? = null
    private var qrConnectName = ""
    private var qrConnectUntilMs = 0L
    private var nextKeyScanMs = 0L

    // Read by the pump (LINK_INFO) and the UI (stats).
    @Volatile private var clockOffsetUs = 0L
    @Volatile private var rttMinUs = -1L
    private val _pcLogging = MutableStateFlow(false)

    /** Diagnostics is on in the connected companion (the pad's red dot); false with no PC. */
    val pcLogging: StateFlow<Boolean> = _pcLogging

    /** The PC's Diagnostics bit last seen this session, or null before the first HOST_STATUS. */
    private var pcDiagSeen: Boolean? = null

    @Volatile private var hostStatus: HostStatus? = null
        set(v) {
            field = v
            overlay.wanted = v != null && v.flags and HostStatusFlags.OVERLAY != 0
            overlay.compassWanted = overlay.wanted && v!!.flags and HostStatusFlags.OVERLAY_COMPASS != 0
            overlay.totalsWanted = overlay.wanted && v!!.flags and HostStatusFlags.OVERLAY_TOTALS != 0
            overlay.samplesWanted = overlay.wanted && v!!.flags2 and HostStatusFlags2.OVERLAY_SAMPLES != 0
            val pcDiag = v != null && v.flags2 and HostStatusFlags2.PC_LOGGING != 0
            _pcLogging.value = pcDiag
            // The phone's switch follows the PC's when it changes; at a session's start, on wins on either side
            // (the PC follows the phone's LINK_INFO the same way), so a misfire right at the start is logged.
            if (v == null) pcDiagSeen = null
            else {
                val seen = pcDiagSeen
                if ((seen == null && pcDiag && !debugTrace) || (seen != null && seen != pcDiag)) onPcDiagnostics?.invoke(pcDiag)
                pcDiagSeen = pcDiag
            }
            if (v != null) motion.padTakesMotion = OutputMode.takesMotion(v.outputMode) && v.flags and HostStatusFlags.PAD_PLUGGED != 0
            else motion.padTakesMotion = false
        }
    @Volatile private var welcomeHostFlags: Int? = null

    init {
        pump.rateHz = rateHz
        pump.linkInfoSource = ::buildLinkInfo
        pump.overlay = overlay
        pump.pcGyro = pcGyro
        pump.motion = motion
        // The Keystore key and phone.pub exist from the first start, so update.cmd can fetch it.
        Thread({ keys.publish() }, "gp-keys").start()
    }

    override fun start() {
        if (running) return
        // A stop just before (a quick switch back) still winding down: its state must be gone first.
        // The start then runs when the wind-down ends, so the caller (the UI thread) never waits for it.
        synchronized(stopGate) {
            if (windingDown) {
                startWhenStopped = true
                return
            }
            startWhenStopped = false
        }
        stopThread = null
        val s = try {
            DatagramSocket(0).apply {
                broadcast = true
                trafficClass = Wire.DSCP_TRAFFIC_CLASS
                sendBufferSize = SEND_BUFFER
                soTimeout = RX_TIMEOUT_MS
            }
        } catch (e: SocketException) {
            Log.e(TAG, "no UDP socket", e)
            _state.value = LinkState.Failed("Could not open a network socket")
            return
        }
        socket = s
        wifiSocket = s
        allowCableSenders()
        running = true
        commands.clear()
        binder.register(s)
        pump.start(s)
        engine.onChange = pump.wake
        keyUserStopped.clear()
        keys.startWatching { post { onTrustedChanged(keys.rescan()) } }
        usbCabled = true
        // The sticky USB_STATE comes back at once; without one USB is looked for every second as before.
        val filter = IntentFilter(ACTION_USB_STATE).apply { addAction(AccessoryBridge.ACTION_PERMISSION) }
        appContext.registerReceiver(usbStateReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            ?.let { usbCabled = it.getBooleanExtra(EXTRA_USB_CONNECTED, true) }
        tethered = null
        appContext.registerReceiver(tetherReceiver, IntentFilter(ACTION_TETHER_STATE_CHANGED), Context.RECEIVER_NOT_EXPORTED)
            ?.let { tethered = tetheredOf(it) }
        _state.value = LinkState.Searching
        post { autoConnect() }
        rxThread = Thread({ rxLoop() }, "gp-wifi-rx").apply { start() }
    }

    override fun stop() = stop(ByeReason.SHUTDOWN)

    /**
     * Stops the link; a live session first gets a neutral STATE and BYE([byeReason]). Returns at
     * once: waiting for the rx and pump threads (and the goodbye) happens on `gp-wifi-stop`, so the
     * UI thread never waits for them. Commands and UI calls are refused from now on, and the next
     * [start] waits for the wind-down to finish.
     */
    fun stop(byeReason: Int) {
        // A start waiting for an earlier stop's wind-down is called off.
        synchronized(stopGate) { startWhenStopped = false; startPosted = false }
        if (!running) return
        running = false
        engine.onChange = null
        keys.stopWatching()
        runCatching { appContext.unregisterReceiver(usbStateReceiver) }
        runCatching { appContext.unregisterReceiver(tetherReceiver) }
        wakeRx() // out of its receive wait now, so the join below is short
        _state.value = LinkState.Off
        synchronized(stopGate) { windingDown = true }
        stopThread = Thread({ windDown(byeReason) }, "gp-wifi-stop").apply { start() }
    }

    // A stop's wind-down is running ([windDown]), and a [start] asked meanwhile runs once it ends.
    private val stopGate = Any()
    private var windingDown = false
    private var startWhenStopped = false
    private var startPosted = false
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    /** The second half of [stop], on `gp-wifi-stop`. */
    private fun windDown(byeReason: Int) {
        rxThread?.let { t ->
            try {
                t.join(RX_JOIN_MS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        rxThread = null
        // The rx thread is gone: its state is ours now. The pump says goodbye on the open socket.
        pump.stop(byeReason)
        session?.disconnect()
        session = null
        sessionHostId = null
        sessionKeyId = null
        _pairedByKey.value = false
        _currentHostId.value = null
        live = null
        pairFlow?.cancel()
        pairFlow = null
        _pairing.value = null
        qrFlow?.cancel()
        qrFlow = null
        qrConnectKeyId = null
        _qrPairing.value = null
        commands.clear()
        binder.unregister()
        closeUsb()
        usb = null
        accessory.close()
        wifiSocket?.close()
        wifiSocket = null
        allowCableSenders()
        socket = null
        locks.release()
        foundMap.clear()
        foundSeen.clear()
        keyAnswers.clear()
        manualTargets.clear()
        qrTargets.clear()
        scanStartMs = 0L
        lastAnnounceMs = 0L
        wifiHostAddr = null
        _found.value = emptyList()
        _nothingFound.value = false
        _notice.value = null
        hostStatus = null
        pcCableOn = false
        testMode = 0
        welcomeHostFlags = null
        _state.value = LinkState.Off
        val restart = synchronized(stopGate) {
            windingDown = false
            startWhenStopped.also { startWhenStopped = false; startPosted = it }
        }
        // Called off again by a stop() before it runs.
        if (restart) mainHandler.post { if (synchronized(stopGate) { startPosted.also { startPosted = false } }) start() }
    }

    /** Runs a USB check now instead of at the next once-a-second one (the accessory was just attached or allowed). */
    fun checkUsbNow() = post { retryCable() }

    /** Tries the direct cable again (once), and looks at USB now. Rx thread. */
    private fun retryCable() {
        cableRefused = false
        cableQuietSinceMs = 0L
        nextUsbCheckMs = 0L
    }

    /** Diagnostics' setup reading for PHONE_STATS (from its own thread). */
    fun setPhoneSetup(setup: com.oleroma.gyrophone.core.net.PhoneSetup) { pump.setup = setup }

    /** The Wi-Fi standard now (4 to 7), 0 when unknown or the session runs over a cable. */
    fun wifiGenerationNow(): Int = if (usbActive) 0 else binder.info.wifiGeneration ?: 0

    /** For Diagnostics' link line: the clock sync's typical round trip and drift, or null before a ping came back. */
    fun clockLine(): String? {
        val typ = pump.clockRttTypUs
        if (typ < 0) return null
        return String.format(java.util.Locale.US, "round trip typical %.2f ms · clock drift %+.1f ppm", typ / 1000.0, pump.clockDriftPpb / 1000.0)
    }

    override fun stats(): LinkStats {
        val info = if (usbActive) WifiRadioInfo() else binder.info
        val hs = hostStatus
        val rtt = rttMinUs
        return LinkStats(
            sentPerSecond = pump.sentPerSecond,
            failedPerSecond = pump.failedPerSecond,
            hostRxPerSecond = hs?.rxPerSec,
            lossPercent = hs?.let { it.lossPermille / 10f },
            latP50Ms = hs?.latP50Us?.takeIf { it != UNKNOWN_LATENCY }?.let { (it.toLong() and 0xFFFF_FFFFL) / 1000f },
            latP99Ms = hs?.latP99Us?.takeIf { it != UNKNOWN_LATENCY }?.let { (it.toLong() and 0xFFFF_FFFFL) / 1000f },
            rttMs = rtt.takeIf { it >= 0 }?.let { it / 1000f },
            band = info.band,
            rssi = info.rssiDbm,
            linkMbps = info.linkMbps,
            lowLatencyLock = locks.held,
            usb = usbActive,
            usbDirect = usbDirect,
            hotspot = usbActive && usbHotspot,
            ethernet = usbActive && usbEthernet,
            vigemOk = hs?.let { it.flags and HostStatusFlags.VIGEM_OK != 0 }
                ?: welcomeHostFlags?.let { it and HostFlags.VIGEM_OK != 0 },
            pcSetup = hs?.flags2,
        )
    }

    // ---- UI commands (run on the rx thread) ----

    /** Connects to a paired PC (HELLO to its last address, DISCOVER fallback). */
    fun connect(hostIdHex: String) = post {
        retryCable()
        connectTo(hostIdHex)
    }

    /** Ends the current session (neutral STATE + BYE) and goes back to discovery. */
    fun disconnect() = post {
        sessionHostId?.let { keyUserStopped.add(it) }
        endSession(ByeReason.USER)
    }

    /** Connects to a PC by key file pairing (both sides know each other's key). */
    fun connectByKey(hostIdHex: String) = post {
        retryCable()
        keyUserStopped.remove(hostIdHex)
        connectKeyTo(hostIdHex)
    }

    /** Adds a PC key (host.pub text) to trusted_hosts; returns an error message or null. */
    fun importHostKey(text: String): String? = keys.import(text).also { if (it == null) post { onTrustedChanged(true) } }

    /** Removes a trusted PC key; a session on it ends. */
    fun removeHostKey(host: TrustedHost) {
        keys.remove(host)
        post { onTrustedChanged(true) }
    }

    /**
     * A scanned QR code: trusts the PC in it and sends it this phone's key, then connects.
     * Returns an error message, or null when pairing started (see [qrPairing]).
     */
    fun scanQr(text: String): String? {
        val invite = QrPairing.parse(text) ?: return "That is not a GyroPhone pairing code. On the PC choose Pair new phone."
        if (!running) return "Turn the Wi-Fi link on first"
        post { startQr(invite) }
        return null
    }

    /** Closes the QR pairing message once it is over. */
    fun dismissQr() {
        if (_qrPairing.value?.finished == true) _qrPairing.value = null
    }

    /** Starts pairing with a PC whose pairing window is open. */
    fun pair(host: DiscoveredHost) = post { startPairing(host) }

    /** The user compared the codes and tapped Confirm. */
    fun confirmPair() = post { pairFlow?.let { handlePairOuts(it.userConfirmed(SystemClock.elapsedRealtime())) } }

    fun cancelPair() = post { pairFlow?.let { handlePairOuts(it.cancel()) } }

    /** Closes the pairing dialog after the attempt finished. */
    fun dismissPair() {
        val p = _pairing.value ?: return
        if (p.state.isFinished()) _pairing.value = null
    }

    /**
     * Looks for the PC at [ip] with unicast DISCOVER (for networks that drop broadcasts); the
     * address keeps being probed with every discovery round until the link stops.
     */
    fun connectByIp(ip: String) {
        val text = ip.trim()
        if (text.isEmpty() || !running) return
        Thread({
            val addr = runCatching { InetAddress.getByName(text) }.getOrNull()
            if (addr == null) {
                post { _notice.value = "Unknown address \"$text\"" }
            } else {
                post {
                    _notice.value = null
                    manualTargets.add(InetSocketAddress(addr, Wire.PORT))
                    nextScanMs = 0L // probe now
                }
            }
        }, "gp-wifi-resolve").start()
    }

    /** Forgets a paired PC here (the PC keeps its own entry until removed there). */
    fun forget(hostIdHex: String) = post {
        if (sessionHostId == hostIdHex) endSession(ByeReason.USER)
        store.forget(hostIdHex)
        foundMap[hostIdHex]?.let { foundMap[hostIdHex] = it.copy(paired = false) }
        publishFound()
    }

    private fun post(r: Runnable) {
        if (!running) return
        commands.add(r)
        wakeRx()
    }

    /**
     * Wakes the rx thread out of its receive wait: a datagram of no bytes to its own socket, which
     * [onDatagram] drops. Sent from [waker]; only one is under way at a time.
     */
    private fun wakeRx() {
        if (!wakePending.compareAndSet(false, true)) return
        waker.execute {
            val s = socket ?: return@execute
            try {
                if (s.isClosed) return@execute
                val local = s.localAddress
                val to = InetSocketAddress(if (local == null || local.isAnyLocalAddress) InetAddress.getLoopbackAddress() else local, s.localPort)
                val w = wakeSocket ?: DatagramSocket().also { wakeSocket = it }
                w.send(DatagramPacket(ByteArray(0), 0, to))
            } catch (e: Exception) {
                Log.d(TAG, "wake failed: ${e.message}") // the receive timeout runs the queue anyway
            }
        }
    }

    // ---- rx thread ----

    private fun rxLoop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_FOREGROUND)
        val buf = ByteArray(Wire.MAX_DATAGRAM)
        val packet = DatagramPacket(buf, buf.size)
        while (running) {
            wakePending.set(false) // a command queued from now on sends a new wake
            while (true) {
                val r = commands.poll() ?: break
                try {
                    r.run()
                } catch (e: RuntimeException) {
                    Log.e(TAG, "command failed", e)
                }
            }
            pollUsbProbe()
            val w = wifiSocket
            if (readsWifiToo() && w != null) drainWifi(w, packet, buf)
            val s = socket ?: break // after the reads above, which may move the session to another socket
            try {
                packet.setLength(buf.size)
                s.receive(packet)
                val from = packet.socketAddress as? InetSocketAddress
                if (from != null) onDatagram(buf, packet.length, from, SystemClock.elapsedRealtime())
            } catch (e: SocketTimeoutException) {
                // tick below
            } catch (e: IOException) {
                if (!running) break
                Log.w(TAG, "receive failed", e)
                SystemClock.sleep(RX_TIMEOUT_MS.toLong())
            } catch (e: RuntimeException) {
                Log.e(TAG, "bad datagram", e) // one bad packet never kills the loop
            }
            try {
                tick(SystemClock.elapsedRealtime())
            } catch (e: RuntimeException) {
                Log.e(TAG, "tick failed", e)
            }
        }
    }

    /**
     * Over USB the Wi-Fi socket is read too while something is expected there: the live session's replies
     * (PONG, HOST_STATUS, RUMBLE) until the USB one's WELCOME, a PC's answer while the session is down, or
     * pairing. Not in play over USB: only the USB socket is waited on then.
     */
    private fun readsWifiToo(): Boolean =
        usbActive && (usbPending || LinkRoutes.looksOnWifi(session?.status) || pairFlow != null || qrFlow != null)

    /** Reads what waits on the Wi-Fi socket [w] while the main receive is on the USB one ([readsWifiToo]). */
    private fun drainWifi(w: DatagramSocket, packet: DatagramPacket, buf: ByteArray) {
        try {
            w.soTimeout = 1
            while (readsWifiToo() && running) {
                packet.setLength(buf.size)
                w.receive(packet)
                val from = packet.socketAddress as? InetSocketAddress ?: continue
                onDatagram(buf, packet.length, from, SystemClock.elapsedRealtime(), viaUsb = false)
            }
        } catch (e: SocketTimeoutException) {
            // nothing more waits
        } catch (e: IOException) {
            // closed or failing: the main loop finds out on its own socket
        } catch (e: RuntimeException) {
            Log.e(TAG, "bad datagram", e)
        } finally {
            runCatching { w.soTimeout = RX_TIMEOUT_MS }
        }
    }

    private fun onDatagram(buf: ByteArray, len: Int, from: InetSocketAddress, nowMs: Long, viaUsb: Boolean = usbActive) {
        val type = WireCodec.classify(buf, len)
        if (type < 0 && type != WireCodec.BAD_VERSION) return // a newer host's ERROR VERSION goes to the session
        if (type == PacketType.ANNOUNCE) {
            // On the USB socket the sender's address is the cable's, not the PC's on Wi-Fi.
            val a = WireCodec.decodePlain(buf, len) as? Announce ?: return
            if (usbActive && !viaUsb) {
                onWifiAnnounceOverUsb(a, from, nowMs)
                return
            }
            onAnnounce(a, from, nowMs, viaUsb = viaUsb)
        }
        if (onPairingDatagram(type, buf, len, from, nowMs)) return
        session?.let { handleSessionOuts(it.onDatagram(buf, len, from, nowMs)) }
    }

    /**
     * An ANNOUNCE on Wi-Fi while the session belongs to USB. The session flow never sees it: its HELLOs go out
     * on the USB socket, which can't reach that address. A PC that exited and is back on Wi-Fi takes the session there.
     */
    private fun onWifiAnnounceOverUsb(a: Announce, from: InetSocketAddress, nowMs: Long) {
        onAnnounce(a, from, nowMs, viaUsb = false)
        if (usbActive && LinkRoutes.returnsToWifi(session?.status, a.hostId.toHex() == sessionHostId)) useWifi()
    }

    /** A pairing answer (by code or QR), whichever socket it came on; false for any other packet. */
    private fun onPairingDatagram(type: Int, buf: ByteArray, len: Int, from: InetSocketAddress, nowMs: Long): Boolean {
        when (type) {
            PacketType.KEY_ENROLL_ACK -> qrFlow?.let { handleQrOuts(it, it.onDatagram(buf, len, from)) }
            PacketType.PAIR_HOST, PacketType.PAIR_ACK, PacketType.PAIR_DONE -> {
                val f = pairFlow ?: return true
                val p = WireCodec.decodePlain(buf, len) ?: return true
                handlePairOuts(f.onPacket(p, nowMs, from))
            }
            else -> return false
        }
        return true
    }

    private fun tick(nowMs: Long) {
        usbTick(nowMs)
        pairFlow?.let { handlePairOuts(it.onTick(nowMs)) }
        qrFlow?.let { handleQrOuts(it, it.onTick(nowMs)) }
        if (qrConnectKeyId != null && nowMs >= qrConnectUntilMs) {
            qrConnectKeyId = null // paired, but the PC did not answer a key DISCOVER in time
            _qrPairing.value = QrPairView(qrConnectName, "Paired with $qrConnectName. Tap Connect when it shows up below.", finished = true, ok = true)
        }
        session?.let { handleSessionOuts(it.onTick(nowMs)) }

        // Discovery: our own rounds while no session is up. A session flow still looking for its
        // PC runs its own (with its reqId), but only ours name the trusted keys, so they go out
        // too: otherwise a stuck session hides that a PC is ready by key. They also go out while
        // the PC is silent, so a PC watcher that knows this phone by key starts the companion
        // again. ANNOUNCEs feed [found].
        val f = session
        val idle = f == null || !f.isRunning || !KeyTakeover.isUp(f.status)
        val ownScan = idle || f?.status == SessionStatus.HOST_SILENT
        if (ownScan && nowMs >= nextScanMs) {
            sendDiscovers()
            nextScanMs = nowMs + Wire.DISCOVER_INTERVAL_MS
        }
        if (nowMs >= nextKeyScanMs) {
            nextKeyScanMs = nowMs + KEY_RESCAN_MS
            onTrustedChanged(keys.rescan()) // FileObserver can miss writes made over adb
        }
        val discovering = idle || f?.status == SessionStatus.DISCOVERING
        if (discovering) {
            if (scanStartMs == 0L) scanStartMs = nowMs
        } else {
            scanStartMs = 0L
        }
        _nothingFound.value = discovering && foundMap.isEmpty() &&
            nowMs - scanStartMs >= Wire.HOST_EXPIRY_MS && nowMs - lastAnnounceMs >= Wire.HOST_EXPIRY_MS

        var expired = false
        val iter = foundSeen.entries.iterator()
        while (iter.hasNext()) {
            val e = iter.next()
            if (nowMs - e.value >= Wire.HOST_EXPIRY_MS) {
                iter.remove()
                foundMap.remove(e.key)
                expired = true
            }
        }
        if (expired) publishFound()

        if (nowMs >= nextRefreshMs) {
            nextRefreshMs = nowMs + REFRESH_MS
            publishState() // Wi-Fi radio details in the status line
        }
    }

    /**
     * One DISCOVER per trusted PC key (at most [MAX_KEY_DISCOVERS]), each naming that key and this
     * phone's key, or a single one naming only this phone's key. Old PCs ignore the key ids.
     */
    private fun sendDiscovers() {
        val phoneKeyId = keys.key?.let { KeyPairing.keyId(it.publicKey) } ?: ByteArray(Wire.KEY_ID_SIZE)
        val trusted = keysToName()
        lastKeyReqs = keyReqs
        keyReqs = HashMap()
        val targets = broadcastTargets()
        val named = if (trusted.isEmpty()) listOf<TrustedHost?>(null) else trusted
        for (t in named) {
            val reqId = Crypto.randomBytes(4).getI32(0)
            keyReqs[reqId] = t?.keyIdHex ?: ""
            val hostKeyId = t?.key?.keyId ?: ByteArray(Wire.KEY_ID_SIZE)
            val n = WireCodec.encodeDiscover(Discover(reqId, store.phoneId, 0, hostKeyId, phoneKeyId), txBuf)
            for (target in targets) send(txBuf, n, target)
            // The other way too: a PC only on the cable, or, with the session's cable or hotspot quiet, only on Wi-Fi.
            if (usbActive) for (target in wifiTargets()) send(txBuf, n, target, LinkVia.WIFI) else probeSend(txBuf, n)
        }
    }

    /**
     * The trusted PC keys this DISCOVER round names: all of them when they fit, else a window that
     * moves on each round, with the key a QR code just added always in it.
     */
    private fun keysToName(): List<TrustedHost> {
        val all = keys.trusted.value
        if (all.size <= MAX_KEY_DISCOVERS) return all
        val qr = qrConnectKeyId?.let { id -> all.firstOrNull { it.keyIdHex == id } }
        val rest = if (qr == null) all else all.filter { it !== qr }
        val n = MAX_KEY_DISCOVERS - if (qr == null) 0 else 1
        val start = keyRound % rest.size
        keyRound = (start + n) % rest.size
        return listOfNotNull(qr) + List(n) { rest[(start + it) % rest.size] }
    }

    /** An ANNOUNCE; [viaUsb] when it came over the USB probe (it never replaces a Wi-Fi address). */
    private fun onAnnounce(a: Announce, from: InetSocketAddress, nowMs: Long, viaUsb: Boolean = false) {
        val id = a.hostId.toHex()
        lastAnnounceMs = nowMs
        foundSeen[id] = nowMs
        (keyReqs[a.reqId] ?: lastKeyReqs[a.reqId])?.let { keyId ->
            keyAnswers.getOrPut(id) { HashMap() }[keyId] = KeyPairing.status(a.flags)
        }
        val wifiSeen = foundMap[id]?.takeIf { viaUsb && !it.viaUsb }
        val host = DiscoveredHost(
            hostIdHex = id,
            name = a.name.ifBlank { "PC" },
            address = wifiSeen?.address ?: from.address?.hostAddress ?: from.hostString,
            port = wifiSeen?.port ?: from.port,
            flags = a.flags,
            paired = store.find(id) != null,
            keyStatus = keyStatusOf(id),
            viaUsb = viaUsb && wifiSeen == null,
        )
        if (foundMap[id] != host) {
            foundMap[id] = host
            publishFound()
        }
        val qrKey = qrConnectKeyId
        if (qrKey != null && host.keyStatus == KeyStatus.READY && pairFlow == null && matchedKey(id)?.keyIdHex == qrKey) {
            qrConnectKeyId = null
            dropQrTargets(keep = from)
            keyUserStopped.remove(id)
            connectKeyTo(id) // the user just scanned this PC's QR code
            _qrPairing.value = QrPairView(qrConnectName, "Paired with $qrConnectName", finished = true, ok = true)
            return
        }
        if (host.keyStatus == KeyStatus.READY && pairFlow == null && id !in keyUserStopped && keySessionWanted(host, nowMs)) {
            connectKeyTo(id) // both sides know each other: no prompt
        }
    }

    /**
     * A key session may start by itself: nothing runs, or the current session has been down for
     * the time [KeyTakeover] allows. That covers a code session to a PC that no longer answers it
     * and a key session the PC refused (e.g. HELLO arrived while a restarting companion was still
     * loading its keys), which is retried at that pace. Another phone taking over is respected,
     * and so is a PC in use by another phone: only a tap on Connect takes it from that phone.
     */
    private fun keySessionWanted(host: DiscoveredHost, nowMs: Long): Boolean {
        if (!_autoConnect.value || !appOnScreen()) return false
        val f = session
        // A PC still holding this phone's own key session (older companions flag that BUSY too)
        // is fine to reconnect to: the running key flow would take it just the same.
        val ownKeySession = f != null && f.isRunning && sessionKeyId != null && sessionHostId == host.hostIdHex
        if (host.busy && !ownKeySession) return false
        if (f == null) return true
        return takeover.allows(f.status, f.isRunning, sessionHostId == host.hostIdHex, nowMs)
    }

    /** The best key answer [hostIdHex] gave for a key this phone still trusts. */
    private fun keyStatusOf(hostIdHex: String): KeyStatus {
        val answers = keyAnswers[hostIdHex] ?: return KeyStatus.NONE
        val current = keys.trusted.value.mapTo(HashSet()) { it.keyIdHex }.apply { add("") }
        val sts = answers.filterKeys { it in current }.values
        return KEY_STATUS_ORDER.firstOrNull { it in sts } ?: KeyStatus.NONE
    }

    /** The trusted PC key [hostIdHex] said is its own, if any. */
    private fun matchedKey(hostIdHex: String): TrustedHost? {
        val answers = keyAnswers[hostIdHex] ?: return null
        return keys.trusted.value.firstOrNull { answers[it.keyIdHex] == KeyStatus.READY }
    }

    /** trusted_hosts changed (or may have): refresh key statuses, end a session whose key is gone. */
    private fun onTrustedChanged(changed: Boolean) {
        if (!changed) return
        val ids = keys.trusted.value.mapTo(HashSet()) { it.keyIdHex }
        if (sessionKeyId != null && sessionKeyId !in ids) endSession(ByeReason.USER)
        var any = false
        for ((id, h) in foundMap.entries.toList()) {
            val st = keyStatusOf(id)
            if (h.keyStatus != st) {
                foundMap[id] = h.copy(keyStatus = st)
                any = true
            }
        }
        if (any) publishFound()
        nextScanMs = 0L // ask the PCs about the new keys now
    }

    private fun publishFound() {
        _found.value = foundMap.values.toList()
    }

    private fun broadcastTargets(): List<InetSocketAddress> {
        val u = usb
        return if (usbActive && u != null) listOf(u.target) + manualTargets else wifiTargets()
    }

    /** Where DISCOVER goes on the Wi-Fi network. */
    private fun wifiTargets(): List<InetSocketAddress> {
        val list = ArrayList<InetSocketAddress>(4)
        list.add(InetSocketAddress(LIMITED_BROADCAST, Wire.PORT))
        binder.broadcast?.let { list.add(InetSocketAddress(it, Wire.PORT)) }
        list.addAll(manualTargets)
        return list
    }

    /** The way the session goes now. */
    private fun sessionVia(): LinkVia = if (usbActive) LinkVia.SIDE else LinkVia.WIFI

    /** Sends one datagram [via] the socket that reaches [to]; on USB with no session there, that is the probe's. */
    private fun send(bytes: ByteArray, len: Int, to: InetSocketAddress, via: LinkVia = sessionVia()) {
        try {
            when {
                via == LinkVia.WIFI -> wifiSocket?.send(DatagramPacket(bytes, len, to))
                usbActive -> usbSocket?.send(DatagramPacket(bytes, len, to))
                else -> usbProbe?.send(ByteBuffer.wrap(bytes, 0, len), to)
            }
        } catch (e: IOException) {
            Log.d(TAG, "send to $to failed: ${e.message}")
        }
    }

    /**
     * At start: the most recently used code-paired PC, unless a key session was used more recently
     * and key auto-connect will take that PC as soon as it answers ([onAnnounce]). The first try
     * gives way to a PC ready by key quickly ([KeyTakeover.FIRST_TRY_MS]), in case it is an old PC.
     */
    private fun autoConnect() {
        val last = store.mostRecent() ?: return
        val keyUsedMs = prefs.getLong(KEY_LAST_KEY_USED, 0L)
        if (keyUsedMs > last.lastUsedMs && _autoConnect.value && keys.trusted.value.isNotEmpty() && appOnScreen()) return
        connectTo(last.hostIdHex, firstTry = true)
    }

    /** The session to [sessionHostId] came up: it is the pairing used last, of whichever kind. */
    private fun noteUsed() {
        val id = sessionHostId ?: return
        if (sessionKeyId != null) prefs.edit().putLong(KEY_LAST_KEY_USED, System.currentTimeMillis()).apply()
        else store.touch(id)
    }

    /** [firstTry]: the link's automatic try at start, which does not count as a use until it comes up. */
    private fun connectTo(hostIdHex: String, firstTry: Boolean = false) {
        val stored = store.find(hostIdHex) ?: return
        // A fresh ANNOUNCE beats the stored address (DHCP may have moved the PC).
        val seen = foundMap[hostIdHex]?.let { runCatching { InetSocketAddress(InetAddress.getByName(it.address), it.port) }.getOrNull() }
        val host = store.unwrap(stored, seen)
        if (host == null) {
            _notice.value = "The key for ${stored.name} is unreadable. Forget it and pair again."
            return
        }
        _notice.value = null
        endSession(ByeReason.USER)
        if (!firstTry) store.touch(hostIdHex)
        val f = PhoneSessionFlow(store.phoneId, host, ::broadcastTargets, Caps.RUMBLE, rateHz, onLink = ::onLink)
        session = f
        sessionHostId = hostIdHex
        takeover.started(SystemClock.elapsedRealtime(), firstTry)
        _currentHostId.value = hostIdHex
        sessionHostName = stored.name
        handleSessionOuts(f.connect(SystemClock.elapsedRealtime()))
        publishState()
    }

    /** Stops the session flow; the pump says BYE([reason]) if the session was live. */
    private fun endSession(reason: Int) {
        val f = session ?: return
        f.disconnect()
        session = null
        sessionHostId = null
        sessionKeyId = null
        _pairedByKey.value = false
        _currentHostId.value = null
        if (live != null) {
            live = null
            pump.setSession(null, reason)
            // Over USB the goodbye must leave on the USB socket, before useWifi closes it.
            if (usbActive) pump.awaitSession(GOODBYE_WAIT_MS)
        }
        if (usbActive) useWifi()
        locks.release()
        hostStatus = null
        pcCableOn = false
        testMode = 0
        welcomeHostFlags = null
        forgetClock()
        publishState()
    }

    /** The clock sync and its round trips are of one session: none is shown after it, nor before the next one's first PONG. */
    private fun forgetClock() {
        clock.reset()
        clockOffsetUs = 0L
        rttMinUs = -1L
        pump.clockRttMinUs = -1L
        pump.clockRttTypUs = -1L
    }

    private fun connectKeyTo(hostIdHex: String) {
        val found = foundMap[hostIdHex] ?: return
        val trusted = matchedKey(hostIdHex) ?: return
        val k = keys.key ?: return
        val addr = runCatching { InetSocketAddress(InetAddress.getByName(found.address), found.port) }.getOrNull()
        val secrets = try {
            KeyPairing.phoneSecrets(k, trusted.key.publicKey)
        } catch (e: Exception) {
            Log.e(TAG, "key agreement failed", e)
            null
        }
        if (secrets == null) {
            _notice.value = "Key pairing with ${found.name} failed"
            return
        }
        val (keyPhoneId, pairKey) = secrets
        _notice.value = null
        endSession(ByeReason.USER)
        val host = PairedHost(hexToBytes(hostIdHex), found.name, pairKey, addr)
        val f = PhoneSessionFlow(keyPhoneId, host, ::broadcastTargets, Caps.RUMBLE, rateHz, onLink = ::onLink)
        session = f
        sessionHostId = hostIdHex
        takeover.started(SystemClock.elapsedRealtime())
        sessionKeyId = trusted.keyIdHex
        _pairedByKey.value = true
        _currentHostId.value = hostIdHex
        sessionHostName = found.name
        handleSessionOuts(f.connect(SystemClock.elapsedRealtime()))
        publishState()
    }

    private fun startQr(invite: QrInvite) {
        val name = invite.name.ifBlank { "PC" }
        val k = keys.key
        if (k == null) {
            _qrPairing.value = QrPairView(name, "This phone has no pairing key (Android Keystore refused)", finished = true)
            return
        }
        qrFlow?.cancel()
        qrConnectKeyId = null
        dropQrTargets(keep = null)
        for (a in invite.addresses) {
            runCatching { InetAddress.getByName(a) }.getOrNull()?.let {
                val t = InetSocketAddress(it, invite.port)
                if (manualTargets.add(t)) qrTargets.add(t)
            }
        }
        val f = QrEnrollFlow(invite, k.publicKey, phoneName(), { LinkRoutes.qrTargets(wifiTargets(), usb?.target) })
        qrFlow = f
        _qrPairing.value = QrPairView(name, "Pairing with $name…")
        handleQrOuts(f, f.start(SystemClock.elapsedRealtime()))
    }

    private fun handleQrOuts(f: QrEnrollFlow, outs: List<QrEnrollFlow.Out>) {
        for (o in outs) when (o) {
            is QrEnrollFlow.Out.Send -> send(o.bytes, o.bytes.size, o.addr, LinkRoutes.qrVia(o.addr, usb?.target))
            is QrEnrollFlow.Out.Done -> onQrDone(f.invite, o.result)
        }
    }

    private fun onQrDone(invite: QrInvite, r: EnrollResult) {
        qrFlow = null
        val name = invite.name.ifBlank { "PC" }
        if (r != EnrollResult.OK) {
            val why = when (r) {
                EnrollResult.EXPIRED -> "The QR code expired. On the PC choose Pair new phone again."
                EnrollResult.USED -> "Another phone already used this QR code. On the PC choose Pair new phone again."
                EnrollResult.NO_KEY -> "$name has key pairing off (see its log). Pair with a code instead."
                else -> "No answer from $name. Check that the phone is on the same network as the PC."
            }
            _qrPairing.value = QrPairView(name, why, finished = true)
            dropQrTargets(keep = null)
            return
        }
        // The PC knows this phone now; trust its key like an imported host.pub.
        val err = keys.import(PubKeyFile(invite.hostKey, name).format())
        if (err != null) {
            _qrPairing.value = QrPairView(name, err, finished = true)
            return
        }
        onTrustedChanged(true)
        if (session?.isRunning == true) {
            // Another session runs, so no DISCOVER goes out to find the PC: leave connecting to the user.
            _qrPairing.value = QrPairView(name, "Paired with $name", finished = true, ok = true)
            return
        }
        qrConnectKeyId = KeyPairing.keyId(invite.hostKey).toHex()
        qrConnectName = name
        qrConnectUntilMs = SystemClock.elapsedRealtime() + QR_CONNECT_WAIT_MS
        _qrPairing.value = QrPairView(name, "Paired with $name, connecting…")
    }

    /**
     * Stops probing the PC addresses a QR code gave, except [keep], the one the PC answered from.
     * Without an answer they stay until the link stops, so the PC can still be found.
     */
    private fun dropQrTargets(keep: InetSocketAddress?) {
        for (t in qrTargets) if (t != keep) manualTargets.remove(t)
        qrTargets.clear()
    }

    private fun startPairing(host: DiscoveredHost) {
        if (pairFlow != null) return
        val addr = runCatching { InetSocketAddress(InetAddress.getByName(host.address), host.port) }.getOrNull() ?: return
        val f = PhonePairingFlow(store.phoneId, phoneName(), addr)
        pairFlow = f
        pairVia = if (host.viaUsb) LinkVia.SIDE else LinkVia.WIFI
        _pairing.value = PairingView(host.name, PairState.Idle)
        handlePairOuts(f.start(SystemClock.elapsedRealtime()))
    }

    private fun handlePairOuts(outs: List<PhonePairingFlow.Out>) {
        for (o in outs) when (o) {
            is PhonePairingFlow.Out.Send -> send(o.bytes, o.bytes.size, o.addr, pairVia)
            is PhonePairingFlow.Out.State -> onPairState(o.state)
        }
    }

    private fun onPairState(s: PairState) {
        val name = _pairing.value?.hostName ?: ""
        _pairing.value = PairingView(name, s)
        when (s) {
            is PairState.Done -> {
                pairFlow = null
                // An address on the cable or hotspot isn't the PC's to remember: the link may come and go.
                val paired = if (pairVia == LinkVia.SIDE) s.host.copy(addr = null) else s.host
                if (pairVia == LinkVia.SIDE) usbBackoffUntilMs = 0L // it just answered there: the session may go there at once
                if (store.save(paired)) {
                    val id = s.host.hostId.toHex()
                    foundMap[id]?.let { foundMap[id] = it.copy(paired = true); publishFound() }
                    connectTo(id)
                } else {
                    _notice.value = "Could not store the pairing key"
                }
            }
            is PairState.Failed -> {
                pairFlow = null
                if (s.reason == PairFailure.CANCELLED) _pairing.value = null // the user closed it
            }
            else -> Unit
        }
        publishState()
    }

    private fun handleSessionOuts(outs: List<PhoneSessionFlow.Out>) {
        var changed = false
        for (o in outs) when (o) {
            is PhoneSessionFlow.Out.Send -> send(o.bytes, o.bytes.size, o.addr)
            is PhoneSessionFlow.Out.Live -> {
                val s = o.session
                live = s
                // The USB session is up: the pump moves to its socket now.
                if (s != null && usbPending) {
                    usbPending = false
                    usbSocket?.let { u ->
                        pump.useSocket(u)
                        runCatching { u.soTimeout = RX_TIMEOUT_MS }
                    }
                }
                // The gyro's sample times go out in the phone's clock until this session's first PONG.
                pump.clockOffsetUs = null
                // A replacement (rekey, new HELLO after silence) needs no BYE; neither does a
                // session the PC ended with HOST_BYE.
                pump.setSession(s)
                forgetClock()
                // Every new session (a restarted companion's too): its first HOST_STATUS with the cable switch on
                // retries a cable left alone.
                pcCableOn = false
                // A replacement is the same PC: its overlay stays on until its next HOST_STATUS says otherwise.
                if (s == null) { hostStatus = null; testMode = 0; onPcPresses?.invoke(emptyList()) }
                // Until the first HOST_STATUS, WELCOME's output mode says whether the pad takes motion.
                else if (hostStatus == null) motion.padTakesMotion = OutputMode.takesMotion(s.outputMode)
                welcomeHostFlags = s?.hostFlags
                // The low-latency lock only while the session runs on Wi-Fi: over USB, Ethernet or the
                // phone's hotspot it would only keep the Wi-Fi radio out of power save for nothing.
                if (s != null && !usbActive) locks.acquire() else locks.release()
                changed = true
            }
            is PhoneSessionFlow.Out.Status -> {
                takeover.onStatus(o.status, SystemClock.elapsedRealtime())
                if (o.status == SessionStatus.LIVE) noteUsed()
                changed = true
            }
            is PhoneSessionFlow.Out.HostAddress -> sessionHostId?.let { store.updateAddress(it, o.addr) }
            is PhoneSessionFlow.Out.Received -> when (val p = o.packet) {
                is Pong -> onPong(p)
                is HostStatus -> {
                    hostStatus = p
                    // The companion's cable switch turned on: try the cable now.
                    val on = p.flags2 and HostStatusFlags2.USB_DIRECT != 0
                    if (on && !pcCableOn && cableRefused) retryCable()
                    pcCableOn = on
                }
                is KeyLabels -> onKeyLabels(p)
                is TestMode -> testMode = p.flags
                is PcPresses -> onPcPresses?.invoke(p.held)
                is Rumble -> onRumble?.invoke(p)
                else -> Unit // ANNOUNCE was handled already
            }
        }
        if (changed) publishState()
    }

    private fun onPong(p: Pong) {
        val t4 = WifiPump.phoneUs()
        val changed = clock.add(p.t1, p.t2, p.t3, t4)
        if (!clock.hasSample) return
        // Every sample: the offset follows the clocks' drift (ClockSync), so LINK_INFO, the PC gyro tail and
        // PHONE_STATS always carry the current one; a big change is sent at once.
        clockOffsetUs = clock.offsetUs
        rttMinUs = clock.rttMinUs
        pump.clockOffsetUs = clock.offsetUs
        pump.clockRttMinUs = clock.rttMinUs
        pump.clockRttTypUs = clock.rttTypUs
        pump.clockDriftPpb = clock.driftPpb
        pump.pongs++
        if (changed) pump.requestLinkInfo()
    }


    // ---- USB: the direct cable (accessory mode) or USB tethering ----

    /**
     * Once a second: notices the direct cable, USB tethering or the phone's own hotspot come and go.
     * While the session runs over Wi-Fi, a probe sends DISCOVER on it; when the session's PC answers
     * there, the link moves to it ([useUsb]). Pulling the cable, the hotspot going off or the PC going
     * silent there moves it back.
     */
    private fun usbTick(nowMs: Long) {
        if (nowMs >= nextUsbCheckMs) {
            nextUsbCheckMs = nowMs + USB_CHECK_MS
            // The cable only with a cable to a computer; tethering and the hotspot by interface.
            val wifiIf = binder.interfaceName
            // The cable is used only while the PC answers on it: when the companion has it off, the cable
            // still shows but nobody answers, and tethering or the hotspot must not wait behind it.
            val cable = if (usbCabled && !cableRefused) accessory.poll() else null
            // Not during the USB back-off either: the probe sends no DISCOVER then, so no PC could answer.
            if (cable == null || usbHostAddr != null || nowMs < usbBackoffUntilMs) cableQuietSinceMs = 0L
            else if (cableQuietSinceMs == 0L) cableQuietSinceMs = nowMs
            val quiet = cable != null && !usbActive && cableQuietSinceMs != 0L && nowMs - cableQuietSinceMs >= CABLE_QUIET_MS
            if (quiet) {
                Log.i(TAG, "no PC answers on the cable: left alone until it is plugged in again or the PC turns it on")
                cableRefused = true
                cableQuietSinceMs = 0L
                accessory.close()
            }
            val t = cable?.takeIf { !quiet }
                ?: UsbTether.find(wifiIf, hotspot = wifiIf != null || binder.network == null, tethered = tethered)
            if (t != usb) {
                if (usbActive) useWifi()
                closeUsb()
                usb = t
                if (t != null) openProbe(t)
                publishState()
            }
        }
        val f = session
        if (usbActive) {
            // Silent over USB for a while: the PC may not take it (firewall); Wi-Fi again for now.
            if (f?.status == SessionStatus.HOST_SILENT) {
                if (usbSilentSinceMs == 0L) usbSilentSinceMs = nowMs
                if (nowMs - usbSilentSinceMs >= USB_SILENT_MS) {
                    usbBackoffUntilMs = nowMs + USB_BACKOFF_MS
                    useWifi()
                }
            } else usbSilentSinceMs = 0L
            return
        }
        if (usbProbe == null || usb == null || nowMs < usbBackoffUntilMs) return
        // Moves a running session there once its PC answered there.
        val host = sessionHostId
        val addr = usbHostAddr
        if (f != null && f.isRunning && host != null && host == usbHostId && addr != null) {
            useUsb(addr)
            return
        }
        // DISCOVER there with or without a session: with the phone's Wi-Fi off, its default network is
        // mobile data and the main socket's broadcasts never reach the hotspot or the tether.
        if (nowMs >= nextUsbProbeMs) {
            nextUsbProbeMs = nowMs + USB_PROBE_MS
            val n = WireCodec.encodeDiscover(Discover(Crypto.randomBytes(4).getI32(0), store.phoneId), txBuf)
            probeSend(txBuf, n)
        }
    }

    private fun probeSend(bytes: ByteArray, len: Int) {
        val probe = usbProbe ?: return
        val u = usb ?: return
        try {
            probe.send(ByteBuffer.wrap(bytes, 0, len), u.target)
        } catch (e: IOException) {
            Log.d(TAG, "USB probe failed: ${e.message}")
        }
    }

    private fun openProbe(t: UsbTetherInfo) {
        usbProbe = try {
            DatagramChannel.open().apply {
                configureBlocking(false)
                socket().broadcast = true
                bind(InetSocketAddress(t.address, 0))
            }
        } catch (e: IOException) {
            Log.w(TAG, "no USB probe socket", e)
            null
        }
        nextUsbProbeMs = 0L
        allowCableSenders()
    }

    /** The direct cable takes datagrams only from this link's own sockets, not from other apps ([AccessoryBridge.allowFrom]). */
    private fun allowCableSenders() {
        val probe = usbProbe?.let { p -> runCatching { (p.localAddress as? InetSocketAddress)?.port }.getOrNull() } ?: 0
        accessory.allowFrom(wifiSocket?.localPort ?: 0, probe, usbSocket?.localPort ?: 0)
    }

    /** Reads the probe's answers without waiting: ANNOUNCEs (the PC that answered and its USB address) and pairing's. */
    private fun pollUsbProbe() {
        val nowMs = SystemClock.elapsedRealtime()
        val probe = usbProbe ?: return
        while (true) {
            usbProbeBuf.clear()
            val from = try {
                probe.receive(usbProbeBuf) as? InetSocketAddress
            } catch (e: IOException) {
                null
            } ?: return
            val len = usbProbeBuf.position()
            if (onPairingDatagram(WireCodec.classify(usbProbeBuf.array(), len), usbProbeBuf.array(), len, from, nowMs)) {
                if (usbProbe !== probe) return // paired: the link moved on
                continue
            }
            val a = WireCodec.decodePlain(usbProbeBuf.array(), len) as? Announce ?: continue
            usbHostId = a.hostId.toHex()
            usbHostAddr = from
            onAnnounce(a, from, nowMs, viaUsb = true)
        }
    }

    /** The session goes over USB to the PC at [addr]: its own socket on the tether, a fresh HELLO there. */
    private fun useUsb(addr: InetSocketAddress) {
        val u = usb ?: return
        val s = try {
            DatagramSocket(InetSocketAddress(u.address, 0)).apply {
                broadcast = true
                trafficClass = Wire.DSCP_TRAFFIC_CLASS
                sendBufferSize = SEND_BUFFER
                soTimeout = RX_TIMEOUT_MS
            }
        } catch (e: SocketException) {
            Log.w(TAG, "no USB socket", e)
            usbBackoffUntilMs = SystemClock.elapsedRealtime() + USB_BACKOFF_MS
            return
        }
        usbProbe?.let { runCatching { it.close() } }
        usbProbe = null
        usbSocket = s
        allowCableSenders()
        usbActive = true
        usbDirect = u.direct
        usbHotspot = u.hotspot
        usbEthernet = u.ethernet
        usbSilentSinceMs = 0L
        socket = s
        // The live Wi-Fi session keeps sending on the Wi-Fi socket until the USB one's WELCOME; meanwhile
        // the receive loop waits on USB only briefly between reads of the Wi-Fi socket ([drainWifi]).
        usbPending = live != null
        if (usbPending) runCatching { s.soTimeout = PENDING_RX_TIMEOUT_MS }
        if (!usbPending) pump.useSocket(s)
        session?.let { f ->
            f.hostAddr?.let { wifiHostAddr = it }
            handleSessionOuts(f.moveTo(addr, SystemClock.elapsedRealtime()))
        }
        publishState()
    }

    /** Back to Wi-Fi: the Wi-Fi socket again, the PC found there afresh, the probe looking at USB again. */
    private fun useWifi() {
        val w = wifiSocket ?: return
        usbActive = false
        usbPending = false
        usbDirect = false
        usbHotspot = false
        usbEthernet = false
        socket = w
        pump.useSocket(w)
        if (live != null) locks.acquire()
        usbSocket?.close()
        usbSocket = null
        allowCableSenders()
        usbHostId = null
        usbHostAddr = null
        // A fresh ANNOUNCE first, else where the PC was on Wi-Fi before USB, else its stored address.
        val id = sessionHostId
        val addr = id?.let { foundMap[it] }?.takeIf { !it.viaUsb }?.let {
            runCatching { InetSocketAddress(InetAddress.getByName(it.address), it.port) }.getOrNull()
        } ?: wifiHostAddr ?: id?.let { store.find(it) }?.let { st ->
            st.lastAddr?.let { ip -> runCatching { InetSocketAddress(InetAddress.getByName(ip), st.lastPort) }.getOrNull() }
        }
        wifiHostAddr = null
        session?.let { handleSessionOuts(it.moveTo(addr, SystemClock.elapsedRealtime())) }
        usb?.let { if (usbProbe == null) openProbe(it) }
        publishState()
    }

    private fun closeUsb() {
        usbProbe?.let { runCatching { it.close() } }
        usbProbe = null
        usbSocket?.close()
        usbSocket = null
        usbActive = false
        usbPending = false
        usbDirect = false
        usbHotspot = false
        usbEthernet = false
        usbHostId = null
        usbHostAddr = null
        // Closed ports leave the list, so another app can't bind one and send down the cable.
        allowCableSenders()
    }

    private fun onNetworkChanged() {
        nextScanMs = 0L // look around the new network at once
        // What was found on the old network is asked again: its addresses may not be reached any more.
        if (foundMap.values.removeAll { !it.viaUsb }) {
            foundSeen.keys.retainAll(foundMap.keys)
            publishFound()
        }
        // Over USB a Wi-Fi change does not matter.
        if (!usbActive) session?.let { handleSessionOuts(it.reconnect(SystemClock.elapsedRealtime())) }
        publishState()
    }

    /** The Wi-Fi network's addresses arrived: a session reaching the PC through a detour looks for it here. */
    private fun preferDirect() {
        if (!usbActive) session?.let { handleSessionOuts(it.preferDirect()) }
    }

    /**
     * Whether [addr] is on the Wi-Fi network's own subnet. Over USB, or while the subnet isn't known, every
     * address counts as direct, so nothing moves.
     */
    private fun onLink(addr: InetSocketAddress): Boolean {
        val subnets = binder.subnets
        return usbActive || subnets.isEmpty() || NetAddresses.onSubnet(addr.address ?: return true, subnets)
    }

    /** The PC's RUMBLE: the game's rumble on the virtual controller, or a notice buzz. Called on the link's thread. */
    @Volatile var onRumble: ((Rumble) -> Unit)? = null

    /** Debugging is on: LINK_INFO asks the PC to keep its debug log too ([LinkInfoFlags.DEBUG_TRACE]). */
    @Volatile var debugTrace = false

    /** Diagnostics is on: the send thread times each gyro sample's way out ([com.oleroma.gyrophone.core.debug.GyroTiming]); null: nothing is timed. */
    var gyroTiming: com.oleroma.gyrophone.core.debug.GyroTiming?
        get() = pump.gyroTiming
        set(v) { pump.gyroTiming = v }

    /** Diagnostics' per-packet record of the STATEs sent (null while it is off). */
    var flight: com.oleroma.gyrophone.core.debug.FlightRing?
        get() = pump.flight
        set(v) { pump.flight = v }

    /**
     * Diagnostics file fetch ([com.oleroma.gyrophone.runtime.LogFileServer]): the log key of the live session when its id
     * is [sessionId], or null (no session, or another one).
     */
    fun logFileKey(sessionId: Int): ByteArray? {
        val s = live ?: return null
        if (s.sessionId != sessionId) return null
        return com.oleroma.gyrophone.core.net.LogFileWire.logKey(s.kPH, s.sessionId)
    }

    /** Bumped by [requestDebugSave]; LINK_INFO carries its low bits so the PC saves when they change. */
    @Volatile private var debugSaves = 0

    /** Asks the PC to save its last 3 minutes of debug log now, next to the phone's recording. */
    fun requestDebugSave() {
        debugSaves++
        pump.requestLinkInfo()
    }

    /** For a debug recording: the phone clock now (us) and the offset that turns it into the PC's, or null before a clock sample. */
    fun debugClock(): Pair<Long, Long>? = if (rttMinUs < 0) null else WifiPump.phoneUs() to clockOffsetUs

    /** Pump thread: LINK_INFO for the PC's latency statistics, once a clock sample exists. */
    private fun buildLinkInfo(): LinkInfo? {
        val rtt = rttMinUs
        if (rtt < 0) return null
        val usbNow = usbActive
        val info = if (usbNow) WifiRadioInfo() else binder.info
        return LinkInfo(
            clockOffsetUs = clockOffsetUs,
            rttMinUs = rtt.coerceAtMost(0xFFFF_FFFFL).toInt(),
            sendRateHz = pump.rateHz,
            rssiDbm = (info.rssiDbm ?: 0).coerceIn(-128, 127),
            band = info.band,
            linkMbps = (info.linkMbps ?: 0).coerceIn(0, 0xFFFF),
            freqMhz = (info.freqMhz ?: 0).coerceIn(0, 0xFFFF),
            flags = (if (locks.held) LinkInfoFlags.LOW_LATENCY_LOCK_HELD else 0) or (if (usbNow && !usbHotspot && !usbEthernet) LinkInfoFlags.USB else 0) or
                (if (usbNow && usbEthernet) LinkInfoFlags.ETHERNET else 0) or
                (if (usbNow && usbDirect) LinkInfoFlags.USB_DIRECT else 0) or
                (if (debugTrace) LinkInfoFlags.DEBUG_TRACE or LinkInfoFlags.debugSave(debugSaves) else 0),
            path = when {
                !usbNow -> LinkPath.WIFI
                usbEthernet -> LinkPath.ETHERNET
                usbHotspot -> LinkPath.HOTSPOT
                usbDirect -> LinkPath.USB_DIRECT
                else -> LinkPath.USB_TETHER
            },
        )
    }

    private fun publishState() {
        if (!running) return
        val pf = pairFlow
        val pv = _pairing.value
        val f = session
        _state.value = when {
            pf != null && pv != null -> LinkState.Pairing(sasOf(pv.state), pv.hostName)
            f != null -> when (f.status) {
                SessionStatus.LIVE -> LinkState.Connected(sessionHostName, radioDetail())
                SessionStatus.HOST_SILENT -> LinkState.HostSilent(sessionHostName)
                SessionStatus.NOT_PAIRED -> LinkState.Failed(
                    if (sessionKeyId != null) "$sessionHostName no longer has this phone's key. Run update.cmd or pair with a code"
                    else "$sessionHostName no longer knows this phone. On the PC choose Pair new phone, then pair again",
                )
                SessionStatus.VERSION_MISMATCH -> LinkState.Failed("Update GyroPhone / the PC app")
                SessionStatus.REPLACED -> LinkState.Failed("Another phone took over $sessionHostName")
                SessionStatus.FORGOTTEN -> LinkState.Failed("$sessionHostName forgot this phone. On the PC choose Pair new phone, then pair again")
                SessionStatus.IDLE, SessionStatus.CONNECTING, SessionStatus.DISCOVERING, SessionStatus.HOST_EXITED ->
                    LinkState.Connecting(sessionHostName)
            }
            binder.network == null && usb == null -> LinkState.Failed("Not connected to Wi-Fi or a USB cable")
            else -> LinkState.Searching
        }
    }

    /** An activity of ours is visible (a foreground service alone does not count). */
    private fun appOnScreen(): Boolean {
        val info = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(info)
        return info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    /**
     * For a Diagnostics save (any thread, only at Save, never on the input path): how the phone reaches the PC now,
     * in words. Router or PC hotspot is told by the network's gateway: on the PC's own hotspot (or a cable to the PC)
     * the PC is the gateway. "router Wi-Fi · network Home · 5 GHz ch 36 · Wi-Fi 6 · -41 dBm · 1201 Mbps · PC 192.168.1.20 · phone wlan0 192.168.1.31"
     */
    fun connectionLine(): String {
        val f = live
        val pc = (f?.hostAddr ?: session?.hostAddr)?.address
        val u = if (usbActive) usb else null
        val cm = appContext.getSystemService(ConnectivityManager::class.java)
        val parts = ArrayList<String>(8)
        if (u != null) {
            val pcGateway = gatewayIs(cm, u.name, pc)
            parts += when {
                u.hotspot -> "phone hotspot (the PC joined the phone's Wi-Fi hotspot)"
                u.ethernet -> when (pcGateway) {
                    true -> "cable to PC (Ethernet adapter on the phone)"
                    false -> "cable to router (Ethernet adapter on the phone)"
                    null -> "Ethernet cable (adapter on the phone; router or PC unknown)"
                }
                u.direct -> "cable to PC (USB direct)"
                else -> "cable to PC (USB tethering)"
            }
        } else {
            val net = binder.network
            val info = binder.info
            if (net == null) parts += "no Wi-Fi network"
            else {
                val iface = binder.interfaceName
                parts += when (gatewayIs(cm, iface, pc)) {
                    true -> "PC hotspot"
                    false -> "router Wi-Fi"
                    null -> "Wi-Fi (router or PC hotspot unknown)"
                }
                parts += "network " + (info.ssid ?: "name hidden by Android (GP has no location access)")
                if (info.band != 0) parts += "${info.band} GHz" + (wifiChannel(info.freqMhz)?.let { " ch $it" } ?: "")
                info.wifiGeneration?.let { parts += "Wi-Fi $it" }
                info.rssiDbm?.let { parts += "$it dBm" }
                info.linkMbps?.let { parts += "$it Mbps" }
            }
        }
        parts += "PC " + (pc?.hostAddress ?: "not connected")
        val ifName = u?.name ?: binder.interfaceName
        val own = u?.address ?: ifName?.let { name ->
            runCatching { java.net.NetworkInterface.getByName(name)?.inetAddresses?.toList()?.firstOrNull { it is java.net.Inet4Address } }.getOrNull()
        }
        if (ifName != null) parts += "phone ${if (u?.direct == true) "cable" else ifName} ${own?.hostAddress ?: ""}".trimEnd()
        return parts.joinToString(" · ")
    }

    /** The default gateway of the network on [iface] is [pc] (true), is another address (false), or unknown (null). */
    private fun gatewayIs(cm: ConnectivityManager?, iface: String?, pc: InetAddress?): Boolean? {
        if (cm == null || iface == null || pc == null || pc.isLoopbackAddress) return null
        @Suppress("DEPRECATION")
        val lp = runCatching { cm.allNetworks.mapNotNull { cm.getLinkProperties(it) }.firstOrNull { it.interfaceName == iface } }.getOrNull()
            ?: return null
        val gw = lp.routes.firstOrNull { it.isDefaultRoute && it.gateway is java.net.Inet4Address && !it.gateway!!.isAnyLocalAddress }?.gateway
            ?: return null
        return gw == pc
    }

    /** "5 GHz · 1201 Mbps · −51 dBm", leaving out what is unknown. */
    private fun radioDetail(): String {
        if (usbActive) return if (usbHotspot) "phone hotspot" else if (usbEthernet) "Ethernet" else if (usbDirect) "USB cable" else "USB tethering"
        val info = binder.info
        val parts = ArrayList<String>(3)
        if (info.band != 0) parts.add("${info.band} GHz")
        info.linkMbps?.let { parts.add("$it Mbps") }
        info.rssiDbm?.let { parts.add("${it.toString().replace('-', '−')} dBm") }
        return parts.joinToString(" · ")
    }

    private fun phoneName(): String =
        Settings.Global.getString(appContext.contentResolver, Settings.Global.DEVICE_NAME)?.takeIf { it.isNotBlank() }
            ?: Build.MODEL

    companion object {
        private const val TAG = "WifiLink"
        private const val RX_TIMEOUT_MS = 50
        private const val RX_JOIN_MS = 300L

        /** The USB socket's receive wait while the session still runs on Wi-Fi ([usbPending]): Wi-Fi replies wait at most this. */
        private const val PENDING_RX_TIMEOUT_MS = 5
        private const val SEND_BUFFER = 8192
        private const val REFRESH_MS = 1000L
        private const val UNKNOWN_LATENCY = -1 // 0xFFFFFFFF
        private const val MAX_KEY_DISCOVERS = 4
        private const val KEY_AUTO_CONNECT = "keyAutoConnect"
        private const val KEY_PC_KEY_LABELS = "pcKeyLabels"
        /** When a key session last came up (wall clock ms), to compare with [StoredHost.lastUsedMs]. */
        private const val KEY_LAST_KEY_USED = "lastKeyUsedMs"
        private const val KEY_RESCAN_MS = 2000L
        /** How often USB tethering is looked for, and the PC on it. */
        private const val USB_CHECK_MS = 1000L
        private const val USB_PROBE_MS = 1000L
        /** Silent this long over USB: back to Wi-Fi, and USB is not tried again for [USB_BACKOFF_MS]. */
        private const val USB_SILENT_MS = 3000L
        private const val USB_BACKOFF_MS = 30_000L
        /** The direct cable with no PC answering this long: left alone ([cableRefused]). */
        private const val CABLE_QUIET_MS = 3000L
        /** How long the rx thread waits for the pump's goodbye on the USB socket. */
        private const val GOODBYE_WAIT_MS = 50L
        /** The sticky broadcast for a USB cable to a computer (hidden in UsbManager), and its extra. */
        private const val ACTION_USB_STATE = "android.hardware.usb.action.USB_STATE"
        private const val EXTRA_USB_CONNECTED = "connected"
        /** Android's sticky tether state broadcast (hidden in TetheringManager), and its extra of the interfaces tethered now. */
        private const val ACTION_TETHER_STATE_CHANGED = "android.net.conn.TETHER_STATE_CHANGED"
        private const val EXTRA_ACTIVE_TETHER = "tetherArray"

        private fun tetheredOf(intent: Intent): Set<String>? = intent.getStringArrayListExtra(EXTRA_ACTIVE_TETHER)?.toSet()
        /** After a QR code pairing, how long to wait for the PC to answer a key DISCOVER. */
        private const val QR_CONNECT_WAIT_MS = 5000L
        /** When a PC answered several key DISCOVERs, the most useful answer wins. */
        private val KEY_STATUS_ORDER = listOf(KeyStatus.READY, KeyStatus.PC_LACKS_PHONE, KeyStatus.PHONE_LACKS_PC)
        private val LIMITED_BROADCAST: InetAddress =
            InetAddress.getByAddress(byteArrayOf(-1, -1, -1, -1))

        private fun sasOf(s: PairState): String? = when (s) {
            is PairState.GotHost -> PairingMath.formatSas(s.sas)
            is PairState.AwaitUser -> PairingMath.formatSas(s.sas)
            is PairState.Confirming -> PairingMath.formatSas(s.sas)
            else -> null
        }

        /** The Wi-Fi channel of a centre frequency, or null. */
        fun wifiChannel(mhz: Int?): Int? = mhz?.let { com.oleroma.gyrophone.core.debug.WifiReading.channel(it) }

        private fun PairState.isFinished(): Boolean = this is PairState.Done || this is PairState.Failed
    }
}

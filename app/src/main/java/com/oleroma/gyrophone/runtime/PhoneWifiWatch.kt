package com.oleroma.gyrophone.runtime

import android.content.Context
import android.net.wifi.WifiManager
import com.oleroma.gyrophone.core.debug.WifiReading
import com.oleroma.gyrophone.core.debug.WifiWatchLog
import java.util.concurrent.Executor

/**
 * Diagnostics' view of the phone's Wi-Fi ([WifiWatchLog]): a reading once a second from [sample] (signal, channel,
 * send and receive speed) and a line each time Android reports a finished Wi-Fi scan, whoever asked for it.
 * Only while Diagnostics is on ([start] to [stop]); it only listens and reads what Android already has, so it never
 * starts a scan or polls the radio. Needs only ACCESS_WIFI_STATE (no location: Android hides the network's name
 * and the access point's address, which aren't read).
 *
 * Android refreshes the connection's signal and speeds about every 3 s while the screen is on, so a reading can be
 * up to that old.
 */
class PhoneWifiWatch(context: Context) {
    private val wm = context.applicationContext.getSystemService(WifiManager::class.java)
    @Volatile private var log: WifiWatchLog? = null

    private val scans = object : WifiManager.ScanResultsCallback() {
        override fun onScanResultsAvailable() {
            log?.scanDone(System.nanoTime())
        }
    }

    /** Starts the watch, writing its events with [note]. */
    fun start(note: (String) -> Unit) {
        if (log != null) return
        log = WifiWatchLog(note)
        // Run right on the binder thread that brings the news: it only notes a line.
        runCatching { wm?.registerScanResultsCallback(Executor { it.run() }, scans) }
            .onFailure { note("wifi scans can't be watched: ${it.javaClass.simpleName}") }
    }

    fun stop() {
        if (log == null) return
        runCatching { wm?.unregisterScanResultsCallback(scans) }
        log = null
    }

    /** Once a second on the diagnostics thread: the Wi-Fi reading's text for the link line, null when not on Wi-Fi. */
    fun sample(): String? = log?.reading(read())

    /** Scans reported since [start], or null when the watch is off. */
    val scanCount: Int? get() = log?.scanCount

    /** The location setting "Wi-Fi scanning" (scans even with Wi-Fi off), or null when unknown. */
    @Suppress("DEPRECATION")
    fun scanningAlwaysOn(): Boolean? = runCatching { wm?.isScanAlwaysAvailable }.getOrNull()

    /** Android's copy of the connection (a binder call, no radio work), or null when on no Wi-Fi network. */
    @Suppress("DEPRECATION")
    private fun read(): WifiReading? {
        val wi = runCatching { wm?.connectionInfo }.getOrNull() ?: return null
        // No frequency: not on a network.
        if (wi.frequency <= 0) return null
        return WifiReading(
            rssiDbm = wi.rssi.takeIf { it in (INVALID_RSSI + 1) until 0 },
            txMbps = wi.txLinkSpeedMbps.takeIf { it > 0 },
            rxMbps = wi.rxLinkSpeedMbps.takeIf { it > 0 },
            freqMhz = wi.frequency,
        )
    }

    private companion object {
        /** What WifiInfo reports for no signal. */
        const val INVALID_RSSI = -127
    }
}

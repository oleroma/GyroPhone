package com.oleroma.gyrophone.core.debug

import java.util.Locale

/** One reading of the phone's Wi-Fi link while it is on a network; null fields are unknown. */
data class WifiReading(
    val rssiDbm: Int?,
    val txMbps: Int?,
    val rxMbps: Int?,
    val freqMhz: Int,
) {
    /** "5 GHz ch 108 -37 dBm · send 866 / receive 780 Mbps". */
    fun text(): String = buildString {
        append(placeText(freqMhz))
        rssiDbm?.let { append(" $it dBm") }
        if (txMbps != null || rxMbps != null) append(" · send ${txMbps ?: "?"} / receive ${rxMbps ?: "?"} Mbps")
    }

    companion object {
        /** Band and channel of a centre frequency: "5 GHz ch 108", or "5180 MHz" when the channel isn't known. */
        fun placeText(freqMhz: Int): String {
            val band = when (freqMhz) {
                in 2400..2500 -> "2.4 GHz"
                in 4900..5900 -> "5 GHz"
                in 5925..7125 -> "6 GHz"
                else -> null
            }
            val ch = channel(freqMhz)
            return if (band != null && ch != null) "$band ch $ch" else "$freqMhz MHz"
        }

        /** The Wi-Fi channel of a centre frequency, or null. */
        fun channel(freqMhz: Int): Int? = when (freqMhz) {
            in 2412..2472 -> (freqMhz - 2407) / 5
            2484 -> 14
            in 5160..5885 -> (freqMhz - 5000) / 5
            in 5955..7115 -> (freqMhz - 5950) / 5
            else -> null
        }
    }
}

/**
 * Diagnostics' Wi-Fi watch: turns the phone's Wi-Fi readings (once a second, on the diagnostics thread) and the
 * scans Android reports finishing (on a binder thread) into lines, so each stall in a save can be matched to what
 * the phone's Wi-Fi was doing. It only observes: nothing here asks the radio for anything.
 *
 * Events go to [note]: a scan finishing (with the time since the last one), the channel changing (a roam to
 * another access point or the router moving channel), the phone leaving and rejoining Wi-Fi. [reading] returns
 * the reading's text for the link line. Times are nanoseconds of one clock. Thread-safe.
 */
class WifiWatchLog(private val note: (String) -> Unit) {
    private var last: WifiReading? = null
    /** At least one reading came, so a "connected" line means rejoining, not the first look. */
    private var seen = false
    private var lastScanNanos = 0L
    private var scans = 0

    /** Scans reported since the watch started. */
    val scanCount: Int @Synchronized get() = scans

    /** A reading [r], or null when the phone is on no Wi-Fi network. Returns the text for the link line. */
    @Synchronized
    fun reading(r: WifiReading?): String? {
        val before = last
        last = r
        val wasSeen = seen
        seen = true
        when {
            r == null && before != null -> note("wifi: left the network")
            r == null -> {}
            before == null && wasSeen -> note("wifi: joined " + r.text())
            before != null && before.freqMhz != r.freqMhz ->
                note("wifi channel changed: ${WifiReading.placeText(before.freqMhz)} → ${WifiReading.placeText(r.freqMhz)} (roam, or the router moved)")
        }
        return r?.text()
    }

    /** Android reported a finished Wi-Fi scan (any app's or the system's) at [nanos]. */
    @Synchronized
    fun scanDone(nanos: Long) {
        scans++
        val gap = if (scans > 1) String.format(Locale.US, " · %.1f s since the last", (nanos - lastScanNanos) / 1e9) else ""
        lastScanNanos = nanos
        note("wifi scan finished$gap" + (last?.let { " · on " + WifiReading.placeText(it.freqMhz) } ?: ""))
    }
}

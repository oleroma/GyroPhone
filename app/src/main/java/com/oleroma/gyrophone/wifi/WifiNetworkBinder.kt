package com.oleroma.gyrophone.wifi

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.ScanResult
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.util.Log
import com.oleroma.gyrophone.core.net.NetAddresses
import com.oleroma.gyrophone.core.net.NetworkStack
import java.io.IOException
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress

/** The phone's Wi-Fi radio as last reported; null fields are unknown. */
data class WifiRadioInfo(
    val rssiDbm: Int? = null,
    val linkMbps: Int? = null,
    val freqMhz: Int? = null,
    /** The network's name, or null when Android hides it (it shows it only to apps with location access). */
    val ssid: String? = null,
    /** 4, 5, 6 or 7 (Wi-Fi 4 = 802.11n … Wi-Fi 7 = 802.11be), null if unknown or older. */
    val wifiGeneration: Int? = null,
) {
    /** 2, 5 or 6 (GHz), 0 if unknown. */
    val band: Int get() = when (freqMhz) {
        null -> 0
        in 2400..2500 -> 2
        in 4900..5900 -> 5
        in 5925..7125 -> 6
        else -> 0
    }
}

/**
 * Tracks the Wi-Fi network and binds the link's socket to it, so LAN and broadcast traffic
 * leaves through Wi-Fi even when the default network is mobile data. [onChanged] runs (on a
 * ConnectivityManager thread) when the network or its IPv4 addresses change, so the link can
 * rebind and send a fresh HELLO. [onAddresses] runs when a new network's addresses arrive, which
 * Android reports after the network itself, so the link can check whether its PC address is direct.
 */
class WifiNetworkBinder(
    context: Context,
    private val onChanged: () -> Unit,
    /** The network's addresses ([subnets]) became known after [onChanged] already ran for it. */
    private val onAddresses: () -> Unit,
) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)

    /** What is known about one Wi-Fi network. */
    private data class Known(
        val info: WifiRadioInfo = WifiRadioInfo(),
        val broadcast: InetAddress? = null,
        val subnets: List<Pair<InetAddress, Int>> = emptyList(),
        val interfaceName: String? = null,
        /** The IPv4 addresses at the last callback ([NetAddresses.ipv4Key]); null until the first one. */
        val addresses: String? = null,
    )

    /**
     * Every Wi-Fi network that is up. A phone can have two for a while (dual Wi-Fi, or Android trying
     * another one); when the one in use goes, the other takes over.
     */
    private val networks = NetworkStack<Network, Known>(Known())

    val network: Network? get() = networks.current
    val info: WifiRadioInfo get() = networks.state.info
    /** The subnet-directed broadcast address of the Wi-Fi network (e.g. 192.168.1.255). */
    val broadcast: InetAddress? get() = networks.state.broadcast

    /** The Wi-Fi network's IPv4 addresses with prefix lengths: what the phone reaches without a router. Empty: not known. */
    val subnets: List<Pair<InetAddress, Int>> get() = networks.state.subnets

    /** The Wi-Fi network's interface (e.g. wlan0), so the phone's own hotspot isn't mistaken for it. */
    val interfaceName: String? get() = networks.state.interfaceName

    @Volatile private var socket: DatagramSocket? = null
    private var registered = false

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val changed = networks.available(network)
            bind()
            if (changed) onChanged()
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            val wi = caps.transportInfo as? WifiInfo ?: return
            val tx = wi.txLinkSpeedMbps
            val info = WifiRadioInfo(
                rssiDbm = wi.rssi.takeIf { it > -127 && it < 0 },
                linkMbps = (if (tx > 0) tx else wi.linkSpeed).takeIf { it > 0 },
                freqMhz = wi.frequency.takeIf { it > 0 },
                ssid = ssidOf(wi.ssid),
                wifiGeneration = when (wi.wifiStandard) {
                    ScanResult.WIFI_STANDARD_11N -> 4
                    ScanResult.WIFI_STANDARD_11AC -> 5
                    ScanResult.WIFI_STANDARD_11AX -> 6
                    ScanResult.WIFI_STANDARD_11BE -> 7
                    else -> null
                },
            )
            networks.update(network, networks.stateOf(network).copy(info = info))
        }

        override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) {
            val all = lp.linkAddresses.map { it.address to it.prefixLength }
            val old = networks.stateOf(network)
            val now = old.copy(
                broadcast = directedBroadcast(lp),
                subnets = all.filter { it.first is Inet4Address },
                interfaceName = lp.interfaceName,
                addresses = NetAddresses.ipv4Key(all),
            )
            networks.update(network, now)
            if (network != networks.current) return
            when {
                old.addresses == null -> onAddresses()
                old.addresses != now.addresses -> {
                    bind()
                    onChanged()
                }
            }
        }

        override fun onLost(network: Network) {
            if (!networks.lost(network)) return
            bind() // the socket was on the network that went: on to the one still up, if any
            onChanged()
        }
    }

    fun register(socket: DatagramSocket) {
        this.socket = socket
        if (registered || cm == null) return
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            // A LAN router without internet access is still a fine place for the PC.
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        try {
            cm.registerNetworkCallback(request, callback)
            registered = true
        } catch (e: RuntimeException) {
            Log.w(TAG, "network callback refused", e)
        }
    }

    fun unregister() {
        if (registered) runCatching { cm?.unregisterNetworkCallback(callback) }
        registered = false
        socket = null
        networks.clear()
    }

    private fun bind() {
        val n = network ?: return
        val s = socket ?: return
        try {
            n.bindSocket(s)
        } catch (e: IOException) {
            Log.w(TAG, "could not bind the socket to Wi-Fi", e)
        }
    }

    private fun directedBroadcast(lp: LinkProperties): InetAddress? {
        for (la in lp.linkAddresses) {
            val a = la.address as? Inet4Address ?: continue
            val prefix = la.prefixLength
            if (prefix !in 1..30) continue
            val b = a.address
            val ip = ((b[0].toInt() and 0xFF) shl 24) or ((b[1].toInt() and 0xFF) shl 16) or
                ((b[2].toInt() and 0xFF) shl 8) or (b[3].toInt() and 0xFF)
            val host = -1 ushr prefix
            val bc = ip or host
            return InetAddress.getByAddress(
                byteArrayOf((bc ushr 24).toByte(), (bc ushr 16).toByte(), (bc ushr 8).toByte(), bc.toByte()),
            )
        }
        return null
    }

    companion object {
        private const val TAG = "WifiNetworkBinder"

        /** "Home" from "\"Home\"", null for the hidden name Android gives apps without location access. */
        fun ssidOf(raw: String?): String? {
            if (raw == null || raw == WifiManager.UNKNOWN_SSID || raw.isBlank()) return null
            return if (raw.length >= 2 && raw.startsWith('"') && raw.endsWith('"')) raw.substring(1, raw.length - 1) else raw
        }
    }
}

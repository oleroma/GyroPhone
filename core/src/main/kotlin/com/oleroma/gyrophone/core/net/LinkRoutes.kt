package com.oleroma.gyrophone.core.net

import java.net.InetSocketAddress

/** The way a packet leaves the phone. */
enum class LinkVia {
    /** The Wi-Fi network. */
    WIFI,
    /** The direct link next to it: the USB cable, USB tethering, Ethernet or the phone's own hotspot. */
    SIDE,
}

/** What the phone's link does on Wi-Fi while its session belongs to the side link, and which way pairing goes. Pure. */
object LinkRoutes {
    /**
     * PCs are looked for on Wi-Fi too: the session over the side link is down, so another PC, or the same one,
     * may answer only there. Never while it is up, so a session in use gets no extra work.
     */
    fun looksOnWifi(status: SessionStatus?): Boolean = status == null || !KeyTakeover.isUp(status)

    /**
     * A PC answered on Wi-Fi while the session belongs to the side link: the session goes back to Wi-Fi when
     * it is that PC's ([samePc]) and the PC had exited. If the PC answers on the side link too, it moves there again.
     */
    fun returnsToWifi(status: SessionStatus?, samePc: Boolean): Boolean = samePc && status == SessionStatus.HOST_EXITED

    /** A QR code's pairing packets go everywhere a PC may be: Wi-Fi's targets, and the side link's own ([side], null without one). */
    fun qrTargets(wifi: List<InetSocketAddress>, side: InetSocketAddress?): List<InetSocketAddress> = wifi + listOfNotNull(side)

    /** The way to a target of [qrTargets]: only [side] itself is on the side link. */
    fun qrVia(target: InetSocketAddress, side: InetSocketAddress?): LinkVia = if (target == side) LinkVia.SIDE else LinkVia.WIFI
}

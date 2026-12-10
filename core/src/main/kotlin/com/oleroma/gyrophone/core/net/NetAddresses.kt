package com.oleroma.gyrophone.core.net

import java.net.Inet4Address
import java.net.InetAddress

object NetAddresses {
    /**
     * The IPv4 addresses (with prefix lengths) of a network as one comparable key. IPv6 addresses
     * are left out: temporary addresses come and go while the IPv4 path the session uses stays.
     */
    fun ipv4Key(addresses: List<Pair<InetAddress, Int>>): String =
        addresses.filter { it.first is Inet4Address }
            .map { "${it.first.hostAddress}/${it.second}" }
            .sorted()
            .joinToString(",")

    /** Whether [addr] is on one of the IPv4 [subnets] (address and prefix length), so reached without a router. */
    fun onSubnet(addr: InetAddress, subnets: List<Pair<InetAddress, Int>>): Boolean {
        val a = addr as? Inet4Address ?: return false
        return subnets.any { (net, prefix) ->
            net is Inet4Address && prefix in 1..32 && (bits(a) xor bits(net)) and (-1 shl (32 - prefix)) == 0
        }
    }

    private fun bits(a: Inet4Address): Int =
        a.address.fold(0) { acc, b -> (acc shl 8) or (b.toInt() and 0xFF) }
}

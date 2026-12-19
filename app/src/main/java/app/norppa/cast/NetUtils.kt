package app.norppa.cast

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.URI

/** Addresses a cast receiver on the same LAN can reach us on, and we can reach it on. */
internal fun isLocalNetworkAddress(address: InetAddress): Boolean {
    if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress || address.isSiteLocalAddress) return true
    val bytes = address.address
    return address is Inet6Address && bytes.isNotEmpty() && (bytes[0].toInt() and 0xfe) == 0xfc
}

internal fun systemCastNetworkAddresses(): List<InetAddress> =
    runCatching {
        NetworkInterface
            .getNetworkInterfaces()
            ?.toList()
            .orEmpty()
            .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
            .flatMap { it.inetAddresses.toList() }
            .filter { isLocalNetworkAddress(it) && !it.isLoopbackAddress }
    }.getOrDefault(emptyList())

/**
 * The upstream URLs come from SoundCloud's own api-v2 answers, so the check is deliberately
 * permissive: https, no embedded credentials, no fragment. metrolist validates googlevideo
 * hosts strictly because those URLs are built locally; ours are handed to us.
 */
internal fun validatedStreamUrl(value: String): String {
    val uri = URI(value)
    require(uri.scheme.equals("https", true)) { "Stream URL must be https" }
    require(uri.userInfo == null && uri.fragment == null) { "Stream URL must not carry credentials or a fragment" }
    require(uri.host != null) { "Stream URL is missing a host" }
    return uri.toString()
}

/** Picks the address a receiver would use to reach us, preferring IPv4. */
internal fun resolveReceiverAddress(host: String): InetAddress {
    val cleanHost = host.substringBefore('%')
    val addresses = InetAddress.getAllByName(cleanHost)
    return addresses
        .filter { !it.isAnyLocalAddress && !it.isMulticastAddress }
        .minByOrNull { if (it is Inet4Address) 0 else 1 }
        ?: error("Cast receiver address unavailable for host=$host")
}

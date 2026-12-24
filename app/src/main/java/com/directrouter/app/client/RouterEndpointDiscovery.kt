package com.directrouter.app.client

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import com.directrouter.app.data.ValidationUtils
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket
import java.net.NetworkInterface
import java.util.Locale

/**
 * Resolves the DirectRouter host endpoint on the network the client is attached to.
 *
 * Why this exists: in native tethering mode Android picks the hotspot subnet itself
 * (PrivateAddressCoordinator rotates 192.168.x.0/24 prefixes, avoiding overlaps with the
 * upstream LAN), and Wi-Fi Direct uses 192.168.49.1 for the group owner. A client cannot
 * know in advance which one it will get, so instead of hard-coding an IP we derive the
 * gateway of the network we are joined to and verify it with a TCP probe.
 */
object RouterEndpointDiscovery {

    data class LocalAttachment(
        val localIpv4: String?,
        val prefixLength: Int?,
        val gatewayIpv4: String?,
        val interfaceName: String?,
    )

    /** Ordered candidate list, most likely first, de-duplicated and IPv4-validated. */
    fun candidates(attachment: LocalAttachment, rememberedIp: String? = null): List<String> {
        val out = LinkedHashSet<String>()

        attachment.gatewayIpv4?.let { addIfValid(out, it) }

        // Gateway derived from our own address: hotspot/DHCP servers always sit at .1
        // (192.168.43.1, 192.168.49.1, 10.x.0.1 ...), so a /24 or /16 tells us where to look.
        sameSubnetHost(attachment.localIpv4, attachment.prefixLength)?.let { addIfValid(out, it) }

        rememberedIp?.let { addIfValid(out, it) }

        // Last resort: the documented defaults (Wi-Fi Direct group owner, AOSP hotspot range).
        WELL_KNOWN_HOSTS.forEach { addIfValid(out, it) }
        return out.toList()
    }

    /**
     * Host address of the gateway implied by [localIp] and [prefixLength], assuming the
     * "x.y.z.1" convention for /24–/30 and "x.y.1.1" for /16–/23 used by Android tethering.
     * Returns null when the prefix is outside /16–/30 (including /31 and /32), when the
     * derived candidate falls outside the local CIDR, or when it equals [localIp].
     */
    fun sameSubnetHost(localIp: String?, prefixLength: Int?): String? {
        val ip = localIp?.trim().orEmpty()
        if (!ValidationUtils.isStrictIpv4(ip)) return null
        val prefix = prefixLength ?: return null
        if (prefix !in 16..30) return null
        val ipBits = ipv4ToInt(ip) ?: return null
        val octet0 = (ipBits ushr 24) and 0xFF
        val octet1 = (ipBits ushr 16) and 0xFF
        val octet2 = if (prefix >= 24) (ipBits ushr 8) and 0xFF else 1
        val candidate = "$octet0.$octet1.$octet2.1"
        if (candidate == ip) return null
        val candidateBits = ipv4ToInt(candidate) ?: return null
        val mask = (-1) shl (32 - prefix)
        return candidate.takeIf { (candidateBits and mask) == (ipBits and mask) }
    }

    private fun ipv4ToInt(ip: String): Int? {
        val octets = ip.split(".").mapNotNull { it.toIntOrNull() }
        if (octets.size != 4 || octets.any { it !in 0..255 }) return null
        return (octets[0] shl 24) or (octets[1] shl 16) or (octets[2] shl 8) or octets[3]
    }

    private fun addIfValid(target: MutableSet<String>, ip: String) {
        val clean = ip.trim()
        if (ValidationUtils.isStrictIpv4(clean) && !clean.startsWith("127.")) {
            target.add(clean)
        }
    }

    private val WELL_KNOWN_HOSTS = listOf(
        // Wi-Fi Direct group owner (AOSP default for p2p interfaces).
        "192.168.49.1",
        // AOSP legacy tethering range: 192.168.42.1 - 192.168.49.1.
        "192.168.43.1",
        "192.168.42.1",
    )

    /**
     * Reads the local attachment: active Wi-Fi/AP network gateway when the platform exposes
     * it, otherwise the first usable IPv4 of a Wi-Fi/P2P/hotspot-like interface.
     */
    fun describeLocalAttachment(context: Context): LocalAttachment {
        val cm = context.getSystemService(ConnectivityManager::class.java)

        val fromLinkProperties = runCatching { activeInfrastructureAttachment(cm) }.getOrNull()
        if (fromLinkProperties != null && fromLinkProperties.localIpv4 != null) {
            return fromLinkProperties
        }

        return interfaceScanAttachment() ?: LocalAttachment(
            localIpv4 = null,
            prefixLength = null,
            gatewayIpv4 = null,
            interfaceName = null,
        )
    }

    private fun activeInfrastructureAttachment(cm: ConnectivityManager?): LocalAttachment? {
        if (cm == null) return null
        @Suppress("DEPRECATION")
        val networks = cm.allNetworks
        for (network in networks) {
            val caps = cm.getNetworkCapabilities(network) ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
            val isWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            if (!isWifi) continue
            val lp = cm.getLinkProperties(network) ?: continue
            val attachment = fromLinkProperties(lp)
            if (attachment.localIpv4 != null) return attachment
        }
        return null
    }

    private fun fromLinkProperties(lp: LinkProperties): LocalAttachment {
        val local = lp.linkAddresses
            .mapNotNull { it.address as? Inet4Address }
            .firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }
        val prefixLength = lp.linkAddresses
            .firstOrNull { (it.address as? Inet4Address) == local }
            ?.prefixLength
        val gateway = lp.routes
            .filter { it.isDefaultRoute && it.gateway is Inet4Address }
            .mapNotNull { it.gateway as? Inet4Address }
            .firstOrNull()
        return LocalAttachment(
            localIpv4 = local?.hostAddress,
            prefixLength = prefixLength,
            gatewayIpv4 = gateway?.hostAddress,
            interfaceName = lp.interfaceName,
        )
    }

    private fun interfaceScanAttachment(): LocalAttachment? {
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull() ?: return null
        var fallback: LocalAttachment? = null
        for (iface in interfaces) {
            val name = iface.name?.trim().orEmpty()
            if (name.isEmpty()) continue
            val normalized = name.lowercase(Locale.US)
            val isUp = runCatching { iface.isUp && !iface.isLoopback }.getOrDefault(false)
            if (!isUp) continue

            val address = runCatching {
                iface.inetAddresses.toList()
                    .filterIsInstance<Inet4Address>()
                    .firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }
            }.getOrNull() ?: continue

            val ip = address.hostAddress ?: continue
            val prefix = runCatching { iface.interfaceAddresses.firstOrNull { it.address == address }?.networkPrefixLength?.toInt() }
                .getOrNull()
            val attachment = LocalAttachment(
                localIpv4 = ip,
                prefixLength = prefix,
                gatewayIpv4 = null,
                interfaceName = name,
            )
            val looksLikeClientLink =
                normalized.startsWith("wlan") || normalized.startsWith("p2p")
            if (looksLikeClientLink) return attachment
            if (fallback == null && isPrivateIpv4(ip)) fallback = attachment
        }
        return fallback
    }

    private fun isPrivateIpv4(ip: String): Boolean {
        val octets = ip.split(".").mapNotNull { it.toIntOrNull() }
        if (octets.size != 4) return false
        return octets[0] == 10 ||
            (octets[0] == 172 && octets[1] in 16..31) ||
            (octets[0] == 192 && octets[1] == 168) ||
            (octets[0] == 192 && octets[1] == 49)
    }

    /** Convenience wrapper: candidate hosts for the network we are currently attached to. */
    fun resolveCandidates(context: Context, rememberedIp: String? = null): List<String> =
        candidates(describeLocalAttachment(context), rememberedIp)

    /**
     * Checks a user-entered endpoint first and, if it does not answer, walks the discovery
     * chain. Returns null when nothing on this network accepts a connection.
     */
    fun probeEndpoint(
        context: Context,
        hostIp: String,
        port: Int,
        timeoutMs: Int = PROBE_TIMEOUT_MS,
    ): ReachableHost? {
        val configured = hostIp.trim()
        if (ValidationUtils.isValidHostIp(configured)) {
            findReachableHost(listOf(configured), port, timeoutMs)?.let { return it }
        }
        val rest = resolveCandidates(context, configured).filter { it != configured }
        return findReachableHost(rest, port, timeoutMs)
    }

    data class ReachableHost(val ip: String, val latencyMs: Long)

    /**
     * Probes [candidates] in order on the proxy port and returns the first host that accepts a
     * TCP connection. A plain socket is enough: the hybrid proxy answers on the same port for
     * HTTP, SOCKS and CONNECT.
     */
    fun findReachableHost(
        candidates: List<String>,
        port: Int,
        timeoutMs: Int = PROBE_TIMEOUT_MS,
    ): ReachableHost? {
        for (ip in candidates) {
            val latency = runCatching {
                val startedNs = System.nanoTime()
                Socket().use { socket ->
                    socket.tcpNoDelay = true
                    socket.connect(InetSocketAddress(ip, port), timeoutMs)
                }
                ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
            }.getOrNull() ?: continue
            return ReachableHost(ip, latency)
        }
        return null
    }

    private const val PROBE_TIMEOUT_MS = 900
}

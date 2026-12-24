package com.directrouter.app.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouterEndpointDiscoveryTest {

    private fun ipv4ToInt(ip: String): Int {
        val octets = ip.split(".").map { it.toInt() }
        return (octets[0] shl 24) or (octets[1] shl 16) or (octets[2] shl 8) or octets[3]
    }

    private fun assertDerivedCandidate(expected: String, localIp: String, prefixLength: Int) {
        val candidate = RouterEndpointDiscovery.sameSubnetHost(localIp, prefixLength)
        assertEquals(expected, candidate)
        assertNotEquals(localIp, candidate)
        val mask = (-1) shl (32 - prefixLength)
        assertEquals(ipv4ToInt(localIp) and mask, ipv4ToInt(candidate!!) and mask)
    }

    private fun attachment(
        localIpv4: String? = null,
        prefixLength: Int? = null,
        gatewayIpv4: String? = null,
        interfaceName: String? = null,
    ) = RouterEndpointDiscovery.LocalAttachment(
        localIpv4 = localIpv4,
        prefixLength = prefixLength,
        gatewayIpv4 = gatewayIpv4,
        interfaceName = interfaceName,
    )

    @Test
    fun sameSubnetHost_usesDotOneForSlash24() {
        assertDerivedCandidate("192.168.97.1", "192.168.97.54", 24)
        assertDerivedCandidate("10.42.0.1", "10.42.0.37", 25)
    }

    @Test
    fun sameSubnetHost_usesThirdOctetForSlash16() {
        assertDerivedCandidate("172.20.1.1", "172.20.9.9", 16)
    }

    @Test
    fun sameSubnetHost_validatesNarrowerSubnetsSlash25To30() {
        assertDerivedCandidate("10.42.0.1", "10.42.0.37", 25)
        assertNull(RouterEndpointDiscovery.sameSubnetHost("10.42.0.130", 25))
        assertNull(RouterEndpointDiscovery.sameSubnetHost("192.168.1.70", 26))
        assertDerivedCandidate("192.168.1.1", "192.168.1.2", 30)
        assertNull(RouterEndpointDiscovery.sameSubnetHost("192.168.1.6", 30))
    }

    @Test
    fun sameSubnetHost_validatesIntermediateSubnetsSlash17To23() {
        assertDerivedCandidate("10.20.1.1", "10.20.10.5", 17)
        assertNull(RouterEndpointDiscovery.sameSubnetHost("10.20.130.5", 17))
        assertDerivedCandidate("172.20.1.1", "172.20.9.5", 20)
        assertNull(RouterEndpointDiscovery.sameSubnetHost("172.20.128.5", 20))
        assertDerivedCandidate("10.0.1.1", "10.0.1.5", 23)
        assertNull(RouterEndpointDiscovery.sameSubnetHost("10.0.3.5", 23))
    }

    @Test
    fun sameSubnetHost_rejectsPointToPointAndHostPrefixes() {
        assertNull(RouterEndpointDiscovery.sameSubnetHost("192.168.1.0", 31))
        assertNull(RouterEndpointDiscovery.sameSubnetHost("192.168.1.1", 31))
        assertNull(RouterEndpointDiscovery.sameSubnetHost("192.168.1.2", 32))
    }

    @Test
    fun sameSubnetHost_rejectsInvalidInput() {
        assertNull(RouterEndpointDiscovery.sameSubnetHost(null, 24))
        assertNull(RouterEndpointDiscovery.sameSubnetHost("not-an-ip", 24))
        assertNull(RouterEndpointDiscovery.sameSubnetHost("192.168.1.5", null))
        // Prefixes wider than /16 make the ".1" guess meaningless.
        assertNull(RouterEndpointDiscovery.sameSubnetHost("10.1.2.3", 8))
        // Same address as gateway convention must not be re-probed.
        assertNull(RouterEndpointDiscovery.sameSubnetHost("192.168.49.1", 24))
    }

    @Test
    fun candidates_prefersLinkPropertiesGateway() {
        val result = RouterEndpointDiscovery.candidates(
            attachment(localIpv4 = "192.168.97.54", prefixLength = 24, gatewayIpv4 = "192.168.97.1"),
        )
        assertEquals("192.168.97.1", result.first())
    }

    @Test
    fun candidates_derivesGatewayWithoutLinkProperties() {
        // No gateway reported (common on Wi-Fi Direct), so we infer .1 from our own address.
        val result = RouterEndpointDiscovery.candidates(
            attachment(localIpv4 = "192.168.49.23", prefixLength = 24, interfaceName = "p2p-wlan0-0"),
        )
        assertEquals("192.168.49.1", result.first())
    }

    @Test
    fun candidates_fallsBackToWellKnownHostsAndDeduplicates() {
        val result = RouterEndpointDiscovery.candidates(
            attachment(),
            rememberedIp = "192.168.43.1",
        )
        assertTrue(result.contains("192.168.43.1"))
        assertTrue(result.contains("192.168.49.1"))
        assertEquals(result.size, result.toSet().size)
    }

    @Test
    fun candidates_neverReturnsLoopback() {
        val result = RouterEndpointDiscovery.candidates(
            attachment(localIpv4 = "127.0.0.1", prefixLength = 8, gatewayIpv4 = "127.0.0.1"),
            rememberedIp = "127.0.0.5",
        )
        assertTrue(result.none { it.startsWith("127.") })
    }
}

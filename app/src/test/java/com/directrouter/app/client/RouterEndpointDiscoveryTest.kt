package com.directrouter.app.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouterEndpointDiscoveryTest {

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
        assertEquals("192.168.97.1", RouterEndpointDiscovery.sameSubnetHost("192.168.97.54", 24))
        assertEquals("10.42.0.1", RouterEndpointDiscovery.sameSubnetHost("10.42.0.37", 25))
    }

    @Test
    fun sameSubnetHost_usesThirdOctetForSlash16() {
        assertEquals("172.20.1.1", RouterEndpointDiscovery.sameSubnetHost("172.20.9.9", 16))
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

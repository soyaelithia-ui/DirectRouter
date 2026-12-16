package com.directrouter.app.proxy

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Covers the hardening/performance paths that the tethering mode depends on: client identity
 * headers must not be relayed to origins, and the socket tuning must not break a real transfer.
 */
class ProxyHardeningTest {

    private lateinit var statsTracker: TrafficStatsTracker
    private lateinit var proxyServer: HybridProxyServer
    private var originServer: ServerSocket? = null

    @Before
    fun setUp() {
        statsTracker = TrafficStatsTracker()
        proxyServer = HybridProxyServer(statsTracker)
        runBlocking {
            proxyServer.start(
                port = 0,
                bindAddress = "127.0.0.1",
                securityPolicy = ProxySecurityPolicy(blockLoopbackAndSelf = false),
            )
        }
        assertTrue(proxyServer.isRunning)
    }

    @After
    fun tearDown() {
        proxyServer.stop()
        originServer?.let { runCatching { it.close() } }
    }

    @Test
    fun forwardedRequestStripsClientIdentityHeaders() {
        val capturedHeaders = AtomicReference<Map<String, String>>(emptyMap())
        val handled = CountDownLatch(1)

        val origin = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        originServer = origin
        val originThread = thread(isDaemon = true) {
            runCatching {
                origin.accept().use { socket ->
                    val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.ISO_8859_1))
                    val headers = LinkedHashMap<String, String>()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        val idx = line.indexOf(':')
                        if (idx > 0) {
                            headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                        }
                    }
                    capturedHeaders.set(headers)
                    val out = socket.getOutputStream()
                    out.write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok".toByteArray())
                    out.flush()
                    handled.countDown()
                }
            }
        }

        Socket("127.0.0.1", proxyServer.boundPort).use { client ->
            val request = buildString {
                append("GET http://127.0.0.1:${origin.localPort}/probe HTTP/1.1\r\n")
                append("Host: 127.0.0.1:${origin.localPort}\r\n")
                append("X-Forwarded-For: 192.168.97.42\r\n")
                append("X-Forwarded-Host: internal.example\r\n")
                append("X-Forwarded-Proto: https\r\n")
                append("X-Real-IP: 192.168.97.42\r\n")
                append("Forwarded: for=192.168.97.42\r\n")
                append("Via: 1.1 client-phone\r\n")
                append("Client-IP: 192.168.97.42\r\n")
                append("X-Client-IP: 192.168.97.42\r\n")
                append("True-Client-IP: 192.168.97.42\r\n")
                append("CF-Connecting-IP: 192.168.97.42\r\n")
                append("User-Agent: probe/1.0\r\n")
                append("\r\n")
            }
            client.getOutputStream().write(request.toByteArray(Charsets.ISO_8859_1))
            client.getOutputStream().flush()
            client.soTimeout = 5_000
            var last = client.getInputStream().read()
            while (last != -1) last = client.getInputStream().read()
        }

        assertTrue("origin should have handled the request", handled.await(5, TimeUnit.SECONDS))
        originThread.join(5_000)

        val headers = capturedHeaders.get()
        assertTrue(headers.isNotEmpty())
        assertNull("X-Forwarded-For must not reach the origin", headers["x-forwarded-for"])
        assertNull("X-Forwarded-Host must not reach the origin", headers["x-forwarded-host"])
        assertNull("X-Forwarded-Proto must not reach the origin", headers["x-forwarded-proto"])
        assertNull("X-Real-IP must not reach the origin", headers["x-real-ip"])
        assertNull("Forwarded must not reach the origin", headers["forwarded"])
        assertNull("Via must not reach the origin", headers["via"])
        assertNull("Client-IP must not reach the origin", headers["client-ip"])
        assertNull("X-Client-IP must not reach the origin", headers["x-client-ip"])
        assertNull("True-Client-IP must not reach the origin", headers["true-client-ip"])
        assertNull("CF-Connecting-IP must not reach the origin", headers["cf-connecting-ip"])
        // Ordinary headers still go through untouched.
        assertEquals("probe/1.0", headers["user-agent"])
    }

    @Test
    fun socketTuningAppliesBuffersAndFlags() {
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        try {
            val accepted = AtomicReference<Socket?>()
            val acceptedLatch = CountDownLatch(1)
            thread(isDaemon = true) {
                runCatching {
                    val s = server.accept()
                    accepted.set(s)
                    acceptedLatch.countDown()
                }
            }

            val socket = Socket()
            ProxySocketTuning.tuneBeforeConnect(socket)
            socket.connect(java.net.InetSocketAddress("127.0.0.1", server.localPort), 3_000)
            try {
                assertTrue("buffers should be sized up", socket.receiveBufferSize >= 64 * 1024)
                assertTrue("TCP_NODELAY should be enabled", socket.tcpNoDelay)
                assertTrue(socket.keepAlive)
                assertTrue("server should accept the tuned socket", acceptedLatch.await(5, TimeUnit.SECONDS))

                val serverSide = accepted.get()
                assertNotNull(serverSide)
                serverSide?.let {
                    ProxySocketTuning.tuneConnected(it)
                    assertTrue(it.tcpNoDelay)
                }
            } finally {
                runCatching { socket.close() }
                accepted.get()?.let { runCatching { it.close() } }
            }
        } finally {
            runCatching { server.close() }
        }
    }

    @Test
    fun largeTransferSurvivesTunedBuffers() {
        // 1 MB through the relay: proves buffer sizing did not break framing.
        val payload = ByteArray(1024 * 1024) { (it % 251).toByte() }
        val origin = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        originServer = origin
        thread(isDaemon = true) {
            runCatching {
                origin.accept().use { socket ->
                    val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.ISO_8859_1))
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val out = socket.getOutputStream()
                    out.write(
                        ("HTTP/1.1 200 OK\r\nContent-Length: ${payload.size}\r\n" +
                            "Connection: close\r\n\r\n").toByteArray(Charsets.ISO_8859_1),
                    )
                    out.write(payload)
                    out.flush()
                }
            }
        }

        Socket("127.0.0.1", proxyServer.boundPort).use { client ->
            client.soTimeout = 20_000
            client.getOutputStream().write(
                ("GET http://127.0.0.1:${origin.localPort}/big HTTP/1.1\r\n" +
                    "Host: 127.0.0.1:${origin.localPort}\r\n\r\n").toByteArray(Charsets.ISO_8859_1),
            )
            client.getOutputStream().flush()
            val bytes = client.getInputStream().readBytes()
            val separator = "\r\n\r\n".toByteArray(Charsets.ISO_8859_1)
            val start = findSequence(bytes, separator) + separator.size
            assertEquals("body length", payload.size, bytes.size - start)
            assertEquals("first body byte", payload[0], bytes[start])
            assertEquals("last body byte", payload[payload.size - 1], bytes[bytes.size - 1])
        }
    }

    private fun findSequence(haystack: ByteArray, needle: ByteArray): Int {
        outer@ for (i in 0..haystack.size - needle.size) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }
}

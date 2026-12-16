package com.directrouter.app.proxy

import java.net.Socket

/**
 * Socket tuning shared by the proxy's client and outbound sides.
 *
 * Why: Android's default socket buffers are ~64 KB, which caps a single TCP stream at
 * roughly `64 KB / RTT`. On mobile links (30-80 ms RTT) that is 6-16 Mbit/s regardless of the
 * radio, and every relayed connection pays it twice (client<->proxy and proxy<->origin). A
 * larger window costs a few hundred KB of heap per connection and lets the relay keep up with
 * the upstream link, which is the bottleneck the user actually feels.
 *
 * All values are best-effort: `setReceiveBufferSize`/`setSendBufferSize` before `connect()`
 * only set the requested window, and the kernel clamps it by `net.core.rmem_max`. Failures are
 * swallowed so a restrictive ROM can never break a working connection.
 */
object ProxySocketTuning {

    /** 256 KB: enough for ~40 Mbit/s at 50 ms RTT, still cheap per connection. */
    const val SOCKET_BUFFER_BYTES = 256 * 1024

    /**
     * Applies buffer sizing to a socket that is not connected yet. Must run before `connect()`
     * for the window to be negotiated, hence the separate entry point.
     */
    fun tuneBeforeConnect(socket: Socket) {
        runCatching { socket.receiveBufferSize = SOCKET_BUFFER_BYTES }
        runCatching { socket.sendBufferSize = SOCKET_BUFFER_BYTES }
        runCatching { socket.tcpNoDelay = true }
        runCatching { socket.keepAlive = true }
    }

    /** Applies buffer sizing to an already connected/accepted socket. */
    fun tuneConnected(socket: Socket) {
        runCatching { socket.receiveBufferSize = SOCKET_BUFFER_BYTES }
        runCatching { socket.sendBufferSize = SOCKET_BUFFER_BYTES }
        runCatching { socket.tcpNoDelay = true }
        runCatching { socket.keepAlive = true }
    }
}

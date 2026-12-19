package com.metrolist.music.unblock

import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.concurrent.Executors

/**
 * The one local SOCKS port the whole app talks to. It passes every
 * connection byte-for-byte to the Xray port of the current server.
 *
 * Why not point the app straight at Xray: HTTP clients keep connections
 * open and reuse them. After a server switch, old connections would still
 * go through the old server, so a stream address resolved through the new
 * server (YouTube ties it to that server's IP) would be downloaded through
 * another one, and YouTube refuses it. [switchTo] closes every open
 * connection, so after a switch everything goes through the same server.
 */
internal object SocksRelay {
    @Volatile
    private var target = 0
    private val open = Collections.synchronizedSet(mutableSetOf<Socket>())
    private val pool = Executors.newCachedThreadPool { r -> Thread(r, "jix-relay").apply { isDaemon = true } }
    private var server: ServerSocket? = null

    /** The port the app's proxy selector points at (starts the relay on first use). */
    @get:Synchronized
    val port: Int
        get() {
            server?.let { if (!it.isClosed) return it.localPort }
            val s = ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"))
            server = s
            pool.execute {
                while (!s.isClosed) {
                    val client = runCatching { s.accept() }.getOrNull() ?: continue
                    // A switch can close the sockets at any point: an uncaught
                    // "Socket is closed" on a relay thread would kill the app.
                    pool.execute { runCatching { serve(client) }.onFailure { runCatching { client.close() } } }
                }
            }
            return s.localPort
        }

    /** Sends new connections to [xrayPort] and drops every connection to the old one. */
    fun switchTo(xrayPort: Int) {
        if (xrayPort == target) return
        target = xrayPort
        val all = synchronized(open) { open.toList().also { open.clear() } }
        all.forEach { runCatching { it.close() } }
    }

    private fun serve(client: Socket) {
        val to = target
        if (to <= 0) {
            runCatching { client.close() }
            return
        }
        val upstream =
            runCatching { Socket().apply { connect(InetSocketAddress("127.0.0.1", to), 5_000) } }.getOrNull()
        if (upstream == null) {
            runCatching { client.close() }
            return
        }
        open += client
        open += upstream
        if (to != target) {
            // A switch happened while connecting.
            close(client, upstream)
            return
        }
        try {
            val down = upstream.getInputStream() to client.getOutputStream()
            val up = client.getInputStream() to upstream.getOutputStream()
            pool.execute { pump(down.first, down.second, client, upstream) }
            pump(up.first, up.second, client, upstream)
        } catch (_: java.io.IOException) {
            // Closed by a switch in between.
            close(client, upstream)
        }
    }

    private fun pump(from: InputStream, to: OutputStream, a: Socket, b: Socket) {
        val buffer = ByteArray(32 * 1024)
        runCatching {
            while (true) {
                val n = from.read(buffer)
                if (n < 0) break
                to.write(buffer, 0, n)
                to.flush()
            }
        }
        close(a, b)
    }

    private fun close(a: Socket, b: Socket) {
        open -= a
        open -= b
        runCatching { a.close() }
        runCatching { b.close() }
    }
}

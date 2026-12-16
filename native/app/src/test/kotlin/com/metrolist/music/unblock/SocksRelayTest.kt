package com.metrolist.music.unblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

class SocksRelayTest {
    private fun echoServer(): ServerSocket {
        val s = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            while (true) {
                val c = runCatching { s.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { runCatching { c.getInputStream().copyTo(c.getOutputStream()) } }
            }
        }
        return s
    }

    @Test
    fun passesBytesAndCutsOldConnectionsOnSwitch() {
        val a = echoServer()
        val b = echoServer()
        SocksRelay.switchTo(a.localPort)
        val socket = Socket("127.0.0.1", SocksRelay.port).apply { soTimeout = 3_000 }
        socket.getOutputStream().write("hello".toByteArray())
        val buf = ByteArray(5)
        var n = 0
        while (n < 5) n += socket.getInputStream().read(buf, n, 5 - n)
        assertEquals("hello", String(buf))

        SocksRelay.switchTo(b.localPort)
        // The old connection is closed by the switch.
        assertTrue(runCatching { socket.getInputStream().read() }.getOrDefault(-1) == -1)

        val second = Socket("127.0.0.1", SocksRelay.port).apply { soTimeout = 3_000 }
        second.getOutputStream().write("x".toByteArray())
        assertEquals('x'.code, second.getInputStream().read())
        SocksRelay.switchTo(0)
    }
}

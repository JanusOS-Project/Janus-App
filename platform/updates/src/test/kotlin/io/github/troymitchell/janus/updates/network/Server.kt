// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.updates.network

import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** A server on this computer that says exactly what [answer] writes, and remembers what it was asked, line by line. */
internal class Server(private val answer: OutputStream.() -> Unit) : AutoCloseable {
    private val socket = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    private val open = CopyOnWriteArrayList<Socket>()
    private val gone = CountDownLatch(1)

    /** The lines of each request. */
    val requests = CopyOnWriteArrayList<List<String>>()

    fun address(path: String = "/firmware/index.json"): URL =
        URI("http://localhost:${socket.localPort}$path").toURL()

    init {
        thread(isDaemon = true) {
            try {
                while (true) socket.accept().also(open::add).let { thread(isDaemon = true) { serve(it) } }
            } catch (_: IOException) {
                // Closed
            }
        }
    }

    private fun serve(client: Socket) {
        try {
            val lines = client.getInputStream().bufferedReader()
            requests += generateSequence { lines.readLine() }.takeWhile { it.isNotEmpty() }.toList()
            thread(isDaemon = true) { answer(client) }
            // It says no more. So this waits until it goes
            while (lines.read() >= 0) lines.ready()
        } catch (_: IOException) {
            // It went in the middle
        } finally {
            gone.countDown()
            client.close()
        }
    }

    private fun answer(client: Socket) = try {
        client.getOutputStream().run {
            answer()
            flush()
        }
        client.shutdownOutput()
    } catch (_: IOException) {
        // The other side has heard enough
    }

    /** Whether the first client has closed its connection by then. */
    fun left(seconds: Long): Boolean = gone.await(seconds, TimeUnit.SECONDS)

    override fun close() {
        socket.close()
        open.forEach(Socket::close)
    }
}

internal fun OutputStream.text(text: String) = write(text.toByteArray())

/** A whole answer. [length] is what it says of itself, null for nothing. */
internal fun OutputStream.page(
    body: ByteArray,
    status: String = "200 OK",
    length: Long? = body.size.toLong(),
    more: String = "",
) {
    text("HTTP/1.1 $status\r\n${length?.let { "Content-Length: $it\r\n" }.orEmpty()}$more\r\n")
    write(body)
}

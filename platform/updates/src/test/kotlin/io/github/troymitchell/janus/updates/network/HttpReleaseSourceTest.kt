// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.updates.network

import io.github.troymitchell.janus.fakes.FakePhoneClock
import io.github.troymitchell.janus.fakes.InMemoryAppSettings
import io.github.troymitchell.janus.fakes.InMemoryUpdateStore
import io.github.troymitchell.janus.model.Fetched
import io.github.troymitchell.janus.model.LookProblem
import io.github.troymitchell.janus.model.LookState
import io.github.troymitchell.janus.updates.LiveUpdates
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.net.URLConnection
import java.net.URLStreamHandler
import java.net.UnknownHostException
import java.util.concurrent.CountDownLatch
import javax.net.ssl.SSLHandshakeException
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTimedValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Against a server on this computer, in real time and over real connections. */
class HttpReleaseSourceTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val log = mutableListOf<String>()

    @After
    fun end() = scope.cancel()

    private fun source(
        address: URL,
        limits: HttpReleaseSource.Limits = HttpReleaseSource.Limits(2.seconds, 2.seconds, 5.seconds),
    ) = HttpReleaseSource(scope, log::add, address, limits)

    /** What comes of an answer. */
    private fun fetch(answer: OutputStream.() -> Unit): Fetched =
        Server(answer).use { server -> runBlocking { source(server.address()).fetch() } }

    private fun assertFailed(problem: LookProblem, fetched: Fetched, what: String = "") =
        assertEquals("$what, log $log", Fetched.Failed(problem), fetched)

    private fun assertAnswer(bytes: ByteArray, fetched: Fetched) {
        assertTrue("$fetched, log $log", fetched is Fetched.Answer)
        assertArrayEquals(bytes, (fetched as Fetched.Answer).bytes)
    }

    // What goes out

    @Test
    fun `there is one address, and it says nothing of anybody`() {
        val address = URI(HttpReleaseSource.ADDRESS)
        assertEquals("https://janusos-project.github.io/Janus-WebOTA/firmware/index.json", address.toString())
        assertNull(address.query)
        assertNull(address.fragment)
        assertNull(address.userInfo)
    }

    @Test
    fun `the request is this and nothing more`() {
        Server { page("{}".toByteArray(), more = "Set-Cookie: who=you\r\nETag: \"1\"\r\n") }.use { server ->
            val source = source(server.address())
            repeat(2) { runBlocking { source.fetch() } }
            // The second as the first: nothing of the answer comes back to the server
            assertEquals(2, server.requests.size)
            for (request in server.requests) {
                assertEquals("GET /firmware/index.json HTTP/1.1", request.first())
                assertEquals(
                    setOf(
                        "User-Agent: Janus",
                        "Accept: application/json",
                        "Accept-Encoding: identity",
                        "Connection: close",
                        "Host: ${server.address().authority}",
                        // Java's own words for not keeping anything. Android leaves them out
                        "Cache-Control: no-cache",
                        "Pragma: no-cache",
                    ),
                    request.drop(1).toSet(),
                )
            }
        }
    }

    // What comes back

    @Test
    fun `the answer is given as it came`() {
        val list = "{\"a\": \"手表\"}\n".toByteArray()
        assertAnswer(list, fetch { page(list) })
        // Its length is not always known before
        assertAnswer(list, fetch { page(list, length = null) })
        assertAnswer(
            "abcdef".toByteArray(),
            fetch {
                text("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n")
                text("3\r\nabc\r\n3\r\ndef\r\n0\r\n\r\n")
            },
        )
        assertEquals(emptyList<String>(), log)
    }

    @Test
    fun `another host is never asked, and neither is another address`() {
        Server { page("{}".toByteArray()) }.use { other ->
            for (status in listOf(300, 301, 302, 303, 307, 308)) {
                for (to in listOf(
                    "http://127.0.0.1:${other.address().port}/",
                    "${other.address()}",
                    "/list.json",
                    "//a.b/",
                )) {
                    Server { page(ByteArray(0), "$status Elsewhere", more = "Location: $to\r\n") }.use { server ->
                        val fetched = runBlocking { source(server.address()).fetch() }
                        assertFailed(LookProblem.NO_LIST, fetched, "$status to $to")
                        assertEquals(1, server.requests.size)
                    }
                }
            }
            assertEquals(0, other.requests.size)
        }
    }

    @Test
    fun `every answer that is not the file itself is no list`() {
        for (status in listOf(
            "204 No Content",
            "304 Not Modified",
            "403 Forbidden",
            "404 Not Found",
            "500 Oops",
            "503 Later",
        )) {
            val body = if (status.startsWith("204") || status.startsWith("304")) "" else "{}"
            assertFailed(LookProblem.NO_LIST, fetch { page(body.toByteArray(), status) }, status)
        }
    }

    @Test
    fun `half a megabyte is read and not a byte more, whatever the length was said to be`() {
        assertEquals(512 * 1024, HttpReleaseSource.MOST_BYTES)
        val most = ByteArray(HttpReleaseSource.MOST_BYTES) { 'a'.code.toByte() }
        assertAnswer(most, fetch { page(most) })
        assertAnswer(most, fetch { page(most, length = null) })
        assertFailed(LookProblem.NO_LIST, fetch { page(most + 1) }, "one more")
        assertFailed(LookProblem.NO_LIST, fetch { page(most + 1, length = null) }, "one more, not said")
        assertFailed(LookProblem.NO_LIST, fetch { page(most.copyOf(9), length = 1L shl 40) }, "said to be long")
        // It says that it is short, and is not. What it said is all there is, and a list that is cut is none
        assertAnswer(most.copyOf(10), fetch { page(most + 1, length = 10) })
        assertAnswer(ByteArray(0), fetch { page(most, length = 0) })
        // One that never ends. The server is left
        Server {
            text("HTTP/1.1 200 OK\r\n\r\n")
            while (true) write(most)
        }.use { server ->
            assertFailed(LookProblem.NO_LIST, runBlocking { source(server.address()).fetch() }, "no end")
            assertTrue(server.left(seconds = 5))
        }
    }

    @Test
    fun `an answer that is cut in the middle is none`() {
        assertFailed(LookProblem.NO_NETWORK, fetch { page("{\"a\"".toByteArray(), length = 100) }, "a length")
        assertFailed(
            LookProblem.NO_NETWORK,
            fetch { text("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n20\r\n{\"a\"") },
            "pieces",
        )
        assertFailed(LookProblem.NO_NETWORK, fetch { }, "nothing at all")
        // Without a length nobody can tell here. Whoever reads the list can
        assertAnswer("{\"a\"".toByteArray(), fetch { page("{\"a\"".toByteArray(), length = null) })
    }

    @Test
    fun `a page that wants somebody to log in is no list`() = runBlocking {
        val page = "<!DOCTYPE html><html><title>Free WLAN</title></html>".toByteArray()
        Server { page(page, more = "Content-Type: text/html\r\n") }.use { server ->
            assertAnswer(page, source(server.address()).fetch())
            // And whoever reads it finds that out
            val updates = LiveUpdates(
                scope,
                source(server.address()),
                InMemoryUpdateStore(),
                InMemoryAppSettings(),
                FakePhoneClock { 0 },
                "0.0.3",
                MutableStateFlow(null),
            )
            updates.look()
            val end = updates.state.first { it.look is LookState.Failed }
            assertEquals(LookState.Failed(LookProblem.NO_LIST), end.look)
        }
    }

    // When nothing comes

    @Test
    fun `nobody there is no network`() {
        val port = ServerSocket(0).use { it.localPort }
        val fetched = runBlocking { source(URI("http://localhost:$port/").toURL()).fetch() }
        assertFailed(LookProblem.NO_NETWORK, fetched)
    }

    @Test
    fun `each way to fail is one of three`() {
        for ((error, problem) in listOf(
            UnknownHostException("no address") to LookProblem.NO_NETWORK,
            SocketTimeoutException("connect timed out") to LookProblem.NO_NETWORK,
            IOException("unexpected end of stream") to LookProblem.NO_NETWORK,
            // A system that has taken the network away from the app
            SecurityException("Permission denied (missing INTERNET permission?)") to LookProblem.NO_NETWORK,
            SSLHandshakeException("not yet valid") to LookProblem.FAILED,
        )) {
            log.clear()
            val address = URL(null, HttpReleaseSource.ADDRESS, Broken(error))
            assertFailed(problem, runBlocking { source(address).fetch() }, "$error")
            assertEquals(listOf("no list of releases: ${error.javaClass.simpleName}"), log)
        }
    }

    /** Connections that fail with [error]. */
    private class Broken(private val error: Exception) : URLStreamHandler() {
        override fun openConnection(url: URL): URLConnection = object : HttpURLConnection(url) {
            override fun connect() = throw error

            override fun getResponseCode() = throw error

            override fun disconnect() = Unit

            override fun usingProxy() = false
        }
    }

    @Test
    fun `ten seconds are enough to connect and to read`() = with(HttpReleaseSource.Limits()) {
        assertEquals(10.seconds, connect)
        assertEquals(10.seconds, read)
        assertEquals(20.seconds, whole)
    }

    @Test
    fun `a server that says nothing is given up`() {
        val limits = HttpReleaseSource.Limits(connect = 5.seconds, read = 300.milliseconds, whole = 20.seconds)
        Server { Thread.sleep(20_000) }.use { server ->
            val (fetched, took) = measureTimedValue { runBlocking { source(server.address(), limits).fetch() } }
            assertFailed(LookProblem.NO_NETWORK, fetched)
            assertTrue("$took", took < 5.seconds)
            assertTrue(server.left(seconds = 5))
        }
    }

    @Test
    fun `a server that sends a letter now and then is given up as well`() {
        val limits = HttpReleaseSource.Limits(connect = 5.seconds, read = 5.seconds, whole = 700.milliseconds)
        Server {
            text("HTTP/1.1 200 OK\r\n\r\n")
            // Ends some time, so that a test that fails ends as well
            repeat(200) {
                text("a")
                flush()
                Thread.sleep(50)
            }
        }.use { server ->
            val (fetched, took) = measureTimedValue { runBlocking { source(server.address(), limits).fetch() } }
            assertFailed(LookProblem.NO_NETWORK, fetched)
            assertTrue("$took", took < 4.seconds)
            assertTrue(server.left(seconds = 5))
        }
    }

    @Test
    fun `who does not want it any more waits for nothing, and the server is left`() = runBlocking {
        val patient = HttpReleaseSource.Limits(60.seconds, 60.seconds)
        Server { Thread.sleep(60_000) }.use { server ->
            val waiting = scope.async { source(server.address(), patient).fetch() }
            while (server.requests.isEmpty()) delay(10.milliseconds)
            val (_, took) = measureTimedValue { waiting.cancelAndJoin() }
            assertTrue("$took", took < 2.seconds)
            assertTrue("the connection is closed", server.left(seconds = 5))
        }
        // The same while it is being read. Java closes such a connection only between two reads, so here it is the limit
        // that ends it. Nobody waits for that either
        val limits = HttpReleaseSource.Limits(connect = 60.seconds, read = 2.seconds)
        Server {
            text("HTTP/1.1 200 OK\r\nContent-Length: 100\r\nConnection: close\r\n\r\n{")
            flush()
            Thread.sleep(60_000)
        }.use { server ->
            val waiting = scope.launch { source(server.address(), limits).fetch() }
            while (server.requests.isEmpty()) delay(10.milliseconds)
            delay(200.milliseconds)
            val (_, took) = measureTimedValue { waiting.cancelAndJoin() }
            assertTrue("$took", took < 1.seconds)
            assertTrue("the connection is closed", server.left(seconds = 5))
        }
        delay(200.milliseconds)
        assertFalse("nobody is left behind", scope.coroutineContext.job.children.any())
    }

    @Test
    fun `who has gone before it began asks nobody`() = runBlocking {
        // Every thread for such work is taken
        val busy = CountDownLatch(1)
        val others = List(IO_THREADS) { scope.launch(Dispatchers.IO) { busy.await() } }
        Server { page(ByteArray(1)) }.use { server ->
            val waiting = scope.launch(start = CoroutineStart.UNDISPATCHED) { source(server.address()).fetch() }
            waiting.cancelAndJoin()
            busy.countDown()
            others.joinAll()
            delay(500.milliseconds)
            assertEquals(emptyList<Any>(), server.requests.toList())
        }
    }

    private companion object {
        /** More than Dispatchers.IO has. */
        val IO_THREADS = maxOf(64, Runtime.getRuntime().availableProcessors()) + 1
    }
}

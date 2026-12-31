// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.updates.network

import io.github.troymitchell.janus.model.Fetched
import io.github.troymitchell.janus.model.LookProblem
import io.github.troymitchell.janus.model.ReleaseSource
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import javax.net.ssl.SSLException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The list of releases at its one address, asked for with one request that is the same on every phone. AGENTS.md of this
 * module has what must not be in it.
 *
 * A thread that waits for the network cannot be told to stop. So it belongs to [scope] and not to the caller, who need
 * not wait for it: it ends when its connection is closed, or else with its [limits]. [log] gets why there was no answer.
 */
class HttpReleaseSource internal constructor(
    private val scope: CoroutineScope,
    private val log: (String) -> Unit,
    private val address: URL,
    private val limits: Limits,
) : ReleaseSource {
    constructor(scope: CoroutineScope, log: (String) -> Unit = {}) : this(scope, log, URI(ADDRESS).toURL(), Limits())

    /** [whole] is for all of it: a server that sends a byte now and then keeps to the other two. */
    internal class Limits(
        val connect: Duration = 10.seconds,
        val read: Duration = 10.seconds,
        val whole: Duration = connect + read,
    )

    override suspend fun fetch(): Fetched {
        val connection = address.openConnection() as HttpURLConnection
        val work = scope.async(Dispatchers.IO) { ask(connection) { isActive } }
        try {
            return withTimeoutOrNull(limits.whole) { work.await() } ?: failed(LookProblem.NO_NETWORK, "too slow")
        } finally {
            work.cancel()
            // Android lets nobody close a connection on the main thread, where the caller may be
            scope.launch(Dispatchers.IO) { connection.disconnect() }
        }
    }

    private fun ask(connection: HttpURLConnection, wanted: () -> Boolean): Fetched = try {
        with(connection) {
            connectTimeout = limits.connect.inWholeMilliseconds.toInt()
            readTimeout = limits.read.inWholeMilliseconds.toInt()
            // Not to another host, and the list is nowhere else on this one either
            instanceFollowRedirects = false
            useCaches = false
            // The system's own has the model of the phone and the version of Android in it
            setRequestProperty("User-Agent", "Janus")
            setRequestProperty("Accept", "application/json")
            // As it is, so that its length is that of what comes
            setRequestProperty("Accept-Encoding", "identity")
            // Kept for nobody: there is no second request
            setRequestProperty("Connection", "close")
        }
        val status = connection.responseCode
        if (status == HttpURLConnection.HTTP_OK) {
            body(connection, wanted)
        } else {
            failed(LookProblem.NO_LIST, "status $status")
        }
    } catch (e: SSLException) {
        // A clock that is wrong by years, or somebody in between
        failed(LookProblem.FAILED, e.javaClass.simpleName)
    } catch (e: IOException) {
        failed(LookProblem.NO_NETWORK, e.javaClass.simpleName)
    } catch (e: SecurityException) {
        // There are systems whose user can take the network away from an app
        failed(LookProblem.NO_NETWORK, e.javaClass.simpleName)
    }

    private fun body(connection: HttpURLConnection, wanted: () -> Boolean): Fetched {
        // Below 0 if the answer does not say it. Java and Android differ in what they make of one that is not true
        val length = connection.contentLengthLong
        if (length > MOST_BYTES) return failed(LookProblem.NO_LIST, "too long")
        val most = if (length < 0) MOST_BYTES + 1 else length.toInt()
        val bytes = connection.inputStream.use { it.read(most, wanted) }
        return when {
            bytes.size > MOST_BYTES -> failed(LookProblem.NO_LIST, "too long")
            bytes.size < length -> failed(LookProblem.NO_NETWORK, "${bytes.size} of $length bytes")
            else -> Fetched.Answer(bytes)
        }
    }

    /** At most [most] bytes, whatever comes. */
    private fun InputStream.read(most: Int, wanted: () -> Boolean): ByteArray {
        val all = ByteArrayOutputStream()
        val some = ByteArray(8 * 1024)
        while (all.size() < most && wanted()) {
            val count = read(some, 0, minOf(some.size, most - all.size()))
            if (count < 0) break
            all.write(some, 0, count)
        }
        return all.toByteArray()
    }

    private fun failed(problem: LookProblem, why: String): Fetched {
        log("no list of releases: $why")
        return Fetched.Failed(problem)
    }

    internal companion object {
        /** The only address that this app ever asks. */
        const val ADDRESS = "https://janusos-project.github.io/Janus-WebOTA/firmware/index.json"

        /** The list has 2 KB for each pair of releases. */
        const val MOST_BYTES = 512 * 1024
    }
}

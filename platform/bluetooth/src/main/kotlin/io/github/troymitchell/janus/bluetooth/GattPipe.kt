// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.bluetooth

import io.github.troymitchell.janus.model.LinkException
import io.github.troymitchell.janus.model.PacketPipe
import io.github.troymitchell.janus.model.Problem
import io.github.troymitchell.janus.model.RadioState
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One connection to a watch and the pipe for packets that is made of it, whichever service it is for. `connect`
 * begins it, and what comes of that and of every call is told to the function it is given, on any thread.
 *
 * Android runs one GATT operation at a time and forgets a second one without a word. So all of them
 * go through [operation], which waits for the answer of the one before. Whoever is cancelled in the
 * middle of an operation has to [close]: the answer still to come would be taken for another's.
 */
internal abstract class GattPipe(
    private val scope: CoroutineScope,
    connect: ((GattSignal) -> Unit) -> GattCalls,
    /** Android does not tell every connection when Bluetooth is switched off. */
    private val radio: StateFlow<RadioState>,
    /** The system has found out that the watch does not have the key. */
    private val refused: () -> Boolean,
) : PacketPipe {
    private class Waiting(val answers: (GattSignal) -> Boolean) {
        val answer = CompletableDeferred<GattSignal>()
    }

    protected class Gone(val status: Int?, val reason: LinkException)

    private val turn = Mutex()

    @Volatile
    private var waiting: Waiting? = null
    private val connected = CompletableDeferred<Unit>()
    private val gone = CompletableDeferred<Gone>()
    private val closed = AtomicBoolean()

    // Not bounded, as a callback cannot wait, but counted: credit keeps an honest watch far below
    private val packets = Channel<ByteArray>(Channel.UNLIMITED)
    private val unread = AtomicInteger()

    @Volatile
    final override var packetSize = SMALLEST_MTU - ATT_HEADER
        private set

    override val incoming: Flow<ByteArray> = flow {
        for (packet in packets) {
            unread.decrementAndGet()
            emit(packet)
        }
    }

    private val switched = scope.launch {
        radio.first { it != RadioState.READY }
        signal(GattSignal.Disconnected(HCI_LOCAL_HOST))
    }

    // The last one: a signal may come before this returns
    protected val calls = connect(::signal)

    private fun signal(signal: GattSignal) {
        when (signal) {
            GattSignal.Connected -> connected.complete(Unit)

            is GattSignal.Disconnected -> {
                val refused = refused() || signal.status in HCI_KEY_ERRORS
                val problem = if (refused) Problem.KEY_REFUSED else Problem.NOT_REACHED
                end(signal.status, LinkException(problem, "disconnected, status ${signal.status}"))
            }

            is GattSignal.Notified ->
                if (unread.incrementAndGet() > MOST_UNREAD) {
                    end(null, LinkException(Problem.FAILED, "the watch sends without credit"))
                } else {
                    packets.trySend(signal.packet)
                }

            else -> {
                // The size may also change without being asked for
                if (signal is GattSignal.Mtu && signal.status == SUCCESS) {
                    packetSize = maxOf(packetSize, minOf(signal.size - ATT_HEADER, LONGEST_VALUE))
                }
                waiting?.takeIf { it.answers(signal) }?.answer?.complete(signal)
            }
        }
    }

    private fun end(status: Int?, reason: LinkException) {
        gone.complete(Gone(status, reason))
        packets.close(reason)
    }

    /** Wait for the connection, and for the service that it is for. [missing] says what is wrong without that one. */
    protected suspend fun meet(missing: String) {
        untilGone(CONNECT) { connected.await() }
            ?: throw LinkException(Problem.NOT_REACHED, "no connection in time")
        // Its status does not matter: every size from 20 works
        operation<GattSignal.Mtu>("mtu") { calls.requestMtu(LARGEST_MTU) }
        val services = operation<GattSignal.Services>("services") { calls.discoverServices() }
        if (!services.found) fail(Problem.NOT_REACHED, missing, services.status)
    }

    protected suspend fun readInfo(): GattSignal.Info = operation("info") { calls.readInfo() }

    /** The status. With an old key the system may ask the users in the middle of it. */
    protected suspend fun subscribe(timeout: Duration = OPERATION): Int =
        operation<GattSignal.Subscribed>("subscribe", timeout) { calls.subscribe() }.status

    /**
     * Give up because of an answer. When the system ends a connection, for a refused key above all, it
     * may fail the operation in progress a moment before it says so, and refuse to begin another. Its
     * [status] is then a general one, and the end knows the reason: that one counts if it comes soon.
     */
    protected suspend fun fail(problem: Problem, message: String, status: Int? = null): Nothing {
        if (status != SUCCESS) withTimeoutOrNull(ENDING) { gone.await() }?.let { throw it.reason }
        throw LinkException(problem, if (status == null) message else "$message, status $status")
    }

    override suspend fun send(packet: ByteArray) {
        val written = operation<GattSignal.Written>("write") {
            var start = calls.write(packet)
            while (start == WriteStart.BUSY) {
                delay(BUSY)
                start = calls.write(packet)
            }
            start == WriteStart.STARTED
        }
        if (written.status != SUCCESS) fail(Problem.NOT_REACHED, "not written", written.status)
    }

    /** One operation from its start to its answer. Without one the connection is of no use any more. */
    private suspend inline fun <reified S : GattSignal> operation(
        name: String,
        timeout: Duration = OPERATION,
        crossinline start: suspend () -> Boolean,
    ): S = turn.withLock {
        val waiting = Waiting { it is S }
        this.waiting = waiting
        try {
            val answer = untilGone(timeout) {
                if (!start()) fail(Problem.FAILED, "$name did not begin")
                waiting.answer.await()
            }
            if (answer == null) {
                throw LinkException(Problem.NOT_REACHED, "$name: no answer").also { end(null, it) }
            }
            answer as S
        } finally {
            this.waiting = null
        }
    }

    /** What [wait] returns, null after [timeout], and [onGone] if the connection goes first. */
    protected suspend fun <T : Any> untilGone(
        timeout: Duration,
        onGone: (Gone) -> T = { throw it.reason },
        wait: suspend () -> T,
    ): T? = withTimeoutOrNull(timeout) {
        coroutineScope {
            val waited = async { wait() }
            select {
                waited.onAwait { it }
                gone.onAwait { onGone(it) }
            }.also { waited.cancel() }
        }
    }

    /** Hang up. Returns at once, and gives the connection back when the system has let go of it. */
    override fun close() {
        if (closed.getAndSet(true)) return
        packets.close()
        switched.cancel()
        scope.launch {
            calls.disconnect()
            withTimeoutOrNull(HANG_UP) { gone.join() }
            calls.close()
        }
    }

    internal companion object {
        const val SUCCESS = 0

        /** What Android asks for in any case, and the least there is. */
        const val LARGEST_MTU = 517
        const val SMALLEST_MTU = 23

        /** Of a write or a notification. */
        const val ATT_HEADER = 3

        /** The longest value of a characteristic. The largest MTU would have room for more. */
        const val LONGEST_VALUE = 512

        /** Windows go up to 127, and credits come in between. */
        const val MOST_UNREAD = 512

        /** The supervision timeout: out of range, or without power. */
        const val HCI_TIMEOUT = 8

        /** This side has hung up. */
        const val HCI_LOCAL_HOST = 22

        /** Authentication failure, key missing, and a wrong key found out by a checksum. */
        val HCI_KEY_ERRORS = setOf(5, 6, 61)

        /** Android gives up a connection after 30 s by itself. */
        val CONNECT = 35.seconds
        val OPERATION = 10.seconds

        val BUSY = 10.milliseconds
        val HANG_UP = 2.seconds
        val ENDING = 1.seconds
    }
}

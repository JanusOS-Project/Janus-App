// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.bluetooth

import io.github.troymitchell.janus.model.LinkException
import io.github.troymitchell.janus.model.Problem
import io.github.troymitchell.janus.model.RadioState
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One connection to a watch's companion service, from the first radio contact to a pipe for packets. This is the order
 * of it, and what is done about the key.
 */
internal class GattLink(
    scope: CoroutineScope,
    connect: ((GattSignal) -> Unit) -> GattCalls,
    private val bond: Bond,
    radio: StateFlow<RadioState>,
    /** The oldest major version of the protocol that the app speaks. */
    private val oldestMajor: Int,
    private val rest: PairingRest,
) : GattPipe(scope, connect, radio, { bond.refused.value }) {
    /**
     * Wait for the connection and make a pipe of it, pairing if [mayPair] and there is no key. The
     * order is that of the specification: what the watch is comes before a dialog on two screens.
     */
    suspend fun open(mayPair: Boolean, onPairing: () -> Unit) {
        // The boot manager, for example, has the same address
        meet("no companion service")
        val read = readInfo()
        val info = WatchInfo.parse(read.value).takeIf { read.status == SUCCESS }
            ?: fail(Problem.FAILED, "no info", read.status)
        // One that speaks a newer version may speak ours as well. Hello will tell
        if (info.major < oldestMajor) {
            throw LinkException(Problem.WATCH_TOO_OLD, "speaks up to version ${info.major}")
        }
        if (!info.knowsAPhone && !mayPair) {
            // Up to Android 15 the system would drop its key now, and it may be good again after the watch's next
            // restart: docs/architecture.md, "How it ends"
            throw LinkException(Problem.KEY_REFUSED, "the watch knows no phone")
        }
        if (bond.state.value != BondState.BONDED) pair(mayPair, onPairing)
        var status = subscribe(USERS)
        if (status in ATT_KEY_ERRORS && bond.state.value != BondState.BONDED) {
            // Up to Android 15 the system drops a key that the watch refuses, and is ready for another
            pair(mayPair, onPairing)
            status = subscribe(USERS)
        }
        if (status in ATT_KEY_ERRORS) throw LinkException(Problem.KEY_REFUSED, "not subscribed, status $status")
        if (status != SUCCESS) fail(Problem.FAILED, "not subscribed", status)
    }

    private suspend fun pair(mayPair: Boolean, onPairing: () -> Unit) {
        if (!mayPair) throw LinkException(Problem.KEY_REFUSED, "no key")
        onPairing()
        // The system may have begun by itself, because the watch asked for it
        if (bond.state.value == BondState.NONE && !bond.create()) {
            throw LinkException(Problem.FAILED, "pairing did not begin")
        }
        val end = try {
            untilGone(
                USERS,
                // A watch that refuses may just hang up. One that is out of range is found out by a timeout
                onGone = { if (it.status == HCI_TIMEOUT) throw it.reason else BondState.NONE },
            ) {
                bond.state.dropWhile { it == BondState.NONE }.first { it != BondState.BONDING }
            }
        } finally {
            rest.begin()
        }
        when (end) {
            BondState.BONDED -> Unit
            null -> throw LinkException(Problem.PAIRING_REFUSED, "nobody answered")
            else -> throw LinkException(Problem.PAIRING_REFUSED, "not paired")
        }
    }

    private companion object {
        /** Two people compare a number. The watch gives them 29 s, the system a little longer. */
        val USERS = 60.seconds

        /** Insufficient authentication, authorization, encryption, and Android's own word for it. */
        val ATT_KEY_ERRORS = setOf(5, 8, 15, 137)
    }
}

/**
 * The time after a pairing in which the watch refuses the next one, so that nobody guesses at its
 * number in a hurry. A user who tries again at once waits for the end of it instead of failing. The
 * phone needs it too: for a second or two the system keeps the connection of a pairing that failed,
 * lets a new one share it, and finds no services there. One object per watch, for longer than a
 * connection lasts.
 */
internal class PairingRest(private val time: TimeSource = TimeSource.Monotonic) {
    @Volatile
    private var ended: TimeMark? = null

    /** A pairing has ended, however it did. */
    fun begin() {
        ended = time.markNow()
    }

    /** Returns when the watch is ready for a pairing, which is at once if there was none lately. */
    suspend fun await() {
        ended?.let { delay(LENGTH - it.elapsedNow()) }
    }

    companion object {
        /** The watch rests for 3 s. It begins to count when it hears of the end, which takes a moment. */
        val LENGTH = 3500.milliseconds
    }
}

/**
 * Connect with [connect] and open the link, after the [rest] if there is no key. If the watch refuses
 * the key and the user is there to pair, once more without it.
 */
internal suspend fun openLink(
    bond: Bond,
    mayPair: Boolean,
    onPairing: () -> Unit,
    rest: PairingRest,
    connect: () -> GattLink,
): GattLink {
    suspend fun once(): GattLink {
        if (mayPair && bond.state.value != BondState.BONDED) rest.await()
        val link = connect()
        var opened = false
        try {
            link.open(mayPair, onPairing)
            opened = true
            return link
        } finally {
            if (!opened) link.close()
        }
    }

    val hadKey = bond.state.value == BondState.BONDED
    val failure = try {
        return once()
    } catch (e: LinkException) {
        // Android hangs up when the key is refused, and says why in a broadcast that may come later: from
        // 16 on that the key is refused, and before that it has dropped it
        val refused = hadKey && e.problem == Problem.NOT_REACHED && withTimeoutOrNull(BROADCAST) {
            combine(bond.refused, bond.state) { refused, state -> refused || state == BondState.NONE }.first { it }
        } == true
        if (refused) LinkException(Problem.KEY_REFUSED, "${e.message}, key missing", e) else e
    }
    if (!mayPair || !hadKey || failure.problem != Problem.KEY_REFUSED || !bond.remove(mayAsk = true)) throw failure
    withTimeoutOrNull(REMOVAL) { bond.state.first { it == BondState.NONE } } ?: throw failure
    return once()
}

private val BROADCAST = 1.seconds
private val REMOVAL = 5.seconds

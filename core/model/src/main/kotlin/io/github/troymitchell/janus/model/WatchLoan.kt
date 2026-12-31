// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.model

import kotlinx.coroutines.Job

/**
 * The radio for somebody else. A watch has one connection, and the center has it. Who needs the watch for
 * something else borrows the radio, and the center looks for no watch and connects to none until it has it back.
 */
interface WatchLoan {
    /**
     * Run [use] with the radio lent, and return what it returns. The connection to the known watch has ended
     * before [use] begins, and is looked for again after it, however it ended. Throws a [LinkException] if the
     * radio was taken away in the middle.
     *
     * [id] is the watch it is for. If that is the known one and connected, it is asked for its key first. Null: it is
     * for a browser on this phone. That has to find the watch as if there was no app, so nothing is asked, as a watch
     * that has given its key lets nobody else in for a while. The link is [LinkState.WithBrowser] then.
     */
    suspend fun <T> borrow(id: WatchId?, use: suspend (Loan) -> T): T
}

interface Loan {
    /** Null: another watch than the known one, or it has none to give now. */
    val key: SerialKey?

    /** Completes when the user wants something else of the watch. Come to an end soon, or be cancelled. */
    val recalled: Job
}

/**
 * What a watch knows this phone by on its serial service. A secret: it is in no log and in no file, and is
 * dropped with the task it was asked for.
 */
class SerialKey(
    val bytes: ByteArray,
    /** Where the boot manager answers: [SerialRadio.idOf]. Null: the watch does not know. */
    val bootAddress: ByteArray?,
    val validSeconds: Int,
)

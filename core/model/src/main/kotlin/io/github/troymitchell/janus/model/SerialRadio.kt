// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.model

import kotlinx.coroutines.flow.Flow

/** What can run on a watch and be spoken to over its serial service, with the name that it goes by near by. */
enum class WatchProgram(val advertised: String) {
    JANUS_OS("JanusOS"),

    /** It starts JanusOS, and takes programs. */
    BOOT_MANAGER("Janus Boot Manager"),
}

/**
 * The other way to a watch: the serial service, over which programs go. It needs no key of this phone, and
 * the boot manager has it as well. Who may do what there is decided by those at its two ends.
 */
interface SerialRadio {
    /** The programs around that offer the service, the nearest first. Looks for them while collected. */
    fun programs(): Flow<List<FoundProgram>>

    /**
     * Connect to one that was found. The pipe is not encrypted. Throws a [LinkException]: with
     * [Problem.KEY_REFUSED] if this phone has a key for that place which the program does not know. The phone's
     * system tries such a key by itself and hangs up, whatever the connection is for.
     */
    suspend fun open(id: WatchId): PacketPipe

    /** Who answers at this address, which a watch has told in the order it is written in. */
    fun idOf(address: ByteArray): WatchId
}

/** One and the same watch may have another [id] in each of its programs. */
data class FoundProgram(val id: WatchId, val program: WatchProgram, val signal: Int)

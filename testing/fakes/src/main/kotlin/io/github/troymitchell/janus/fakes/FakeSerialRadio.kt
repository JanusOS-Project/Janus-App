// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.fakes

import io.github.troymitchell.janus.model.FoundProgram
import io.github.troymitchell.janus.model.LinkException
import io.github.troymitchell.janus.model.PacketPipe
import io.github.troymitchell.janus.model.Problem
import io.github.troymitchell.janus.model.SerialRadio
import io.github.troymitchell.janus.model.WatchId
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/** The serial service of [FakeSerialWatch]es. An address here is the text of an id, in six bytes. */
class FakeSerialRadio(private vararg val watches: FakeSerialWatch) : SerialRadio {
    var connecting: Duration = 500.milliseconds

    /** The next this many attempts to connect fail. */
    var failing = 0

    /** How many times [open] was called. */
    var opened = 0
        private set

    override fun programs(): Flow<List<FoundProgram>> =
        combine(watches.map { it.seen }) { it.filterNotNull() }

    override suspend fun open(id: WatchId): PacketPipe {
        opened++
        delay(connecting)
        if (failing > 0) {
            failing--
            throw LinkException(Problem.NOT_REACHED, "scripted")
        }
        return watches.firstNotNullOfOrNull { it.connect(id) } ?: throw LinkException(Problem.NOT_REACHED, "not there")
    }

    override fun idOf(address: ByteArray) = WatchId(String(address, Charsets.US_ASCII))
}

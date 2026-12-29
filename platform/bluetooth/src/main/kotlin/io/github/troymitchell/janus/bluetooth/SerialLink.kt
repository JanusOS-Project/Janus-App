// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.bluetooth

import io.github.troymitchell.janus.model.Problem
import io.github.troymitchell.janus.model.RadioState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow

/**
 * One connection to a watch's serial service. It asks for no encryption: who may do what is a matter of what is said
 * over it, and the boot manager has no keys at all. But if the system has a key for the address, it encrypts by itself a
 * moment after it has connected, and hangs up if the watch refuses it. Nothing is done about the key here.
 */
internal class SerialLink(
    scope: CoroutineScope,
    connect: ((GattSignal) -> Unit) -> GattCalls,
    radio: StateFlow<RadioState>,
) : GattPipe(scope, connect, radio, { false }) {
    suspend fun open() {
        meet("no serial service")
        // A program is some hundred thousand bytes, and somebody waits for it
        calls.hurry()
        val status = subscribe()
        if (status != SUCCESS) fail(Problem.NOT_REACHED, "not subscribed", status)
    }

    companion object {
        /** As above, and let go of it if that fails. */
        suspend fun open(connect: () -> SerialLink): SerialLink {
            val link = connect()
            var opened = false
            try {
                link.open()
                opened = true
                return link
            } finally {
                if (!opened) link.close()
            }
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.bluetooth

import java.util.UUID

/** A service with a characteristic that the phone writes and one that notifies. They may be the same. */
internal class PipeService(
    val service: UUID,
    val inbox: UUID,
    val outbox: UUID,
    /** What can be read before anything else, if the service has that. */
    val info: UUID? = null,
)

/** The service a watch offers a companion: spec/protocol.md, "Bluetooth binding". */
internal val COMPANION = PipeService(
    service = UUID.fromString("4a430001-5a1e-4f7b-9d2c-6b0f3e8a71d5"),
    info = UUID.fromString("4a430002-5a1e-4f7b-9d2c-6b0f3e8a71d5"),
    inbox = UUID.fromString("4a430003-5a1e-4f7b-9d2c-6b0f3e8a71d5"),
    outbox = UUID.fromString("4a430004-5a1e-4f7b-9d2c-6b0f3e8a71d5"),
)

private val SERIAL_WAY = UUID.fromString("00000000-0000-0200-6473-5f696c666973")

/**
 * The service over which a watch gets its firmware. The watch's own of its maker had it first, and has it still. Who
 * is behind it is told by the name alone.
 */
internal val SERIAL = PipeService(
    service = UUID.fromString("00000000-0000-0000-6473-5f696c666973"),
    inbox = SERIAL_WAY,
    outbox = SERIAL_WAY,
)

/** The client configuration of a characteristic, by which notifications are switched on. */
internal val CONFIGURATION: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

/** What a watch says before it pairs. */
internal data class WatchInfo(
    /** The highest major version it speaks. */
    val major: Int,
    val minor: Int,
    /** It has the key of at least one phone, which need not be this one. */
    val knowsAPhone: Boolean,
) {
    companion object {
        /** A later version may append bytes. Null if there are fewer than the first one has. */
        fun parse(value: ByteArray): WatchInfo? {
            if (value.size < 4) return null
            return WatchInfo(
                major = value[0].toInt() and 0xff,
                minor = value[1].toInt() and 0xff,
                knowsAPhone = value[2].toInt() and 1 != 0,
            )
        }
    }
}

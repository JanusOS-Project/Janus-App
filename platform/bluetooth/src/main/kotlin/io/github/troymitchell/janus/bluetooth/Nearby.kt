// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.le.ScanResult
import android.os.SystemClock
import io.github.troymitchell.janus.model.FoundWatch
import io.github.troymitchell.janus.model.LinkException
import io.github.troymitchell.janus.model.WatchId
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch

/** One advertisement of a watch, as the scanner has it. */
internal data class Sighting(
    val address: String,
    val name: String?,
    val signal: Int,
    val paired: Boolean,
)

/**
 * The watches around, out of single sightings. The strength of a signal jumps by 10 dB from one
 * advertisement to the next, so it is smoothed: a list that changes its order all the time cannot be
 * touched. Time is in ms of any clock that does not jump.
 */
internal class Nearby {
    private class Seen(var sighting: Sighting, var signal: Double, var at: Long)

    private val seen = LinkedHashMap<String, Seen>()

    fun see(sighting: Sighting, now: Long) {
        val before = seen[sighting.address]
        if (before == null) {
            seen[sighting.address] = Seen(sighting, sighting.signal.toDouble(), now)
        } else {
            // The name is in the scan response, which does not come with every advertisement
            before.sighting = sighting.copy(name = sighting.name ?: before.sighting.name)
            before.signal += (sighting.signal - before.signal) * SMOOTHING
            before.at = now
        }
    }

    /** The nearest first. One not heard for a while is gone. */
    fun list(now: Long): List<FoundWatch> {
        seen.values.removeAll { now - it.at > GONE_MS }
        return seen.values.map {
            FoundWatch(
                id = WatchId(it.sighting.address),
                name = it.sighting.name.orEmpty(),
                signal = it.signal.roundToInt(),
                paired = it.sighting.paired,
            )
        }.sortedByDescending(FoundWatch::signal)
    }

    internal companion object {
        const val SMOOTHING = 0.25

        /** Several intervals of a watch that advertises slowly to save power. */
        const val GONE_MS = 8_000L
    }
}

/** The watches that [scan] finds, for as long as it is collected. A scan that fails is begun anew. */
internal fun pictures(scan: () -> Flow<ScanResult>): Flow<List<FoundWatch>> = channelFlow {
    val nearby = Nearby()
    val sightings = Channel<Sighting>(Channel.UNLIMITED)
    launch {
        scan()
            .retryWhen { cause, _ -> (cause is LinkException).also { if (it) delay(AGAIN) } }
            .collect { sightings.send(it.toSighting()) }
    }
    send(emptyList())
    while (true) {
        // One picture a second is calm to look at, and the first watch comes at once
        if (nearby.list(SystemClock.elapsedRealtime()).isEmpty()) {
            nearby.see(sightings.receive(), SystemClock.elapsedRealtime())
        } else {
            delay(PICTURE)
        }
        while (true) nearby.see(sightings.tryReceive().getOrNull() ?: break, SystemClock.elapsedRealtime())
        send(nearby.list(SystemClock.elapsedRealtime()))
    }
}

@SuppressLint("MissingPermission")
private fun ScanResult.toSighting() = Sighting(
    address = device.address,
    name = scanRecord?.deviceName,
    signal = rssi,
    paired = device.bondState == BluetoothDevice.BOND_BONDED,
)

private val PICTURE = 1.seconds

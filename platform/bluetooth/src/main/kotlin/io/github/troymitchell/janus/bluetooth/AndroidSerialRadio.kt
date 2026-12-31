// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.le.ScanSettings
import android.content.Context
import io.github.troymitchell.janus.model.FoundProgram
import io.github.troymitchell.janus.model.FoundWatch
import io.github.troymitchell.janus.model.LinkException
import io.github.troymitchell.janus.model.PacketPipe
import io.github.troymitchell.janus.model.Problem
import io.github.troymitchell.janus.model.RadioState
import io.github.troymitchell.janus.model.SerialRadio
import io.github.troymitchell.janus.model.WatchId
import io.github.troymitchell.janus.model.WatchProgram
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach

/**
 * The serial service of the watches near by, with the switch and the permissions of [radio]. It knows nothing of the
 * companion's connection: `WatchLoan` sees to it that there is none meanwhile.
 */
@SuppressLint("MissingPermission")
class AndroidSerialRadio internal constructor(
    private val context: Context,
    private val scope: CoroutineScope,
    private val radio: AndroidRadio,
    scanner: Scanner?,
) : SerialRadio {
    constructor(context: Context, scope: CoroutineScope, radio: AndroidRadio) : this(context, scope, radio, null)

    private val scanner = scanner ?: AndroidScanner(radio.adapter, SERIAL)

    /** Those that were seen with one of the names. Android knows the kind of an address only from a sighting. */
    private val seen = ConcurrentHashMap<String, BluetoothDevice>()

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun programs(): Flow<List<FoundProgram>> = radio.state.flatMapLatest { state ->
        if (state == RadioState.READY) pictures(::scan) else flowOf(emptyList())
    }.map { it.mapNotNull(::program) }.distinctUntilChanged()

    private fun scan() = flow {
        radio.starts.take(eager = true)
        emitAll(scanner.results(ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()))
    }.onEach { seen[it.device.address] = it.device }
        .catch { radio.permitted { throw it } }

    /** The firmware of the watch's maker advertises the same service. It is none of ours. */
    private fun program(found: FoundWatch) = WatchProgram.entries.firstOrNull { it.advertised == found.name }
        ?.let { FoundProgram(found.id, it, found.signal) }

    override suspend fun open(id: WatchId): PacketPipe {
        val device = seen[id.value] ?: throw LinkException(Problem.NOT_REACHED, "not seen since the start")
        return radio.permitted {
            SerialLink.open { SerialLink(scope, { AndroidGatt(context, device, SERIAL, it) }, radio.state) }
        }
    }

    override fun idOf(address: ByteArray) = WatchId(address.joinToString(":") { "%02X".format(it) })
}

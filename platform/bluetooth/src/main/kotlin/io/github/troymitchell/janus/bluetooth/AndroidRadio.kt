// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.bluetooth

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import io.github.troymitchell.janus.model.FoundWatch
import io.github.troymitchell.janus.model.LinkException
import io.github.troymitchell.janus.model.PacketPipe
import io.github.troymitchell.janus.model.Problem
import io.github.troymitchell.janus.model.Radio
import io.github.troymitchell.janus.model.RadioState
import io.github.troymitchell.janus.model.WatchId
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onEach

/**
 * Bluetooth LE of this phone. One object per process, living in [scope]. A [WatchId] is a Bluetooth
 * address here. [oldestMajor] is the oldest version of the protocol that the app speaks: a watch that
 * cannot reach it is refused before any dialog. [dialogs] is only needed to pair with a watch again
 * that has lost its key.
 */
@SuppressLint("MissingPermission")
class AndroidRadio internal constructor(
    private val context: Context,
    private val scope: CoroutineScope,
    private val oldestMajor: Int,
    private val dialogs: SystemDialogs,
    scanner: Scanner?,
) : Radio {
    constructor(context: Context, scope: CoroutineScope, oldestMajor: Int, dialogs: SystemDialogs) :
        this(context, scope, oldestMajor, dialogs, null)

    internal val adapter: BluetoothAdapter? =
        context.getSystemService(BluetoothManager::class.java)?.adapter
            ?.takeIf { context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) }
    private val scanner = scanner ?: AndroidScanner(adapter, COMPANION)
    private val states = MutableStateFlow(now())
    override val state = states.asStateFlow()

    /**
     * Those that were seen with the companion service. Nobody else is ever connected to: behind an
     * address alone may be the watch's boot manager. Also, Android knows the kind of an address only
     * from a sighting.
     */
    private val seen = ConcurrentHashMap<String, BluetoothDevice>()

    /** By address. */
    private val rests = ConcurrentHashMap<String, PairingRest>()

    init {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = refresh()
        }
        // For as long as the process lives
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_EXPORTED,
        )
    }

    /** Look again whether Bluetooth may be used. The system does not say when a permission changes. */
    fun refresh() {
        states.value = now()
    }

    private fun now(): RadioState = when {
        adapter == null -> RadioState.MISSING

        PERMISSIONS.any { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED } ->
            RadioState.NOT_ALLOWED

        adapter.state == BluetoothAdapter.STATE_ON -> RadioState.READY

        else -> RadioState.OFF
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun nearby(): Flow<List<FoundWatch>> = state.flatMapLatest { state ->
        if (state == RadioState.READY) pictures { scan(ScanSettings.SCAN_MODE_LOW_LATENCY) } else flowOf(emptyList())
    }.distinctUntilChanged()

    override suspend fun awaitNearby(id: WatchId) {
        // Not a filter for the address: it would have to say of which kind it is, and an app may not.
        // Low power, with the filter in the controller where there is one: the phone can sleep
        scan(ScanSettings.SCAN_MODE_LOW_POWER).first { it.device.address == id.value }
    }

    /** What advertises the companion service. Fails with a [LinkException]. */
    private fun scan(mode: Int): Flow<ScanResult> =
        scanner.results(ScanSettings.Builder().setScanMode(mode).build())
            .onEach { seen[it.device.address] = it.device }
            .catch { permitted { throw it } }

    override suspend fun open(id: WatchId, mayPair: Boolean, onPairing: () -> Unit): PacketPipe {
        val device = seen[id.value] ?: throw LinkException(Problem.NOT_REACHED, "not seen since the start")
        val rest = rests.getOrPut(id.value) { PairingRest() }
        return permitted {
            AndroidBond(context, device, dialogs).use { bond ->
                openLink(bond, mayPair, onPairing, rest) {
                    GattLink(scope, { AndroidGatt(context, device, COMPANION, it) }, bond, state, oldestMajor, rest)
                }
            }
        }
    }

    override suspend fun unpair(id: WatchId) {
        val device = seen[id.value] ?: adapter?.getRemoteDevice(id.value) ?: return
        permitted {
            AndroidBond(context, device, dialogs).use {
                // Without the right to, the key stays until somebody pairs again
                if (!it.remove(mayAsk = false)) return
                it.leave()
            }
        }
    }

    /** The user may take a permission back at any moment. That is a state and not a crash. */
    internal inline fun <T> permitted(action: () -> T): T = try {
        action()
    } catch (e: SecurityException) {
        refresh()
        throw LinkException(Problem.NOT_REACHED, "no permission", e)
    }

    companion object {
        /** What the user is asked for, once, before the first look around. */
        val PERMISSIONS = listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    }
}

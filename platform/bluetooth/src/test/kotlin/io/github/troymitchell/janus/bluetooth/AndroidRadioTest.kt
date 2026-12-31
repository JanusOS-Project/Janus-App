// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.bluetooth

import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanRecord
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import io.github.troymitchell.janus.model.LinkException
import io.github.troymitchell.janus.model.Problem
import io.github.troymitchell.janus.model.RadioState
import io.github.troymitchell.janus.model.WatchId
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** The edge, as far as a play system shows it. The rest is seen in tools/e2e only. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AndroidRadioTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val adapter = app.getSystemService(BluetoothManager::class.java).adapter

    @Before
    fun equip() {
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE, true)
        shadowOf(adapter).setState(BluetoothAdapter.STATE_ON)
        shadowOf(app).grantPermissions(*AndroidRadio.PERMISSIONS.toTypedArray())
    }

    private fun switch(state: Int) {
        shadowOf(adapter).setState(state)
        app.sendBroadcast(Intent(BluetoothAdapter.ACTION_STATE_CHANGED))
        shadowOf(app.mainLooper).idle()
    }

    @Test
    fun `the state follows the switch and the permission`() = runTest {
        val radio = AndroidRadio(app, backgroundScope, 1) { false }
        assertEquals(RadioState.READY, radio.state.value)
        switch(BluetoothAdapter.STATE_TURNING_OFF)
        assertEquals(RadioState.OFF, radio.state.value)
        switch(BluetoothAdapter.STATE_ON)
        assertEquals(RadioState.READY, radio.state.value)
        shadowOf(app).denyPermissions(AndroidRadio.PERMISSIONS.last())
        radio.refresh()
        assertEquals(RadioState.NOT_ALLOWED, radio.state.value)
    }

    @Test
    fun `a phone without Bluetooth LE says so`() = runTest {
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE, false)
        val radio = AndroidRadio(app, backgroundScope, 1) { false }
        assertEquals(RadioState.MISSING, radio.state.value)
        assertEquals(emptyList<Any>(), radio.nearby().first())
    }

    @Test
    fun `it looks for the service and nothing else, gently in the background`() = runTest {
        val radio = AndroidRadio(app, backgroundScope, 1) { false }
        val waiting = launch { radio.awaitNearby(WATCH, MutableStateFlow(false)) }
        runCurrent()
        val scan = shadowOf(adapter.bluetoothLeScanner).activeScans.single()
        assertEquals(COMPANION.service, scan.scanFilters().single().serviceUuid?.uuid)
        assertEquals(null, scan.scanFilters().single().deviceName)
        assertEquals(ScanSettings.SCAN_MODE_LOW_POWER, scan.scanSettings()?.scanMode)
        waiting.cancel()
        runCurrent()
        assertTrue(shadowOf(adapter.bluetoothLeScanner).activeScans.isEmpty())
    }

    /** Both ways to look: started in the background, each says whether it has found [WATCH]. */
    private fun TestScope.looks(scanner: PlayScanner): Map<String, Look> {
        val radio = AndroidRadio(app, backgroundScope, 1, { false }, scanner)
        val listed = Look()
        val awaited = Look()
        return mapOf(
            "nearby" to listed.apply {
                begin = {
                    backgroundScope.launch { radio.nearby().collect { found = it.any { near -> near.id == WATCH } } }
                }
            },
            "awaitNearby" to awaited.apply {
                begin = {
                    backgroundScope.launch {
                        radio.awaitNearby(WATCH, MutableStateFlow(false))
                        found = true
                    }
                }
            },
        )
    }

    private class Look {
        var found = false
        var begin: () -> Job = { Job() }
    }

    private fun TestScope.pass(time: Duration) {
        advanceTimeBy(time)
        runCurrent()
    }

    @Test
    fun `a scan that is refused in silence is asked for again`() = runTest {
        for (way in listOf("nearby", "awaitNearby")) {
            val scanner = PlayScanner(adapter) { currentTime }.apply { silent = 2 }
            val look = looks(scanner).getValue(way)
            val job = look.begin()
            runCurrent()
            assertEquals(way, 1, scanner.asked)
            pass(6.seconds)
            assertFalse(way, scanner.runs)
            pass(6.seconds)
            assertTrue(way, scanner.runs)
            assertEquals(way, 3, scanner.asked)
            scanner.see(WATCH)
            pass(1.seconds)
            assertTrue(way, look.found)
            job.cancel()
            runCurrent()
        }
    }

    @Test
    fun `a scan that was started already goes on and is not asked for any more`() = runTest {
        for (way in listOf("nearby", "awaitNearby")) {
            val scanner = PlayScanner(adapter) { currentTime }
            val look = looks(scanner).getValue(way)
            val job = look.begin()
            pass(5.minutes)
            assertTrue(way, scanner.runs)
            assertEquals(way, 2, scanner.asked)
            assertEquals(way, 0, scanner.stopped)
            scanner.see(WATCH)
            pass(1.seconds)
            assertTrue(way, look.found)
            job.cancel()
            runCurrent()
        }
    }

    @Test
    fun `a result proves that the scan runs`() = runTest {
        for (way in listOf("nearby", "awaitNearby")) {
            val scanner = PlayScanner(adapter) { currentTime }
            val job = looks(scanner).getValue(way).begin()
            pass(1.seconds)
            scanner.see(WatchId("00:11:22:33:44:66"))
            pass(5.minutes)
            assertTrue(way, scanner.runs)
            assertEquals(way, 1, scanner.asked)
            job.cancel()
            runCurrent()
        }
    }

    @Test
    fun `nothing is asked for once nobody looks any more`() = runTest {
        for (way in listOf("nearby", "awaitNearby")) {
            // Refused, so that it would ask again
            val scanner = PlayScanner(adapter) { currentTime }.apply { silent = 1 }
            val job = looks(scanner).getValue(way).begin()
            pass(5.seconds)
            job.cancel()
            pass(5.minutes)
            assertEquals(way, 1, scanner.asked)
            assertEquals(way, 1, scanner.stopped)
            assertFalse(way, scanner.runs)
        }
    }

    @Test
    fun `a scan that fails is begun anew for the list, and told to who waits for one watch`() = runTest {
        val scanner = PlayScanner(adapter) { currentTime }
        val list = looks(scanner).getValue("nearby")
        val job = list.begin()
        runCurrent()
        scanner.fail(ScanCallback.SCAN_FAILED_INTERNAL_ERROR)
        runCurrent()
        assertFalse(scanner.runs)
        pass(6.seconds)
        assertTrue(scanner.runs)
        scanner.see(WATCH)
        pass(1.seconds)
        assertTrue(list.found)
        job.cancel()
        runCurrent()

        val radio = AndroidRadio(app, backgroundScope, 1, { false }, scanner)
        val waiting = async {
            try {
                radio.awaitNearby(WATCH, MutableStateFlow(false))
                null
            } catch (e: LinkException) {
                e.problem
            }
        }
        runCurrent()
        scanner.fail(ScanCallback.SCAN_FAILED_INTERNAL_ERROR)
        assertEquals(Problem.NOT_REACHED, waiting.await())
        assertFalse(scanner.runs)
    }

    @Test
    fun `an address that was not seen with the service is not connected to`() = runTest {
        val radio = AndroidRadio(app, backgroundScope, 1) { false }
        val problem = try {
            radio.open(WatchId("00:11:22:33:44:55"), mayPair = true)
            null
        } catch (e: LinkException) {
            e.problem
        }
        assertEquals(Problem.NOT_REACHED, problem)
        assertTrue(shadowOf(adapter.getRemoteDevice("00:11:22:33:44:55")).bluetoothGatts.isEmpty())
    }

    private companion object {
        val WATCH = WatchId("00:11:22:33:44:55")
    }
}

/** The system's scanner, which may refuse without a word. [time] is in ms. */
internal class PlayScanner(private val adapter: BluetoothAdapter, private val time: () -> Long) : Scanner {
    /** Refuse the next this many times. */
    var silent = 0

    /** Bluetooth is off, which whoever starts a scan hears at once. */
    var off = false

    /** How often it has refused as there were too many. */
    var refused = 0
        private set

    data class Begun(val mode: Int, val at: Long)

    /** All that ran, and the one that runs. */
    val begun = mutableListOf<Begun>()
    var asked = 0
        private set
    var stopped = 0
        private set

    private var callback: ScanCallback? = null
    val runs get() = callback != null
    val mode get() = begun.last().mode.takeIf { runs }

    override fun start(settings: ScanSettings, callback: ScanCallback) {
        if (off) throw LinkException(Problem.NOT_REACHED, "scripted: off")
        asked++
        when {
            this.callback === callback -> callback.onScanFailed(ScanCallback.SCAN_FAILED_ALREADY_STARTED)

            silent > 0 -> silent--

            begun.count { time() - it.at < 30_000 } >= 5 -> refused++

            else -> {
                begun += Begun(settings.scanMode, time())
                this.callback = callback
            }
        }
    }

    override fun stop(callback: ScanCallback) {
        stopped++
        if (this.callback === callback) this.callback = null
    }

    fun see(id: WatchId, name: String? = null, signal: Int = -60) {
        val record = name?.let(::advertisement)
        val result = ScanResult(adapter.getRemoteDevice(id.value), 0, 1, 0, 0, 127, signal, 0, record, 0)
        checkNotNull(callback).onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, result)
    }

    /** The system makes such a record of bytes, and has no other way for others. */
    private fun advertisement(name: String): ScanRecord {
        val bytes = byteArrayOf((name.length + 1).toByte(), 0x09) + name.encodeToByteArray()
        return ScanRecord::class.java.getMethod(
            "parseFromBytes",
            ByteArray::class.java,
        ).invoke(null, bytes) as ScanRecord
    }

    /** The scan ends by itself. */
    fun fail(error: Int) {
        val failed = checkNotNull(callback)
        callback = null
        failed.onScanFailed(error)
    }
}

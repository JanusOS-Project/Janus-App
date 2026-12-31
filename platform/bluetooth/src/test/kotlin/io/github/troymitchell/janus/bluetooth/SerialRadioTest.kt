// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.bluetooth

import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import io.github.troymitchell.janus.model.FoundProgram
import io.github.troymitchell.janus.model.LinkException
import io.github.troymitchell.janus.model.Problem
import io.github.troymitchell.janus.model.RadioState
import io.github.troymitchell.janus.model.WatchId
import io.github.troymitchell.janus.model.WatchProgram
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class SerialRadioTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val adapter = app.getSystemService(BluetoothManager::class.java).adapter

    @Before
    fun equip() {
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE, true)
        shadowOf(adapter).setState(BluetoothAdapter.STATE_ON)
        shadowOf(app).grantPermissions(*AndroidRadio.PERMISSIONS.toTypedArray())
    }

    private fun TestScope.radio(scanner: Scanner?) =
        AndroidSerialRadio(app, backgroundScope, AndroidRadio(app, backgroundScope, 1) { false }, scanner)

    @Test
    fun `it looks for the serial service alone`() = runTest {
        val looking = launch { radio(null).programs().collect {} }
        runCurrent()
        val scan = shadowOf(adapter.bluetoothLeScanner).activeScans.single()
        assertEquals(SERIAL.service, scan.scanFilters().single().serviceUuid?.uuid)
        looking.cancel()
        runCurrent()
        assertTrue(shadowOf(adapter.bluetoothLeScanner).activeScans.isEmpty())
    }

    @Test
    fun `a program is known by its name, and the firmware of the maker is none of ours`() = runTest {
        val scanner = PlayScanner(adapter) { currentTime }
        var found = emptyList<FoundProgram>()
        backgroundScope.launch { radio(scanner).programs().collect { found = it } }
        runCurrent()
        scanner.see(JANUS)
        scanner.see(MAKERS, "HK10 PRO", -40)
        scanner.see(BOOT, "Janus Boot Manager", -50)
        advanceTimeBy(1.seconds)
        runCurrent()
        assertEquals(listOf(FoundProgram(BOOT, WatchProgram.BOOT_MANAGER, -50)), found)
        // The name comes with a later word of it
        scanner.see(JANUS, "JanusOS")
        advanceTimeBy(1.seconds)
        runCurrent()
        assertEquals(listOf(BOOT, JANUS), found.map { it.id })
    }

    @Test
    fun `an address that was not seen is not connected to, one a watch tells is written alike`() = runTest {
        val radio = radio(null)
        assertEquals(Problem.NOT_REACHED, failure { radio.open(JANUS) }.problem)
        assertEquals(BOOT, radio.idOf(byteArrayOf(0xC0.toByte(), 0x11, 0x22, 0x33, 0x44, 0x5F)))
    }

    private val on = MutableStateFlow(RadioState.READY)

    private suspend fun TestScope.open(gatt: PlayGatt) = SerialLink.open {
        SerialLink(
            backgroundScope,
            {
                gatt.signal = it
                gatt.connect()
            },
            on,
        )
    }

    private suspend fun failure(block: suspend () -> Unit): LinkException {
        try {
            block()
        } catch (e: LinkException) {
            return e
        }
        throw AssertionError("nothing thrown")
    }

    /** One that takes a subscription from everybody, as the serial service does. */
    private fun serial(scope: TestScope) = PlayGatt(scope.backgroundScope).apply {
        known = true
        state.value = BondState.BONDED
    }

    @Test
    fun `a link asks for no key and no version, and hurries`() = runTest {
        val gatt = serial(this)
        val link = open(gatt)
        assertEquals(listOf("connect", "mtu 517", "services", "hurry", "subscribe"), gatt.calls)
        assertEquals(244, link.packetSize)
        link.send(byteArrayOf(1, 2, 3))
        assertArrayEquals(byteArrayOf(1, 2, 3), gatt.written.single())
        gatt.signal(GattSignal.Notified(byteArrayOf(4)))
        link.close()
        assertEquals(1, link.incoming.toList().size)
    }

    @Test
    fun `without the service, or an answer, the attempt ends and lets the watch go`() = runTest {
        val none = serial(this).apply { service = false }
        assertEquals(Problem.NOT_REACHED, failure { open(none) }.problem)
        for (step in listOf("connect", "mtu 517", "services", "subscribe")) {
            val gatt = serial(this).apply { mute = step }
            assertEquals(step, Problem.NOT_REACHED, failure { open(gatt) }.problem)
            delay(3.seconds)
            assertEquals(step, listOf("disconnect", "close"), gatt.calls.takeLast(2))
        }
    }

    /** The system tries by itself a key that it has for the same address. */
    @Test
    fun `a connection that ends for a key says so, and nothing is done about the key`() = runTest {
        for (status in GattPipe.HCI_KEY_ERRORS) {
            val gatt = serial(this).apply { mute = "services" }
            launch {
                delay(1.seconds)
                gatt.signal(GattSignal.Disconnected(status))
            }
            assertEquals(Problem.KEY_REFUSED, failure { open(gatt) }.problem)
            assertFalse("bond" in gatt.calls || "remove" in gatt.calls)
        }
        val gatt = serial(this)
        val link = open(gatt)
        gatt.signal(GattSignal.Disconnected(8))
        assertNull(runCatching { link.incoming.toList() }.getOrNull())
    }

    private companion object {
        val JANUS = WatchId("F1:11:22:33:44:55")
        val BOOT = WatchId("C0:11:22:33:44:5F")
        val MAKERS = WatchId("F1:11:22:33:44:00")
    }
}

// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.bluetooth

import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanSettings
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import io.github.troymitchell.janus.bluetooth.PlayScanner.Begun
import io.github.troymitchell.janus.model.LinkException
import io.github.troymitchell.janus.model.Problem
import io.github.troymitchell.janus.model.WatchId
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** How hard the phone looks for its own watch, and how often it begins anew: Android takes five in half a minute. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AwaitNearbyTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val adapter = app.getSystemService(BluetoothManager::class.java).adapter

    @Before
    fun equip() {
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE, true)
        shadowOf(adapter).setState(BluetoothAdapter.STATE_ON)
        shadowOf(app).grantPermissions(*AndroidRadio.PERMISSIONS.toTypedArray())
    }

    /** Somebody waits for [WATCH], and [visible] says whether they look at the app. */
    private inner class Phone(private val test: TestScope, looking: Boolean) {
        val scanner = PlayScanner(adapter) { test.currentTime }
        val visible = MutableStateFlow(looking)
        val radio =
            AndroidRadio(app, test.backgroundScope, 1, { false }, scanner, ScanStarts(test.testScheduler.timeSource))
        private var job: Job = Job()
        var found = 0
            private set
        var problem: Problem? = null
            private set

        fun begin() {
            job = test.backgroundScope.launch {
                try {
                    radio.awaitNearby(WATCH, visible)
                    found++
                } catch (e: LinkException) {
                    problem = e.problem
                }
            }
            test.runCurrent()
        }

        fun giveUp() {
            job.cancel()
            test.runCurrent()
        }

        fun look(on: Boolean) {
            visible.value = on
            test.runCurrent()
        }

        fun pass(time: Duration) {
            test.advanceTimeBy(time)
            test.runCurrent()
        }

        fun assertWithinTheLimit() {
            assertEquals(0, scanner.refused)
            for (first in scanner.begun) {
                val together = scanner.begun.count { it.at in first.at until first.at + 30_000 }
                assertTrue("$together from ${first.at} ms on", together < 5)
            }
        }
    }

    @Test
    fun `while somebody looks it looks hard for a minute, and then less`() = runTest {
        val phone = Phone(this, looking = true)
        phone.begin()
        assertEquals(listOf(Begun(HARD, 0)), phone.scanner.begun)
        phone.pass(59.seconds)
        assertEquals(1, phone.scanner.begun.size)
        phone.pass(1.seconds)
        phone.pass(2.hours)
        assertEquals(listOf(Begun(HARD, 0), Begun(LESS, 60_000)), phone.scanner.begun)
        assertTrue(phone.scanner.runs)
    }

    @Test
    fun `in the background it looks gently for as long as it takes`() = runTest {
        val phone = Phone(this, looking = false)
        phone.begin()
        phone.pass(2.hours)
        assertEquals(listOf(Begun(GENTLY, 0)), phone.scanner.begun)
        assertTrue(phone.scanner.runs)
    }

    @Test
    fun `to open the app makes it look hard at once, and to leave the app gently`() = runTest {
        val phone = Phone(this, looking = false)
        phone.begin()
        phone.pass(40.seconds)
        phone.look(true)
        assertEquals(HARD, phone.scanner.mode)
        phone.pass(10.seconds)
        phone.look(false)
        assertEquals(GENTLY, phone.scanner.mode)
        phone.pass(10.minutes)
        // Each time it is opened the minute begins anew
        phone.look(true)
        phone.pass(59.seconds)
        assertEquals(HARD, phone.scanner.mode)
        phone.pass(1.seconds)
        assertEquals(LESS, phone.scanner.mode)
        phone.look(false)
        assertEquals(GENTLY, phone.scanner.mode)
        phone.assertWithinTheLimit()
    }

    @Test
    fun `whoever goes back and forth between apps is not refused, and it looks hard whenever they look`() = runTest {
        for (time in listOf(50.milliseconds, 1.seconds, 4.seconds, 7.seconds, 11.seconds, 20.seconds)) {
            val phone = Phone(this, looking = false)
            phone.begin()
            repeat(50) {
                phone.look(true)
                assertEquals("$time, round $it", HARD, phone.scanner.mode)
                phone.pass(time)
                phone.look(false)
                assertTrue("$time, round $it", phone.scanner.runs)
                phone.pass(time)
            }
            phone.assertWithinTheLimit()
            // And it does not stay so once nobody looks any more
            phone.pass(30.seconds)
            assertEquals("$time", GENTLY, phone.scanner.mode)
            phone.assertWithinTheLimit()
            phone.giveUp()
        }
    }

    @Test
    fun `at the limit it waits until it may begin again`() = runTest {
        val phone = Phone(this, looking = true)
        // Found each time, and then the connection fails
        repeat(4) {
            phone.begin()
            phone.scanner.see(WATCH)
            phone.pass(1.seconds)
        }
        assertEquals(4, phone.found)
        phone.begin()
        assertFalse(phone.scanner.runs)
        phone.pass(25.seconds)
        assertFalse(phone.scanner.runs)
        phone.pass(1.seconds)
        assertEquals(Begun(HARD, 30_000), phone.scanner.begun.last())
        assertTrue(phone.scanner.runs)
        phone.assertWithinTheLimit()
    }

    @Test
    fun `the last scan that is left is kept for who looks`() = runTest {
        val phone = Phone(this, looking = false)
        repeat(3) {
            phone.begin()
            phone.scanner.see(WATCH)
            phone.pass(1.seconds)
        }
        phone.begin()
        assertFalse(phone.scanner.runs)
        phone.look(true)
        assertEquals(HARD, phone.scanner.mode)
        phone.assertWithinTheLimit()
    }

    @Test
    fun `all scans of the app count together`() = runTest {
        val phone = Phone(this, looking = true)
        val serial = AndroidSerialRadio(app, backgroundScope, phone.radio, phone.scanner)
        for (flow in listOf(phone.radio.nearby(), serial.programs(), phone.radio.nearby(), serial.programs())) {
            val job = backgroundScope.launch { flow.collect {} }
            phone.pass(1.seconds)
            job.cancel()
            runCurrent()
        }
        assertEquals(4, phone.scanner.begun.size)
        phone.begin()
        assertFalse(phone.scanner.runs)
        phone.pass(26.seconds)
        assertTrue(phone.scanner.runs)
        phone.assertWithinTheLimit()
    }

    @Test
    fun `once the watch is found nothing begins any more`() = runTest {
        // While it looks hard, less and gently, and while a gentler scan waits for its turn
        val ways: List<(Phone) -> Unit> = listOf(
            { it.pass(5.seconds) },
            { it.pass(2.minutes) },
            { it.look(false) },
            { phone -> repeat(3) { phone.look(it % 2 == 0) }.also { phone.look(false) } },
        )
        for ((number, way) in ways.withIndex()) {
            val phone = Phone(this, looking = true)
            phone.begin()
            way(phone)
            phone.scanner.see(WatchId("00:11:22:33:44:66"))
            runCurrent()
            assertEquals("$number: another one", 0, phone.found)
            phone.scanner.see(WATCH)
            runCurrent()
            assertEquals("$number", 1, phone.found)
            assertFalse("$number", phone.scanner.runs)
            val begun = phone.scanner.begun.size
            phone.look(false)
            phone.look(true)
            phone.pass(5.minutes)
            assertEquals("$number", begun, phone.scanner.begun.size)
        }
    }

    @Test
    fun `with Bluetooth off nothing begins, and afterwards it looks hard again`() = runTest {
        val phone = Phone(this, looking = true)
        phone.begin()
        phone.pass(50.seconds)
        // Whoever waits hears of the switch, and waits for it first
        phone.giveUp()
        assertFalse(phone.scanner.runs)
        phone.pass(5.minutes)
        assertEquals(1, phone.scanner.begun.size)
        phone.begin()
        assertEquals(HARD, phone.scanner.mode)
        phone.pass(59.seconds)
        assertEquals(HARD, phone.scanner.mode)
    }

    @Test
    fun `if Bluetooth goes off just before the next scan begins, the waiting fails and does not hang`() = runTest {
        val phone = Phone(this, looking = true)
        phone.begin()
        phone.pass(59.seconds)
        phone.scanner.off = true
        assertNull(phone.problem)
        phone.pass(1.seconds)
        assertEquals(Problem.NOT_REACHED, phone.problem)
        assertFalse(phone.scanner.runs)
    }

    private companion object {
        val WATCH = WatchId("00:11:22:33:44:55")
        const val HARD = ScanSettings.SCAN_MODE_LOW_LATENCY
        const val LESS = ScanSettings.SCAN_MODE_BALANCED
        const val GENTLY = ScanSettings.SCAN_MODE_LOW_POWER
    }
}

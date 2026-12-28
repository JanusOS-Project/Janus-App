// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.firmware

import io.github.troymitchell.janus.fakes.FakePhoneClock
import io.github.troymitchell.janus.fakes.FakePhoneLanguage
import io.github.troymitchell.janus.fakes.FakePhoneMedia
import io.github.troymitchell.janus.fakes.FakeRadio
import io.github.troymitchell.janus.fakes.FakeSerialRadio
import io.github.troymitchell.janus.fakes.FakeSerialWatch
import io.github.troymitchell.janus.fakes.FakeWatch
import io.github.troymitchell.janus.fakes.InMemoryHistoryStore
import io.github.troymitchell.janus.fakes.InMemoryKnownWatchStore
import io.github.troymitchell.janus.fakes.MadeProgram
import io.github.troymitchell.janus.model.FirmwareEnd
import io.github.troymitchell.janus.model.FirmwareFile
import io.github.troymitchell.janus.model.FirmwareProblem
import io.github.troymitchell.janus.model.FirmwareStep
import io.github.troymitchell.janus.model.FirmwareTarget
import io.github.troymitchell.janus.model.LinkState
import io.github.troymitchell.janus.model.Problem
import io.github.troymitchell.janus.model.WatchAfter
import io.github.troymitchell.janus.model.WatchId
import io.github.troymitchell.janus.model.WatchProgram
import io.github.troymitchell.janus.protocol.UpdateService
import io.github.troymitchell.janus.watch.JanusDriver
import io.github.troymitchell.janus.watch.LiveWatchCenter
import io.github.troymitchell.janus.watch.PhoneIdentity
import janus.companion.v1.BeginUpdateResponse
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The owner of the connection and the runner of programs, with one watch that is paired and has both services. */
@OptIn(ExperimentalCoroutinesApi::class)
class PairedTest {
    private class World(private val test: TestScope) {
        private val radio = FakeRadio()
        val companion =
            FakeWatch(test.backgroundScope, { Instant.EPOCH.plusMillis(test.currentTime) }, WatchId("own-01"))
        val watch = FakeSerialWatch(test.backgroundScope, companion.id, WatchId("boot-1"), "0.0.1", companion, radio)
        private val serial = FakeSerialRadio(watch)
        private val clock = FakePhoneClock { test.currentTime }
        val center = LiveWatchCenter(
            scope = test.backgroundScope,
            bluetooth = radio,
            driver = JanusDriver(
                test.backgroundScope,
                PhoneIdentity("Test", "Janus", "1.0"),
                FakePhoneMedia { test.currentTime },
            ) { true },
            history = InMemoryHistoryStore(),
            known = InMemoryKnownWatchStore(),
            clock = clock,
            language = FakePhoneLanguage(),
            visible = MutableStateFlow(true),
        )
        val runner = RamRunner(
            scope = test.backgroundScope,
            center = center,
            loan = center,
            radio = serial,
            clock = clock,
            log = {},
            time = test.testScheduler.timeSource,
            thread = { StandardTestDispatcher(test.testScheduler) },
        )
        val link get() = center.watch.value?.link
        val steps = mutableListOf<FirmwareStep>()

        suspend fun paired() = apply {
            companion.services += UpdateService.ID
            companion.serialKey = {
                BeginUpdateResponse(watch.newKey().toByteString(), "boot-1".encodeUtf8(), valid_s = 600)
            }
            watch.start(WatchProgram.JANUS_OS)
            center.pair(companion.id).toList()
            pass(5.seconds)
            assertConnected()
        }

        suspend fun start() {
            val target = runner.targets().first { it.isNotEmpty() }.single()
            assertEquals(FirmwareTarget(companion.id, null, known = true), target)
            runner.start(runner.read(MadeProgram.forRam()) as FirmwareFile.Program, target)
        }

        suspend fun until(what: (FirmwareStep) -> Boolean) = withTimeout(10.minutes) {
            runner.run.mapNotNull { it?.step }.first {
                steps += it
                what(it)
            }
        }

        suspend fun end() = (until { it is FirmwareStep.Ended } as FirmwareStep.Ended).end

        fun pass(time: Duration) {
            test.advanceTimeBy(time)
            test.runCurrent()
        }

        fun assertConnected() = assertTrue("$link, ${watch.log}", link is LinkState.Connected)
    }

    @Test
    fun `a paired phone is asked nothing, and its key is good again after the restart`() = runTest {
        val world = World(this).paired()
        world.start()
        world.until { it is FirmwareStep.Sending }
        assertEquals(LinkState.Lent, world.link)
        assertEquals(FirmwareEnd.Runs(WatchProgram.JANUS_OS, "0.0.9", sent = true), world.end())
        assertEquals(emptyList<String>(), world.watch.numbers)
        // What runs from RAM is another watch to the phone, and ours is away meanwhile
        world.pass(10.seconds)
        assertTrue("${world.link}", world.link is LinkState.Searching)
        world.watch.restart()
        world.pass(6.minutes)
        world.assertConnected()
        assertEquals(WatchProgram.JANUS_OS to "0.0.1", world.watch.running)
    }

    /** One from before 0.0.1, or somebody else's. */
    @Test
    fun `a program at the place of the installed one does not cost the key of the phone`() = runTest {
        val world = World(this).paired()
        world.watch.script.samePlace = true
        world.start()
        assertEquals(FirmwareEnd.Runs(WatchProgram.JANUS_OS, "0.0.9", sent = true), world.end())
        world.pass(10.seconds)
        assertEquals(LinkState.Blocked(Problem.KEY_REFUSED), world.link)
        world.watch.restart()
        world.pass(6.minutes)
        world.assertConnected()
    }

    @Test
    fun `stopped in the middle, the phone is connected again`() = runTest {
        val world = World(this).paired()
        world.start()
        world.until { it is FirmwareStep.Sending && it.percent > 30 }
        world.runner.stop()
        val end = world.end() as FirmwareEnd.Failed
        assertEquals(FirmwareProblem.STOPPED to WatchAfter.JANUS_OS_AGAIN, end.problem to end.watch)
        world.pass(10.seconds)
        world.assertConnected()
    }

    @Test
    fun `to end the connection for good first brings the watch back`() = runTest {
        val world = World(this).paired()
        world.start()
        world.until { it is FirmwareStep.Sending }
        world.center.keepConnected(false)
        assertEquals(FirmwareProblem.STOPPED, (world.end() as FirmwareEnd.Failed).problem)
        world.pass(10.seconds)
        assertEquals(LinkState.Off, world.link)
        assertEquals(WatchProgram.JANUS_OS to "0.0.1", world.watch.running)
        assertFalse(world.companion.connected)
    }

    @Test
    fun `without a key from the watch its user is asked`() = runTest {
        val world = World(this).paired()
        world.companion.services -= UpdateService.ID
        world.companion.lose()
        world.pass(5.seconds)
        world.assertConnected()
        world.start()
        assertEquals(FirmwareEnd.Runs(WatchProgram.JANUS_OS, "0.0.9", sent = true), world.end())
        assertEquals(1, world.watch.numbers.size)
    }

    /** Wherever it goes, the phone and the watch find each other again by themselves. */
    @Test
    fun `the serial connection may go at any moment`() = runTest {
        for (frame in 1..400 step 7) {
            val world = World(this).paired()
            world.watch.script.loseAfter = frame
            world.start()
            val end = world.end()
            // As far as the watch has said that its boot manager waits, its user restarts it
            if (end is FirmwareEnd.Runs ||
                (end as FirmwareEnd.Failed).watch != WatchAfter.JANUS_OS_AGAIN
            ) {
                world.watch.restart()
            }
            world.pass(6.minutes)
            assertTrue("frame $frame: $end, ${world.link}, ${world.watch.log}", world.link is LinkState.Connected)
        }
    }
}

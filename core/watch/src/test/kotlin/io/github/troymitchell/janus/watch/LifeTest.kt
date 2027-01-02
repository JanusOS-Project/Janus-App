// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.watch

import io.github.troymitchell.janus.model.Ability
import io.github.troymitchell.janus.model.LinkState
import io.github.troymitchell.janus.model.Outcome
import io.github.troymitchell.janus.model.PairingStep
import io.github.troymitchell.janus.model.Problem
import io.github.troymitchell.janus.model.RadioState
import io.github.troymitchell.janus.protocol.ActivityService
import io.github.troymitchell.janus.protocol.CloseReason
import io.github.troymitchell.janus.protocol.MediaService
import java.time.LocalDate
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The life of a connection, after the first pairing. */
@OptIn(ExperimentalCoroutinesApi::class)
class LifeTest {
    @Test
    fun `a new start of the app connects to the known watch and shows what was last heard`() = runTest {
        val world = World(this)
        world.watch.walk(120)
        world.paired()
        world.pass(10.seconds)
        world.radio.take(world.watch)
        world.restartApp()
        runCurrent()
        assertTrue(world.link is LinkState.Searching)
        assertEquals(120, world.snapshot.today?.steps)
        assertEquals(80, world.snapshot.battery?.percent)
        world.radio.bring(world.watch)
        world.pass(1.seconds)
        world.assertConnected()
        assertEquals(1, world.radio.keys.size)
    }

    @Test
    fun `what a watch can do is known while it is away, and corrected when it is back`() = runTest {
        val world = World(this)
        world.watch.services -= MediaService.ID
        world.paired()
        world.pass(10.seconds)
        val first = Ability.entries.toSet() - Ability.MEDIA
        world.radio.take(world.watch)
        world.pass(1.seconds)
        assertEquals(first, world.snapshot.abilities)
        world.restartApp()
        runCurrent()
        assertTrue(world.link is LinkState.Searching)
        assertEquals(first, world.snapshot.abilities)
        // Another firmware, which does more in one place and less in another
        world.watch.services += MediaService.ID
        world.watch.services -= ActivityService.ID
        world.radio.bring(world.watch)
        world.pass(10.seconds)
        world.assertConnected()
        val second = Ability.entries.toSet() - Ability.HISTORY - Ability.HEART
        assertEquals(second, world.snapshot.abilities)
        assertEquals(second, world.known.known?.abilities)
    }

    @Test
    fun `the boot manager of a watch is known while it is away, and is the one it named last`() = runTest {
        val world = World(this)
        world.watch.install("0.0.2", "0.0.2-1a2b3c4+debug")
        world.paired()
        assertEquals("0.0.2-1a2b3c4+debug", world.snapshot.identity.bootManager)
        world.radio.take(world.watch)
        runCurrent()
        world.restartApp()
        world.pass(1.minutes)
        assertTrue(world.link is LinkState.Searching)
        assertEquals("0.0.2", world.snapshot.identity.firmware)
        assertEquals("0.0.2-1a2b3c4+debug", world.snapshot.identity.bootManager)
        world.radio.bring(world.watch)
        world.pass(10.minutes)
        world.assertConnected()
        // A newer one, one that cannot tell, one again, and then the JanusOS that never told
        for ((janusos, jbm) in listOf("0.0.3" to "0.0.3", "0.0.3" to null, "0.0.3" to "0.0.3", "0.0.1" to null)) {
            world.watch.install(janusos, jbm)
            world.pass(1.minutes)
            world.assertConnected()
            assertEquals(janusos, world.snapshot.identity.firmware)
            assertEquals(jbm, world.snapshot.identity.bootManager)
            assertEquals(world.snapshot.identity, world.known.known?.identity)
        }
    }

    @Test
    fun `a version without a letter is none`() = runTest {
        val world = World(this)
        world.watch.install("0.0.2", "")
        world.paired()
        assertNull(world.snapshot.identity.bootManager)
    }

    @Test
    fun `a watch that has just started may take three seconds for its first answer`() = runTest {
        val world = World(this)
        world.watch.script.starting = 3.seconds
        world.watch.install("0.0.2", "0.0.2")
        world.paired()
        world.watch.lose()
        world.pass(1.minutes)
        world.assertConnected()
        assertEquals("one for the pairing and one after it, none given up", 2, world.watch.connections)
        assertEquals("0.0.2", world.snapshot.identity.bootManager)
    }

    @Test
    fun `of a watch known from before nobody has heard what it can do until it is connected`() = runTest {
        val world = World(this).paired()
        world.pass(10.seconds)
        world.radio.take(world.watch)
        runCurrent()
        // As the app left it that did not remember this yet
        world.known.save(world.known.known?.copy(abilities = null))
        world.restartApp()
        world.pass(1.minutes)
        assertNull(world.snapshot.abilities)
        world.radio.bring(world.watch)
        world.pass(5.minutes)
        world.assertConnected()
        assertEquals(Ability.entries.toSet(), world.snapshot.abilities)
        assertEquals(Ability.entries.toSet(), world.known.known?.abilities)
    }

    @Test
    fun `a user who wants no connection has none, also after a new start`() = runTest {
        val world = World(this).paired()
        world.center.keepConnected(false)
        runCurrent()
        assertEquals(LinkState.Off, world.link)
        assertFalse(world.watch.connected)
        assertEquals(false, world.known.known?.keepConnected)
        world.restartApp()
        world.pass(1.hours)
        assertEquals(LinkState.Off, world.link)
        assertEquals(1, world.radio.opened)
        assertEquals(Outcome.Failed(Problem.NOT_CONNECTED), world.center.sync())
        world.center.keepConnected(true)
        world.pass(1.seconds)
        world.assertConnected()
        assertEquals(true, world.known.known?.keepConnected)
    }

    @Test
    fun `the end on purpose tells the watch`() = runTest {
        val world = World(this).paired()
        world.center.keepConnected(false)
        world.center.keepConnected(true)
        world.center.keepConnected(false)
        runCurrent()
        assertEquals(LinkState.Off, world.link)
        assertFalse(world.watch.connected)
    }

    @Test
    fun `a lost watch is waited for as long as it takes and says since when`() = runTest {
        val world = World(this).paired()
        world.pass(2.minutes)
        world.radio.take(world.watch)
        runCurrent()
        val since = world.clock.now()
        assertEquals(LinkState.Searching(since), world.link)
        world.pass(48.hours)
        assertEquals(LinkState.Searching(since), world.link)
        assertEquals(1, world.radio.opened)
        // One wait in the background, not one after the other
        assertEquals(1, world.radio.awaited)
        world.radio.bring(world.watch)
        world.pass(1.seconds)
        world.assertConnected()
    }

    /** When the radio was asked to connect, in ms from the start. */
    private fun World.attempts(test: kotlinx.coroutines.test.TestScope, count: Int): List<Long> {
        val times = mutableListOf<Long>()
        var opened = radio.opened
        while (times.size < count) {
            pass(100.milliseconds)
            if (radio.opened > opened) {
                opened = radio.opened
                times += test.currentTime / 1000
            }
        }
        return times
    }

    @Test
    fun `each failure waits twice as long, up to five minutes`() = runTest {
        val world = World(this).paired()
        world.radio.connecting = kotlin.time.Duration.ZERO
        world.radio.failure = Problem.NOT_REACHED
        world.watch.lose()
        runCurrent()
        val times = world.attempts(this, 12)
        val gaps = times.zipWithNext { a, b -> b - a }
        assertEquals(listOf<Long>(2, 4, 8, 16, 32, 64, 128, 256, 300, 300, 300), gaps)
    }

    @Test
    fun `a scan that fails is a failure like any other and is tried again`() = runTest {
        val world = World(this).paired()
        world.radio.failingScans = 3
        world.watch.lose()
        runCurrent()
        // It waits 1, 2, 4 and 8 s: for the lost connection and for each scan
        world.pass(14.seconds)
        assertTrue(world.link is LinkState.Searching)
        world.pass(2.seconds)
        world.assertConnected()
    }

    @Test
    fun `a session of a minute starts the waiting over, a shorter one does not`() = runTest {
        val world = World(this).paired()
        world.radio.connecting = kotlin.time.Duration.ZERO
        // Six short ones: 1, 2, 4, 8, 16, 32
        repeat(6) {
            world.watch.lose()
            world.attempts(this, 1)
            runCurrent()
            world.assertConnected()
        }
        world.watch.lose()
        var before = currentTime
        world.attempts(this, 1)
        assertTrue(currentTime - before >= 64_000)
        world.pass(61.seconds)
        world.watch.lose()
        before = currentTime
        world.attempts(this, 1)
        assertTrue(currentTime - before <= 1_100)
    }

    @Test
    fun `the user's wish cuts the waiting short`() = runTest {
        val world = World(this).paired()
        world.radio.failure = Problem.NOT_REACHED
        world.watch.lose()
        world.pass(10.minutes)
        world.radio.failure = null
        val opened = world.radio.opened
        assertEquals(Outcome.Failed(Problem.NOT_CONNECTED), world.center.sync())
        world.pass(1.seconds)
        assertEquals(opened + 1, world.radio.opened)
        world.assertConnected()
    }

    @Test
    fun `to open the app cuts the waiting short, and to leave it does not`() = runTest {
        val world = World(this).paired()
        world.radio.connecting = kotlin.time.Duration.ZERO
        world.radio.failure = Problem.NOT_REACHED
        world.watch.lose()
        // From then on it waits for five minutes each time
        world.attempts(this, 10)
        val opened = world.radio.opened
        world.pass(10.seconds)
        world.visible.value = false
        world.pass(10.seconds)
        assertEquals(opened, world.radio.opened)
        world.visible.value = true
        runCurrent()
        assertEquals(opened + 1, world.radio.opened)
        // And it starts over: 1, 2, 4
        val times = listOf(currentTime / 1000) + world.attempts(this, 3)
        assertEquals(listOf<Long>(1, 2, 4), times.zipWithNext { a, b -> b - a })
        world.radio.failure = null
        world.visible.value = false
        runCurrent()
        world.visible.value = true
        runCurrent()
        world.assertConnected()
    }

    @Test
    fun `whoever opens the app while it is trying does not wait for minutes after that has failed`() = runTest {
        val world = World(this).paired()
        world.radio.connecting = 10.seconds
        world.radio.failure = Problem.NOT_REACHED
        world.visible.value = false
        world.watch.lose()
        world.attempts(this, 10)
        val opened = world.radio.opened
        world.pass(5.seconds)
        world.visible.value = true
        world.pass(5.seconds)
        assertEquals("the attempt goes on", opened, world.radio.opened)
        world.pass(1.seconds)
        assertEquals(opened + 1, world.radio.opened)
    }

    @Test
    fun `a watch that is blocked is not tried again as the app is opened`() = runTest {
        val world = World(this).paired()
        world.watch.knowsPhone = false
        world.watch.lose()
        world.pass(5.seconds)
        val opened = world.radio.opened
        repeat(5) {
            world.visible.value = false
            world.pass(1.minutes)
            world.visible.value = true
            world.pass(1.minutes)
        }
        assertEquals(LinkState.Blocked(Problem.KEY_REFUSED), world.link)
        assertEquals(opened, world.radio.opened)
    }

    @Test
    fun `Bluetooth off ends the connection, and its return starts it at once`() = runTest {
        val world = World(this).paired()
        world.radio.failure = Problem.NOT_REACHED
        world.watch.lose()
        world.pass(10.minutes)
        world.radio.set(RadioState.OFF)
        val opened = world.radio.opened
        world.pass(1.hours)
        assertTrue(world.radio.opened <= opened + 1)
        assertTrue(world.link is LinkState.Searching)
        world.radio.failure = null
        world.radio.set(RadioState.READY)
        world.pass(1.seconds)
        world.assertConnected()
    }

    @Test
    fun `a watch that does not know the phone blocks until the user pairs again`() = runTest {
        val world = World(this)
        world.watch.walk(77)
        world.paired()
        world.watch.knowsPhone = false
        world.watch.lose()
        world.pass(5.seconds)
        assertEquals(LinkState.Blocked(Problem.KEY_REFUSED), world.link)
        val opened = world.radio.opened
        world.pass(24.hours)
        assertEquals(opened, world.radio.opened)
        assertEquals(Outcome.Failed(Problem.KEY_REFUSED), world.center.sync())

        assertTrue(world.center.pair(world.watch.id).toList().last() is PairingStep.Paired)
        runCurrent()
        world.assertConnected()
        assertEquals(world.counted(), world.copied())
    }

    @Test
    fun `forgotten by the watch is the same, at once`() = runTest {
        val world = World(this).paired()
        world.watch.forgetPhone()
        runCurrent()
        assertEquals(LinkState.Blocked(Problem.KEY_REFUSED), world.link)
        assertEquals(world.snapshot.identity, world.known.known?.identity)
    }

    @Test
    fun `another major version blocks and says which side is older`() = runTest {
        val world = World(this).paired()
        for ((major, problem) in listOf(2 to Problem.APP_TOO_OLD, 0 to Problem.WATCH_TOO_OLD)) {
            world.watch.script.major = major
            world.watch.lose()
            world.pass(5.seconds)
            assertEquals(LinkState.Blocked(problem), world.link)
            // The watch was updated, and the user tries again
            world.watch.script.major = 1
            world.center.keepConnected(true)
            world.pass(5.seconds)
            world.assertConnected()
        }
    }

    @Test
    fun `a session the watch closes comes back, with a reason that needs the user it does not`() = runTest {
        for (reason in CloseReason.entries) {
            val world = World(this).paired()
            world.watch.close(reason)
            world.pass(5.seconds)
            when (reason) {
                CloseReason.FORGOTTEN, CloseReason.SECURITY ->
                    assertEquals("$reason", LinkState.Blocked(Problem.KEY_REFUSED), world.link)

                CloseReason.VERSION ->
                    assertEquals("$reason", LinkState.Blocked(Problem.APP_TOO_OLD), world.link)

                else -> world.assertConnected()
            }
            world.center.keepConnected(false)
            runCurrent()
        }
    }

    @Test
    fun `a watch that falls silent is given up at the next question, and comes back`() = runTest {
        val world = World(this).paired()
        world.watch.script.silent = true
        assertEquals(Outcome.Failed(Problem.NOT_REACHED), world.center.locate(true))
        world.watch.script.silent = false
        world.pass(5.seconds)
        world.assertConnected()
        assertEquals(2, world.watch.connections)
    }

    @Test
    fun `a watch that says nothing to Hello is a failure like any other`() = runTest {
        val world = World(this).paired()
        world.watch.script.silent = true
        world.watch.lose()
        world.pass(2.minutes)
        assertTrue(world.watch.connections in 4..8)
        world.watch.script.silent = false
        world.pass(2.minutes)
        world.assertConnected()
    }

    @Test
    fun `lost at any packet, the next connection has everything exactly once`() = runTest {
        for (packets in 1..90) {
            val world = World(this)
            world.watch.script.page = 3
            world.watch.script.packetSize = 40
            repeat(20) {
                val at = world.clock.now().minusSeconds(900L * (it + 1))
                world.watch.walked(at, 10 + it)
                world.watch.beat(60 + it, at = at)
            }
            world.watch.resting[LocalDate.of(2026, 12, 24)] = 57
            world.watch.script.loseAfter = packets
            world.pair()
            if (world.center.watch.value == null) assertTrue(world.pair().last() is PairingStep.Paired)
            world.pass(10.seconds)
            world.assertConnected()
            val about = "lost after $packets, ${world.snapshot}, ${world.log}, ${world.watch.asked}"
            assertEquals(about, world.counted(), world.copied())
            assertEquals(about, world.measured(), world.copiedHeart())
            assertEquals(about, listOf(57), world.history.resting.map { it.bpm })
            assertTrue(about, Ability.HEART in world.snapshot.abilities.orEmpty())
            assertEquals(40, world.snapshot.settings?.brightness)
            world.center.keepConnected(false)
            runCurrent()
        }
    }

    @Test
    fun `the store is written at once for what the user chose and seldom for what the watch says`() = runTest {
        val world = World(this).paired()
        world.pass(10.seconds)
        val saves = world.known.saves
        repeat(100) {
            world.watch.walk(1)
            world.pass(1.seconds)
        }
        assertEquals(saves, world.known.saves)
        world.pass(5.seconds)
        assertEquals(100, world.known.known?.today?.steps)
        world.center.keepConnected(false)
        runCurrent()
        assertEquals(false, world.known.known?.keepConnected)
    }
}

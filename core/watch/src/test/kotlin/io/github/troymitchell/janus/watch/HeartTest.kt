// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.watch

import io.github.troymitchell.janus.model.Ability
import io.github.troymitchell.janus.model.Outcome
import io.github.troymitchell.janus.model.Problem
import io.github.troymitchell.janus.model.SettingsChange
import io.github.troymitchell.janus.model.SyncState
import io.github.troymitchell.janus.protocol.ActivityService
import io.github.troymitchell.janus.protocol.Status
import janus.companion.v1.HeartRate
import java.time.Duration
import java.time.LocalDate
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The heart rate of a watch that measures it, and the absence of all of it with one that does not. */
@OptIn(ExperimentalCoroutinesApi::class)
class HeartTest {
    private val day = LocalDate.of(2026, 12, 24)

    private fun World.asked() = watch.asked.count { it == "ReadHeartHistory" }

    private val World.hasHeart get() = Ability.HEART in snapshot.abilities.orEmpty()

    private fun World.rates() = history.resting.associate { it.day to it.bpm }

    /** One reading in each of the last [quarters], in no order. */
    private fun World.worn(quarters: Int) =
        repeat(quarters) { watch.beat(60 + it, atRest = it % 2 == 0, at = clock.now().minusSeconds(900L * (it + 1))) }

    @Test
    fun `the heart rate is copied page by page and only once, and the resting rates with the last page`() = runTest {
        val world = World(this)
        world.watch.script.page = 7
        world.worn(30)
        world.watch.resting[day] = 57
        world.watch.resting[day.minusDays(2)] = 61
        // Longer ago than the week of which a watch tells
        world.watch.resting[day.minusDays(7)] = 99
        world.paired()
        assertEquals(30, world.history.hearts.size)
        assertEquals(world.measured(), world.copiedHeart())
        assertEquals(5, world.history.heartPuts)
        assertEquals(mapOf(day.minusDays(2) to 61, day to 57), world.rates())
        assertTrue(world.hasHeart)
        assertEquals(60, world.snapshot.today?.heart?.bpm)
        assertEquals(Outcome.Done, world.center.sync())
        assertEquals("one more request for what has come since", 6, world.asked())
    }

    @Test
    fun `a quarter that goes on is replaced, and a watch that was never worn can measure all the same`() = runTest {
        val world = World(this).paired()
        assertTrue(world.hasHeart)
        assertEquals(emptyList<Any>(), world.history.hearts)
        world.watch.beat(70)
        world.center.sync()
        world.watch.beat(90)
        world.center.sync()
        val quarter = world.history.hearts.single()
        assertEquals(listOf(70, 80, 90, 2), quarter.run { listOf(low, mean, high, count) })
    }

    @Test
    fun `a later resting rate of a day replaces the earlier one, and a day that is not told stays`() = runTest {
        val world = World(this)
        world.watch.resting[day.minusDays(1)] = 60
        world.watch.resting[day] = 64
        world.paired()
        assertEquals(mapOf(day.minusDays(1) to 60, day to 64), world.rates())
        // It falls while the day goes on, and the watch may know less than it did
        world.watch.resting[day] = 58
        world.watch.resting.remove(day.minusDays(1))
        world.center.sync()
        assertEquals(mapOf(day.minusDays(1) to 60, day to 58), world.rates())
        world.watch.resting[day] = 59
        world.center.sync()
        assertEquals(59, world.rates()[day])
    }

    @Test
    fun `a watch from before it is never asked, and has no heart rate at all`() = runTest {
        val world = World(this)
        world.watch.activityVersion = 1
        world.watch.today.value = world.watch.today.value.copy(heart = HeartRate(64, 1_798_094_400))
        world.watch.walk(5)
        world.paired()
        assertEquals(Outcome.Done, world.center.sync())
        assertEquals(0, world.asked())
        assertFalse(world.hasHeart)
        assertEquals(SyncState.Idle, world.snapshot.sync)
        assertEquals("the steps are as ever", world.counted(), world.copied())
        assertNull(world.history.heartCursor(world.watch.id))
        // It gets a newer JanusOS
        world.watch.activityVersion = 2
        world.watch.beat(71)
        world.watch.lose()
        world.pass(1.minutes)
        assertTrue(world.hasHeart)
        assertEquals(world.measured(), world.copiedHeart())
    }

    @Test
    fun `a watch without the sensor says so once in a session, and that is no failure`() = runTest {
        val world = World(this)
        world.watch.heartSensor = false
        world.paired()
        repeat(3) { assertEquals(Outcome.Done, world.center.sync()) }
        assertEquals(1, world.asked())
        assertFalse(world.hasHeart)
        assertEquals(SyncState.Idle, world.snapshot.sync)
        assertNull(world.snapshot.settings?.automaticHeartRate)
        // Nobody knows what it is the next time
        world.watch.lose()
        world.pass(1.minutes)
        assertEquals(2, world.asked())
        assertFalse(world.hasHeart)
    }

    @Test
    fun `that a watch has a heart rate is known while it is away, until it says otherwise`() = runTest {
        val world = World(this).paired()
        world.pass(10.seconds)
        world.radio.take(world.watch)
        world.restartApp()
        runCurrent()
        assertTrue(world.hasHeart)
        // It cannot be read now, which says nothing of the sensor
        world.watch.script.refusals[ActivityService.READ_HEART_HISTORY] = Status.FAILED
        world.radio.bring(world.watch)
        world.pass(10.seconds)
        world.assertConnected()
        assertTrue(world.hasHeart)
        world.watch.script.refusals.clear()
        world.watch.heartSensor = false
        world.watch.lose()
        world.pass(1.minutes)
        world.assertConnected()
        assertFalse(world.hasHeart)
        assertFalse(Ability.HEART in world.known.known?.abilities.orEmpty())
    }

    @Test
    fun `a copy that breaks off goes on where it stopped`() = runTest {
        var broken = 0
        for (packets in 1..40) {
            val world = World(this)
            world.watch.script.packetSize = 60
            world.paired()
            world.watch.script.page = 3
            world.worn(21)
            val asked = world.asked()
            // The store starts over, as the first copy was empty
            world.watch.loseHistory()
            world.worn(21)
            world.watch.loseAfter(packets)
            world.center.sync()
            val before = world.history.heartPuts - 1
            world.pass(1.minutes)
            world.assertConnected()
            val about = "lost after $packets, $before pages before"
            assertEquals(about, world.measured(), world.copiedHeart())
            if (before in 2..6) {
                broken++
                // Seven pages. The one that was lost is asked for again, and one finds out that the history is another
                assertTrue("$about, ${world.asked() - asked}", world.asked() - asked <= 9)
            }
            world.center.keepConnected(false)
            runCurrent()
        }
        assertTrue("$broken", broken > 5)
    }

    @Test
    fun `a watch that has lost its history starts a new one, and the phone keeps the old`() = runTest {
        val world = World(this)
        world.watch.beat(50, at = world.clock.now().minusSeconds(86_400))
        world.watch.resting[day.minusDays(1)] = 55
        world.paired()
        world.watch.loseHistory()
        // Before the position in the old one, so that it is found only from the start
        world.watch.beat(99, at = world.clock.now().minusSeconds(3_600))
        assertEquals(Outcome.Done, world.center.sync())
        assertEquals(listOf(50, 99), world.history.hearts.map { it.low })
        assertEquals(mapOf(day.minusDays(1) to 55), world.rates())
        assertEquals(world.watch.historyId.toLong(), world.history.heartCursor(world.watch.id)?.historyId)
    }

    @Test
    fun `a clock set back takes along what would lie in the future, and the days of it`() = runTest {
        val world = World(this)
        world.watch.beat(61, at = world.clock.now().minusSeconds(4 * 86_400))
        world.watch.beat(62, at = world.clock.now().minusSeconds(3_600))
        world.watch.resting[day.minusDays(4)] = 51
        world.watch.resting[day] = 52
        world.paired()
        assertEquals(2, world.history.hearts.size)
        world.clock.change(by = Duration.ofDays(-3))
        runCurrent()
        world.watch.beat(63)
        assertEquals(Outcome.Done, world.center.sync())
        assertEquals(listOf(61, 63), world.history.hearts.map { it.low })
        assertEquals(world.measured(), world.copiedHeart())
        assertEquals(mapOf(day.minusDays(4) to 51), world.rates())
    }

    @Test
    fun `one history that cannot be read does not hold up the other, and the sync says it`() = runTest {
        val world = World(this).paired()
        for (broken in listOf(ActivityService.READ_HISTORY, ActivityService.READ_HEART_HISTORY)) {
            world.watch.walk(5)
            world.watch.beat(70)
            world.watch.script.refusals[broken] = Status.FAILED
            assertEquals(Outcome.Failed(Problem.FAILED), world.center.sync())
            assertEquals(SyncState.Failed(Problem.FAILED), world.snapshot.sync)
            val steps = broken == ActivityService.READ_HEART_HISTORY
            assertEquals(steps, world.counted() == world.copied())
            assertEquals(!steps, world.measured() == world.copiedHeart())
            world.watch.script.refusals.clear()
            assertEquals(Outcome.Done, world.center.sync())
            assertEquals(world.counted(), world.copied())
            assertEquals(world.measured(), world.copiedHeart())
        }
    }

    @Test
    fun `to measure it by itself is switched as the watch confirms it, and one without a sensor gets no switch`() =
        runTest {
            val world = World(this).paired()
            assertEquals(true, world.snapshot.settings?.automaticHeartRate)
            assertEquals(Outcome.Done, world.center.change(SettingsChange(automaticHeartRate = false)))
            assertEquals(false, world.watch.settings.value.heart?.on)
            assertEquals(false, world.snapshot.settings?.automaticHeartRate)
            assertTrue("what was measured stays", world.hasHeart)
            val without = World(this)
            without.watch.heartSensor = false
            without.paired()
            without.center.change(SettingsChange(automaticHeartRate = true))
            assertNull(without.snapshot.settings?.automaticHeartRate)
        }
}

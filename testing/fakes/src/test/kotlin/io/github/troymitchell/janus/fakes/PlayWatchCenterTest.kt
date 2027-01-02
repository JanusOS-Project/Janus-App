// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.fakes

import app.cash.turbine.test
import io.github.troymitchell.janus.model.Ability
import io.github.troymitchell.janus.model.DayPeriod
import io.github.troymitchell.janus.model.LinkState
import io.github.troymitchell.janus.model.Outcome
import io.github.troymitchell.janus.model.PairingStep
import io.github.troymitchell.janus.model.Problem
import io.github.troymitchell.janus.model.SettingsChange
import io.github.troymitchell.janus.model.SyncState
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlayWatchCenterTest {
    private val today: LocalDate = PlayWatchCenter.NOW.atZone(PlayWatchCenter.ZONE).toLocalDate()

    @Test
    fun `every scene can be played, twice the same`() = runTest {
        for (name in PlayScene.named.keys) {
            val one = PlayWatchCenter(name)
            val other = PlayWatchCenter(name)
            assertEquals(name, one.watch.value, other.watch.value)
            assertEquals(name, one.radio.value, other.radio.value)
            assertEquals(name, one.ringUntil.value, other.ringUntil.value)
            val month = today.minusDays(30)
            assertEquals(name, one.days(month, today).first(), other.days(month, today).first())
        }
    }

    @Test
    fun `there is a scene for each problem that can block`() {
        for (problem in Problem.entries) {
            val name = "blocked-" + problem.name.lowercase().replace('_', '-')
            assertEquals(LinkState.Blocked(problem), PlayWatchCenter(name).watch.value?.link)
        }
    }

    @Test
    fun `a played watch says its boot manager, cannot tell, or is from before 0_0_2`() {
        fun versions(scene: String) = PlayWatchCenter(scene).watch.value?.identity?.run { firmware to bootManager }
        assertEquals("0.0.2" to "0.0.2", versions("boot-manager"))
        assertEquals("0.0.2" to null, versions("boot-manager-unknown"))
        assertEquals("0.0.1-play" to null, versions("connected"))
    }

    @Test
    fun `an unknown scene is a mistake that says its name`() {
        val error = assertThrows(IllegalArgumentException::class.java) { PlayWatchCenter("conected") }
        assertTrue(error.message.orEmpty(), "conected" in error.message.orEmpty())
    }

    @Test
    fun `today and the history agree, wherever and whenever it is`() = runTest {
        val moments = listOf("2026-12-24T16:42:00Z", "2026-03-29T00:30:00Z", "2026-07-01T23:59:00Z").map(Instant::parse)
        for (now in moments) {
            for (zone in listOf("Europe/London", "Asia/Shanghai", "America/Los_Angeles").map(ZoneId::of)) {
                val play = PlayWatchCenter("connected", now, zone)
                val day = now.atZone(zone).toLocalDate()
                assertEquals(day, play.watch.value?.today?.day)
                assertEquals(play.watch.value?.today?.steps, play.days(day, day).first().single().steps)
                assertEquals(play.watch.value?.today?.steps, play.hours(day).first().sumOf { it.steps })
                // The last rate lies in what was measured that day, which at midnight may be the one before
                val heart = play.watch.value?.today?.heart!!
                val measured = play.heartDays(day.minusDays(1), day).first()
                    .single { it.day == heart.at.atZone(zone).toLocalDate() }.range!!
                assertTrue("$heart in $measured", heart.bpm in measured.low..measured.high && heart.at < now)
            }
        }
    }

    @Test
    fun `the heart rate of an hour lies in that of its day, and there are hours and days without one`() = runTest {
        val play = PlayWatchCenter("full-year")
        val days = play.heartDays(today.minusDays(365), today).first()
        assertEquals(366, days.size)
        assertTrue(days.any { it.resting == null })
        for (day in days.takeLast(30)) {
            val range = day.range!!
            val hours = play.heartHours(day.day).first()
            assertEquals((0..23).toList(), hours.map { it.hour })
            assertTrue("${day.day}", hours.any { it.range == null })
            assertEquals(range.low, hours.mapNotNull { it.range }.minOf { it.low })
            assertEquals(range.high, hours.mapNotNull { it.range }.maxOf { it.high })
            assertTrue("$day", range.low in 40..60 && range.high in 100..220)
            assertTrue("$day", day.resting?.let { it in 50..65 } != false)
        }
    }

    @Test
    fun `a year is a year, and nothing is nothing`() = runTest {
        assertEquals(today.minusDays(365), PlayWatchCenter("full-year").firstDay().first())
        val empty = PlayWatchCenter("empty-history")
        assertNull(empty.firstDay().first())
        assertEquals(0, empty.watch.value?.today?.steps)
        assertNull(empty.firstHeartDay().first())
        assertNull(empty.watch.value?.today?.heart)
    }

    @Test
    fun `the first watch can be paired, the second one refuses`() = runTest {
        val play = PlayWatchCenter("no-watch")
        val found = play.nearby().first { it.size == 2 }
        val refused = play.pair(found[1].id).toList()
        assertEquals(PairingStep.Failed(Problem.PAIRING_REFUSED), refused.last())
        assertNull(play.watch.value)
        val steps = play.pair(found[0].id).toList()
        assertEquals(
            listOf(PairingStep.Connecting, PairingStep.Comparing, PairingStep.SettingUp),
            steps.dropLast(1),
        )
        assertTrue(steps.last() is PairingStep.Paired)
        assertTrue(play.watch.value?.link is LinkState.Connected)
        assertEquals(Outcome.Done, play.forget())
        assertNull(play.watch.value)
    }

    @Test
    fun `a sync runs and ends, and a setting moves only after the watch would have done it`() = runTest {
        val play = PlayWatchCenter()
        val before = play.watch.value?.syncedAt
        play.watch.test {
            assertEquals(SyncState.Idle, awaitItem()?.sync)
            launch { assertEquals(Outcome.Done, play.sync()) }
            assertEquals(SyncState.Running, awaitItem()?.sync)
            assertEquals(SyncState.Idle, awaitItem()?.sync)
        }
        assertNotEquals(before, play.watch.value?.syncedAt)
        launch { assertEquals(Outcome.Done, play.change(SettingsChange(brightness = 20))) }
        runCurrent()
        assertEquals(60, play.watch.value?.settings?.brightness)
        advanceUntilIdle()
        assertEquals(20, play.watch.value?.settings?.brightness)
        assertEquals(true, play.watch.value?.settings?.automaticTime)
        play.change(SettingsChange(automaticTime = false))
        assertEquals(false, play.watch.value?.settings?.automaticTime)
    }

    @Test
    fun `calm and the reminder can be set, each alone`() = runTest {
        val play = PlayWatchCenter()
        val before = play.watch.value?.settings!!
        val hours = DayPeriod(LocalTime.of(23, 0), LocalTime.of(6, 0))
        val changes = listOf(
            SettingsChange(quietDaily = false) to before.copy(quietDaily = false),
            SettingsChange(quietHours = hours) to before.copy(quietHours = hours),
            SettingsChange(vibration = false) to before.copy(vibration = false),
            SettingsChange(sitReminder = false) to before.copy(sitReminder = false),
            SettingsChange(sitInterval = 90) to before.copy(sitInterval = 90),
            SettingsChange(sitHours = hours) to before.copy(sitHours = hours),
            SettingsChange(automaticHeartRate = false) to before.copy(automaticHeartRate = false),
        )
        for ((change, after) in changes) {
            val other = PlayWatchCenter()
            other.change(change)
            assertEquals(after, other.watch.value?.settings)
        }
    }

    @Test
    fun `a plain watch has nothing of what only some have, and one not heard has said nothing`() = runTest {
        val plain = PlayWatchCenter("plain").watch.value!!
        assertEquals(Ability.entries.toSet() - Ability.MEDIA - Ability.HEART, plain.abilities)
        assertNull(plain.today?.heart)
        assertNull(PlayWatchCenter("plain").firstHeartDay().first())
        val settings = plain.settings!!
        assertEquals(60, settings.brightness)
        val others = with(settings) {
            listOf(quietDaily, quietHours, vibration, sitReminder, sitInterval, sitHours, automaticHeartRate)
        }
        assertEquals(emptyList<Any>(), others.filterNotNull())
        assertEquals(plain.abilities, PlayWatchCenter("plain-searching").watch.value?.abilities)
        val play = PlayWatchCenter("not-heard")
        assertNull(play.watch.value?.abilities)
        assertNull(play.watch.value?.settings)
        play.keepConnected(true)
        assertEquals(Ability.entries.toSet(), play.watch.value?.abilities)
        assertEquals(60, play.watch.value?.settings?.brightness)
    }

    @Test
    fun `it speaks the phone's language until the user chooses one, and again when they go back to it`() = runTest {
        val play = PlayWatchCenter()
        fun spoken() = play.watch.value?.settings?.run { language to automaticLanguage }
        assertEquals("en" to true, spoken())
        play.change(SettingsChange(language = "zh", automaticLanguage = false))
        assertEquals("zh" to false, spoken())
        play.change(SettingsChange(brightness = 20))
        assertEquals("zh" to false, spoken())
        play.change(SettingsChange(automaticLanguage = true))
        assertEquals("en" to true, spoken())
    }

    @Test
    fun `it draws attention until the user stops it or lets it go`() = runTest {
        val play = PlayWatchCenter()
        play.locate(true)
        assertEquals(true, play.watch.value?.locating)
        play.locate(false)
        assertEquals(false, play.watch.value?.locating)
        play.locate(true)
        play.keepConnected(false)
        assertEquals(false, play.watch.value?.locating)
    }

    @Test
    fun `nothing can be asked of a watch that is away`() = runTest {
        val play = PlayWatchCenter("searching")
        val failed = Outcome.Failed(Problem.NOT_CONNECTED)
        assertEquals(failed, play.sync())
        assertEquals(failed, play.locate(true))
        assertEquals(failed, play.change(SettingsChange(brightness = 20)))
        play.keepConnected(false)
        assertEquals(LinkState.Off, play.watch.value?.link)
    }
}

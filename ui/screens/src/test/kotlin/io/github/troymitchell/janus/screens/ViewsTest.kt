// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.screens

import io.github.troymitchell.janus.model.Ability
import io.github.troymitchell.janus.model.DayHeart
import io.github.troymitchell.janus.model.HeartRange
import io.github.troymitchell.janus.model.HeartRate
import io.github.troymitchell.janus.model.HourHeart
import io.github.troymitchell.janus.model.HourSteps
import io.github.troymitchell.janus.model.LinkState
import io.github.troymitchell.janus.model.PairingStep
import io.github.troymitchell.janus.model.Problem
import io.github.troymitchell.janus.model.RadioState
import io.github.troymitchell.janus.model.SyncState
import io.github.troymitchell.janus.model.UpdateGroup
import io.github.troymitchell.janus.model.WatchId
import io.github.troymitchell.janus.model.WatchSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the screens make of the state, without a screen. */
class ViewsTest {
    private val since = Now.minusHours(2).toInstant()

    @Test
    fun `what the phone does not allow comes before what the watch does`() {
        assertEquals(Condition.NotAllowed, condition(RadioState.NOT_ALLOWED, Connected))
        assertEquals(Condition.BluetoothOff, condition(RadioState.OFF, Connected.copy(link = LinkState.Off)))
        assertEquals(Condition.Connected, condition(RadioState.READY, Connected))
        assertEquals(Condition.Syncing, condition(RadioState.READY, Connected.copy(sync = SyncState.Running)))
        assertEquals(
            Condition.Searching(since),
            condition(RadioState.READY, Connected.copy(link = LinkState.Searching(since))),
        )
        assertEquals(Condition.Connecting, condition(RadioState.READY, Connected.copy(link = LinkState.Connecting)))
        assertEquals(Condition.Off, condition(RadioState.READY, Connected.copy(link = LinkState.Off)))
        assertEquals(Condition.Lent, condition(RadioState.READY, Connected.copy(link = LinkState.Lent)))
        assertEquals(Condition.WithBrowser, condition(RadioState.READY, Connected.copy(link = LinkState.WithBrowser)))
        assertEquals(
            Condition.Blocked(Problem.KEY_REFUSED),
            condition(RadioState.READY, Connected.copy(link = LinkState.Blocked(Problem.KEY_REFUSED))),
        )
    }

    @Test
    fun `it says when the user is needed, and only then`() {
        listOf(
            Condition.NotAllowed,
            Condition.BluetoothOff,
            Condition.Off,
            Condition.WithBrowser,
            Condition.Blocked(Problem.KEY_REFUSED),
        ).forEach { assertTrue("$it", it.needsUser) }
        listOf(
            Condition.Connected,
            Condition.Syncing,
            Condition.Connecting,
            Condition.Searching(since),
            Condition.Lent,
        ).forEach { assertFalse("$it", it.needsUser) }
    }

    @Test
    fun `values are fresh while the watch is there, and dated after`() {
        assertNull(todayView(Connected, Condition.Connected, Day).asOf)
        assertEquals(Connected.heardAt, todayView(Connected, Condition.Searching(since), Day).asOf)
        // After midnight, before the watch has told its new day
        assertEquals(Connected.heardAt, todayView(Connected, Condition.Connected, Day.plusDays(1)).asOf)
    }

    @Test
    fun `what the watch does not measure is not there`() {
        val today = Connected.today!!
        val view =
            todayView(
                Connected.copy(today = today.copy(distanceMeters = null, stepGoal = null)),
                Condition.Connected,
                Day,
            )
        assertNull(view.meters)
        assertNull("no goal, no share", view.share)
        assertFalse(view.empty)
        assertTrue(todayView(Connected.copy(today = null), Condition.Connected, Day).empty)
        assertNull(
            "a goal of 0 is none",
            todayView(Connected.copy(today = today.copy(stepGoal = 0)), Condition.Connected, Day).share,
        )
    }

    @Test
    fun `the heart rate is there if the watch has said that it has one, and then only once there is some`() {
        val hours = List(24) { HourHeart(it, HeartRange(58, 97).takeIf { _ -> it == 8 }) }
        val none = List(24) { HourHeart(it, null) }
        val without = Connected.today!!.copy(heart = null)
        for (condition in listOf(Condition.Connected, Condition.Searching(since))) {
            fun heart(watch: WatchSnapshot, hours: List<HourHeart>) = todayView(watch, condition, Day, hours).heart
            assertEquals(HeartToday(Connected.today!!.heart, Day, none), heart(Connected, none))
            assertEquals(HeartToday(null, Day, hours), heart(Connected.copy(today = without), hours))
            assertNull("nothing measured yet", heart(Connected.copy(today = without), none))
            assertNull("before the first sync", heart(Connected.copy(today = null), emptyList()))
            // The hours are those of another watch, and a watch may tell its last rate and still not give a history
            for (abilities in listOf(Connected.abilities!! - Ability.HEART, emptySet(), null)) {
                assertNull("$abilities", heart(Connected.copy(abilities = abilities), hours))
            }
        }
    }

    @Test
    fun `the latest is in its hour and its day before the watch has given them, and in no others`() {
        // It is nine minutes past ten
        fun hours(ten: HeartRange?) = List(24) { HourHeart(it, if (it == 10) ten else HeartRange(58, 97)) }
        fun with(ten: HeartRange?, bpm: Int) = hours(ten).with(HeartRate(bpm, Now.toInstant()), Day, Zone)
        assertEquals(hours(HeartRange(64, 64)), with(null, 64))
        assertEquals(hours(HeartRange(61, 88)), with(HeartRange(61, 88), 64))
        assertEquals(hours(HeartRange(61, 131)), with(HeartRange(61, 88), 131))
        assertEquals(hours(HeartRange(50, 88)), with(HeartRange(61, 88), 50))
        assertEquals(hours(null), hours(null).with(null, Day, Zone))
        val before = HeartRate(131, Now.minusDays(1).toInstant())
        assertEquals(hours(null), hours(null).with(before, Day, Zone))

        val days = listOf(DayHeart(Day.minusDays(1), HeartRange(50, 90), 55), DayHeart(Day, null, null))
        val span = ChosenSpan(Range.WEEK, Day.minusDays(1), Day, Day, Day, Day)
        val view = HeartView(span, days, hours(null))
        assertEquals(
            HeartView(span, listOf(days[0], DayHeart(Day, HeartRange(64, 64), null)), hours(HeartRange(64, 64))),
            view.with(HeartRate(64, Now.toInstant()), Zone),
        )
        assertEquals(
            HeartView(span, listOf(DayHeart(Day.minusDays(1), HeartRange(50, 131), 55), days[1]), hours(null)),
            view.with(before, Zone),
        )
        assertEquals(view, view.with(null, Zone))
    }

    @Test
    fun `a chart of heart rates begins and ends at round numbers, and no bar reaches them`() {
        fun scale(vararg ranges: HeartRange) = scaleOf(ranges.toList())?.toList()
        assertNull(scale())
        assertEquals(listOf(60, 70), scale(HeartRange(64, 64)))
        assertEquals(listOf(40, 60, 80, 100), scale(HeartRange(52, 88)))
        assertEquals(listOf(40, 80, 120, 160), scale(HeartRange(47, 131)))
        assertEquals(listOf(40, 80, 120, 160), scale(HeartRange(47, 60), HeartRange(70, 131)))
        // One that is a round number itself stays clear of the edge
        assertEquals(listOf(50, 60, 70), scale(HeartRange(60, 60)))
        for (low in 20..250) {
            for (high in low..255) {
                val scale = scaleOf(listOf(HeartRange(low, high)))!!
                assertTrue("$low to $high: $scale", scale.first < low && high < scale.last)
                assertTrue("$low to $high: $scale", scale.count() in 2..4)
            }
        }
    }

    @Test
    fun `the switch of the heart rate is there only with the rest of it`() {
        for (condition in listOf(Condition.Connected, Condition.Searching(since))) {
            assertEquals(Settings, settings(Connected, condition))
            for (abilities in listOf(Connected.abilities!! - Ability.HEART, null)) {
                assertEquals(
                    Settings.copy(automaticHeartRate = null),
                    settings(Connected.copy(abilities = abilities), condition),
                )
            }
            assertNull(settings(Connected.copy(settings = null), condition))
        }
    }

    @Test
    fun `hours to come are empty, unless the watch is ahead`() {
        assertEquals(0, HourSteps(10, 0).until(10))
        assertNull(HourSteps(11, 0).until(10))
        assertEquals(40, HourSteps(11, 40).until(10))
    }

    @Test
    fun `what a watch has is by its own word alone, and can be used while it is there`() {
        val there = listOf(Condition.Connected, Condition.Syncing)
        val away = listOf(
            Condition.NotAllowed,
            Condition.BluetoothOff,
            Condition.Off,
            Condition.Blocked(Problem.WATCH_TOO_OLD),
            Condition.Searching(since),
            Condition.Connecting,
            Condition.Lent,
            Condition.WithBrowser,
        )
        for (condition in there + away) {
            assertEquals("$condition", condition in there, condition.connected)
            for (ability in Ability.entries) {
                fun answer(abilities: Set<Ability>?) =
                    feature(ability, Connected.copy(abilities = abilities), condition)

                val it = "$ability, $condition"
                val present = if (condition in there) Feature.READY else Feature.AWAY
                assertEquals(it, Feature.UNKNOWN, answer(null))
                assertEquals(it, Feature.NOT_SUPPORTED, answer(emptySet()))
                assertEquals(it, Feature.NOT_SUPPORTED, answer(Ability.entries.toSet() - ability))
                assertEquals(it, present, answer(setOf(ability)))
                assertEquals(it, present, answer(Ability.entries.toSet()))
            }
        }
        assertEquals(listOf(Feature.AWAY, Feature.READY), Feature.entries.filter(Feature::present))
    }

    @Test
    fun `back leads up step by step`() {
        assertEquals(listOf(Route.TODAY), routes(null, Route.TODAY, null))
        assertEquals(listOf(Route.TODAY, Route.WATCH, Route.SETTINGS), routes(null, Route.WATCH, Route.SETTINGS))
        // Newer versions of the app and of the watch are two pages, each one step from the watch
        for (page in setOf(Route.UPDATES, Route.WATCH_UPDATES)) {
            assertEquals(listOf(Route.TODAY, Route.WATCH, page), routes(null, Route.WATCH, page))
        }
        assertEquals(listOf(Route.UPDATES, Route.WATCH_UPDATES), UpdateGroup.entries.map { it.route })
        assertEquals(
            listOf(Route.WELCOME, Route.APP, Route.UPDATES),
            routes(PairingView.Welcome(), Route.TODAY, Route.UPDATES),
        )
        assertEquals(listOf(Route.WELCOME), routes(PairingView.Welcome(), Route.TODAY, null))
        assertEquals(listOf(Route.WELCOME, Route.FIND), routes(PairingView.Find, Route.TODAY, null))
        assertEquals(
            Route.PAIRING,
            routes(PairingView.Running(WatchId("1"), "", PairingStep.Connecting), Route.TODAY, null).last(),
        )
    }
}

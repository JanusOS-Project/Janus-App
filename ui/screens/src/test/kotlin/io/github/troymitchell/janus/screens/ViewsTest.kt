// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.screens

import io.github.troymitchell.janus.model.Ability
import io.github.troymitchell.janus.model.HeartRate
import io.github.troymitchell.janus.model.HourSteps
import io.github.troymitchell.janus.model.LinkState
import io.github.troymitchell.janus.model.PairingStep
import io.github.troymitchell.janus.model.Problem
import io.github.troymitchell.janus.model.RadioState
import io.github.troymitchell.janus.model.SyncState
import io.github.troymitchell.janus.model.UpdateGroup
import io.github.troymitchell.janus.model.WatchId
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
        assertNull(view.heart)
        assertNull(view.meters)
        assertNull("no goal, no share", view.share)
        assertFalse(view.empty)
        assertTrue(todayView(Connected.copy(today = null), Condition.Connected, Day).empty)
        val heart = HeartRate(72, Now.toInstant())
        assertEquals(
            heart,
            todayView(Connected.copy(today = today.copy(heart = heart)), Condition.Connected, Day).heart,
        )
        assertNull(
            "a goal of 0 is none",
            todayView(Connected.copy(today = today.copy(stepGoal = 0)), Condition.Connected, Day).share,
        )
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

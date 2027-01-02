// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.screens

import java.time.DayOfWeek
import java.time.LocalDate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Today is Wednesday, December 23. Which days there are is shared with the steps, and tested in [ActivityModelTest]. */
@OptIn(ExperimentalCoroutinesApi::class)
class HeartModelTest {
    private val today = MutableStateFlow(Day)
    private val history = PlayHistory()

    private fun TestScope.model(history: PlayHistory = this@HeartModelTest.history) =
        HeartModel(history, today, { DayOfWeek.MONDAY }, backgroundScope).also {
            it.view.launchIn(backgroundScope)
            runCurrent()
        }

    private val HeartModel.shown: HeartView get() = (view.value as HeartModel.Days).view

    @Test
    fun `a day goes from its lowest to its highest, with its resting rate and its hours`() = runTest {
        val model = model()
        assertEquals(LocalDate.of(2026, 12, 21)..LocalDate.of(2026, 12, 27), model.shown.first..model.shown.last)
        for (day in listOf(Day, Day.minusDays(1), Day.minusDays(2))) {
            model.choose(day)
            runCurrent()
            val hours = history.heartOf(day)
            assertEquals(hours, model.shown.hours.map { it.range })
            assertEquals(hours.filterNotNull().minOf { it.low }, model.shown.heart?.low)
            assertEquals(hours.filterNotNull().maxOf { it.high }, model.shown.heart?.high)
            assertEquals(model.shown.heart?.high, model.shown.highest?.range?.high)
            assertEquals(history.restingOf(day), model.shown.resting)
        }
    }

    @Test
    fun `a phone with steps and no heart rate has nothing to show`() = runTest {
        assertEquals(HeartModel.None, model(PlayHistory(firstHeart = null)).view.value)
    }

    @Test
    fun `one goes back to the first day with a heart rate, not with steps`() = runTest {
        val model = model(PlayHistory(firstHeart = Day.minusDays(2)))
        assertFalse(model.shown.earlier)
        assertTrue(model(PlayHistory(firstHeart = Day.minusDays(3))).shown.earlier)
    }

    @Test
    fun `a day without one has no range, no highest hour and no scale`() = runTest {
        val model = model(PlayHistory(firstHeart = Day.minusDays(9)))
        model.show(Range.MONTH)
        model.choose(Day.minusDays(12))
        runCurrent()
        assertNull(model.shown.heart)
        assertNull(model.shown.resting)
        assertNull(model.shown.highest)
        assertTrue("that of the month stays", model.shown.scale != null)
        model.turn(-1)
        runCurrent()
        assertNull(model.shown.scale)
        assertNull(model.shown.restingScale)
    }

    @Test
    fun `the days and the hours have one scale, which a chosen day does not move`() = runTest {
        val model = model()
        val scale = model.shown.scale!!
        for (day in model.shown.days.map { it.day }) {
            model.choose(day)
            runCurrent()
            assertEquals(scale, model.shown.scale)
            assertTrue(model.shown.hours.mapNotNull { it.range }.all { scale.first < it.low && it.high < scale.last })
        }
    }

    @Test
    fun `whoever comes from today's card finds today, and the range as it was left`() = runTest {
        val model = model()
        model.show(Range.MONTH)
        model.choose(Day.minusDays(5))
        runCurrent()
        assertEquals(Day.minusDays(5), model.shown.chosen)
        model.chooseToday()
        runCurrent()
        assertEquals(Day, model.shown.chosen)
        assertEquals(Range.MONTH, model.shown.range)
    }
}

// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.glass

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import io.github.troymitchell.janus.glass.figure.Bar
import io.github.troymitchell.janus.glass.figure.BarChart
import io.github.troymitchell.janus.glass.figure.Level
import io.github.troymitchell.janus.glass.figure.RollingNumber
import io.github.troymitchell.janus.glass.figure.Scale
import io.github.troymitchell.janus.glass.theme.Janus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class FiguresTest : Bench() {
    private val week = listOf(6240, 8412, 5130, 0, 9120, null, null).mapIndexed { index, steps ->
        Bar(steps, "MTWTFSS"[index].toString(), "day $index, ${steps ?: "not yet"}")
    }
    private var chosen by mutableStateOf<Int?>(4)

    private fun chart(rtl: Boolean = false) = show(rtl = rtl) {
        BarChart(week, chosen, { chosen = it }, "Steps by day", Modifier.padding(20.dp))
    }

    @Test
    fun `each bar speaks for itself and can be chosen`() {
        chart()
        rule.onNodeWithContentDescription("day 4, 9120").assertIsSelected()
        rule.onNodeWithContentDescription("day 1, 8412").assertIsNotSelected().performClick()
        assertEquals(1, chosen)
    }

    @Test
    fun `a day without steps can be chosen, one that has not come cannot`() {
        chart()
        rule.onNodeWithContentDescription("day 3, 0").performClick()
        assertEquals(3, chosen)
        rule.onNodeWithContentDescription("day 5, not yet").performClick()
        assertEquals(3, chosen)
    }

    @Test
    fun `a finger slides over the bars`() {
        chart()
        val seen = mutableListOf<Int?>()
        rule.onNodeWithContentDescription("Steps by day").performTouchInput {
            down(centerLeft + center.copy(x = 10f, y = 0f))
        }
        repeat(8) {
            rule.onNodeWithContentDescription("Steps by day").performTouchInput {
                moveBy(center.copy(x = width / 14f, y = 0f))
            }
            if (seen.lastOrNull() != chosen) seen += chosen
        }
        assertEquals(listOf(0, 1, 2, 3, 4), seen.filterNotNull().distinct().sorted())
    }

    @Test
    fun `arrow keys go through the days as they lie`() {
        chart(rtl = true)
        val chart = rule.onNodeWithContentDescription("Steps by day")
        chart.requestFocus()
        chart.performKeyInput { pressKey(Key.DirectionRight) }
        assertEquals(3, chosen)
        chart.performKeyInput { pressKey(Key.DirectionLeft) }
        assertEquals(4, chosen)
    }

    /** Seven days from the lowest to the highest of something, with numbers beside them. */
    private fun ranges(rtl: Boolean) = show(rtl = rtl) {
        val days = listOf(50 to 120, 50 to 90, 0 to 0, 60 to 60, 55 to 130, null, null).mapIndexed { index, range ->
            Bar(range?.second, "MTWTFSS"[index].toString(), "day $index", from = range?.first ?: 0)
        }
        val scale = Scale(40, 160, listOf(40, 80, 120, 160).map { Level(it, "$it") })
        BarChart(days, chosen, { chosen = it }, "Ranges", Modifier.padding(20.dp), height = 96.dp, scale = scale)
    }

    private fun findsRanges(rtl: Boolean) {
        ranges(rtl)
        val chart = rule.onNodeWithContentDescription("Ranges")
        val days = List(7) { rule.onNodeWithContentDescription("day $it").getUnclippedBoundsInRoot() }
        val whole = chart.getUnclippedBoundsInRoot()
        assertTrue("$days", days.all { it.left >= whole.left - 1.dp && it.right <= whole.right + 1.dp })
        assertTrue("room for the numbers", whole.width < 360.dp)
        // Where one lies is where it is chosen
        for (index in listOf(0, 3, 1, 4, 2)) {
            chart.performTouchInput {
                val x = (days[index].left + days[index].right) / 2 - whole.left
                click(center.copy(x = x.toPx()))
            }
            assertEquals(index, chosen)
        }
        rule.onNodeWithContentDescription("day 5").performClick()
        assertEquals("it has not come yet", 2, chosen)
    }

    @Test
    fun `bars that hang are found by a finger like others, beside their numbers`() = findsRanges(rtl = false)

    @Test
    fun `also from right to left`() = findsRanges(rtl = true)

    @Test
    fun `a number says what it will be while it still rolls`() {
        var steps by mutableStateOf("6,240")
        show { RollingNumber(steps, Janus.type.hero, Modifier.testTag("steps")) }
        rule.mainClock.autoAdvance = false
        rule.runOnIdle { steps = "7,000" }
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(80)
        rule.onNodeWithText("7,000").assertExists()
        rule.onNodeWithTag("steps").assertTextEquals("7,000")
    }

    @Test
    fun `a number that has no room gets smaller, it is not cut`() {
        show(font = 2f) { RollingNumber("123,456", Janus.type.hero, Modifier.widthIn(max = 180.dp).testTag("steps")) }
        assertTrue(rule.onNodeWithTag("steps").getUnclippedBoundsInRoot().width <= 180.5.dp)
        rule.onNodeWithText("123,456").assertExists()
    }
}

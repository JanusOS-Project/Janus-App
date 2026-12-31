// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.glass

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.troymitchell.janus.glass.control.BarAction
import io.github.troymitchell.janus.glass.control.Dial
import io.github.troymitchell.janus.glass.control.FoldRow
import io.github.troymitchell.janus.glass.control.GlassBar
import io.github.troymitchell.janus.glass.control.GlassButton
import io.github.troymitchell.janus.glass.control.LinkRow
import io.github.troymitchell.janus.glass.control.Place
import io.github.troymitchell.janus.glass.control.RoundButton
import io.github.troymitchell.janus.glass.control.Segments
import io.github.troymitchell.janus.glass.control.Slider
import io.github.troymitchell.janus.glass.control.SwitchRow
import io.github.troymitchell.janus.glass.control.Symbols
import io.github.troymitchell.janus.glass.material.GlassQuality
import io.github.troymitchell.janus.glass.theme.JanusTheme
import kotlin.math.PI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class ControlsTest : Bench() {
    private val places =
        listOf(Place("Today", Symbols.Today), Place("Activity", Symbols.Activity), Place("Watch", Symbols.Watch))
    private val sync = BarAction("Sync", Symbols.Sync) {}

    @Test
    fun `places are tabs that say which one is chosen`() {
        var chosen by mutableIntStateOf(0)
        show { GlassBar(places, chosen, { chosen = it }) }
        rule.onNodeWithText("Today").assertRole(Role.Tab).assertIsSelected()
        rule.onNodeWithText(
            "Watch",
        ).assertIsNotSelected().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp).performClick()
        assertEquals(2, chosen)
        rule.onNodeWithText("Watch").assertIsSelected()
    }

    @Test
    fun `a finger slides along the bar and chooses where it is lifted`() {
        var chosen by mutableIntStateOf(0)
        val passed = mutableListOf<Int>()
        show {
            GlassBar(places, chosen, {
                chosen = it
                passed += it
            })
        }
        rule.onNodeWithText("Today").performTouchInput {
            down(center)
            moveBy(center.copy(x = width.toFloat(), y = 0f))
        }
        rule.waitForIdle()
        assertEquals("nothing before the finger is lifted", emptyList<Int>(), passed)
        rule.onNodeWithText("Today").performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(listOf(1), passed)
    }

    @Test
    fun `a finger that leaves the bar upwards changes nothing`() {
        var chosen by mutableIntStateOf(0)
        show { GlassBar(places, chosen, { chosen = it }) }
        rule.onNodeWithText("Today").performTouchInput {
            down(center)
            moveBy(center.copy(x = width * 2f, y = 0f))
            moveBy(center.copy(x = 0f, y = -height * 3f))
            up()
        }
        rule.waitForIdle()
        assertEquals(0, chosen)
    }

    @Test
    fun `right to left the first place is on the right`() {
        var chosen by mutableIntStateOf(1)
        show(rtl = true) { GlassBar(places, chosen, { chosen = it }) }
        val left = rule.onNodeWithText("Watch").fetchSemanticsNode().boundsInRoot.left
        val right = rule.onNodeWithText("Today").fetchSemanticsNode().boundsInRoot.left
        assertTrue(left < right)
        rule.onNodeWithText("Today").performTouchInput { click() }
        assertEquals(0, chosen)
    }

    @Test
    fun `no name in the bar is cut, however large the text and small the phone`() {
        var font by mutableFloatStateOf(1f)
        var width by mutableStateOf(411.dp)
        var pixels by mutableFloatStateOf(1f)
        show {
            CompositionLocalProvider(LocalDensity provides Density(pixels, font)) {
                GlassBar(places, 0, {}, Modifier.width(width), action = BarAction("Connect", Symbols.Sync) {})
            }
        }
        for (dp in listOf(320.dp, 371.dp)) {
            for (scale in listOf(1f, 1.3f, 1.5f, 2f)) {
                for (density in listOf(1.5f, 2f, 2.625f)) {
                    rule.runOnIdle {
                        width = dp
                        font = scale
                        pixels = density
                    }
                    rule.waitForIdle()
                    (places.map { it.name } + "Connect").forEach { name ->
                        val laid = mutableListOf<TextLayoutResult>()
                        val asked = rule.onNodeWithText(
                            name,
                            useUnmergedTree = true,
                        ).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action
                        assertEquals(true, rule.runOnIdle { asked?.invoke(laid) })
                        assertFalse("$name at $scale on $dp with $density", laid.single().isLineEllipsized(0))
                    }
                }
            }
        }
    }

    @Test
    fun `a place with something new says so beside its name, and no other does`() {
        var new by mutableStateOf<String?>("Something new")
        var chosen by mutableIntStateOf(0)
        show { GlassBar(places.dropLast(1) + places.last().copy(mark = new), chosen, { chosen = it }) }

        fun state(name: String) =
            rule.onNodeWithText(name).fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)
        assertEquals(listOf(null, null, "Something new"), places.map { state(it.name) })
        rule.onNodeWithText("Watch").assertIsNotSelected().performClick()
        assertEquals(2, chosen)
        rule.onNodeWithText("Watch").assertIsSelected()
        assertEquals("until whoever shows it takes it away", "Something new", state("Watch"))
        new = null
        rule.waitForIdle()
        assertEquals(null, state("Watch"))
    }

    @Test
    fun `the dot at the last place is whole, however large the text and in either language`() {
        var names by mutableStateOf(places.map { it.name })
        var font by mutableFloatStateOf(1f)
        var mark by mutableStateOf<String?>(null)
        show {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, font)) {
                val all = places.mapIndexed { index, it -> it.copy(name = names[index]) }
                // The width that a phone of 411 dp has for it
                GlassBar(all.dropLast(1) + all.last().copy(mark = mark), 0, {}, Modifier.width(371.dp), sync)
            }
        }

        fun picture(new: String?): PixelMap {
            rule.runOnIdle { mark = new }
            rule.waitForIdle()
            return rule.onRoot().captureToImage().toPixelMap()
        }
        val whole = with(rule.density) { PI * (3.5.dp.toPx() * 3.5.dp.toPx()) }
        for (language in listOf(listOf("Today", "Activity", "Watch"), listOf("今天", "活动", "手表"))) {
            for (scale in listOf(1f, 1.3f, 1.5f, 2f)) {
                rule.runOnIdle {
                    names = language
                    font = scale
                }
                val without = picture(null)
                val with = picture("Something new")
                val drawn = (0 until with.width * with.height).count {
                    val (x, y) = it % with.width to it / with.width
                    with[x, y] != without[x, y]
                }
                assertTrue("$language at $scale: $drawn of ${whole.toInt()} pixels", drawn >= whole)
            }
        }
    }

    @Test
    fun `the action says what is under way and is as large as a thumb`() {
        var asked = 0
        var busy by mutableStateOf<String?>(null)
        show { GlassBar(places, 0, {}, action = BarAction("Sync", Symbols.Sync, busy) { asked++ }) }
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(1000)
        rule.onNodeWithContentDescription("Sync").assertRole(Role.Button).assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, asked)
        busy = "Syncing"
        rule.mainClock.advanceTimeBy(1000)
        rule.onNodeWithContentDescription("Sync").assertState("Syncing")
    }

    @Test
    fun `below a place the bar is the way back`() {
        var back = 0
        show { GlassBar(places, 2, {}, back = { back++ }) }
        rule.onNodeWithContentDescription("Back").assertRole(Role.Button).assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, back)
        rule.onNodeWithText("Today").assertDoesNotExist()
    }

    @Test
    fun `a switch waits for the watch and says so`() {
        var wish by mutableStateOf<Boolean?>(null)
        var on by mutableStateOf(false)
        show { SwitchRow("24-hour clock", on, { wish = it }, wish = wish) }
        val row = rule.onNodeWithText("24-hour clock")
        row.assertRole(Role.Switch).assertIsOff().assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(true, wish)
        row.assertIsOff().assertState("Waiting for the watch")
        // A second tap takes the wish back
        row.performClick()
        assertEquals(false, wish)
        on = true
        wish = null
        row.assertIsOn()
    }

    @Test
    fun `a slider reports once, when the finger is lifted`() {
        val sent = mutableListOf<Int>()
        val seen = mutableListOf<Int?>()
        show { Slider(50, 0..100, 5, "Brightness", { "$it percent" }, { sent += it }, onMove = { seen += it }) }
        val slider = rule.onNodeWithContentDescription("Brightness")
        slider.assertPosition(50, 0..100).assertState("50 percent").assertHeightIsAtLeast(48.dp)
        slider.performTouchInput {
            down(center)
            repeat(10) { moveBy(center.copy(x = width * .025f, y = 0f)) }
        }
        assertEquals(emptyList<Int>(), sent)
        assertTrue("the number under the finger is told: $seen", seen.last()!! > 60)
        slider.performTouchInput { up() }
        assertEquals(1, sent.size)
        assertTrue(sent.single() % 5 == 0 && sent.single() in 65..80)
    }

    @Test
    fun `a tap on a slider changes nothing`() {
        val sent = mutableListOf<Int>()
        show { Slider(50, 0..100, 5, "Brightness", { "$it" }, { sent += it }) }
        rule.onNodeWithContentDescription("Brightness").performTouchInput { click(centerRight) }
        assertEquals(emptyList<Int>(), sent)
    }

    @Test
    fun `a slider listens to the keyboard and to TalkBack`() {
        val sent = mutableListOf<Int>()
        show { Slider(50, 0..100, 5, "Brightness", { "$it" }, { sent += it }) }
        val slider = rule.onNodeWithContentDescription("Brightness")
        slider.requestFocus()
        slider.performKeyInput { pressKey(Key.DirectionRight) }
        slider.performKeyInput { pressKey(Key.DirectionLeft) }
        slider.performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(83f)) }
        assertEquals(listOf(55, 45, 85), sent)
    }

    @Test
    fun `right to left the left arrow makes it more`() {
        val sent = mutableListOf<Int>()
        show(rtl = true) { Slider(50, 0..100, 5, "Brightness", { "$it" }, { sent += it }) }
        val slider = rule.onNodeWithContentDescription("Brightness")
        slider.requestFocus()
        slider.performKeyInput { pressKey(Key.DirectionLeft) }
        assertEquals(listOf(55), sent)
    }

    @Test
    fun `the dial goes one step per tap and stops at the end of its range`() {
        var goal by mutableIntStateOf(9_000)
        show { Dial(goal, 1_000..10_000, 500, "Goal", { "$it" }, { goal = it }, unit = "steps") }
        rule.onNodeWithContentDescription("Goal").assertPosition(9_000, 1_000..10_000).assertState("9000 steps")
        repeat(2) { rule.onNodeWithContentDescription("More").performClick() }
        assertEquals(10_000, goal)
        rule.onNodeWithContentDescription("More").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Less").performClick()
        assertEquals(9_500, goal)
    }

    @Test
    fun `the dial is pushed along and rests on a step`() {
        var goal by mutableIntStateOf(8_000)
        show { Dial(goal, 1_000..40_000, 500, "Goal", { "$it" }, { goal = it }) }
        rule.onNodeWithContentDescription("Goal").performTouchInput {
            down(center)
            repeat(12) { moveBy(center.copy(x = -10.dp.toPx(), y = 0f)) }
            advanceEventTime(400)
            up()
        }
        rule.waitForIdle()
        assertTrue("$goal", goal in 11_500..14_000 && goal % 500 == 0)
    }

    @Test
    fun `a row opens in its place, by a tap, the keyboard and TalkBack`() {
        lateinit var input: InputModeManager
        show {
            input = LocalInputModeManager.current
            FoldRow("Why", "Because.", more = { LinkRow("There", {}) })
        }
        val row = rule.onNodeWithText("Why")
        val closed = SemanticsMatcher.keyIsDefined(SemanticsActions.Expand)
        val open = SemanticsMatcher.keyIsDefined(SemanticsActions.Collapse)

        fun assertOpen(yes: Boolean) {
            rule.waitForIdle()
            row.assert(if (yes) open else closed).assert(if (yes) !closed else !open)
            for (text in listOf("Because.", "There")) {
                rule.onNodeWithText(text).run { if (yes) assertIsDisplayed() else assertDoesNotExist() }
            }
        }
        row.assertRole(Role.Button).assertHeightIsAtLeast(56.dp)
        assertOpen(false)
        row.performClick()
        assertOpen(true)
        row.performClick()
        assertOpen(false)
        // Android gives a row the focus only once somebody uses a keyboard
        rule.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        row.requestFocus()
        row.performKeyInput { pressKey(Key.Enter) }
        assertOpen(true)
        row.performSemanticsAction(SemanticsActions.Collapse) { assertTrue(it()) }
        assertOpen(false)
        row.performSemanticsAction(SemanticsActions.Expand) { assertTrue(it()) }
        assertOpen(true)
    }

    @Test
    fun `a row is open for whoever has asked for it already, and stays as it was left`() {
        val tester = StateRestorationTester(rule)
        tester.setContent {
            JanusTheme(false, GlassQuality.SOLID, motion = false) { FoldRow("Why", "Because.", opened = true) }
        }
        rule.onNodeWithText("Because.").assertIsDisplayed()
        rule.onNodeWithText("Why").performClick()
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("Because.").assertDoesNotExist()
    }

    @Test
    fun `segments are tabs`() {
        var chosen by mutableIntStateOf(0)
        show { Segments(listOf("Week", "Month"), chosen, { chosen = it }, Modifier.width(300.dp)) }
        rule.onNodeWithText("Week").assertRole(Role.Tab).assertIsSelected()
        rule.onNodeWithText("Month").performClick()
        assertEquals(1, chosen)
    }

    @Test
    fun `targets stay large, and grow with the text`() {
        show(font = 2f) {
            Column {
                GlassButton("Pair", {})
                RoundButton(Symbols.Plus, "More", {})
                LinkRow("Language", {}, value = "English")
            }
        }
        rule.onNodeWithText("Pair").assertRole(Role.Button).assertHeightIsAtLeast(56.dp)
        rule.onNodeWithContentDescription("More").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        rule.onNodeWithText("Language").assertHeightIsAtLeast(56.dp)
    }
}

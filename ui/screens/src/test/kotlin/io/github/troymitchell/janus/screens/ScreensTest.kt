// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.screens

import android.content.Context
import android.os.Looper
import android.provider.Settings.System
import android.view.View
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.test.core.app.ApplicationProvider
import io.github.troymitchell.janus.fakes.InMemoryAppSettings
import io.github.troymitchell.janus.fakes.PlayFirmware
import io.github.troymitchell.janus.fakes.PlayUpdates
import io.github.troymitchell.janus.glass.material.GlassQuality
import io.github.troymitchell.janus.glass.theme.JanusTheme
import io.github.troymitchell.janus.model.Ability
import io.github.troymitchell.janus.model.DayPeriod
import io.github.troymitchell.janus.model.FoundWatch
import io.github.troymitchell.janus.model.HeartRate
import io.github.troymitchell.janus.model.LinkState
import io.github.troymitchell.janus.model.Outcome
import io.github.troymitchell.janus.model.PairingStep
import io.github.troymitchell.janus.model.Problem
import io.github.troymitchell.janus.model.RadioState
import io.github.troymitchell.janus.model.SettingsChange
import io.github.troymitchell.janus.model.WatchId
import io.github.troymitchell.janus.model.WatchSettings
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.abs
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Keeps a time in one line. */
private const val SPACE = "\u00A0"

/** The whole interface over a played watch, used as a person uses it. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h914dp-420dpi")
class ScreensTest {
    @get:Rule
    val rule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private var access = PlayAccess()
    private val settings = InMemoryAppSettings()
    private val firmware = PlayFirmware()
    private val updates = PlayUpdates()
    private val back = DirectNavigationEventInput()
    private lateinit var view: View

    private var now = Now

    private fun start(
        center: PlayCenter,
        history: PlayHistory = PlayHistory(),
        dark: Boolean = false,
    ) = rule.setContent {
        val dispatcher = LocalNavigationEventDispatcherOwner.current!!.navigationEventDispatcher
        DisposableEffect(dispatcher) {
            dispatcher.addInput(back)
            onDispose { dispatcher.removeInput(back) }
        }
        view = LocalView.current
        JanusTheme(dark, GlassQuality.LENS, motion = true) {
            JanusContent(center, history, settings, firmware, updates, center, access) { now }
        }
    }

    private fun tap(text: String) {
        val button = hasText(text) and hasClickAction()
        // What floats has nothing to scroll
        if (rule.onAllNodes(
                button and hasAnyAncestor(hasScrollAction()),
            ).fetchSemanticsNodes().isNotEmpty()
        ) {
            rule.reach(button)
        }
        rule.onNode(button).performClick()
        rule.waitForIdle()
    }

    private fun goBack() {
        rule.runOnUiThread { back.backCompleted() }
        rule.waitForIdle()
    }

    @Test
    fun `from the first start to the day`() {
        val center = PlayCenter(radio = RadioState.NOT_ALLOWED)
        center.steps = flow {
            center.watch.value = Connected
            emit(PairingStep.Paired(Identity))
        }
        access.then = { center.radio.value = RadioState.READY }
        start(center)
        rule.onNodeWithText("Find my watch").assertHeightIsAtLeast(56.dp)
        center.found.value = listOf(FoundWatch(WatchId("1"), "Ada's watch", -48, false))
        tap("Find my watch")
        assertEquals(listOf("allow"), access.asked)
        tap("Ada's watch")
        assertEquals(listOf("pair 1"), center.asked)
        rule.onNodeWithText("Ready").assertExists()
        // The model waits in the time of the main looper, which stands still in a test
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        rule.waitForIdle()
        rule.onNodeWithContentDescription("6,240 steps, of 8,000 steps").assertIsDisplayed()
    }

    @Test
    fun `the search for the watch is over when the watch says so`() {
        val center = PlayCenter(Connected)
        start(center)
        tap("Watch")
        tap("Find")
        rule.onNodeWithText("It buzzes now").assertExists()
        rule.onNodeWithText("Find").assertDoesNotExist()
        // Somebody has found it and touched it, on the watch
        center.watch.value = Connected
        rule.waitForIdle()
        rule.onNodeWithText("It buzzes now").assertDoesNotExist()
        tap("Find")
        tap("Stop")
        rule.onNodeWithText("Find").assertExists()
        assertEquals(listOf("locate true", "locate true", "locate false"), center.asked)
    }

    @Test
    fun `an open page goes with the time`() {
        start(PlayCenter(Connected))
        tap("Watch")
        rule.onNodeWithContentDescription("10:09", substring = true).assertExists()
        now = Now.plusMinutes(1)
        rule.mainClock.advanceTimeBy(60_000)
        rule.onNodeWithContentDescription("10:10", substring = true).assertExists()
    }

    @Test
    fun `back leads from each page to the watch, and from there to today`() {
        start(PlayCenter(Connected))
        tap("Watch")
        val pages = mapOf(
            "Settings" to "Brightness",
            "Watch updates" to "Look now",
            "About this watch" to "Serial number",
            "Music on your watch" to "Allow in Android's settings",
            "App updates" to "Look now",
            "Privacy" to "What is kept",
            "Licences" to "Instrument Sans",
        )
        pages.forEach { (row, there) ->
            tap(row)
            rule.onNodeWithText(there).assertExists()
            rule.onNodeWithText("Unpair").assertDoesNotExist()
            goBack()
            rule.onNodeWithText(there).assertDoesNotExist()
            rule.onNodeWithText("Unpair").assertExists()
        }
        goBack()
        rule.onNodeWithText("Through the day").assertExists()
    }

    @Test
    fun `each work has its licence in full, one step below the list`() {
        start(PlayCenter(Connected))
        tap("Watch")
        tap("Licences")
        val works = Licences(context.assets).works
        assertEquals(listOf("Janus", "Instrument Sans"), works.filterNot(Work::library).map(Work::name))
        for (work in works) {
            tap(work.name)
            val last = Licences(context.assets).text(work.texts.last()).last()
            rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(last))
            rule.onNodeWithText(last).assertIsDisplayed()
            goBack()
            rule.onNodeWithText("Libraries").assertExists()
        }
        goBack()
        rule.onNodeWithText("Unpair").assertExists()
    }

    @Test
    fun `what is the watch's and what is the app's stand apart, and to unpair comes last`() {
        shadowOf(context.packageManager).getInternalMutablePackageInfo(context.packageName).versionName = "1.2.3"
        start(PlayCenter(Connected))
        tap("Watch")
        val page = hasAnyAncestor(hasScrollAction())
        fun top(node: SemanticsMatcher) = rule.onNode(node and page).fetchSemanticsNode().positionInRoot.y
        val rows = listOf(
            isHeading() and hasText("Watch"),
            hasText("Settings"),
            hasText("Watch updates"),
            hasText("About this watch"),
            isHeading() and hasText("This app"),
            hasText("Stay connected"),
            hasText("Music on your watch"),
            hasText("Notifications"),
            hasText("Language"),
            hasText("Version") and hasText("1.2.3"),
            hasText("App updates"),
            hasText("Privacy"),
            hasText("Licences"),
            hasText("Developer options"),
            hasText("Unpair"),
        )
        val tops = rows.map(::top)
        assertEquals(tops.sorted(), tops)
        rows.filterIndexed { index, _ -> index != 0 && index != 4 }.forEach {
            rule.onNode(it and page).assertHeightIsAtLeast(48.dp)
        }
    }

    @Test
    fun `what the system keeps for the app is one tap away`() {
        start(PlayCenter(Connected))
        tap("Watch")
        tap("Notifications")
        tap("Language")
        assertEquals(listOf("notifications", "language"), access.asked)
    }

    @Test
    fun `without a language for each app there is no row for it`() {
        access = PlayAccess(languages = false)
        start(PlayCenter(Connected))
        tap("Watch")
        rule.onNodeWithText("Notifications").assertExists()
        rule.onNodeWithText("Language").assertDoesNotExist()
    }

    @Test
    fun `a watch is unpaired only after a second question`() {
        val center = PlayCenter(Connected)
        start(center)
        tap("Watch")
        tap("Unpair")
        rule.onNodeWithText("Unpair Ada's watch?").assertExists()
        assertEquals(emptyList<String>(), center.asked)
        tap("Keep it")
        assertEquals(emptyList<String>(), center.asked)
        tap("Unpair")
        tap("Unpair")
        assertEquals(listOf("forget"), center.asked)
        rule.onNodeWithText("Find my watch").assertExists()
    }

    @Test
    fun `a setting shows the old value until the watch has confirmed`() {
        val center = PlayCenter(Connected).apply { answer = null }
        start(center)
        tap("Watch")
        tap("Settings")
        val row = rule.onNodeWithText("Raise to wake")
        row.assertIsOn().performClick()
        assertEquals(listOf("change ${SettingsChange(raiseToWake = false)}"), center.asked)
        rule.waitForIdle()
        row.assertIsOn().assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Waiting for the watch"),
        )
        rule.runOnIdle {
            center.watch.value = Connected.copy(settings = Settings.copy(raiseToWake = false))
            center.release(Outcome.Done)
        }
        rule.waitForIdle()
        row.assertIsOff().assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
    }

    @Test
    fun `who sets the clock is asked of the watch and shown when it has answered`() {
        val center = PlayCenter(Connected).apply { answer = null }
        start(center)
        tap("Watch")
        tap("Settings")
        val row = rule.onNode(hasText("Set time automatically"))
        row.assertIsOn().assertHeightIsAtLeast(48.dp)
        tap("Set time automatically")
        assertEquals(listOf("change ${SettingsChange(automaticTime = false)}"), center.asked)
        row.assertIsOn().assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Waiting for the watch"),
        )
        rule.runOnIdle {
            center.watch.value = Connected.copy(settings = Settings.copy(automaticTime = false))
            center.release(Outcome.Done)
        }
        rule.waitForIdle()
        row.assertIsOff().assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
        // Its user turns it on again on the watch
        rule.runOnIdle { center.watch.value = Connected }
        rule.waitForIdle()
        row.assertIsOn()
        assertEquals(1, center.asked.size)
        // The two beside each other
        val clock = rule.onNodeWithText("24-hour clock").assertIsOn().fetchSemanticsNode().boundsInRoot
        assertEquals(row.fetchSemanticsNode().boundsInRoot.bottom, clock.top, 1f)
    }

    @Test
    fun `a watch that always takes the time has no switch for it, and one with nothing else has its group`() {
        val center = PlayCenter(Connected.copy(settings = Settings.copy(automaticTime = null)))
        start(center)
        tap("Watch")
        tap("Settings")
        rule.onNodeWithText("24-hour clock").assertExists()
        rule.onNodeWithText("Set time automatically").assertDoesNotExist()
        rule.runOnIdle { center.watch.value = Connected.copy(settings = WatchSettings(automaticTime = true)) }
        rule.waitForIdle()
        rule.onNodeWithText("Time and language").assertExists()
        rule.onNodeWithText("Set time automatically").assertIsOn()
    }

    /** The choices of the open sheet. What lies behind it has some of the same words. */
    private fun choice(text: String) = rule.onNode(isSelectable() and hasText(text))

    private fun assertChosen(vararg texts: String) {
        rule.onAllNodes(isSelectable() and isSelected()).assertCountEquals(texts.size)
        texts.forEach { choice(it).assertIsSelected() }
    }

    private fun choose(text: String) {
        choice(text).performClick()
        rule.waitForIdle()
        rule.onAllNodes(isSelectable()).assertCountEquals(0)
    }

    @Test
    fun `the watch's language is one choice, the phone's or one of its own`() {
        val center = PlayCenter(Connected).apply { answer = null }
        fun confirm(settings: WatchSettings) {
            rule.runOnIdle {
                center.watch.value = Connected.copy(settings = settings)
                center.release(Outcome.Done)
            }
            rule.waitForIdle()
        }
        val waits = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Waiting for the watch")
        val rests = SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription)
        start(center)
        tap("Watch")
        tap("Settings")
        val row = rule.onNode(hasText("Language") and hasText("English"))
        row.assert(hasText("Same as phone")).assert(rests).assertHeightIsAtLeast(48.dp)
        tap("Language")
        choice("Same as phone").assert(hasText("English if the watch doesn't have it"))
        assertChosen("Same as phone")
        // What is chosen already
        choose("Same as phone")
        assertEquals(emptyList<String>(), center.asked)

        // The language that the watch speaks now, but as the user's own choice
        tap("Language")
        choose("English")
        assertEquals(listOf("change ${SettingsChange(language = "en", automaticLanguage = false)}"), center.asked)
        row.assert(waits)
        confirm(Settings.copy(automaticLanguage = false))
        row.assert(rests).assert(!hasText("Same as phone"))
        tap("Language")
        assertChosen("English")
        choose("English")
        assertEquals(1, center.asked.size)

        tap("Language")
        choose("Same as phone")
        assertEquals("change ${SettingsChange(automaticLanguage = true)}", center.asked.last())
        row.assert(waits).assert(hasText("Same as phone"))
        confirm(Settings)
        // The phone sees to it that the watch then speaks its language
        rule.runOnIdle { center.watch.value = Connected.copy(settings = Settings.copy(language = "zh")) }
        rule.waitForIdle()
        rule.onNode(hasText("Language") and hasText("简体中文") and hasText("Same as phone")).assert(rests)
        tap("Language")
        assertChosen("Same as phone")
        assertEquals(2, center.asked.size)
    }

    @Test
    fun `a watch that knows nothing of the phone's language has its own to choose from`() {
        val center = PlayCenter(Connected.copy(settings = Settings.copy(automaticLanguage = null)))
        start(center)
        tap("Watch")
        tap("Settings")
        rule.onNodeWithText("Same as phone").assertDoesNotExist()
        tap("Language")
        rule.onNodeWithText("Same as phone").assertDoesNotExist()
        assertChosen("English")
        choose("简体中文")
        assertEquals(listOf("change ${SettingsChange(language = "zh")}"), center.asked)
    }

    @Test
    fun `only the settings the watch has are there`() {
        start(PlayCenter(Connected.copy(settings = WatchSettings(brightness = 60))))
        tap("Watch")
        tap("Settings")
        rule.onNodeWithText("Brightness").assertExists()
        listOf(
            "Raise to wake",
            "Turns off after",
            "Set time automatically",
            "24-hour clock",
            "Language",
            "Daily goal",
            "Name",
            "Time and language",
            "Peace and quiet",
            "Vibration",
            "Do Not Disturb every day",
            "Quiet hours",
            "Reminder to get up",
            "Remind me",
            "After sitting for",
            "Between",
            "Measure heart rate all day",
        ).forEach { rule.onNodeWithText(it).assertDoesNotExist() }
    }

    @Test
    fun `the settings of a watch with nothing more say nothing of what others have`() {
        start(PlayCenter(Plain))
        tap("Watch")
        tap("Settings")
        for (there in listOf("Screen", "Raise to wake", "Set time automatically", "Daily goal", "Name")) {
            rule.onNodeWithText(there).assertExists()
        }
        for (other in listOf("Peace", "Vibration", "Disturb", "Quiet", "Remind", "sitting", "Between", "Heart")) {
            rule.onAllNodesWithText(other, substring = true, ignoreCase = true).assertCountEquals(0)
        }
    }

    @Test
    fun `calm and the reminder are asked of the watch and shown when it has answered`() {
        val center = PlayCenter(Connected).apply { answer = null }
        start(center)
        tap("Watch")
        tap("Settings")
        rule.reach(hasText("Vibration")).assertIsOn()
        tap("Vibration")
        rule.onNodeWithText("Vibration").assert(hasStateDescription("Waiting for the watch"))
        rule.runOnIdle {
            center.watch.value = Connected.copy(settings = Settings.copy(vibration = false))
            center.release(Outcome.Done)
        }
        rule.waitForIdle()
        rule.onNodeWithText("Vibration").assertIsOff()
        tap("Do Not Disturb every day")
        tap("Remind me")
        assertEquals(
            listOf(
                "change ${SettingsChange(vibration = false)}",
                "change ${SettingsChange(quietDaily = false)}",
                "change ${SettingsChange(sitReminder = true)}",
            ),
            center.asked,
        )
    }

    @Test
    fun `a period is set with both of its moments`() {
        val center = PlayCenter(Connected).apply { answer = null }
        start(center)
        tap("Watch")
        tap("Settings")
        rule.reach(hasText("Quiet hours")).assert(hasText("10:30${SPACE}PM – 7:00${SPACE}AM"))
        tap("Quiet hours")
        val note = "On the watch you can turn on Do Not Disturb at any time"
        rule.onNodeWithText(note).assertExists()
        rule.onNodeWithText("Ends on the next day").assertExists()
        rule.onNodeWithContentDescription("More").performClick()
        rule.onNodeWithText("From 10:45${SPACE}PM").assertIsSelected()
        tap("Until 7:00${SPACE}AM")
        repeat(2) { rule.onNodeWithContentDescription("Less").performClick() }
        rule.onNodeWithText("From 10:45${SPACE}PM").assertIsNotSelected()
        rule.onNodeWithText("Until 6:30${SPACE}AM").assertIsSelected()
        assertEquals("not before the button", emptyList<String>(), center.asked)
        tap("Set")
        val set = SettingsChange(quietHours = DayPeriod(LocalTime.of(22, 45), LocalTime.of(6, 30)))
        assertEquals(listOf("change $set"), center.asked)
        // It waits, with the new times. If the watch says no the old ones are back
        rule.onNodeWithText("Quiet hours").assert(hasText("10:45${SPACE}PM – 6:30${SPACE}AM"))
        rule.runOnIdle { center.release(Outcome.Failed(Problem.REFUSED_BY_WATCH)) }
        rule.waitForIdle()
        rule.onNodeWithText("Quiet hours").assert(hasText("10:30${SPACE}PM – 7:00${SPACE}AM"))
        // Nothing changed, nothing asked
        tap("Between")
        rule.onNodeWithText(note).assertDoesNotExist()
        tap("Set")
        assertEquals(1, center.asked.size)
    }

    @Test
    fun `a period that ends where it begins cannot be set, and says why`() {
        val short = DayPeriod(LocalTime.of(6, 45), LocalTime.of(7, 0))
        val center = PlayCenter(Connected.copy(settings = Settings.copy(sitHours = short)))
        start(center)
        tap("Watch")
        tap("Settings")
        tap("Between")
        val why = "Both times are the same. Choose another one to set them."
        rule.onNodeWithText("Set").assertIsEnabled()
        rule.onNodeWithText("Ends on the next day").assertDoesNotExist()
        rule.onNodeWithContentDescription("More").performClick()
        rule.onNodeWithText(why).assertIsDisplayed()
        rule.onNodeWithText("Set").assertIsNotEnabled().performClick()
        assertEquals(emptyList<String>(), center.asked)
        rule.onNodeWithContentDescription("More").performClick()
        rule.onNodeWithText(why).assertDoesNotExist()
        rule.onNodeWithText("Ends on the next day").assertIsDisplayed()
        tap("Set")
        val set = SettingsChange(sitHours = DayPeriod(LocalTime.of(7, 15), LocalTime.of(7, 0)))
        assertEquals(listOf("change $set"), center.asked)
    }

    @Test
    fun `times are written as the phone is set`() {
        System.putString(context.contentResolver, System.TIME_12_24, "24")
        // One that somebody else has set stays to the minute
        val odd = DayPeriod(LocalTime.of(22, 7), LocalTime.of(0, 0))
        start(PlayCenter(Connected.copy(settings = Settings.copy(quietHours = odd))))
        tap("Watch")
        tap("Settings")
        rule.reach(hasText("Quiet hours")).assert(hasText("22:07 – 00:00"))
        tap("Quiet hours")
        rule.onNodeWithText("From 22:07").assertIsSelected()
        rule.onNodeWithText("Until 00:00").assertExists()
    }

    @Test
    fun `an interval that is none of the usual ones is shown and stands among them`() {
        val center = PlayCenter(Connected.copy(settings = Settings.copy(sitInterval = 50)))
        start(center)
        tap("Watch")
        tap("Settings")
        rule.reach(hasText("After sitting for")).assert(hasText("50 minutes"))
        tap("After sitting for")
        for (minutes in listOf(30, 45, 50, 60, 90, 120)) {
            val row = rule.onNode(isSelectable() and hasText("$minutes minutes")).assertExists()
            if (minutes == 50) row.assertIsSelected() else row.assertIsNotSelected()
        }
        tap("90 minutes")
        assertEquals(listOf("change ${SettingsChange(sitInterval = 90)}"), center.asked)
    }

    @Test
    fun `the page about music leads to Android's switch, and says when it is on`() {
        start(PlayCenter(Connected))
        tap("Watch")
        rule.reach(hasText("Music on your watch")).assert(hasText("Off"))
        tap("Music on your watch")
        // What Android says next sounds worse than it is: the promise is there before the button, the rest on demand
        rule.onNodeWithText("Android will mention notifications. Janus never reads them").assertIsDisplayed()
        rule.onNodeWithText("Android ties the two together", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Allowed").assertDoesNotExist()
        tap("Why Android asks about notifications")
        rule.onNodeWithText("Android ties the two together", substring = true).assertExists()
        tap("Allow in Android's settings")
        rule.onNodeWithText("Page of this app").assertDoesNotExist()
        tap("Is the switch locked?")
        tap("Page of this app")
        assertEquals(listOf("music", "settings"), access.asked)
        rule.runOnIdle { access.music.allowed.value = true }
        rule.waitForIdle()
        for (gone in listOf("Is the switch locked?", "Allow in Android's settings", "Janus never reads them")) {
            rule.onNodeWithText(gone, substring = true).assertDoesNotExist()
        }
        rule.onNodeWithText("Access").assert(hasText("Allowed"))
        tap("Access")
        assertEquals("music", access.asked.last())
        goBack()
        rule.onNodeWithText("Music on your watch").assert(hasText("On"))
    }

    @Test
    fun `music is mentioned only for a watch that has said it takes it`() {
        val away = LinkState.Searching(Now.toInstant())
        val center = PlayCenter(Plain.copy(link = away, abilities = null, settings = null))
        start(center)
        tap("Watch")
        val without = listOf(
            Plain.copy(link = away, abilities = null, settings = null),
            Plain,
            Plain.copy(link = away),
            Plain.copy(link = away, abilities = emptySet()),
            Plain.copy(link = LinkState.Off),
            Connected.copy(abilities = null),
        )
        for (watch in without) {
            rule.runOnIdle { center.watch.value = watch }
            rule.waitForIdle()
            rule.onNodeWithText("Music on your watch").assertDoesNotExist()
        }
        rule.runOnIdle { center.watch.value = Connected }
        rule.waitForIdle()
        rule.reach(hasText("Music on your watch")).assertIsEnabled().assert(hasText("Off"))
    }

    @Test
    fun `while the watch is away its music waits for it`() {
        val center = PlayCenter(Connected.copy(link = LinkState.Searching(Now.toInstant())))
        access.music.allowed.value = true
        start(center)
        tap("Watch")
        rule.reach(hasText("Music on your watch")).assertIsNotEnabled().assertHeightIsAtLeast(48.dp)
            .assert(hasText("Available once the watch is connected")).assert(!hasText("On"))
        rule.runOnIdle { center.watch.value = Connected }
        rule.waitForIdle()
        rule.onNodeWithText("Music on your watch").assertIsEnabled().assert(hasText("On"))
    }

    @Test
    fun `the page about privacy tells of what plays only if the watch takes it`() {
        val center = PlayCenter(Plain)
        start(center)
        tap("Watch")
        tap("Privacy")
        for (watch in listOf(Plain, Plain.copy(link = LinkState.Off), Plain.copy(abilities = null))) {
            rule.runOnIdle { center.watch.value = watch }
            rule.waitForIdle()
            rule.onNodeWithText("What is kept").assertExists()
            rule.onNodeWithText("What plays").assertDoesNotExist()
        }
        // Also while it is away: it still goes to that watch
        for (watch in listOf(Connected, Connected.copy(link = LinkState.Off))) {
            rule.runOnIdle { center.watch.value = watch }
            rule.waitForIdle()
            rule.onNodeWithText("What plays").assertExists()
        }
    }

    @Test
    fun `the page about privacy names the heart rate if there is one to keep, also that of an earlier watch`() {
        val history = PlayHistory()
        val center = PlayCenter(Plain)
        start(center, history)
        tap("Watch")
        tap("Privacy")
        tap("What is kept")
        rule.onNodeWithText(context.getString(Promise.KEPT.withHeart)).assertExists()
        tap("How to delete it")
        rule.onNodeWithText(context.getString(Promise.GONE.withHeart)).assertExists()
    }

    @Test
    fun `the page about privacy does not name a heart rate that nobody has`() {
        val center = PlayCenter(Plain)
        start(center, PlayHistory(firstHeart = null))
        tap("Watch")
        tap("Privacy")
        tap("What is kept")
        tap("How to delete it")
        rule.onAllNodesWithText("heart", substring = true, ignoreCase = true).assertCountEquals(0)
        rule.onNodeWithText(context.getString(Promise.KEPT.text)).assertExists()
        // The first rate of a new watch may still be to come, and the promise is made before
        rule.runOnIdle { center.watch.value = Connected }
        rule.waitForIdle()
        rule.onNodeWithText(context.getString(Promise.KEPT.withHeart)).assertExists()
    }

    @Test
    fun `the page about privacy has a row for each promise, which opens when it is tapped`() {
        start(PlayCenter(Connected))
        tap("Watch")
        tap("Privacy")
        for (promise in Promise.entries) {
            val text = context.getString(promise.withHeart)
            rule.onNodeWithText(text).assertDoesNotExist()
            tap(context.getString(promise.title))
            rule.onNodeWithText(text).assertExists()
        }
        tap("What is kept")
        val open = Promise.entries.filter { promise ->
            rule.onAllNodesWithText(context.getString(promise.withHeart)).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals("each by itself", Promise.entries - Promise.KEPT, open)
        // Whoever comes back finds the short page again
        goBack()
        tap("Privacy")
        rule.onNodeWithText(context.getString(Promise.GONE.withHeart)).assertDoesNotExist()
    }

    @Test
    fun `whoever wants to know more about one promise finds it open`() {
        rule.setContent {
            JanusTheme(false, GlassQuality.SOLID, motion = false) { PrivacyScreen(music = true, opened = Promise.KEPT) }
        }
        for (promise in Promise.entries) {
            val text = rule.onNodeWithText(context.getString(promise.text))
            if (promise == Promise.KEPT) text.assertIsDisplayed() else text.assertDoesNotExist()
        }
    }

    @Test
    fun `when the watch goes the open settings can be read, not changed`() {
        val center = PlayCenter(Connected)
        start(center)
        tap("Watch")
        tap("Settings")
        rule.runOnIdle { center.watch.value = Connected.copy(link = LinkState.Searching(Now.toInstant())) }
        rule.waitForIdle()
        rule.onNodeWithText("Raise to wake").assertIsNotEnabled()
        rule.onNodeWithText("Daily goal").assertIsNotEnabled()
        rule.onNodeWithContentDescription(
            "Brightness",
        ).assert(SemanticsMatcher.keyNotDefined(SemanticsActions.SetProgress))
    }

    @Test
    fun `after a restart the settings wait for the watch, and open when it is there`() {
        // What the app remembers of a watch: not its settings, and what it can do only if it was connected since
        val remembered = Connected.copy(link = LinkState.Searching(Now.toInstant()), settings = null)
        val center = PlayCenter(remembered.copy(abilities = null))
        start(center)
        tap("Watch")
        rule.reach(hasText("Settings")).assertIsNotEnabled().assertHeightIsAtLeast(48.dp)
            .assert(hasText("Available once the watch is connected")).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Unpair").assertExists()
        rule.runOnIdle { center.watch.value = remembered }
        rule.waitForIdle()
        rule.onNodeWithText("Settings").assertIsNotEnabled()
        rule.runOnIdle { center.watch.value = Connected }
        rule.waitForIdle()
        rule.onNodeWithText("Available once the watch is connected").assertDoesNotExist()
        rule.onNodeWithText("Settings").assertIsEnabled()
        tap("Settings")
        rule.onNodeWithText("Brightness").assertExists()
    }

    @Test
    fun `a watch that has said it has no settings has no row for them`() {
        val none = Connected.copy(abilities = setOf(Ability.LOCATE), settings = null)
        val center = PlayCenter(none)
        start(center)
        tap("Watch")
        for (watch in listOf(none, none.copy(link = LinkState.Off))) {
            rule.runOnIdle { center.watch.value = watch }
            rule.waitForIdle()
            rule.onNodeWithText("About this watch").assertExists()
            rule.onNodeWithText("Settings").assertDoesNotExist()
        }
    }

    @Test
    fun `a watch without a heart rate has no card of it, whatever another one has left on the phone`() {
        val center = PlayCenter(Plain)
        start(center)
        rule.onNodeWithText("Through the day").assertExists()
        // The last one: a watch may tell a rate and have no history to give
        for (watch in listOf(Plain, Plain.copy(link = LinkState.Off), Connected.copy(abilities = Plain.abilities))) {
            rule.runOnIdle { center.watch.value = watch }
            rule.waitForIdle()
            rule.onAllNodesWithText("Heart", substring = true, ignoreCase = true).assertCountEquals(0)
        }
        rule.runOnIdle { center.watch.value = Connected }
        rule.waitForIdle()
        rule.onNodeWithText("Heart rate").assertExists()
    }

    @Test
    fun `the card has the latest rate with its age and the range of the day, and says them in words`() {
        val history = PlayHistory()
        val center = PlayCenter(Connected)
        start(center, history)
        val hours = history.heartOf(Day).filterNotNull()
        val low = hours.minOf { it.low }
        val high = hours.maxOf { it.high }
        rule.onNodeWithContentDescription("64 beats per minute, 7 minutes ago").assertExists()
        rule.onNodeWithContentDescription("Today, $low to $high beats per minute").assertExists()
        // The one just measured belongs to the day before its quarter of an hour has come
        rule.runOnIdle {
            val latest = HeartRate(high + 20, Now.toInstant())
            center.watch.value = Connected.copy(today = Connected.today?.copy(heart = latest))
        }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("${high + 20} beats per minute, now").assertExists()
        rule.onNodeWithContentDescription("Today, $low to ${high + 20} beats per minute").assertExists()
        // And the page says the same
        tap("Heart rate")
        rule.onNodeWithContentDescription("Latest ${high + 20} beats per minute, now").assertExists()
        rule.onAllNodesWithContentDescription("Today, $low to ${high + 20} beats per minute").assertCountEquals(2)
    }

    @Test
    fun `a day without a measurement has the last rate and no range`() {
        val latest = HeartRate(58, Now.minusDays(1).toInstant())
        val center = PlayCenter(Connected.copy(today = Connected.today?.copy(heart = latest)))
        start(center, PlayHistory(firstHeart = null))
        rule.onNodeWithContentDescription("58 beats per minute, Dec 22", substring = true).assertExists()
        rule.onAllNodesWithContentDescription("beats per minute", substring = true).assertCountEquals(1)
    }

    @Test
    fun `the card leads to the page, which tells every bar in words and says once what it is not`() {
        val history = PlayHistory()
        start(PlayCenter(Connected), history)
        fun words(day: LocalDate) = history.heartOf(day).filterNotNull().let { hours ->
            "${hours.minOf { it.low }} to ${hours.maxOf { it.high }} beats per minute"
        }
        tap("Heart rate")
        rule.onNode(hasText("Heart rate") and isHeading()).assertExists()
        // The chosen day above the chart, and its bar
        rule.onAllNodesWithContentDescription("Today, ${words(Day)}").assertCountEquals(2)
        rule.onNodeWithContentDescription("Latest 64 beats per minute, 7 minutes ago").assertExists()
        rule.onNodeWithContentDescription("Heart rate by day, a week").assertExists()
        rule.onAllNodesWithText("medical", substring = true).assertCountEquals(1)
        // The day before, by its bar
        rule.onNodeWithContentDescription("Yesterday, ${words(Day.minusDays(1))}")
            .performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onAllNodesWithContentDescription("Yesterday, ${words(Day.minusDays(1))}").assertCountEquals(2)
        rule.onNodeWithContentDescription("Latest", substring = true).assertDoesNotExist()
        rule.onNodeWithContentDescription("Highest between", substring = true).assertExists()
        val resting = "Yesterday, ${history.restingOf(Day.minusDays(1))} beats per minute"
        rule.onAllNodesWithContentDescription(resting).assertCountEquals(2)
        // An hour of it
        val eight = history.heartOf(Day.minusDays(1))[8]!!
        val hour = "8${SPACE}AM to 9${SPACE}AM, ${eight.low} to ${eight.high} beats per minute"
        rule.onNodeWithContentDescription(hour).performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onAllNodesWithContentDescription(hour).assertCountEquals(2)
        goBack()
        rule.onNodeWithText("Through the day").assertExists()
        // Whoever opens it again comes from today's card
        tap("Heart rate")
        rule.onAllNodesWithContentDescription("Today, ${words(Day)}").assertCountEquals(2)
    }

    @Test
    fun `a watch that does not say a resting rate has no card for it`() {
        start(PlayCenter(Connected), PlayHistory(resting = false))
        tap("Heart rate")
        rule.onNodeWithText("By the hour").assertExists()
        rule.onNodeWithText("Resting rate").assertDoesNotExist()
    }

    @Test
    fun `the page closes when the watch says that it has no heart rate`() {
        val center = PlayCenter(Connected)
        start(center)
        tap("Heart rate")
        rule.onNodeWithText("Resting rate").assertExists()
        // Away is not without
        rule.runOnIdle { center.watch.value = Connected.copy(link = LinkState.Off) }
        rule.waitForIdle()
        rule.onNodeWithText("Resting rate").assertExists()
        rule.runOnIdle { center.watch.value = Plain }
        rule.waitForIdle()
        rule.onNodeWithText("Resting rate").assertDoesNotExist()
        rule.onNodeWithText("Through the day").assertExists()
    }

    @Test
    fun `the heart rate is measured by itself only as long as the watch is asked to`() {
        val center = PlayCenter(Connected).apply { answer = null }
        start(center)
        tap("Watch")
        tap("Settings")
        val switch = "Measure heart rate all day"
        rule.reach(hasText(switch)).assertIsOn()
        tap(switch)
        rule.onNodeWithText(switch).assertIsOn().assert(hasStateDescription("Waiting for the watch"))
        rule.runOnIdle {
            center.watch.value = Connected.copy(settings = Settings.copy(automaticHeartRate = false))
            center.release(Outcome.Done)
        }
        rule.waitForIdle()
        rule.onNodeWithText(switch).assertIsOff()
        assertEquals(listOf("change ${SettingsChange(automaticHeartRate = false)}"), center.asked)
        // What it has measured stays to be seen
        goBack()
        tap("Today")
        rule.onNodeWithText("Heart rate").assertExists()
    }

    @Test
    fun `a goal is sent when it is set`() {
        val center = PlayCenter(Connected)
        start(center)
        tap("Watch")
        tap("Settings")
        tap("Daily goal")
        rule.onNodeWithContentDescription("More").performClick()
        assertEquals(emptyList<String>(), center.asked)
        tap("Set")
        assertEquals(listOf("change ${SettingsChange(stepGoal = 8500)}"), center.asked)
    }

    @Test
    fun `what the user can do about each state is one tap away`() {
        val center = PlayCenter(Connected.copy(link = LinkState.Off))
        start(center)
        rule.onNodeWithText("Disconnected by you").assertIsDisplayed()
        rule.onNodeWithContentDescription("Connect").performClick()
        assertEquals("keep true", center.asked.last())

        rule.runOnIdle { center.watch.value = Connected.copy(link = LinkState.WithBrowser) }
        rule.waitForIdle()
        tap("Connect again")
        assertEquals("the user's own setting is not touched", "take back", center.asked.last())

        rule.runOnIdle { center.radio.value = RadioState.OFF }
        rule.waitForIdle()
        tap("Turn on Bluetooth")
        assertEquals("turn on", access.asked.last())

        rule.runOnIdle { center.radio.value = RadioState.NOT_ALLOWED }
        rule.waitForIdle()
        access.allows = BluetoothAccess.Answer.NOT_ASKED
        tap("Allow")
        assertEquals(
            "a question Android does not show leads to the settings",
            listOf("allow", "settings"),
            access.asked.takeLast(2),
        )

        rule.runOnIdle {
            center.radio.value = RadioState.READY
            center.watch.value = Connected.copy(link = LinkState.Blocked(Problem.KEY_REFUSED))
        }
        rule.waitForIdle()
        center.steps = flow { awaitCancellation() }
        tap("Pair")
        assertEquals("pair play", center.asked.last())
    }

    @Test
    fun `while the numbers are compared it says where, and where else when nothing shows up`() {
        val center = PlayCenter()
        center.found.value = listOf(FoundWatch(WatchId("1"), "Ada's watch", -48, false))
        center.steps = flow {
            emit(PairingStep.Comparing)
            awaitCancellation()
        }
        start(center)
        tap("Find my watch")
        rule.mainClock.autoAdvance = false
        rule.onNodeWithText("Ada's watch").performClick()
        rule.mainClock.advanceTimeBy(2_000)
        rule.onNodeWithText("Confirm in the pop-up here and on the watch.").assertIsDisplayed()
        rule.mainClock.advanceTimeBy(8_000)
        rule.onNodeWithText("No pop-up here? Look in the notifications.").assertIsDisplayed()
        rule.onNodeWithText("Cancel").assertIsDisplayed()
    }

    @Test
    fun `the figure glides when there is more for the thumb`() {
        val center = PlayCenter()
        val steps = MutableStateFlow<PairingStep>(PairingStep.Connecting)
        center.found.value = listOf(FoundWatch(WatchId("1"), "Ada's watch", -48, false))
        center.steps = steps
        start(center)
        tap("Find my watch")
        rule.mainClock.autoAdvance = false
        rule.onNodeWithText("Ada's watch").performClick()
        rule.mainClock.advanceTimeBy(2_000)
        fun top(text: String) = rule.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top
        val before = top("Reaching Ada's watch")
        rule.runOnIdle { steps.value = PairingStep.Comparing }
        repeat(3) { rule.mainClock.advanceTimeByFrame() }
        assertEquals("no jump", before, top("Same number on both?"), 12f)
        rule.mainClock.advanceTimeBy(2_000)
        assertTrue("room for the line", top("Same number on both?") < before - 12f)
    }

    @Test
    fun `every problem has its words, and a way on if there is one`() {
        val center = PlayCenter(Connected)
        start(center)
        Problem.entries.forEach { problem ->
            rule.runOnIdle { center.watch.value = Connected.copy(link = LinkState.Blocked(problem)) }
            rule.waitForIdle()
            rule.onNodeWithText(context.getString(problem.words.title)).assertIsDisplayed()
            rule.onNodeWithText(context.getString(problem.words.text)).assertIsDisplayed()
            val ways =
                rule.onAllNodesWithText("Pair").fetchSemanticsNodes().size +
                    rule.onAllNodesWithText("Try again").fetchSemanticsNodes().size
            assertEquals("$problem", if (problem.canRetry) 1 else 0, ways)
        }
    }

    @Test
    fun `what failed is told where the state is, and goes away`() {
        val center = PlayCenter(Connected).apply { answer = Outcome.Failed(Problem.NOT_REACHED) }
        start(center)
        rule.mainClock.autoAdvance = false
        rule.onNodeWithContentDescription("Sync").performClick()
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithContentDescription("The watch did not answer").assertIsDisplayed()
        rule.mainClock.advanceTimeBy(6_000)
        rule.onNodeWithContentDescription("The watch did not answer").assertDoesNotExist()
        rule.onNodeWithContentDescription("Connected, battery 82%").assertIsDisplayed()
    }

    @Test
    fun `one pull on the day is one sync, and the day goes back to its place`() {
        val center = PlayCenter(Connected).apply { answer = null }
        start(center)
        val day = rule.onNodeWithContentDescription("6,240 steps, of 8,000 steps")
        fun top() = day.fetchSemanticsNode().boundsInRoot.top
        fun pull(by: Dp) {
            day.performTouchInput {
                down(this.center)
                repeat(10) { moveBy(Offset(0f, by.toPx() / 10)) }
                advanceEventTime(500)
                up()
            }
            rule.waitForIdle()
        }
        val rest = top()
        pull(200.dp)
        rule.onNodeWithContentDescription("Syncing", substring = true).assertIsDisplayed()
        assertEquals(rest, top(), 0f)
        pull(200.dp)
        rule.runOnIdle { center.release(Outcome.Done) }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Connected, battery 82%").assertIsDisplayed()
        pull(20.dp)
        pull((-20).dp)
        assertEquals(listOf("sync"), center.asked)
        pull(200.dp)
        assertEquals("a new pull is a new sync", listOf("sync", "sync"), center.asked)
    }

    @Test
    fun `a watch that cannot be found does not offer it`() {
        val center = PlayCenter(Connected)
        start(center)
        tap("Watch")
        rule.onNodeWithContentDescription("Find").assertExists()
        for (watch in listOf(
            Connected.copy(abilities = setOf(Ability.SETTINGS)),
            Connected.copy(link = LinkState.Connecting),
        )) {
            rule.runOnIdle { center.watch.value = watch }
            rule.waitForIdle()
            rule.onNodeWithContentDescription("Find").assertDoesNotExist()
        }
    }

    @Test
    fun `the days speak for themselves and one is chosen by a tap`() {
        start(PlayCenter(Connected))
        tap("Activity")
        val yesterday = PlayHistory().stepsOf(Day.minusDays(1))
        rule.onNodeWithContentDescription(
            "Yesterday, %,d steps".format(yesterday),
        ).performSemanticsAction(SemanticsActions.OnClick) { assertTrue(it()) }
        rule.waitForIdle()
        rule.onNode(hasText("Yesterday") and hasText("%,d".format(yesterday))).assertIsDisplayed()
    }

    @Test
    fun `whatever is pressed first stops the ringing`() {
        val center = PlayCenter(Connected).apply { ringUntil.value = Now.plusSeconds(30).toInstant() }
        rule.mainClock.autoAdvance = false
        start(center)
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithText("Found it").assertIsEnabled().performClick()
        assertNull(center.ringUntil.value)
        rule.runOnIdle { center.ringUntil.value = Now.plusSeconds(30).toInstant() }
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(1_000)
        rule.runOnUiThread { back.backCompleted() }
        assertNull(center.ringUntil.value)
    }

    @Test
    fun `at rest no place asks for a frame`() {
        start(PlayCenter(Connected))
        listOf("Today", "Activity", "Watch").forEach { place ->
            rule.mainClock.autoAdvance = true
            tap(place)
            rule.mainClock.autoAdvance = false
            rule.mainClock.advanceTimeBy(3_000)
            rule.onRoot().captureToImage()
            repeat(50) {
                rule.mainClock.advanceTimeBy(100)
                assertFalse("$place after ${it * 100} ms", rule.runOnUiThread { view.isDirty })
            }
        }
    }

    /** The largest step of a color, of 256, between neighbors in [row] of the picture. A shadow alone has none. */
    private fun PixelMap.step(columns: IntRange, row: Int): Float = columns.maxOf { x ->
        val (one, next) = this[x, row] to this[x + 1, row]
        maxOf(abs(one.red - next.red), abs(one.green - next.green), abs(one.blue - next.blue)) * 255
    }

    private fun place(name: String) =
        rule.onNode(hasText(name) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))

    @Test
    fun `the shadow of the capsule is whole all the time it comes`() {
        start(PlayCenter(Connected), dark = true)
        listOf("Activity", "Watch").forEach { from ->
            rule.mainClock.autoAdvance = true
            place(from).performClick()
            rule.waitForIdle()
            rule.mainClock.autoAdvance = false
            place("Today").performClick()
            repeat(5) { rule.mainClock.advanceTimeByFrame() }
            repeat(10) {
                rule.mainClock.advanceTimeByFrame()
                rule.mainClock.advanceTimeByFrame()
                val capsule = rule.onNodeWithContentDescription("Connected, battery 82%").fetchSemanticsNode()
                val corner = capsule.boundsInRoot.bottomRight.round()
                // The glass is round: at the corner of its box, and right of it, there is only shadow
                val step = rule.onRoot().captureToImage().toPixelMap().step(corner.x - 6..corner.x + 90, corner.y - 4)
                assertTrue("a step of $step at $corner, coming from $from", step <= 5f)
            }
        }
    }

    /** Where the bar is narrower than the window, there is nothing beside it but its shadow. */
    @Test
    @Config(qualifiers = "w800dp-h914dp-420dpi")
    fun `the shadow of the bar is whole while a sheet takes its place`() {
        start(PlayCenter(Connected))
        place("Watch").performClick()
        rule.waitForIdle()
        rule.reach(hasText("Unpair"))
        // The place begins 4 dp inside the bar
        val box = place("Today").fetchSemanticsNode().boundsInRoot.inflate(with(rule.density) { 4.dp.toPx() })
        rule.mainClock.autoAdvance = false
        rule.onNodeWithText("Unpair").performClick()
        repeat(4) { rule.mainClock.advanceTimeByFrame() }
        val pixels = rule.onRoot().captureToImage().toPixelMap()
        val (left, top) = box.topLeft.round()
        val rows = top..top + with(rule.density) { 24.dp.roundToPx() }
        val step = rows.maxOf { pixels.step(left - 130..left, it) }
        val dark = rows.maxOf { (pixels[left - 130, it].green - pixels[left - 6, it].green) * 255 }
        assertTrue("a step of $step", step <= 3f)
        assertTrue("there is a shadow", dark > 5f)
    }
}

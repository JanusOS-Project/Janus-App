// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.screens

import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import io.github.troymitchell.janus.fakes.InMemoryAppSettings
import io.github.troymitchell.janus.fakes.PlayFirmware
import io.github.troymitchell.janus.fakes.PlayUpdates
import io.github.troymitchell.janus.glass.material.GlassQuality
import io.github.troymitchell.janus.glass.theme.JanusTheme
import io.github.troymitchell.janus.model.FirmwareEnd
import io.github.troymitchell.janus.model.FirmwareFile
import io.github.troymitchell.janus.model.FirmwareProblem
import io.github.troymitchell.janus.model.FirmwareStep
import io.github.troymitchell.janus.model.FirmwareTarget
import io.github.troymitchell.janus.model.LinkState
import io.github.troymitchell.janus.model.RadioState
import io.github.troymitchell.janus.model.WatchAfter
import io.github.troymitchell.janus.model.WatchId
import io.github.troymitchell.janus.model.WatchProgram
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The developer options, from both ways in, and a file on its way to a watch. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h914dp-420dpi")
class DeveloperTest {
    @get:Rule
    val rule = createComposeRule()

    private val access = PlayAccess()
    private val picker = PlayPicker()
    private val settings = InMemoryAppSettings()
    private val firmware = PlayFirmware()
    private val back = DirectNavigationEventInput()

    private fun start(center: PlayCenter = PlayCenter(Connected), on: Boolean = true) {
        runBlocking { settings.setDeveloper(on) }
        rule.setContent {
            val dispatcher = LocalNavigationEventDispatcherOwner.current!!.navigationEventDispatcher
            DisposableEffect(dispatcher) {
                dispatcher.addInput(back)
                onDispose { dispatcher.removeInput(back) }
            }
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker) {
                JanusTheme(false, GlassQuality.SOLID, motion = true) {
                    JanusContent(center, PlayHistory(), settings, firmware, PlayUpdates(), center, access) { Now }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun tap(text: String) {
        val button = hasText(text) and hasClickAction()
        if (rule.onAllNodes(button and hasAnyAncestor(hasScrollAction())).fetchSemanticsNodes().isNotEmpty()) {
            rule.reach(button)
        }
        rule.onNode(button).performClick()
        rule.waitForIdle()
    }

    private fun see(text: String) = rule.onNodeWithText(text).assertExists()

    private fun none(text: String) = rule.onNodeWithText(text).assertDoesNotExist()

    private fun goBack() {
        rule.runOnUiThread { back.backCompleted() }
        rule.waitForIdle()
    }

    /** To the page, from a watch or from the first one. */
    private fun open(from: String = "Watch") {
        tap(from)
        tap("Developer options")
        tap("Load a program into RAM")
    }

    /** The file is read beside the screen. */
    private fun pick(button: String = "Choose a file", there: String = "Load") {
        tap(button)
        rule.waitUntil { rule.onAllNodes(hasText(there)).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun step(step: FirmwareStep) {
        rule.runOnIdle { firmware.step(step) }
        rule.waitForIdle()
    }

    @Test
    fun `off there is one switch, and with it on the page behind it`() {
        start(on = false)
        tap("Watch")
        tap("Developer options")
        rule.onNodeWithText("Use developer options").assertIsOff().assertHeightIsAtLeast(48.dp)
        none("Load a program into RAM")
        tap("Use developer options")
        rule.onNodeWithText("Use developer options").assertIsOn()
        assertTrue(runBlocking { settings.developer.first() })
        tap("Load a program into RAM")
        see("Choose a file")
        goBack()
        see("Use developer options")
        goBack()
        see("Unpair")
    }

    @Test
    fun `without a watch the first page leads there too, and step by step back`() {
        start(PlayCenter(), on = false)
        rule.onNodeWithText("About this app").assertHeightIsAtLeast(48.dp)
        tap("About this app")
        for (row in listOf("Notifications", "Language", "Privacy", "Licences", "Developer options")) see(row)
        for (row in listOf("Stay connected", "Music on your watch", "Unpair", "Today")) none(row)
        tap("Licences")
        tap("Kotlin")
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()
        see("Libraries")
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()
        tap("Developer options")
        tap("Use developer options")
        tap("Load a program into RAM")
        see("Choose a file")
        goBack()
        goBack()
        see("Privacy")
        goBack()
        see("Find my watch")
        rule.onNodeWithContentDescription("Back").assertDoesNotExist()
    }

    @Test
    fun `a file, a question, and the program runs`() {
        start()
        open()
        see("It runs until the watch restarts. What is installed on the watch is not changed.")
        pick()
        assertTrue("application/zip" in picker.asked.single())
        see("JanusOS 0.0.9-1a2b3c4+ram")
        see("HK10 Pro Max")
        see("Ada's watch")
        tap("Load")
        see("Load JanusOS 0.0.9-1a2b3c4+ram?")
        assertEquals(null, firmware.run.value)
        tap("Cancel")
        assertEquals(null, firmware.run.value)
        tap("Load")
        tap("Load")
        assertEquals(PlayFirmware.KNOWN, firmware.run.value?.target)

        val until = Now.plusSeconds(24).toInstant()
        step(FirmwareStep.Comparing("428613", until, WatchProgram.JANUS_OS))
        rule.onNodeWithContentDescription("4 2 8 6 1 3").assertExists()
        see("Then allow it on the watch.")
        see("24 seconds left")
        // The boot manager may not know this watch's screen
        step(FirmwareStep.Comparing("428613", until, WatchProgram.BOOT_MANAGER))
        see(
            "Then allow it on the watch. " +
                "If its screen stays dark, hold the crown and the lower key together for a second.",
        )
        step(FirmwareStep.Restarting)
        see("The watch restarts into its boot manager")
        step(FirmwareStep.Sending(64))
        see("Sending")
        // To leave the page changes nothing
        goBack()
        tap("Load a program into RAM")
        see("Sending")
        step(FirmwareStep.Starting)
        see("Stop waiting")
        step(FirmwareStep.Returning)
        none("Stop")
        none("Stop waiting")
        step(FirmwareStep.Ended(FirmwareEnd.Runs(WatchProgram.JANUS_OS, "0.0.9-1a2b3c4+ram", sent = true)))
        see("JanusOS 0.0.9-1a2b3c4+ram is running")
        rule.onNodeWithText("After that this phone finds its paired watch again", substring = true).assertExists()
        none("Try again")
        tap("Done")
        assertEquals(null, firmware.run.value)
        see("Choose a file")
    }

    /** Beside the file, and once more in the question: that it is gone after a restart is not all there is to know. */
    @Test
    fun `a JanusOS that is made to be installed is warned of, and can be loaded all the same`() {
        val warning = "This JanusOS is made to be installed, not to run from RAM. " +
            "It can change the settings and the system on the watch."
        val gone = "It is not installed, and gone after a restart. Only load files you trust."
        fun question() = rule.onAllNodes(hasText(gone, substring = true)).fetchSemanticsNodes().single()
            .config[SemanticsProperties.Text].single().text
        firmware.file = PlayFirmware.CHANGES
        start()
        open()
        pick()
        see("JanusOS 0.0.9-1a2b3c4")
        see(warning)
        tap("Load")
        assertTrue(question(), question().startsWith("$warning\n\n$gone"))
        tap("Cancel")
        // Every other program is what it was
        for (leavesFlash in listOf(true, null)) {
            firmware.file = with(PlayFirmware.PROGRAM) {
                FirmwareFile.Program(program, version, model, leavesFlash, file)
            }
            pick("Choose another file")
            none(warning)
            tap("Load")
            assertTrue(question(), question().startsWith(gone))
            tap("Cancel")
        }
        firmware.file = PlayFirmware.CHANGES
        pick("Choose another file")
        tap("Load")
        tap("Load")
        assertEquals(PlayFirmware.CHANGES, firmware.run.value?.program)
        // It has the address and the keys of the installed one, and the phone has never lost its watch
        step(FirmwareStep.Ended(FirmwareEnd.Runs(WatchProgram.JANUS_OS, "0.0.9-1a2b3c4", sent = true)))
        see("JanusOS 0.0.9-1a2b3c4 is running")
        see("Until the watch restarts.")
        rule.onNodeWithText("After that this phone", substring = true).assertDoesNotExist()
    }

    @Test
    fun `stopped, the same file can be sent again`() {
        start()
        firmware.run.value = null
        open()
        pick()
        tap("Load")
        tap("Load")
        step(FirmwareStep.Sending(12))
        tap("Stop")
        assertEquals(1, firmware.stops)
        see("Stopped")
        see("The watch runs JanusOS again.")
        tap("Try again")
        see("JanusOS 0.0.9-1a2b3c4+ram")
        rule.onNodeWithText("Load").assertIsEnabled()
    }

    @Test
    fun `what cannot run says why, and another file can be chosen`() {
        start()
        open()
        var button = "Choose a file"
        val reasons = FirmwareFile.Why.entries.map { why ->
            firmware.file = FirmwareFile.Refused(why)
            pick(button, "This file can't run from RAM")
            button = "Choose another file"
            rule.waitForIdle()
            rule.onAllNodes(hasText(".", substring = true)).fetchSemanticsNodes().toString()
        }
        assertEquals("a reason for each", reasons.size, reasons.toSet().size)
        picker.bytes = null
        tap(button)
        rule.waitUntil { rule.onAllNodes(hasText("The file could not be read.")).fetchSemanticsNodes().isNotEmpty() }
        picker.bytes = ByteArray(8)
        firmware.file = PlayFirmware.PROGRAM
        pick(button)
        see("JanusOS 0.0.9-1a2b3c4+ram")
    }

    @Test
    fun `the watch that is shown stays the one, also when another comes nearer`() {
        val near = PlayFirmware.NEAR
        val other = FirmwareTarget(WatchId("AA:BB:CC:DD:4F:2A"), WatchProgram.JANUS_OS, known = false)
        firmware.around.value = emptyList()
        start(PlayCenter())
        open("About this app")
        pick()
        see("Looking for the watch")
        rule.onNodeWithText("Load").assertIsNotEnabled()
        fun around(vararg watches: FirmwareTarget) {
            rule.runOnIdle { firmware.around.value = watches.toList() }
            rule.waitForIdle()
        }
        around(near)
        see("Janus Boot Manager")
        around(other, near)
        see("Janus Boot Manager")
        none("JanusOS")
        tap("Janus Boot Manager")
        tap("JanusOS")
        see("4F:2A")
        none("Janus Boot Manager")
        around(near)
        see("Janus Boot Manager")
    }

    @Test
    fun `a phone that cannot look for a watch says so, with the way out`() {
        val center = PlayCenter(Connected, RadioState.OFF)
        start(center)
        open()
        pick()
        rule.onNodeWithText("Load").assertIsNotEnabled()
        tap("Turn on Bluetooth")
        assertEquals(listOf("turn on"), access.asked)
        rule.runOnIdle { center.radio.value = RadioState.READY }
        rule.waitForIdle()
        rule.onNodeWithText("Load").assertIsEnabled()
    }

    @Test
    fun `meanwhile the capsule leads to it`() {
        firmware.run.value = PlayFirmware(step = FirmwareStep.Sending(30)).run.value
        val center = PlayCenter(Connected.copy(link = LinkState.Lent))
        start(center)
        tap("Loading a program")
        see("Sending")
        goBack()
        goBack()
        see("Unpair")
    }

    @Test
    fun `to turn the options off ends what is under way, and nothing is left of it`() {
        firmware.run.value = PlayFirmware(step = FirmwareStep.Sending(30)).run.value
        start()
        tap("Watch")
        tap("Developer options")
        tap("Use developer options")
        assertEquals(1, firmware.stops)
        rule.waitForIdle()
        assertEquals(null, firmware.run.value)
        none("Load a program into RAM")
        tap("Use developer options")
        tap("Load a program into RAM")
        see("Choose a file")
    }

    /** Nobody is left without a word, whatever comes. */
    @Test
    fun `each end says what it is and how the watch is`() {
        firmware.run.value = PlayFirmware(step = FirmwareStep.Connecting).run.value
        start()
        open()
        val said = mutableSetOf<String>()
        // Where the words are all there is to say. All others have the library's name for the reason below
        val plain = setOf(
            FirmwareProblem.STOPPED,
            FirmwareProblem.OTHER_BOOT_MANAGER,
            FirmwareProblem.BATTERY_LOW,
            FirmwareProblem.BOOT_MANAGER_IN_RAM,
            FirmwareProblem.NOT_POWERED_OFF,
        )
        for (problem in FirmwareProblem.entries) {
            for (after in WatchAfter.entries) {
                step(FirmwareStep.Ended(FirmwareEnd.Failed(problem, "its-name ($after)", after)))
                see("Try again")
                see("Done")
                if (problem in plain) none("its-name ($after)") else see("its-name ($after)")
                val words = rule.onAllNodes(hasText(".", substring = true)).fetchSemanticsNodes()
                    .map { it.config[SemanticsProperties.Text] }
                said += "${problem == FirmwareProblem.STOPPED} $words"
            }
        }
        assertEquals(FirmwareProblem.entries.size * WatchAfter.entries.size, said.size)
        step(FirmwareStep.Ended(FirmwareEnd.Silent))
        see("Sent, but without an answer")
        step(FirmwareStep.Ended(FirmwareEnd.Runs(WatchProgram.BOOT_MANAGER, "0.0.1", sent = false)))
        see("Janus Boot Manager 0.0.1 is running")
        see("That is not what was in the file. It may have crashed as it started.")
    }
}

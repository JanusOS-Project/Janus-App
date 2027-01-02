// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.screens

import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import io.github.troymitchell.janus.fakes.InMemoryAppSettings
import io.github.troymitchell.janus.fakes.PlayFirmware
import io.github.troymitchell.janus.fakes.PlayUpdates
import io.github.troymitchell.janus.glass.material.GlassQuality
import io.github.troymitchell.janus.glass.theme.JanusTheme
import io.github.troymitchell.janus.model.Battery
import io.github.troymitchell.janus.model.Charge
import io.github.troymitchell.janus.model.FoundWatch
import io.github.troymitchell.janus.model.LinkState
import io.github.troymitchell.janus.model.PairingStep
import io.github.troymitchell.janus.model.Problem
import io.github.troymitchell.janus.model.RadioState
import io.github.troymitchell.janus.model.UpdateGroup
import io.github.troymitchell.janus.model.WatchId
import io.github.troymitchell.janus.model.WatchSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What a page would speak of if it told of what only other watches have. */
private val Others = mapOf(
    "en" to listOf(
        "music",
        "plays",
        "volume",
        "disturb",
        "quiet",
        "vibrat",
        "remind",
        "get up",
        "sitting",
        "heart",
        "bpm",
        "resting",
    ),
    "zh-rCN" to listOf("音乐", "播放", "音量", "勿扰", "安静", "振动", "提醒", "久坐", "心率", "次/分"),
)

/** And if it told that there are others: that this one is older, or that something is not there. */
private val Lacking = mapOf(
    "en" to listOf("support", "firmware", "update", "upgrade", "newer", "older", "feature"),
    "zh-rCN" to listOf("支持", "固件", "更新", "升级", "新版", "旧", "功能"),
)

/** What is behind the switch of the developer options. Off, nothing may tell it. */
private val Behind = mapOf(
    "en" to listOf("RAM", "program", "boot manager", "package"),
    "zh-rCN" to listOf("RAM", "程序", "引导器", "Boot Manager", "安装包"),
)

/**
 * What the pages about newer versions have to say, whatever watch there is. It is the same for all of them, and says
 * nothing of what a newer version could do: no other word of [Lacking] and [Behind], and none of [Others].
 */
private val Newer = mapOf(
    "en" to listOf("update", "newer", "boot manager"),
    "zh-rCN" to listOf("更新", "新版", "旧", "引导器", "Boot Manager"),
)
private val NewerPages = setOf(Route.UPDATES, Route.WATCH_UPDATES)

/** A major version that one of the two does not speak. Nothing works then, and the page for it says why. */
private val Strangers = setOf(Problem.APP_TOO_OLD, Problem.WATCH_TOO_OLD)

/**
 * Goes to every screen with a watch that has nothing but what every one has, opens whatever opens, and reads all of
 * it, also what only TalkBack says. Nobody with such a watch may notice that the app can do more with another one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h914dp-420dpi")
class HiddenTest {
    @get:Rule
    val rule = createComposeRule()

    private val back = DirectNavigationEventInput()
    private val access = PlayAccess()
    private val settings = InMemoryAppSettings()
    private val firmware = PlayFirmware()
    private val states = PlayUpdates.named(Now.toInstant())
    private val updates = PlayUpdates(states.getValue("not-said"))
    private val said = mutableMapOf<Route, Set<String>>()

    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private fun start(center: PlayCenter, language: String, history: PlayHistory) {
        RuntimeEnvironment.setQualifiers("+$language")
        rule.setContent {
            val dispatcher = LocalNavigationEventDispatcherOwner.current!!.navigationEventDispatcher
            DisposableEffect(dispatcher) {
                dispatcher.addInput(back)
                onDispose { dispatcher.removeInput(back) }
            }
            JanusTheme(false, GlassQuality.SOLID, motion = true) {
                JanusContent(center, history, settings, firmware, updates, center, access) { Now }
            }
        }
        rule.waitForIdle()
    }

    private fun goBack() {
        rule.runOnUiThread { back.backCompleted() }
        rule.waitForIdle()
    }

    private fun nodes(what: SemanticsMatcher, all: Boolean = false): List<SemanticsNode> =
        rule.onAllNodes(what, useUnmergedTree = all).fetchSemanticsNodes()

    /** Every word there is now. */
    private fun read(route: Route) {
        val words = nodes(SemanticsMatcher("anything") { true }, all = true).flatMap { node ->
            with(node.config) {
                getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
                    getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
                    listOfNotNull(
                        getOrNull(SemanticsProperties.EditableText)?.text,
                        getOrNull(SemanticsProperties.StateDescription),
                        getOrNull(SemanticsProperties.PaneTitle),
                        getOrNull(SemanticsActions.OnClick)?.label,
                    )
            }
        }
        said[route] = said[route].orEmpty() + words
    }

    private fun unfold() {
        val closed = SemanticsMatcher.keyIsDefined(SemanticsActions.Expand)
        while (nodes(closed).isNotEmpty()) {
            rule.onAllNodes(closed).onFirst().performSemanticsAction(SemanticsActions.Expand) { assertTrue(it()) }
            rule.waitForIdle()
        }
    }

    /** The rows of a page that lead on. */
    private val row = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button) and hasClickAction() and
        isEnabled() and hasAnyAncestor(hasScrollAction())

    private fun open(title: String): Boolean {
        if (nodes(row and hasText(title)).isEmpty()) return false
        rule.reach(row and hasText(title)).performClick()
        rule.waitForIdle()
        return true
    }

    private fun place(title: Int) {
        rule.onNode(hasText(text(title)) and hasClickAction() and !hasAnyAncestor(hasScrollAction())).performClick()
        rule.waitForIdle()
    }

    /** From Today to all places and all pages below them, and back. */
    private fun walk() {
        read(Route.TODAY)
        if (open(text(R.string.heart))) {
            read(Route.HEART)
            goBack()
        }
        place(R.string.place_activity)
        read(Route.ACTIVITY)
        place(R.string.place_watch)
        read(Route.WATCH)
        if (open(text(R.string.watch_unpair))) {
            read(Route.WATCH)
            goBack()
        }
        if (open(text(R.string.watch_settings))) {
            read(Route.SETTINGS)
            // Each of them asks in a sheet
            val titles = nodes(row).map { it.config[SemanticsProperties.Text].first().text }
            for (title in titles) {
                assertTrue(title, open(title))
                read(Route.SETTINGS)
                goBack()
            }
            goBack()
        }
        val pages = mapOf(
            Route.WATCH_UPDATES to R.string.updates_watch,
            Route.ABOUT to R.string.watch_about,
            Route.MUSIC to R.string.music,
            Route.UPDATES to R.string.updates_app,
            Route.PRIVACY to R.string.this_app_privacy,
            Route.LICENCES to R.string.this_app_licences,
            Route.DEVELOPER to R.string.developer,
        )
        for ((route, title) in pages) {
            if (!open(text(title))) continue
            unfold()
            read(route)
            if (route == Route.LICENCES) {
                assertTrue(open("Janus"))
                read(Route.LICENCE)
                goBack()
            }
            if (route == Route.WATCH_UPDATES) {
                assertTrue(open(text(R.string.updates_install)))
                read(route)
                goBack()
            }
            goBack()
        }
        place(R.string.place_today)
    }

    /** The pages of the app itself, for who has no watch yet. */
    private fun walkApp() {
        rule.onAllNodesWithText(text(R.string.about_app)).onFirst().performClick()
        rule.waitForIdle()
        read(Route.APP)
        val pages = mapOf(
            Route.UPDATES to R.string.updates_app,
            Route.PRIVACY to R.string.this_app_privacy,
            Route.LICENCES to R.string.this_app_licences,
            Route.DEVELOPER to R.string.developer,
        )
        for ((route, title) in pages) {
            assertTrue(open(text(title)))
            unfold()
            read(route)
            goBack()
        }
        goBack()
    }

    /** All that can be with a known watch that is not under way: it would never come to rest. */
    private fun states(watch: WatchSnapshot): List<WatchSnapshot> {
        val since = Now.minusHours(2).toInstant()
        val links = listOf(LinkState.Searching(since), LinkState.Connecting, LinkState.Off) +
            (Problem.entries - Strangers).map(LinkState::Blocked)
        return links.map { watch.copy(link = it) } + listOf(
            watch,
            watch.copy(locating = true),
            watch.copy(today = null, battery = Battery(100, Charge.FULL, true)),
            // As after a new start of the app, and of the first one that remembers what a watch can do
            watch.copy(link = LinkState.Searching(since), settings = null),
            watch.copy(link = LinkState.Searching(since), settings = null, abilities = null),
        )
    }

    private fun assertNothing(language: String) {
        // The watch buzzes to be found, which every one can and somebody has just asked for
        val known = setOf(text(R.string.watch_finding), text(R.string.welcome_missing)) +
            // The ways to the pages about newer versions, which are there for every watch, what they say of the boot
            // manager, and the promise about them
            setOf(
                R.string.updates_app,
                R.string.updates_watch,
                R.string.updates_sign,
                R.string.about_helper_what,
                R.string.privacy_network_text,
            ).map(::text)
        for ((route, words) in said) {
            // A licence speaks of programs
            val behind = Behind.getValue(language).takeIf { route != Route.LICENCE }.orEmpty()
            val allowed = Newer.getValue(language).takeIf { route in NewerPages }.orEmpty()
            for (word in Others.getValue(language) + (Lacking.getValue(language) + behind - allowed)) {
                val found = words.filter { it !in known && it.contains(word, ignoreCase = true) }
                assertEquals("\"$word\" on $route", emptyList<String>(), found)
            }
        }
    }

    private fun nothingWithAWatch(language: String) {
        val center = PlayCenter(Plain)
        start(center, language, PlayHistory(firstHeart = null))
        for (watch in states(Plain)) {
            rule.runOnIdle { center.watch.value = watch }
            rule.waitForIdle()
            walk()
        }
        for (radio in listOf(RadioState.OFF, RadioState.NOT_ALLOWED)) {
            rule.runOnIdle { center.radio.value = radio }
            rule.waitForIdle()
            walk()
        }
        rule.runOnIdle { center.radio.value = RadioState.READY }
        place(R.string.place_watch)
        for (group in UpdateGroup.entries) {
            assertTrue(open(text(group.title)))
            for (state in states.values) {
                rule.runOnIdle { updates.state.value = state }
                rule.waitForIdle()
                unfold()
                read(group.route)
            }
            goBack()
        }
        val before = setOf(Route.WELCOME, Route.FIND, Route.PAIRING, Route.APP)
        assertEquals(Route.entries.toSet() - before - Route.MUSIC - Route.HEART - Route.FIRMWARE, said.keys)
        assertNothing(language)
    }

    @Test
    fun `with a plain watch nothing tells of more`() = nothingWithAWatch("en")

    @Test
    fun `with a plain watch nothing tells of more, in Chinese`() = nothingWithAWatch("zh-rCN")

    /** The same way finds the words where they are, or it would prove nothing. */
    private fun allWithTheOther(language: String) {
        start(PlayCenter(Connected), language, PlayHistory())
        walk()
        assertTrue(Route.MUSIC in said)
        assertTrue(Route.HEART in said)
        val all = said.values.flatten()
        for (word in Others.getValue(language)) {
            assertTrue(word, all.any { it.contains(word, ignoreCase = true) })
        }
    }

    @Test
    fun `with a watch that has more the same way finds all of it`() = allWithTheOther("en")

    @Test
    fun `with a watch that has more the same way finds all of it, in Chinese`() = allWithTheOther("zh-rCN")

    /** And a word that the page behind the switch does not have would prove nothing by not being elsewhere. */
    private fun allBehind(language: String) {
        RuntimeEnvironment.setQualifiers("+$language")
        val page = R.string::class.java.fields.filter { it.name.startsWith("firmware") }.map { text(it.getInt(null)) }
        for (word in Behind.getValue(language)) assertTrue(word, page.any { word in it })
    }

    @Test
    fun `what is looked for is what the page of the options says`() = allBehind("en")

    @Test
    fun `what is looked for is what the page of the options says, in Chinese`() = allBehind("zh-rCN")

    /** Up to 0.0.3 the boot manager had another name here than on the watch. One thing has one name. */
    @Test
    fun `no text has the old name of the boot manager`() {
        for (language in listOf("en", "zh-rCN")) {
            RuntimeEnvironment.setQualifiers("+$language")
            val resources = RuntimeEnvironment.getApplication().resources
            val texts = R.string::class.java.fields.associate { it.name to resources.getString(it.getInt(null)) } +
                R.plurals::class.java.fields.associate { it.name to resources.getQuantityString(it.getInt(null), 2) }
            assertTrue("about_helper" in texts)
            for (old in listOf("setup helper", "install helper", "安装助手")) {
                assertEquals(old, emptySet<String>(), texts.filterValues { it.contains(old, ignoreCase = true) }.keys)
            }
        }
    }

    /** Before there is a watch nobody knows what it will have. */
    private fun nothingBefore(language: String) {
        val center = PlayCenter()
        val steps = MutableStateFlow<PairingStep>(PairingStep.Connecting)
        center.found.value = listOf(FoundWatch(WatchId("1"), "Ada's watch", -48, false))
        center.steps = steps
        start(center, language, PlayHistory(firstHeart = null))
        for (radio in RadioState.entries) {
            rule.runOnIdle { center.radio.value = radio }
            rule.waitForIdle()
            read(Route.WELCOME)
        }
        rule.runOnIdle { center.radio.value = RadioState.READY }
        rule.waitForIdle()
        walkApp()
        rule.mainClock.autoAdvance = false

        // None of these comes to rest. The longest wait for a word is that for the place of Android's dialog
        fun pass() = rule.mainClock.advanceTimeBy(9_000)
        rule.onAllNodesWithText(text(R.string.welcome_find)).onFirst().performClick()
        pass()
        read(Route.FIND)
        rule.onAllNodesWithText("Ada's watch").onFirst().performClick()
        val failures = (Problem.entries - Strangers).map { PairingStep.Failed(it) }
        for (step in listOf(PairingStep.Connecting, PairingStep.Comparing, PairingStep.SettingUp) + failures) {
            rule.runOnIdle { steps.value = step }
            pass()
            read(Route.PAIRING)
        }
        assertTrue(text(R.string.problem_failed_text) in said.getValue(Route.PAIRING))
        assertNothing(language)
    }

    @Test
    fun `before there is a watch nothing tells of more`() = nothingBefore("en")

    @Test
    fun `before there is a watch nothing tells of more, in Chinese`() = nothingBefore("zh-rCN")
}

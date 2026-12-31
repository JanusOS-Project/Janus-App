// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.screens

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import io.github.troymitchell.janus.fakes.InMemoryAppSettings
import io.github.troymitchell.janus.fakes.PlayFirmware
import io.github.troymitchell.janus.fakes.PlayUpdates
import io.github.troymitchell.janus.glass.material.GlassQuality
import io.github.troymitchell.janus.glass.theme.JanusTheme
import io.github.troymitchell.janus.model.LinkState
import io.github.troymitchell.janus.model.LookProblem
import io.github.troymitchell.janus.model.LookState
import io.github.troymitchell.janus.model.NewVersion
import io.github.troymitchell.janus.model.Program
import io.github.troymitchell.janus.model.ProgramState
import io.github.troymitchell.janus.model.Release
import io.github.troymitchell.janus.model.Standing
import io.github.troymitchell.janus.model.Unknown
import io.github.troymitchell.janus.model.UpdateGroup
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

private const val INSTALL = "https://janusos-project.github.io/Janus-WebOTA/"
private const val RELEASES = "https://github.com/JanusOS-Project/Janus-App/releases"

/** The two pages about newer versions: what they say of each state, and where their buttons lead. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h914dp-420dpi")
class UpdatesTest {
    @get:Rule
    val rule = createComposeRule()

    private val access = PlayAccess()
    private val settings = InMemoryAppSettings()
    private val named = PlayUpdates.named(Now.toInstant())
    private val back = DirectNavigationEventInput()
    private var wanted by mutableStateOf<UpdateGroup?>(null)
    private var opened = 0

    private fun text(id: Int, vararg with: Any) = RuntimeEnvironment.getApplication().getString(id, *with)

    private fun start(center: PlayCenter, updates: PlayUpdates) {
        rule.setContent {
            val dispatcher = LocalNavigationEventDispatcherOwner.current!!.navigationEventDispatcher
            DisposableEffect(dispatcher) {
                dispatcher.addInput(back)
                onDispose { dispatcher.removeInput(back) }
            }
            JanusTheme(false, GlassQuality.SOLID, motion = false) {
                JanusContent(
                    center,
                    PlayHistory(),
                    settings,
                    PlayFirmware(),
                    updates,
                    center,
                    access,
                    updatesWanted = wanted,
                    onUpdatesOpened = {
                        opened++
                        wanted = null
                    },
                ) { Now }
            }
        }
        rule.waitForIdle()
    }

    private fun tap(text: String) {
        val button = hasText(text) and hasClickAction()
        val scrolls = rule.onAllNodes(button and hasAnyAncestor(hasScrollAction())).fetchSemanticsNodes().isNotEmpty()
        if (scrolls) rule.reach(button)
        rule.onNode(button).performClick()
        rule.waitForIdle()
    }

    /** The page of [group], as a user of [center] finds it. */
    private fun open(
        state: String,
        center: PlayCenter = PlayCenter(Connected),
        group: UpdateGroup = UpdateGroup.WATCH,
    ): PlayUpdates {
        val updates = PlayUpdates(named.getValue(state))
        start(center, updates)
        tap(text(R.string.place_watch))
        tap(text(group.title))
        return updates
    }

    private fun goBack() {
        rule.runOnUiThread { back.backCompleted() }
        rule.waitForIdle()
    }

    /** All that stands on the page, in the order in which TalkBack reads it. */
    private fun read(): List<String> {
        fun SemanticsNode.words(): List<String> =
            config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + children.flatMap { it.words() }
        return rule.onNode(hasScrollAction()).fetchSemanticsNode().words().map { it.replace('\u00A0', ' ') }
    }

    private fun there(text: String) = rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    // What it says

    private val release = Release("0.0.9", LocalDate.of(2026, 12, 21), null)

    /** What is said of [program], and what its button is called. */
    private fun says(program: Program, standing: Standing): Pair<String, String?> {
        val view = partView(program, ProgramState("0.0.2", release, standing, ""))
        val newer = view.newer
        val says = if (newer == null) text(view.says) else text(view.says, newer.version, "today")
        return says to view.way?.let { text(it.label) }
    }

    private fun assertSays(
        app: Map<Standing, Pair<String, String?>>,
        watch: Map<Standing, Pair<String, String?>>,
        newest: String,
    ) {
        val all = Unknown.entries.map { Standing.NotKnown(it) } + Standing.Behind + Standing.Newest
        assertEquals(all.toSet(), app.keys)
        assertEquals(all.toSet() - Standing.NotKnown(Unknown.NO_WATCH), watch.keys)
        for ((standing, said) in app) assertEquals("$standing", said, says(Program.APP, standing))
        for (program in listOf(Program.JANUS_OS, Program.BOOT_MANAGER)) {
            for ((standing, said) in watch + (Standing.NotKnown(Unknown.NO_WATCH) to app.getValue(NO_WATCH))) {
                assertEquals("$program, $standing", said, says(program, standing))
                assertEquals("$program, $standing", standing == Standing.Newest, newest in said.first)
            }
        }
        for ((standing, said) in app) assertEquals("$standing", standing == Standing.Newest, newest in said.first)
    }

    @Test
    fun `every standing has its sentence, and only the newest is called so`() {
        val download = "Open the download page"
        val ask = "Look on the setup web page"
        val same = mapOf<Standing, Pair<String, String?>>(
            Standing.Newest to ("This is the newest version." to null),
            Standing.NotKnown(Unknown.NOT_LOOKED) to ("Not looked yet." to null),
            Standing.NotKnown(Unknown.LOOK_FAILED) to ("Not known yet. Look again." to null),
            Standing.NotKnown(Unknown.WATCH_NOT_LISTED) to ("There is nothing for this model of watch yet." to null),
            Standing.NotKnown(Unknown.NO_RELEASE) to ("There is no release yet." to null),
        )
        val behind = "0.0.9 is newer, from today."
        val own = "This is no released version, so it cannot be compared."
        assertSays(
            same + mapOf(
                Standing.Behind to (behind to download),
                NO_WATCH to ("Pair your watch to find out." to null),
                TOO_OLD to ("This Janus is too old to read the list of versions. Get the new one." to download),
                NOT_SAID to (own to download),
                NOT_READABLE to (own to download),
            ),
            same + mapOf(
                Standing.Behind to (behind to "Update the watch"),
                TOO_OLD to ("Update Janus first, then this can be told." to "App updates"),
                NOT_SAID to
                    ("The watch does not say which version it has. The setup web page can ask it." to ask),
                NOT_READABLE to ("$own The setup web page has the released ones." to ask),
            ),
            "newest",
        )
    }

    @Test
    @Config(qualifiers = "+zh-rCN")
    fun `every standing has its sentence, and only the newest is called so, in Chinese`() {
        val download = "打开下载页面"
        val ask = "去安装网页查看"
        val same = mapOf<Standing, Pair<String, String?>>(
            Standing.Newest to ("已经是最新版本。" to null),
            Standing.NotKnown(Unknown.NOT_LOOKED) to ("还没有检查。" to null),
            Standing.NotKnown(Unknown.LOOK_FAILED) to ("还不知道，请再检查一次。" to null),
            Standing.NotKnown(Unknown.WATCH_NOT_LISTED) to ("这款手表还没有可用的版本。" to null),
            Standing.NotKnown(Unknown.NO_RELEASE) to ("还没有正式版本。" to null),
        )
        val behind = "有新版本 0.0.9，today发布。"
        val own = "这不是正式版本，无法比较。"
        assertSays(
            same + mapOf(
                Standing.Behind to (behind to download),
                NO_WATCH to ("配对手表后才能知道。" to null),
                TOO_OLD to ("这个 Janus 太旧，读不懂版本列表了，请先更新它。" to download),
                NOT_SAID to (own to download),
                NOT_READABLE to (own to download),
            ),
            same + mapOf(
                Standing.Behind to (behind to "更新手表"),
                TOO_OLD to ("先更新 Janus，才能知道。" to "App 更新"),
                NOT_SAID to ("手表没有说明是哪个版本，安装网页可以读出来。" to ask),
                NOT_READABLE to ("${own}安装网页上有正式版本。" to ask),
            ),
            "最新",
        )
    }

    /** The end of each page: of when it is, and how to look. */
    private val end = listOf(
        "As of 10:09 AM",
        "Look now",
        "Look once a day",
        "It reads one public list of versions and sends nothing of you, your phone or your watch.",
    )

    private fun headings() = rule.onAllNodes(isHeading()).fetchSemanticsNodes().map {
        it.config[SemanticsProperties.Text].single().text
    }

    @Test
    fun `the page of the app has the app and nothing of the watch`() {
        open("behind", group = UpdateGroup.APP)
        val app = listOf("Version", "0.0.3", "0.0.4 is newer, from Dec 20, 2026.", "Open the download page")
        assertEquals(listOf("App updates") + app + end, read())
        assertEquals(listOf("App updates"), headings())
    }

    @Test
    fun `the page of the watch has its two programs and nothing of the app`() {
        open("behind")
        assertEquals(
            listOf(
                "Watch updates",
                "JanusOS", "Version", "0.0.2", "0.0.3 is newer, from Dec 21, 2026.", "What is new",
                "Update the watch",
                "Boot manager",
                "A small program on the watch. It starts JanusOS, and also installs, updates and repairs it.",
                "Version", "0.0.2", "0.0.3 is newer, from Dec 14, 2026.", "What is new",
                "Update the watch",
            ) + end,
            read(),
        )
        assertEquals(listOf("Watch updates", "JanusOS", "Boot manager"), headings())
        rule.onAllNodesWithText("What is new")[0].performClick()
        rule.waitForIdle()
        assertTrue(
            "• The page of the week begins on the day you choose\n• The battery lasts longer at night" in read(),
        )
    }

    @Test
    @Config(qualifiers = "+zh-rCN")
    fun `in Chinese the boot manager has its other name too, where a page names it first`() {
        open("behind")
        assertEquals(listOf("手表更新", "JanusOS", "引导器（Janus Boot Manager）"), headings())
        assertTrue("手表上的一个小程序：每次开机由它启动 JanusOS，安装、更新和修复也靠它。" in read())
    }

    @Test
    @Config(qualifiers = "+zh-rCN")
    fun `what is new is told in the language of the page`() {
        open("behind")
        rule.onAllNodesWithText("更新内容")[0].performClick()
        rule.waitForIdle()
        assertTrue("• 每周从哪天开始可以自己选\n• 夜间更省电" in read())
        assertTrue("有新版本 0.0.3，2026年12月21日发布。" in read())
    }

    @Test
    fun `a watch that does not say a version has no line for it, and the page says why`() {
        open("not-said")
        val read = read()
        val helper = read.subList(read.indexOf("Boot manager"), read.indexOf("As of 10:09 AM"))
        assertFalse("$helper", "Version" in helper)
        assertEquals("The watch does not say which version it has. The setup web page can ask it.", helper[2])
        assertEquals("that of JanusOS", 1, read.count { it == "Version" })
        assertTrue(read.none { it.isBlank() || it == "-" || it == "–" })
    }

    @Test
    fun `each state says what is of it, and the look is always one tap away`() {
        val texts = mapOf(
            "not-looked" to listOf("Not looked yet."),
            "looking" to listOf("Not looked yet.", "Looking"),
            "behind" to listOf("Update the watch", "As of 10:09 AM"),
            "newest" to listOf("This is the newest version.", "As of 10:09 AM"),
            "looking-again" to listOf("Update the watch", "As of Dec 14, 10:09 AM", "Looking"),
            "not-readable" to listOf("Look on the setup web page"),
            "watch-not-listed" to listOf("There is nothing for this model of watch yet."),
            "no-watch" to listOf("Pair your watch to find out."),
            "no-release" to listOf("There is no release yet."),
            "app-too-old" to listOf("Update Janus first, then this can be told.", "App updates"),
            "no-network" to listOf("No network. Look again when the phone is online.", "As of Dec 14, 10:09 AM"),
            "no-network-at-first" to
                listOf("No network. Look again when the phone is online.", "Not known yet. Look again."),
            "no-list" to
                listOf(
                    "What came back was not the list of versions. If this Wi-Fi wants you to sign in, do that first.",
                ),
            "failed" to listOf("That did not work. Check the date on this phone, or look again later."),
            "not-said" to listOf("The watch does not say which version it has. The setup web page can ask it."),
        )
        assertEquals("each has its picture and its words", named.keys, texts.keys)
        val updates = open("not-looked")
        for ((name, expected) in texts) {
            rule.runOnIdle { updates.state.value = named.getValue(name) }
            rule.waitForIdle()
            val read = read()
            for (text in expected) assertTrue("$name: $text in $read", text in read)
            val running = named.getValue(name).look == LookState.Running
            val look = rule.reach(hasText(if (running) "Looking" else "Look now") and hasClickAction())
            if (running) look.assertIsNotEnabled() else look.assertIsEnabled()
        }
        rule.runOnIdle { updates.state.value = named.getValue("newest") }
        tap("Look now")
        assertEquals(1, updates.looks)
        assertTrue("what was known stays", "This is the newest version." in read())
    }

    @Test
    fun `every problem of a look has its words, and they are no code`() {
        for (problem in LookProblem.entries) {
            val view = lookView(PlayUpdates.NOT_LOOKED.copy(look = LookState.Failed(problem)))
            val words = text(view.problem!!)
            assertFalse(words, problem.name in words || Regex("[0-9_]") in words)
            assertNull(view.asOf)
        }
        assertNull(lookView(named.getValue("behind")).problem)
    }

    /** The promise names what the user finds on the page. */
    private fun promised(button: String, daily: String) {
        assertEquals(button, text(R.string.updates_look))
        val promise = text(Promise.NETWORK.text)
        assertTrue(promise, button in promise && daily in promise)
        // What was promised before there was this page
        val texts = RuntimeEnvironment.getApplication().resources
        for (id in R.string::class.java.fields) {
            val said = "${texts.getText(id.getInt(null))}"
            assertFalse(said, Regex("no access to the network|no network permission|没有网络权限|不联网") in said)
        }
    }

    @Test
    fun `the promise is that of the page`() = promised("Look now", "once a day")

    @Test
    @Config(qualifiers = "+zh-rCN")
    fun `the promise is that of the page, in Chinese`() = promised("检查更新", "每天检查一次")

    // The switches

    private val switch = hasText("Look once a day") and hasClickAction()

    private fun turns(group: UpdateGroup) {
        open("behind", group = group)
        rule.reach(switch).assertIsOff()
        assertEquals("nobody is asked before", emptyList<String>(), access.asked)
        tap("Look once a day")
        assertEquals("that of the other page stays", setOf(group), settings.looksFor.value)
        rule.onNode(switch).assertIsOn()
        assertEquals(listOf("allow notifications"), access.asked)
        goBack()
        tap(text((UpdateGroup.entries - group).single().title))
        rule.reach(switch).assertIsOff()
        goBack()
        tap(text(group.title))
        rule.reach(switch).assertIsOn()
        tap("Look once a day")
        assertEquals(emptySet<UpdateGroup>(), settings.looksFor.value)
        assertEquals("not to turn it off", listOf("allow notifications"), access.asked)
    }

    @Test
    fun `the switch of the app is off, is its own, and asks to notify as it is turned on`() = turns(UpdateGroup.APP)

    @Test
    fun `the switch of the watch is off, is its own, and asks to notify as it is turned on`() = turns(UpdateGroup.WATCH)

    // The ways

    @Test
    fun `the app's button opens the page of its release, and the watch stays`() {
        val center = PlayCenter(Connected)
        open("behind", center, UpdateGroup.APP)
        tap("Open the download page")
        assertEquals(listOf("open $RELEASES"), access.asked)
        assertEquals(emptyList<String>(), center.asked)
        assertFalse(there("The page did not open"))
    }

    @Test
    fun `an app that is too old for the list says so on its page, and the watch's leads there`() {
        open("app-too-old")
        rule.onAllNodes(hasText("App updates") and hasClickAction())[0].performClick()
        rule.waitForIdle()
        assertEquals("App updates", read().first())
        assertTrue("This Janus is too old to read the list of versions. Get the new one." in read())
        tap("Open the download page")
        assertEquals(listOf("open $RELEASES"), access.asked)
        goBack()
        rule.reach(hasText("About this watch")).assertIsDisplayed()
    }

    private fun toWatch() {
        rule.onAllNodesWithText("Update the watch")[0].performClick()
        rule.waitForIdle()
    }

    @Test
    fun `the way to the watch says first what will happen, and one press leads back`() {
        val center = PlayCenter(Connected)
        open("behind", center)
        toWatch()
        listOf(
            "Janus disconnects from the watch, so that the page can find it.",
            "Your browser opens. On a phone it has to be Chrome.",
            "There, choose \"Update or repair\".",
            "When it is done, come back and tap \"Connect again\".",
        ).forEachIndexed { index, step -> rule.onNode(hasText("${index + 1}") and hasText(step)).assertIsDisplayed() }
        assertEquals("nothing is done yet", emptyList<String>(), access.asked + center.asked)
        tap("Open the page")
        assertEquals(listOf("open $INSTALL with Bluetooth"), access.asked)
        assertEquals(listOf("lend"), center.asked)
        assertFalse("the sheet is gone", there("Open the page"))
        tap("Connect again")
        assertEquals(listOf("lend", "take back"), center.asked)
        assertFalse(there("The watch is with the browser"))
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun `whoever comes back finds the way to go on, however far down they were`() {
        open("behind")
        rule.onAllNodesWithText("Update the watch")[1].performScrollTo().performClick()
        rule.waitForIdle()
        tap("Open the page")
        rule.onNodeWithText("The watch is with the browser").assertIsDisplayed()
        rule.onNode(hasText("Connect again") and hasClickAction()).assertIsDisplayed()
    }

    @Test
    fun `without a browser the watch is not let go of, and the address can go elsewhere`() {
        access.browser = false
        val center = PlayCenter(Connected)
        open("behind", center)
        toWatch()
        assertFalse(there("No browser on this phone has opened it."))
        tap("Open the page")
        assertEquals("no browser, no loan", emptyList<String>(), center.asked)
        rule.onNodeWithText("No browser on this phone has opened it.").assertIsDisplayed()
        rule.onNodeWithText("janusos-project.github.io/Janus-WebOTA/").assertIsDisplayed()
        tap("Share the address")
        assertEquals(listOf("open $INSTALL with Bluetooth", "share $INSTALL"), access.asked)
        assertEquals("a computer needs the watch as well", listOf("lend"), center.asked)
    }

    @Test
    fun `without a browser the release can go elsewhere too, and the watch stays`() {
        access.browser = false
        val center = PlayCenter(Connected)
        open("behind", center, UpdateGroup.APP)
        tap("Open the download page")
        rule.onNodeWithText("The page did not open").assertIsDisplayed()
        rule.onNodeWithText("Open it on another device:").assertIsDisplayed()
        tap("Share the address")
        assertEquals(listOf("open $RELEASES", "share $RELEASES"), access.asked)
        assertEquals(emptyList<String>(), center.asked)
        assertFalse(there("The page did not open"))
    }

    @Test
    fun `with the connection switched off nothing is said of letting go or coming back`() {
        val center = PlayCenter(Connected.copy(link = LinkState.Off))
        open("behind", center)
        toWatch()
        rule.onNode(hasText("1") and hasText("Your browser opens. On a phone it has to be Chrome.")).assertIsDisplayed()
        rule.onNode(hasText("2") and hasText("There, choose \"Update or repair\".")).assertIsDisplayed()
        assertFalse(there("Janus disconnects from the watch, so that the page can find it."))
        tap("Open the page")
        assertEquals(LinkState.Off, center.watch.value?.link)
        assertFalse(there("Connect again"))
    }

    @Test
    fun `while a program is on its way to the watch nobody is sent there`() {
        val center = PlayCenter(Connected.copy(link = LinkState.Lent))
        open("behind", center)
        toWatch()
        rule.onNodeWithText("Janus is loading a program onto the watch. Wait until that is done.").assertIsDisplayed()
        assertFalse(there("Open the page") || there("Share the address"))
    }

    @Test
    fun `while a browser has the watch each place says so, with the way back`() {
        val center = PlayCenter(Connected.copy(link = LinkState.WithBrowser))
        start(center, PlayUpdates(named.getValue("behind")))
        for (place in listOf("Today", "Watch")) {
            rule.onNode(hasText(place) and !hasAnyAncestor(hasScrollAction()) and hasClickAction()).performClick()
            rule.waitForIdle()
            rule.onNodeWithText("The watch is with the browser").assertIsDisplayed()
            rule.onNode(hasText("Connect again") and hasClickAction()).assertIsDisplayed()
        }
        // The app's own page has nothing to do with it
        tap("App updates")
        assertFalse(there("The watch is with the browser"))
        goBack()
        tap("Connect again")
        assertEquals(listOf("take back"), center.asked)
    }

    // The ways to the pages, and the signs that there is something on them

    private val dot = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "New version")

    /** The rows that say that there is something new behind them. */
    private fun signs() = UpdateGroup.entries.filter { group ->
        val row = hasText(text(group.title)) and hasText("New version")
        rule.onAllNodes(row).fetchSemanticsNodes().isNotEmpty()
    }

    @Test
    fun `something newer has a sign on the way to it, until its own page was seen`() {
        val updates = PlayUpdates(named.getValue("behind"))
        start(PlayCenter(Connected), updates)
        rule.onNode(hasText("Watch") and dot).assertIsDisplayed()
        tap("Watch")
        rule.onNode(hasText("Watch") and dot).assertIsDisplayed()
        assertEquals(UpdateGroup.entries, signs())
        assertEquals("not before it was seen", 3, updates.unseen.value.size)
        tap("Watch updates")
        assertEquals("nobody has seen that of the app", listOf(Program.APP), updates.unseen.value.map { it.program })
        goBack()
        assertEquals(listOf(UpdateGroup.APP), signs())
        rule.onNode(hasText("Watch") and dot).assertIsDisplayed()
        tap("App updates")
        assertEquals(emptySet<NewVersion>(), updates.unseen.value)
        goBack()
        rule.onAllNodes(dot).assertCountEquals(0)
        rule.onAllNodesWithText("New version").assertCountEquals(0)
        // And each for itself
        for (program in Program.entries) {
            rule.runOnIdle { updates.unseen.value = setOf(NewVersion(program, "0.0.9")) }
            rule.waitForIdle()
            assertEquals("$program", listOf(program.group), signs())
            rule.onNode(hasText("Watch") and dot).assertIsDisplayed()
        }
    }

    @Test
    fun `with nothing newer there is no sign`() {
        start(PlayCenter(Connected), PlayUpdates(named.getValue("newest")))
        tap("Watch")
        assertEquals(emptyList<UpdateGroup>(), signs())
        rule.onAllNodes(dot).assertCountEquals(0)
        rule.onAllNodesWithText("New version").assertCountEquals(0)
    }

    @Test
    fun `the page about the watch has both of its versions, and is for facts alone`() {
        val identity = Identity.copy(firmware = "0.0.2", bootManager = "0.0.1")
        val center = PlayCenter(Connected.copy(identity = identity))
        start(center, PlayUpdates(named.getValue("behind")))
        tap("Watch")
        tap("About this watch")
        rule.onNode(hasText("JanusOS") and hasText("0.0.2")).assertIsDisplayed()
        rule.onNode(hasText("Boot manager") and hasText("0.0.1")).assertIsDisplayed()
        rule.onNodeWithText("Serial number").assertIsDisplayed()
        // Something is newer, and this is not the place to hear of it
        rule.onAllNodes(hasAnyAncestor(hasScrollAction()) and hasClickAction()).assertCountEquals(0)
        assertEquals(emptyList<String>(), read().filter { "pdate" in it || "ew version" in it })
        // From before 0.0.2, and one that cannot tell
        for (silent in listOf(null, "")) {
            rule.runOnIdle {
                center.watch.value = Connected.copy(identity = identity.copy(bootManager = silent))
            }
            rule.waitForIdle()
            assertFalse(there("Boot manager"))
        }
        goBack()
        rule.reach(hasText("About this watch")).assertIsDisplayed()
    }

    @Test
    fun `without a watch the page is below that of the app`() {
        start(PlayCenter(), PlayUpdates(named.getValue("no-watch")))
        tap("About this app")
        assertFalse("there is no watch to update", there("Watch updates"))
        tap("App updates")
        assertTrue("This is the newest version." in read())
        goBack()
        rule.onNodeWithText("Licences").assertIsDisplayed()
    }

    @Test
    fun `whoever comes for a page has that one at once, and the way back is as ever`() {
        wanted = UpdateGroup.WATCH
        start(PlayCenter(Connected), PlayUpdates(named.getValue("behind")))
        assertEquals(1, opened)
        assertEquals("Watch updates", read().first())
        goBack()
        rule.reach(hasText("About this watch")).assertIsDisplayed()
        // It is open somewhere else, and the other one is wanted, and then this one while that one is open
        tap("Privacy")
        for ((times, group) in listOf(UpdateGroup.APP, UpdateGroup.WATCH).withIndex()) {
            rule.runOnIdle { wanted = group }
            rule.waitForIdle()
            assertEquals(times + 2, opened)
            assertEquals(text(group.title), read().first())
        }
        goBack()
        rule.reach(hasText("About this watch")).assertIsDisplayed()
    }

    @Test
    fun `whoever comes for the page of the app without a watch has it too`() {
        wanted = UpdateGroup.APP
        start(PlayCenter(), PlayUpdates(named.getValue("no-watch")))
        assertEquals(1, opened)
        assertEquals("App updates", read().first())
        goBack()
        rule.onNodeWithText("Licences").assertIsDisplayed()
    }

    @Test
    fun `whoever comes for the page of a watch that is gone stays where the app begins`() {
        wanted = UpdateGroup.WATCH
        start(PlayCenter(), PlayUpdates(named.getValue("no-watch")))
        assertEquals("it is no wish for later", 1, opened)
        assertFalse(there("Watch updates"))
        rule.onNodeWithText("Find my watch").assertIsDisplayed()
    }

    private companion object {
        val NO_WATCH = Standing.NotKnown(Unknown.NO_WATCH)
        val TOO_OLD = Standing.NotKnown(Unknown.APP_TOO_OLD)
        val NOT_SAID = Standing.NotKnown(Unknown.NOT_SAID)
        val NOT_READABLE = Standing.NotKnown(Unknown.NOT_READABLE)
    }
}

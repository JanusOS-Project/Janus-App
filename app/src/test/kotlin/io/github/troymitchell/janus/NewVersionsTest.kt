// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.troymitchell.janus.fakes.PlayUpdates
import io.github.troymitchell.janus.model.NewVersion
import io.github.troymitchell.janus.model.Program
import java.time.Instant
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The notifications about newer versions, one for the app and one for the watch, and where each leads. */
@RunWith(AndroidJUnit4::class)
@Config(application = PlayApplication::class)
class NewVersionsTest {
    private val android = InstrumentationRegistry.getInstrumentation()
    private val notifications = app.getSystemService(NotificationManager::class.java)
    private val ofWatch: Notification? get() = shadowOf(notifications).getNotification(Notifications.NEW_WATCH_VERSION)
    private val ofApp: Notification? get() = shadowOf(notifications).getNotification(Notifications.NEW_APP_VERSION)
    private val Notification.title get() = extras.getCharSequence(Notification.EXTRA_TITLE).toString()
    private val Notification.text get() = extras.getCharSequence(Notification.EXTRA_TEXT).toString()

    /** A debug build has another name. */
    private val janus = app.getString(R.string.app_name)
    private val system = NewVersion(Program.JANUS_OS, "0.0.3")
    private val helper = NewVersion(Program.BOOT_MANAGER, "0.0.3")
    private val itself = NewVersion(Program.APP, "0.0.4")

    @Before
    fun allow() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        app.ready.complete(Unit)
    }

    /** A look finds them, with the switch [on]. */
    private fun find(vararg versions: NewVersion, on: Boolean = true) {
        app.updates.unseen.value += versions
        if (on) app.updates.untold.value += versions
        idle()
    }

    /** The user looks at the app for a moment. */
    private fun visit(during: () -> Unit = {}) = ActivityScenario.launch(MainActivity::class.java).use {
        idle()
        during()
        idle()
    }

    @Test
    fun `it tells of a new version, without a sound`() {
        find(system)
        val said = ofWatch!!
        assertEquals("New version for your watch" to "JanusOS 0.0.3", said.title to said.text)
        val channel = notifications.getNotificationChannel(said.channelId)
        assertEquals(NotificationManager.IMPORTANCE_LOW, channel.importance)
        assertNull(channel.sound)
        assertFalse(channel.shouldVibrate())
        assertEquals(emptySet<NewVersion>(), app.updates.untold.value)
        assertEquals("the sign in the app stays", setOf(system), app.updates.unseen.value)
    }

    @Test
    fun `both of the watch are one notification, in the order of the page, and the app has its own`() {
        find(helper, system, itself)
        assertEquals("New versions for your watch", ofWatch?.title)
        assertEquals("JanusOS 0.0.3 and Boot manager 0.0.3", ofWatch?.text)
        assertEquals("New version of Janus" to "$janus 0.0.4", ofApp?.title to ofApp?.text)
        assertEquals(2, shadowOf(notifications).size())
        assertEquals(emptySet<NewVersion>(), app.updates.untold.value)
    }

    @Test
    @Config(qualifiers = "zh-rCN")
    fun `it speaks Chinese`() {
        find(helper, system, itself)
        assertEquals("手表有新版本" to "JanusOS 0.0.3和引导器 0.0.3", ofWatch?.title to ofWatch?.text)
        assertEquals("Janus 有新版本" to "$janus 0.0.4", ofApp?.title to ofApp?.text)
    }

    /** `HiddenTest` of the screens looks at theirs. */
    @Test
    fun `no text of the app has the old name of the boot manager`() {
        for (language in listOf("en", "zh-rCN")) {
            RuntimeEnvironment.setQualifiers("+$language")
            val texts = R.string::class.java.fields.map { app.getString(it.getInt(null)) } +
                R.plurals::class.java.fields.map { app.resources.getQuantityString(it.getInt(null), 2) }
            assertTrue(app.getString(R.string.new_version_app) in texts)
            for (old in listOf("setup helper", "install helper", "安装助手")) {
                assertEquals(old, emptyList<String>(), texts.filter { it.contains(old, ignoreCase = true) })
            }
        }
    }

    @Test
    fun `of what nobody wants to be told it says nothing beside what it tells`() {
        // The switch of the watch is off, and that of the app on
        find(system, on = false)
        find(itself)
        assertNull(ofWatch)
        assertEquals("$janus 0.0.4", ofApp?.text)
        assertEquals("nor does it take it for told", setOf(system, itself), app.updates.unseen.value)
    }

    @Test
    fun `with the switch off there is none`() {
        find(system, itself, on = false)
        visit()
        assertNull(ofWatch)
        assertNull(ofApp)
    }

    @Test
    fun `of the same version it never tells twice`() {
        find(system)
        // The user has swiped it away
        notifications.cancelAll()
        visit()
        find()
        assertNull(ofWatch)
        find(itself)
        assertNull("the news of the app are no reason to tell of the watch again", ofWatch)
        find(helper)
        assertEquals("what is not seen yet stays in it", "JanusOS 0.0.3 and Boot manager 0.0.3", ofWatch?.text)
    }

    @Test
    fun `while the app is open it waits, as the sign is there`() {
        visit {
            find(system)
            assertNull(ofWatch)
            assertEquals(setOf(system), app.updates.untold.value)
        }
        assertNotNull(ofWatch)
    }

    @Test
    fun `what is not allowed is not told, and is told once it is`() {
        shadowOf(notifications).setNotificationsEnabled(false)
        find(system)
        assertNull(ofWatch)
        assertEquals("nobody was told", setOf(system), app.updates.untold.value)
        visit { shadowOf(notifications).setNotificationsEnabled(true) }
        assertEquals("JanusOS 0.0.3", ofWatch?.text)
        assertEquals(emptySet<NewVersion>(), app.updates.untold.value)
    }

    @Test
    fun `without the permission it does not try either`() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(notifications).setNotificationsEnabled(false)
        find(system)
        assertNull(ofWatch)
        assertEquals(setOf(system), app.updates.untold.value)
    }

    @Test
    fun `the user can turn off this kind alone`() {
        val channel = notifications.getNotificationChannel(Notifications.NEW_VERSION_CHANNEL)
        channel.importance = NotificationManager.IMPORTANCE_NONE
        notifications.createNotificationChannel(channel)
        find(system)
        assertNull(ofWatch)
        assertEquals(setOf(system), app.updates.untold.value)
    }

    @Test
    fun `once the user has seen all that one tells of it goes away, and the other stays`() {
        find(system, helper, itself)
        fun see(version: NewVersion): Pair<Boolean, Boolean> {
            runBlocking { app.updates.seen(setOf(version)) }
            idle()
            return (ofApp != null) to (ofWatch != null)
        }
        assertEquals("app, watch", false to true, see(itself))
        assertEquals("app, watch", false to true, see(helper))
        assertEquals("app, watch", false to false, see(system))
    }

    @Test
    fun `what the process before this one has shown stays until it is known what is new`() {
        val late = PlayUpdates()
        find(system)
        val before = ofWatch
        assertNotNull(before)
        // Another process: it has not read its store
        val again = object : Graph by app.graph {
            override val updates = late
            override suspend fun awaitReady() = awaitCancellation()
        }
        NewVersions(app).attend(again, MutableStateFlow(false), app.scope)
        idle()
        assertTrue(before === ofWatch)
    }

    /** What Android opens for whoever taps it. */
    private fun tap(notification: Notification?) = shadowOf(notification!!.contentIntent).savedIntent

    /** Of the three that are new, [own] are on the page that [tapped] opens, and [others] are not. */
    private fun opens(tapped: () -> Notification?, own: Set<NewVersion>, others: Set<NewVersion>) {
        app.show("connected")
        app.updates.state.value = PlayUpdates.named(Instant.now()).getValue("behind")
        find(system, helper, itself)
        ActivityScenario.launch<MainActivity>(tap(tapped())).use { activity ->
            idle()
            activity.onActivity { assertNull("it is open", it.updatesWanted) }
            assertEquals(others, app.updates.unseen.value)
            assertNull(tapped())

            // The user goes on, and turns the phone: that is no wish of now
            val program = own.first().program
            find(NewVersion(program, "0.0.5"))
            assertEquals("the page is still open", others, app.updates.unseen.value)
            activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            idle()
            activity.recreate()
            idle()
            find(NewVersion(program, "0.0.6"))
            assertEquals(others + NewVersion(program, "0.0.6"), app.updates.unseen.value)
        }
    }

    @Test
    fun `that of the app opens the page of the app, which is seen then`() =
        opens(::ofApp, own = setOf(itself), others = setOf(system, helper))

    @Test
    fun `that of the watch opens the page of the watch, which is seen then`() =
        opens(::ofWatch, own = setOf(system, helper), others = setOf(itself))

    @Test
    fun `it opens the page in the app that is open already`() {
        app.show("connected")
        find(system)
        val tapped = tap(ofWatch)
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            idle()
            assertEquals("nobody has seen it", setOf(system), app.updates.unseen.value)
            activity.onActivity { android.callActivityOnNewIntent(it, tapped) }
            idle()
            assertEquals(emptySet<NewVersion>(), app.updates.unseen.value)
            // From the launcher the app comes back as it was left
            activity.onActivity {
                android.callActivityOnNewIntent(it, Intent(Intent.ACTION_MAIN))
                assertNull(it.updatesWanted)
            }
        }
        val one = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
        assertEquals("never a second one of it", one, tapped.flags and one)
    }

    @Test
    fun `from the list of recent apps nobody has asked for the page`() {
        app.show("connected")
        find(system)
        val old = tap(ofWatch).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)
        ActivityScenario.launch<MainActivity>(old).use {
            idle()
            assertEquals(setOf(system), app.updates.unseen.value)
        }
    }
}

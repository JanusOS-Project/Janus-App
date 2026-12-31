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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The notification about newer versions, and where it leads. */
@RunWith(AndroidJUnit4::class)
@Config(application = PlayApplication::class)
class NewVersionsTest {
    private val android = InstrumentationRegistry.getInstrumentation()
    private val notifications = app.getSystemService(NotificationManager::class.java)
    private val shown: Notification? get() = shadowOf(notifications).getNotification(Notifications.NEW_VERSION)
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
        val said = shown!!
        assertEquals("New version" to "JanusOS 0.0.3", said.title to said.text)
        val channel = notifications.getNotificationChannel(said.channelId)
        assertEquals(NotificationManager.IMPORTANCE_LOW, channel.importance)
        assertNull(channel.sound)
        assertFalse(channel.shouldVibrate())
        assertEquals(emptySet<NewVersion>(), app.updates.untold.value)
        assertEquals("the sign in the app stays", setOf(system), app.updates.unseen.value)
    }

    @Test
    fun `several at once are one notification, in the order of the page`() {
        find(helper, system, itself)
        assertEquals("New versions", shown?.title)
        assertEquals("$janus 0.0.4, JanusOS 0.0.3, and Setup helper 0.0.3", shown?.text)
        assertEquals(1, shadowOf(notifications).size())
    }

    @Test
    @Config(qualifiers = "zh-rCN")
    fun `it speaks Chinese`() {
        find(helper, system)
        assertEquals("有新版本" to "JanusOS 0.0.3和安装助手 0.0.3", shown?.title to shown?.text)
    }

    @Test
    fun `with the switch off there is none`() {
        find(system, on = false)
        visit()
        assertNull(shown)
    }

    @Test
    fun `of the same version it never tells twice`() {
        find(system)
        // The user has swiped it away
        notifications.cancelAll()
        visit()
        find()
        assertNull(shown)
        find(itself)
        assertEquals("what is not seen yet stays in it", "$janus 0.0.4 and JanusOS 0.0.3", shown?.text)
    }

    @Test
    fun `while the app is open it waits, as the sign is there`() {
        visit {
            find(system)
            assertNull(shown)
            assertEquals(setOf(system), app.updates.untold.value)
        }
        assertNotNull(shown)
    }

    @Test
    fun `what is not allowed is not told, and is told once it is`() {
        shadowOf(notifications).setNotificationsEnabled(false)
        find(system)
        assertNull(shown)
        assertEquals("nobody was told", setOf(system), app.updates.untold.value)
        visit { shadowOf(notifications).setNotificationsEnabled(true) }
        assertEquals("JanusOS 0.0.3", shown?.text)
        assertEquals(emptySet<NewVersion>(), app.updates.untold.value)
    }

    @Test
    fun `without the permission it does not try either`() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(notifications).setNotificationsEnabled(false)
        find(system)
        assertNull(shown)
        assertEquals(setOf(system), app.updates.untold.value)
    }

    @Test
    fun `the user can turn off this kind alone`() {
        val channel = notifications.getNotificationChannel(Notifications.NEW_VERSION_CHANNEL)
        channel.importance = NotificationManager.IMPORTANCE_NONE
        notifications.createNotificationChannel(channel)
        find(system)
        assertNull(shown)
        assertEquals(setOf(system), app.updates.untold.value)
    }

    @Test
    fun `once the user has seen them it goes away`() {
        find(system, itself)
        runBlocking { app.updates.seen(setOf(itself)) }
        idle()
        assertNotNull(shown)
        runBlocking { app.updates.seen(setOf(system)) }
        idle()
        assertNull(shown)
    }

    @Test
    fun `what the process before this one has shown stays until it is known what is new`() {
        val late = PlayUpdates()
        find(system)
        val before = shown
        assertNotNull(before)
        // Another process: it has not read its store
        val again = object : Graph by app.graph {
            override val updates = late
            override suspend fun awaitReady() = awaitCancellation()
        }
        NewVersions(app).attend(again, MutableStateFlow(false), app.scope)
        idle()
        assertTrue(before === shown)
    }

    /** The notification is the only one there. */
    private fun tap() = shadowOf(shown!!.contentIntent).savedIntent

    @Test
    fun `it opens the page about newer versions, which is seen then`() {
        app.show("connected")
        app.updates.state.value = PlayUpdates.named(Instant.now()).getValue("behind")
        find(system, helper, itself)
        ActivityScenario.launch<MainActivity>(tap()).use { activity ->
            idle()
            activity.onActivity { assertFalse("it is open", it.updatesWanted) }
            assertEquals(emptySet<NewVersion>(), app.updates.unseen.value)
            assertNull(shown)

            // The user goes on, and turns the phone: that is no wish of now
            find(NewVersion(Program.APP, "0.0.5"))
            assertEquals("the page is still open", emptySet<NewVersion>(), app.updates.unseen.value)
            activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            idle()
            activity.recreate()
            idle()
            find(NewVersion(Program.APP, "0.0.6"))
            assertEquals(1, app.updates.unseen.value.size)
        }
    }

    @Test
    fun `it opens the page in the app that is open already`() {
        app.show("connected")
        find(system)
        val tapped = tap()
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            idle()
            assertEquals("nobody has seen it", setOf(system), app.updates.unseen.value)
            activity.onActivity { android.callActivityOnNewIntent(it, tapped) }
            idle()
            assertEquals(emptySet<NewVersion>(), app.updates.unseen.value)
            // From the launcher the app comes back as it was left
            activity.onActivity {
                android.callActivityOnNewIntent(it, Intent(Intent.ACTION_MAIN))
                assertFalse(it.updatesWanted)
            }
        }
        val one = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
        assertEquals("never a second one of it", one, tapped.flags and one)
    }

    @Test
    fun `from the list of recent apps nobody has asked for the page`() {
        app.show("connected")
        find(system)
        val old = tap().addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)
        ActivityScenario.launch<MainActivity>(old).use {
            idle()
            assertEquals(setOf(system), app.updates.unseen.value)
        }
    }
}

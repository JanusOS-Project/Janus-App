// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus

import android.Manifest
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiScrollable
import androidx.test.uiautomator.UiSelector
import androidx.test.uiautomator.Until
import io.github.troymitchell.janus.fakes.PlayScene
import io.github.troymitchell.janus.fakes.PlayUpdates
import io.github.troymitchell.janus.model.LinkState
import io.github.troymitchell.janus.model.UpdateGroup
import io.github.troymitchell.janus.screens.R as Marks
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Test
import org.junit.runner.RunWith

/** The app on a device or an emulator, with a play watch. It needs no radio and no permission. */
@RunWith(AndroidJUnit4::class)
class DemoTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)

    private fun demo(state: String) = Intent(context, MainActivity::class.java)
        .putExtra("demo", true)
        .putExtra("state", state)

    private fun allowed(permission: String) =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    @Test
    fun everySceneStartsAndStays() {
        for (state in PlayScene.named.keys) {
            ActivityScenario.launch<MainActivity>(demo(state)).use { activity ->
                instrumentation.waitForIdleSync()
                assertEquals(state, Lifecycle.State.RESUMED, activity.state)
            }
        }
    }

    @Test
    fun aTurnedPhoneKeepsTheSameWatch() {
        ActivityScenario.launch<MainActivity>(demo("connected")).use { activity ->
            var before: Graph? = null
            activity.onActivity { before = it.shown }
            activity.recreate()
            activity.onActivity { assertTrue(before === it.shown) }
        }
    }

    @Test
    fun noDialogAppearsByItself() {
        assumeFalse("already allowed on this device", allowed(Manifest.permission.BLUETOOTH_SCAN))
        ActivityScenario.launch<MainActivity>(demo("connected")).use {
            val dialog = device.wait(Until.hasObject(By.pkg(DIALOGS)), 2_000)
            assertFalse(dialog == true)
        }
    }

    /** The page about newer versions, as its notification opens it. [name] is one of `PlayUpdates.named`. */
    private fun updates(name: String, group: UpdateGroup = UpdateGroup.WATCH) =
        demo("connected").setAction(MainActivity.updates(context, group).action).putExtra("updates", name)

    private fun says(text: Int) = By.text(context.getString(text))

    /** Scroll to it if it is not there yet, and press it. A sheet that fits on the screen has nothing to scroll. */
    private fun press(text: Int) {
        val said = context.getString(text)
        if (!device.hasObject(By.text(said))) UiScrollable(UiSelector().scrollable(true)).scrollTextIntoView(said)
        val button = device.wait(Until.findObject(By.text(said)), WAIT)
        assertNotNull(said, button)
        button.click()
    }

    @Test
    fun thePagesAboutNewerVersionsHaveEveryAnswer() {
        val titles = mapOf(
            UpdateGroup.APP to Marks.string.updates_app,
            UpdateGroup.WATCH to Marks.string.updates_watch,
        )
        for ((group, title) in titles) {
            for (name in PlayUpdates.named(Instant.now()).keys) {
                ActivityScenario.launch<MainActivity>(updates(name, group)).use { activity ->
                    assertTrue("$group, $name", device.wait(Until.hasObject(says(title)), WAIT))
                    activity.onActivity { assertNull("$group, $name: it is open", it.updatesWanted) }
                    assertEquals("$group, $name", Lifecycle.State.RESUMED, activity.state)
                }
            }
        }
    }

    /** With whatever browser this Android has, or none. That one opens the real page. */
    @Test
    fun theWatchIsLentOnceABrowserIsThere() {
        ActivityScenario.launch<MainActivity>(updates("behind")).use { activity ->
            lateinit var graph: Graph
            activity.onActivity { graph = it.shown }
            fun link() = graph.center.watch.value?.link
            press(Marks.string.updates_install)
            assertTrue(device.wait(Until.hasObject(says(Marks.string.updates_go_disconnect)), WAIT))
            assertTrue("it only says what will happen", link() is LinkState.Connected)
            press(Marks.string.updates_go_open)
            if (device.wait(Until.hasObject(says(Marks.string.updates_closed_text)), 5_000)) {
                assertTrue("no browser, and nothing has happened", link() is LinkState.Connected)
                return
            }
            assertTrue("a browser is there", device.wait(Until.gone(By.pkg(context.packageName)), WAIT))
            assertEquals(LinkState.WithBrowser, link())
            device.executeShellCommand(
                "am start -a ${Intent.ACTION_MAIN} -c ${Intent.CATEGORY_LAUNCHER} " +
                    "-n ${context.packageName}/${MainActivity::class.java.name}",
            )
            assertTrue("back", device.wait(Until.hasObject(says(Marks.string.link_take_back)), WAIT))
            press(Marks.string.link_take_back)
            assertTrue(device.wait(Until.gone(says(Marks.string.link_take_back)), WAIT))
            assertTrue(link() is LinkState.Connected)
        }
    }

    @Test
    fun theServiceIsForAConnectedDevice() {
        val service = context.packageManager.getServiceInfo(ComponentName(context, WatchService::class.java), 0)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE, service.foregroundServiceType)
        assertFalse(service.exported)
    }

    @Test
    fun itAsksTheRealDoNotDisturb() {
        // Robolectric has no such policy. Here it matters that Android answers without a permission
        val notifications = context.getSystemService(NotificationManager::class.java)
        assertNotNull(notifications.consolidatedNotificationPolicy)
        val audible = context.getSystemService(AudioManager::class.java).getStreamVolume(AudioManager.STREAM_ALARM) > 0
        val filter = notifications.currentInterruptionFilter
        if (filter == NotificationManager.INTERRUPTION_FILTER_ALL) assertEquals(audible, context.janus.ringer.mayRing())
    }

    private companion object {
        const val DIALOGS = "com.google.android.permissioncontroller"
        const val WAIT = 30_000L
    }
}

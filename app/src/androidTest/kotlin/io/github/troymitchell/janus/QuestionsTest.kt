// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.lifecycle.lifecycleScope
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Condition
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import io.github.troymitchell.janus.bluetooth.AndroidRadio
import io.github.troymitchell.janus.media.AndroidPhoneMedia
import io.github.troymitchell.janus.model.NewVersion
import io.github.troymitchell.janus.model.Program
import io.github.troymitchell.janus.model.UpdateGroup
import io.github.troymitchell.janus.screens.BluetoothAccess.Answer
import io.github.troymitchell.janus.screens.R as Marks
import java.util.regex.Pattern
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The questions as Android really asks them. One long test: what it shows depends on every answer
 * before. It needs a fresh installation, as `connectedDebugAndroidTest` makes one.
 */
@RunWith(AndroidJUnit4::class)
class QuestionsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private val allowed
        get() = AndroidRadio.PERMISSIONS.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    /** Ask, press [button] unless it is null, and return the answer. */
    private fun <T> ActivityScenario<MainActivity>.ask(
        button: Pattern?,
        question: suspend BluetoothQuestions.() -> T,
    ): T {
        val answer = CompletableDeferred<T>()
        onActivity { it.lifecycleScope.launch { answer.complete(it.questions.question()) } }
        if (button != null) press(button, answer)
        return runBlocking { withTimeout(WAIT) { answer.await() } }
    }

    /**
     * Press [button] until there is an [answer]. A slow emulator shows a dialog before it takes touches for
     * it and drops the first one. Nobody would wait a minute then: they see it still there and press again.
     * An answer without a dialog needs no press.
     */
    private fun press(button: Pattern, answer: Job) {
        val shown = Condition<UiDevice, Boolean> { answer.isCompleted || it.hasObject(By.res(button)) }
        assertTrue("no dialog with $button", device.wait(shown, WAIT))
        repeat((WAIT / AGAIN).toInt()) {
            try {
                device.findObject(By.res(button))?.click()
            } catch (_: StaleObjectException) {
                // It has gone since: the answer is on its way
            }
            if (runBlocking { withTimeoutOrNull(AGAIN) { answer.join() } } != null) return
        }
    }

    /**
     * Allow it after the marks of the earlier answers were cleared. The program of Android that asks knows of
     * that a moment later only, and until then answers by itself that nobody may be asked.
     */
    private fun ActivityScenario<MainActivity>.allowNow(): Answer {
        repeat((WAIT / SOON).toInt()) {
            val answer = ask(YES) { allow() }
            if (answer != Answer.NOT_ASKED) return answer
            Thread.sleep(SOON)
        }
        return Answer.NOT_ASKED
    }

    @Test
    fun theUserIsAskedAndEveryAnswerIsUnderstood() {
        assumeFalse("already allowed on this device", allowed)
        val intent = Intent(context, MainActivity::class.java).putExtra("demo", true).putExtra("state", "no-watch")
        ActivityScenario.launch<MainActivity>(intent).use { activity ->
            assertEquals(Answer.DENIED, activity.ask(NO) { allow() })
            assertEquals(Answer.DENIED, activity.ask(NO) { allow() })
            // For good, which Android does not say. The program that asks may not know it yet, and asks once more
            assertEquals(Answer.NOT_ASKED, activity.ask(NO) { allow() })

            // Only then does the last of the pages exist, and only then does the app lead there
            AndroidPhoneMedia(context).offer(true)
            val pages = listOf<BluetoothQuestions.() -> Unit>(
                { openSettings() },
                { openNotifications() },
                { openLanguage?.invoke() ?: openSettings() },
                { music.open() },
            )
            for ((number, page) in pages.withIndex()) {
                activity.ask(null) { page() }
                assertTrue("page $number opens", device.wait(Until.hasObject(SETTINGS), WAIT))
                device.pressBack()
                // Else the next round takes the page that is still closing for its own
                assertTrue("page $number closes", device.wait(Until.gone(SETTINGS), WAIT))
                assertTrue("back from $number", device.wait(Until.hasObject(By.pkg(context.packageName)), WAIT))
            }

            for (permission in AndroidRadio.PERMISSIONS) {
                device.executeShellCommand(
                    "pm clear-permission-flags ${context.packageName} $permission user-set user-fixed",
                )
            }
            assertEquals(Answer.ALLOWED, activity.allowNow())
            assertTrue(allowed)
            assertEquals(Answer.ALLOWED, activity.ask(null) { allow() })

            val adapter = context.getSystemService(BluetoothManager::class.java).adapter
            device.executeShellCommand("cmd bluetooth_manager disable")
            device.executeShellCommand("cmd bluetooth_manager wait-for-state:STATE_OFF")
            try {
                assertFalse(activity.ask(CANCEL) { turnOn() })
                assertTrue(activity.ask(OK) { turnOn() })
                assertTrue(adapter.isEnabled)
            } finally {
                device.executeShellCommand("cmd bluetooth_manager enable")
            }

            newerVersions(activity)
        }
    }

    /** The switch of that page has a question of its own, and the notification leads there. */
    private fun newerVersions(activity: ActivityScenario<MainActivity>) {
        val notify = Manifest.permission.POST_NOTIFICATIONS
        fun notified() = context.checkSelfPermission(notify) == PackageManager.PERMISSION_GRANTED
        // Not its title: the page behind it has a row of that name
        val page = By.text(context.getString(Marks.string.updates_not_looked))
        assertFalse("nobody has asked before", notified())
        activity.onActivity { it.startActivity(MainActivity.updates(it, UpdateGroup.APP)) }
        assertTrue("the page", device.wait(Until.hasObject(page), WAIT))
        // The page of the app is short enough to have it on the screen at once
        val switch = context.getString(Marks.string.updates_daily)
        device.wait(Until.findObject(By.text(switch)), WAIT).click()
        val yes = device.wait(Until.findObject(By.res(YES)), WAIT)
        assertNotNull("the question", yes)
        yes.click()
        assertTrue("back at the switch", device.wait(Until.hasObject(By.text(switch)), WAIT))
        assertTrue(notified())

        device.pressBack()
        assertTrue("the page is closed", device.wait(Until.gone(By.text(switch)), WAIT))
        val versions = setOf(NewVersion(Program.APP, "9.9.9"))
        val notice = newVersionNotification(context, UpdateGroup.APP, versions)
        post(context, Notifications.NEW_APP_VERSION, notice)
        device.openNotification()
        val notification = device.wait(Until.findObject(By.textContains("9.9.9")), WAIT)
        assertNotNull("the notification", notification)
        notification.click()
        assertTrue("it opens the page", device.wait(Until.hasObject(page.pkg(context.packageName)), WAIT))
    }

    private companion object {
        /** No measure of the app: on two busy cores an emulator took more than ten seconds for an answer. */
        const val WAIT = 60_000L

        /** Long enough that a press which was taken has closed the dialog, also there. */
        const val AGAIN = 10_000L
        const val SOON = 1_000L
        val SETTINGS: BySelector = By.pkg("com.android.settings")
        val YES: Pattern = Pattern.compile(".*:id/permission_allow_button")

        /** From the second time on the button is another one. */
        val NO: Pattern = Pattern.compile(".*:id/permission_deny(_and_dont_ask_again)?_button")
        val OK: Pattern = Pattern.compile("android:id/button1")
        val CANCEL: Pattern = Pattern.compile("android:id/button2")
    }
}

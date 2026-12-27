// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.media

import android.content.Context
import android.content.Intent
import android.service.notification.NotificationListenerService
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** What Android finds of the app when it looks for those that ask for access to notifications. */
@RunWith(AndroidJUnit4::class)
class AndroidPhoneMediaTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val asking: List<String>
        get() {
            val listeners = Intent(NotificationListenerService.SERVICE_INTERFACE).setPackage(context.packageName)
            return context.packageManager.queryIntentServices(listeners, 0).map { it.serviceInfo.name }
        }

    @Test
    fun `it is there only while it is offered, also for the next process`() {
        assertEquals(emptyList<String>(), asking)
        AndroidPhoneMedia(context).offer(false)
        assertEquals(emptyList<String>(), asking)
        AndroidPhoneMedia(context).offer(true)
        assertEquals(listOf(MediaAccessService::class.java.name), asking)
        AndroidPhoneMedia(context)
        assertEquals(listOf(MediaAccessService::class.java.name), asking)
        AndroidPhoneMedia(context).offer(false)
        assertEquals(emptyList<String>(), asking)
    }
}

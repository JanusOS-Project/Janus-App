// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.media

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
import android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
import android.content.pm.PackageManager.DONT_KILL_APP
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import io.github.troymitchell.janus.model.CoverLimits
import io.github.troymitchell.janus.model.MediaAnswer
import io.github.troymitchell.janus.model.MediaOrder
import io.github.troymitchell.janus.model.PhoneMedia
import io.github.troymitchell.janus.model.Playing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf

/** What this phone plays, by the media sessions of all apps. One for the process. */
class AndroidPhoneMedia(context: Context) : PhoneMedia {
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val packages = context.packageManager
    private val component = componentOf(context)
    private val nowPlaying =
        NowPlaying(AndroidPlayers(context, component), Dispatchers.Default, SystemClock::elapsedRealtime)

    private val granted = MutableStateFlow(isGranted())
    override val allowed: StateFlow<Boolean> = granted.asStateFlow()

    init {
        // For the life of the process, as this object. Android has no other word for it, and [refresh] makes good
        // for a version that keeps the list elsewhere
        context.contentResolver.registerContentObserver(
            Settings.Secure.getUriFor(LISTENERS),
            false,
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) = refresh()
            },
        )
    }

    /**
     * Whether Android has the app on its page for access to notifications. Only a watch that takes what plays is a
     * reason to be there. Android remembers it, also over an update of the app. Taken back, the access goes with it.
     */
    fun offer(on: Boolean) {
        val state = if (on) COMPONENT_ENABLED_STATE_ENABLED else COMPONENT_ENABLED_STATE_DEFAULT
        if (packages.getComponentEnabledSetting(component) == state) return
        packages.setComponentEnabledSetting(component, state, DONT_KILL_APP)
    }

    /** Look again whether the user allows it: they are back, perhaps from the settings. */
    fun refresh() {
        granted.value = isGranted()
    }

    private fun isGranted() = notifications.isNotificationListenerAccessGranted(component)

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun playing(covers: StateFlow<CoverLimits?>): Flow<Playing> =
        granted.flatMapLatest { if (it) nowPlaying.playing(covers) else flowOf(Playing.NotAllowed) }

    override suspend fun order(order: MediaOrder): MediaAnswer {
        if (!isGranted()) return MediaAnswer.NOT_ALLOWED
        return nowPlaying.order(order)
    }

    override fun clock(): Long = SystemClock.elapsedRealtime()

    companion object {
        private const val LISTENERS = "enabled_notification_listeners"

        /** Whom the user allows on Android's page for access to notifications. */
        fun componentOf(context: Context) = ComponentName(context, MediaAccessService::class.java)
    }
}

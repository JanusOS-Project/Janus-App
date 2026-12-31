// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus

import android.content.Context
import android.os.Build
import android.provider.Settings
import android.util.Log
import io.github.troymitchell.janus.bluetooth.AndroidRadio
import io.github.troymitchell.janus.bluetooth.AndroidSerialRadio
import io.github.troymitchell.janus.bluetooth.SystemDialogs
import io.github.troymitchell.janus.firmware.RamRunner
import io.github.troymitchell.janus.media.AndroidPhoneMedia
import io.github.troymitchell.janus.model.Ability
import io.github.troymitchell.janus.model.ActivityHistory
import io.github.troymitchell.janus.model.AppSettings
import io.github.troymitchell.janus.model.BrowserLoan
import io.github.troymitchell.janus.model.FirmwareRunner
import io.github.troymitchell.janus.model.LinkState
import io.github.troymitchell.janus.model.ReleaseSource
import io.github.troymitchell.janus.model.Updates
import io.github.troymitchell.janus.model.WatchCenter
import io.github.troymitchell.janus.model.WatchSnapshot
import io.github.troymitchell.janus.storage.Storage
import io.github.troymitchell.janus.updates.LiveBrowserLoan
import io.github.troymitchell.janus.updates.LiveUpdates
import io.github.troymitchell.janus.updates.network.HttpReleaseSource
import io.github.troymitchell.janus.watch.JanusDriver
import io.github.troymitchell.janus.watch.LiveWatchCenter
import io.github.troymitchell.janus.watch.PhoneIdentity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch

/** What the screens and the service work with. */
internal interface Graph {
    val center: WatchCenter
    val history: ActivityHistory
    val settings: AppSettings
    val firmware: FirmwareRunner
    val updates: Updates
    val browser: BrowserLoan

    /** The user lets the app see what this phone plays. */
    val musicAllowed: StateFlow<Boolean>

    /**
     * Wait until [center] knows whether there is a watch, and [updates] what was read last. Before that, null and "not
     * looked" mean nothing.
     */
    suspend fun awaitReady() {}

    /** The user is back, perhaps from the settings. */
    fun onReturn() {}
}

/** The objects of this app, built by hand. One per process, with [scope] as the owner of all work. */
internal class LiveGraph(
    context: Context,
    scope: CoroutineScope,
    visible: StateFlow<Boolean>,
    mayRing: () -> Boolean,
    dialogs: SystemDialogs,
    releases: ReleaseSource = HttpReleaseSource(scope) { Log.i(TAG, it) },
) : Graph {
    private val storage = Storage(context)
    private val radio = AndroidRadio(context, scope, JanusDriver.MAJOR, dialogs)
    private val media = AndroidPhoneMedia(context)
    override val musicAllowed = media.allowed
    override val history = storage.history
    override val center = LiveWatchCenter(
        scope = scope,
        bluetooth = radio,
        driver = JanusDriver(scope, identity(context), media, mayRing),
        history = storage.history,
        known = storage.known,
        clock = AndroidPhoneClock(context),
        language = AndroidPhoneLanguage(context),
        visible = visible,
        log = { Log.i(TAG, it) },
    )

    override val settings = storage.settings
    override val firmware = RamRunner(
        scope = scope,
        center = center,
        loan = center,
        radio = AndroidSerialRadio(context, scope, radio),
        clock = AndroidPhoneClock(context),
        log = { Log.i(TAG, it) },
    )
    override val browser = LiveBrowserLoan(
        scope = scope,
        loan = center,
        watch = center.watch,
        clock = AndroidPhoneClock(context),
        log = { Log.i(TAG, it) },
    )
    override val updates = LiveUpdates(
        scope = scope,
        releases = releases,
        store = storage.updates,
        settings = storage.settings,
        clock = AndroidPhoneClock(context),
        app = version(context),
        watch = center.watch.map { it?.identity },
        log = { Log.i(TAG, it) },
    )

    init {
        scope.launch { takesMusic(center.watch).collect(media::offer) }
        scope.launch { updates.attend(visible, center.watch) }
    }

    override suspend fun awaitReady() {
        center.awaitReady()
        updates.awaitReady()
    }

    /** A permission can change while the app is away, and nobody tells. */
    override fun onReturn() {
        radio.refresh()
        media.refresh()
    }
}

/** What the watch has said about music, once for each change. Without a watch, or its word, all stays as it is. */
internal fun takesMusic(watch: Flow<WatchSnapshot?>): Flow<Boolean> =
    watch.mapNotNull { it?.abilities }.map { Ability.MEDIA in it }.distinctUntilChanged()

/** The two moments at which it may look for newer versions by itself: the app is opened, and the watch is connected. */
internal suspend fun LiveUpdates.attend(visible: StateFlow<Boolean>, watch: Flow<WatchSnapshot?>) = coroutineScope {
    launch { visible.filter { it }.collect { opened() } }
    launch {
        watch.map { (it?.link as? LinkState.Connected)?.since }.distinctUntilChanged().filterNotNull()
            .collect { watchConnected() }
    }
}

/** The watch shows the name, to say which phone it is connected to. */
private fun identity(context: Context) = PhoneIdentity(
    name = Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME) ?: Build.MODEL,
    app = context.getString(R.string.app_name),
    appVersion = version(context),
)

private fun version(context: Context) =
    context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()

internal const val TAG = "Janus"

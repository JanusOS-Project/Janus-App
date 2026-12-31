// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus

import android.content.Intent
import io.github.troymitchell.janus.fakes.InMemoryAppSettings
import io.github.troymitchell.janus.fakes.PlayFirmware
import io.github.troymitchell.janus.fakes.PlayScene
import io.github.troymitchell.janus.fakes.PlayUpdates
import io.github.troymitchell.janus.fakes.PlayWatchCenter
import io.github.troymitchell.janus.model.ActivityHistory
import io.github.troymitchell.janus.model.WatchCenter
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The app with a play watch, for `am start ... --ez demo true --es state syncing`. The states are in
 * [PlayScene.named]. With `--es firmware sending` the developer options are on, and a program is in that step of
 * [PlayFirmware.named]. `--es updates behind` is a state of [PlayUpdates.named]. Neither Bluetooth nor the stores nor
 * the network are touched.
 */
internal fun demo(intent: Intent): Graph? {
    if (!intent.getBooleanExtra("demo", false)) return null
    val name = intent.getStringExtra("state") ?: PlayScene.DEFAULT
    val play = PlayWatchCenter(name, Instant.now(), ZoneId.systemDefault())
    val step = intent.getStringExtra("firmware")?.let { PlayFirmware.named(Instant.now())[it] }
    val updates = intent.getStringExtra("updates")?.let { PlayUpdates.named(Instant.now())[it] }
    return object : Graph {
        override val center: WatchCenter = play
        override val history: ActivityHistory = play
        override val settings = InMemoryAppSettings(developer = step != null)
        override val firmware = PlayFirmware(step = step)
        override val updates = PlayUpdates(updates ?: PlayUpdates.NOT_LOOKED)
        override val browser = play
        override val musicAllowed = MutableStateFlow(true)
    }
}

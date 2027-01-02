// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.screens

import io.github.troymitchell.janus.model.Ability
import io.github.troymitchell.janus.model.LinkState
import io.github.troymitchell.janus.model.Problem
import io.github.troymitchell.janus.model.RadioState
import io.github.troymitchell.janus.model.SyncState
import io.github.troymitchell.janus.model.WatchSettings
import io.github.troymitchell.janus.model.WatchSnapshot
import java.time.Instant

/**
 * How things stand between phone and watch, in the one order that matters to a user: what the phone
 * does not allow comes before what the watch does.
 */
internal sealed interface Condition {
    data object NotAllowed : Condition

    data object BluetoothOff : Condition

    /** The user disconnected. */
    data object Off : Condition

    data class Searching(val since: Instant) : Condition

    data object Connecting : Condition

    data object Connected : Condition

    data object Syncing : Condition

    /** The developer's page has the connection. */
    data object Lent : Condition

    /** The user has sent the watch to a browser, and says when it is back. */
    data object WithBrowser : Condition

    data class Blocked(val problem: Problem) : Condition

    /** It is waiting for the user, not for the watch. */
    val needsUser: Boolean
        get() = this is NotAllowed || this is BluetoothOff || this is Off || this is WithBrowser || this is Blocked

    /** Something is wrong. What the user has done themselves is not. */
    val warns: Boolean get() = needsUser && this !is Off && this !is WithBrowser

    /** The watch hears what one asks of it. */
    val connected: Boolean get() = this is Connected || this is Syncing
}

internal fun condition(radio: RadioState, watch: WatchSnapshot): Condition = when (radio) {
    RadioState.NOT_ALLOWED -> Condition.NotAllowed

    RadioState.OFF -> Condition.BluetoothOff

    // A phone without Bluetooth never got as far as having a watch, unless its data was moved
    RadioState.MISSING, RadioState.READY -> when (val link = watch.link) {
        LinkState.Off -> Condition.Off
        is LinkState.Searching -> Condition.Searching(link.since)
        LinkState.Connecting -> Condition.Connecting
        is LinkState.Connected -> if (watch.sync == SyncState.Running) Condition.Syncing else Condition.Connected
        LinkState.Lent -> Condition.Lent
        LinkState.WithBrowser -> Condition.WithBrowser
        is LinkState.Blocked -> Condition.Blocked(link.reason)
    }
}

/** Whether a part that not every watch has can be used now. */
internal enum class Feature {
    /** The watch has not said yet what it has: it was never connected since this app asks for that. */
    UNKNOWN,

    /** The watch has it, and is not connected. */
    AWAY,

    /** The watch has said what it has, and this is not among it. */
    NOT_SUPPORTED,

    READY,
    ;

    /** By the watch's own word. What only some watches have is not even mentioned before that. */
    val present: Boolean get() = this == AWAY || this == READY
}

/**
 * The one place that decides what of a watch is on the screen: by what the watch has listed itself, now or when it
 * was last connected, and never by a version. A single setting needs none of this. It is there if the watch has
 * sent a value for it: [settings].
 */
internal fun feature(ability: Ability, watch: WatchSnapshot, condition: Condition): Feature {
    val abilities = watch.abilities ?: return Feature.UNKNOWN
    return when {
        ability !in abilities -> Feature.NOT_SUPPORTED
        condition.connected -> Feature.READY
        else -> Feature.AWAY
    }
}

/** The settings as the page shows them. To measure the heart rate is no question of a watch that gives none. */
internal fun settings(watch: WatchSnapshot, condition: Condition): WatchSettings? =
    if (feature(Ability.HEART, watch, condition).present) {
        watch.settings
    } else {
        watch.settings?.copy(automaticHeartRate = null)
    }

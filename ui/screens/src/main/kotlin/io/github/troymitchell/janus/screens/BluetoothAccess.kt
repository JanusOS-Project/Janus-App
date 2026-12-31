// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.screens

import kotlinx.coroutines.flow.StateFlow

/**
 * What only an activity can ask the user for, and the pages the system has for this app. The app
 * implements it; whether a question helped is in `WatchCenter.radio`. A question returns when the
 * system's dialog is gone, a page at once.
 */
interface BluetoothAccess {
    /** Ask for the permission to use nearby devices. */
    suspend fun allow(): Answer

    /** Ask to turn Bluetooth on. Needs the permission. Returns whether it is on. */
    suspend fun turnOn(): Boolean

    /** This app's page in the system's settings, where a permission refused for good can be given. */
    fun openSettings()

    /** The system's page for what this app may notify of. */
    fun openNotifications()

    /** The system's page for the language of this app. Null before Android 13, which has none. */
    val openLanguage: (() -> Unit)?

    val music: MusicAccess

    val pages: PageAccess

    /** Ask whether this app may notify, if it may not. Nobody waits for the answer: all works without it. */
    fun allowNotifications()

    enum class Answer {
        ALLOWED,

        /** The user said no, and may be asked again. */
        DENIED,

        /** Android did not even show the question. Only [openSettings] helps. */
        NOT_ASKED,
    }
}

/** Whether the app may see what this phone plays, and the pages of the system where the user decides that. */
interface MusicAccess {
    /** By the system's word, also if the user takes it back there. */
    val allowed: StateFlow<Boolean>

    /** The system's page with the switch for it. */
    fun open()

    /**
     * This app's page in the system's settings, where Android takes its lock off that switch for an app that
     * did not come from a store. Null before Android 13, which has no such lock.
     */
    val openLock: (() -> Unit)?
}

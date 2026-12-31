// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.model

import kotlinx.coroutines.flow.Flow

/** What the user has chosen for this app alone. The watch hears nothing of it. */
interface AppSettings {
    /** Whether the pages for people who develop the watch's system are there. Off until somebody turns it on. */
    val developer: Flow<Boolean>

    suspend fun setDeveloper(on: Boolean)

    /**
     * Whether the app may look for newer versions by itself, once a day at most: [Updates]. Off until somebody turns it
     * on, and until then nothing goes over the network but what the user asks for each time.
     */
    val looksForUpdates: Flow<Boolean>

    suspend fun setLooksForUpdates(on: Boolean)
}

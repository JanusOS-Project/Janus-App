// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.model

import kotlinx.coroutines.flow.Flow

/** What the user has chosen for this app alone. The watch hears nothing of it. */
interface AppSettings {
    /** Whether the pages for people who develop the watch's system are there. Off until somebody turns it on. */
    val developer: Flow<Boolean>

    suspend fun setDeveloper(on: Boolean)

    /**
     * Whether the app may look by itself for newer versions of what is in [group]: [Updates]. One look is for all
     * groups, and there is one a day at most, however many of them are on. Off until somebody turns it on. While all
     * are off nothing goes over the network but what the user asks for each time.
     */
    fun looksForUpdates(group: UpdateGroup): Flow<Boolean>

    suspend fun setLooksForUpdates(group: UpdateGroup, on: Boolean)
}

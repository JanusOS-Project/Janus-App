// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.storage

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import io.github.troymitchell.janus.model.AppSettings
import io.github.troymitchell.janus.model.UpdateGroup
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** In a file of its own: that of the known watch is emptied with each other watch. */
internal class PreferencesAppSettings(private val store: DataStore<Preferences>) : AppSettings {
    override val developer = store.data.map { it[DEVELOPER] ?: false }.distinctUntilChanged()

    override suspend fun setDeveloper(on: Boolean) {
        store.edit { it[DEVELOPER] = on }
    }

    override fun looksForUpdates(group: UpdateGroup) =
        store.data.map { it[keyOf(group)] ?: it[LOOKS_FOR_UPDATES] ?: false }.distinctUntilChanged()

    override suspend fun setLooksForUpdates(group: UpdateGroup, on: Boolean) {
        store.edit { it[keyOf(group)] = on }
    }

    private companion object {
        val DEVELOPER = booleanPreferencesKey("developer")

        /** The one switch for all that 0.0.3 had. It counts for each that nobody has turned since, and is only read. */
        val LOOKS_FOR_UPDATES = booleanPreferencesKey("looks_for_updates")
        val LOOKS_FOR_APP_UPDATES = booleanPreferencesKey("looks_for_app_updates")
        val LOOKS_FOR_WATCH_UPDATES = booleanPreferencesKey("looks_for_watch_updates")

        fun keyOf(group: UpdateGroup) = when (group) {
            UpdateGroup.APP -> LOOKS_FOR_APP_UPDATES
            UpdateGroup.WATCH -> LOOKS_FOR_WATCH_UPDATES
        }
    }
}

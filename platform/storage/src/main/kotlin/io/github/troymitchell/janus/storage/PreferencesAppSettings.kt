// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.storage

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import io.github.troymitchell.janus.model.AppSettings
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** In a file of its own: that of the known watch is emptied with each other watch. */
internal class PreferencesAppSettings(private val store: DataStore<Preferences>) : AppSettings {
    override val developer = store.data.map { it[DEVELOPER] ?: false }.distinctUntilChanged()

    override suspend fun setDeveloper(on: Boolean) {
        store.edit { it[DEVELOPER] = on }
    }

    override val looksForUpdates = store.data.map { it[LOOKS_FOR_UPDATES] ?: false }.distinctUntilChanged()

    override suspend fun setLooksForUpdates(on: Boolean) {
        store.edit { it[LOOKS_FOR_UPDATES] = on }
    }

    private companion object {
        val DEVELOPER = booleanPreferencesKey("developer")
        val LOOKS_FOR_UPDATES = booleanPreferencesKey("looks_for_updates")
    }
}

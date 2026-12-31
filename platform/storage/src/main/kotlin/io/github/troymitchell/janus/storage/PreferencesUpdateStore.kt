// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.storage

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import io.github.troymitchell.janus.model.KnownUpdates
import io.github.troymitchell.janus.model.LookProblem
import io.github.troymitchell.janus.model.NewVersion
import io.github.troymitchell.janus.model.Program
import io.github.troymitchell.janus.model.UpdateStore
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.flow.first

/**
 * What the looks for updates have brought, in a file of its own: the list may be half a megabyte long, and the others
 * are written far more often.
 */
internal class PreferencesUpdateStore(private val store: DataStore<Preferences>) : UpdateStore {
    override suspend fun load(): KnownUpdates = try {
        store.data.first().toKnownUpdates()
    } catch (_: IOException) {
        KnownUpdates()
    }

    override suspend fun save(updates: KnownUpdates) {
        store.edit { preferences ->
            preferences.clear()
            preferences.write(updates)
        }
    }

    private companion object {
        val LIST = stringPreferencesKey("list")
        val READ_AT = longPreferencesKey("read_at")
        val LOOKED_AT = longPreferencesKey("looked_at")
        val PROBLEM = stringPreferencesKey("problem")
        val NEWER_FORMAT = intPreferencesKey("newer_format")

        /** The name of the program, a space, and the version. */
        val TOLD = stringSetPreferencesKey("told")
        val SEEN = stringSetPreferencesKey("seen")

        fun Preferences.toKnownUpdates() = KnownUpdates(
            list = this[LIST],
            readAt = this[READ_AT]?.let(Instant::ofEpochMilli),
            lookedAt = this[LOOKED_AT]?.let(Instant::ofEpochMilli),
            // A newer version of this app may have written one that this one does not know
            problem = this[PROBLEM]?.let { name ->
                LookProblem.entries.firstOrNull { it.name == name } ?: LookProblem.FAILED
            },
            newerFormat = this[NEWER_FORMAT],
            told = this[TOLD].toVersions(),
            seen = this[SEEN].toVersions(),
        )

        private fun Set<String>?.toVersions() = orEmpty().mapNotNull(::versionOf).toSet()

        private fun Set<NewVersion>.toTexts() = map { "${it.program.name} ${it.version}" }.toSet()

        private fun versionOf(text: String): NewVersion? {
            val program = Program.entries.firstOrNull { it.name == text.substringBefore(' ') }
            val version = text.substringAfter(' ', "")
            return if (program == null || version.isEmpty()) null else NewVersion(program, version)
        }

        fun MutablePreferences.write(updates: KnownUpdates) {
            fun <T : Any> put(key: Preferences.Key<T>, value: T?) {
                if (value != null) this[key] = value
            }
            put(LIST, updates.list)
            put(READ_AT, updates.readAt?.toEpochMilli())
            put(LOOKED_AT, updates.lookedAt?.toEpochMilli())
            put(PROBLEM, updates.problem?.name)
            put(NEWER_FORMAT, updates.newerFormat)
            put(TOLD, updates.told.toTexts())
            put(SEEN, updates.seen.toTexts())
        }
    }
}

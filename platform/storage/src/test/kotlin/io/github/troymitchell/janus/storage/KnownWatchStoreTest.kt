// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.storage

import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import io.github.troymitchell.janus.model.Ability
import io.github.troymitchell.janus.model.Battery
import io.github.troymitchell.janus.model.Charge
import io.github.troymitchell.janus.model.HeartRate
import io.github.troymitchell.janus.model.KnownWatch
import io.github.troymitchell.janus.model.Today
import io.github.troymitchell.janus.model.WatchId
import io.github.troymitchell.janus.model.WatchIdentity
import java.io.File
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class KnownWatchStoreTest {
    @get:Rule
    val folder = TemporaryFolder()
    private val file get() = File(folder.root, "watch.preferences_pb")

    private val full = KnownWatch(
        identity = WatchIdentity(WatchId("a"), "Janus", "Model", "1.0", "S-1", "0.0.2-1a2b3c4+debug"),
        keepConnected = false,
        syncedAt = Instant.ofEpochMilli(1_798_094_700_123),
        battery = Battery(57, Charge.CHARGING, externalPower = true),
        today = Today(LocalDate.of(2026, 12, 24), 0, 8000, 12, 34, HeartRate(60, Instant.ofEpochSecond(1_798_094_400))),
        abilities = Ability.entries.toSet(),
    )
    private val bare = KnownWatch(
        identity = WatchIdentity(WatchId("b"), "", "", "", null),
        keepConnected = true,
        syncedAt = null,
        battery = null,
        today = null,
        abilities = null,
    )

    /** Open the file as a new process would, and let go of it afterwards. */
    private suspend fun <T> TestScope.opened(use: suspend (PreferencesKnownWatchStore) -> T): T =
        raw { use(PreferencesKnownWatchStore(it)) }

    private suspend fun <T> TestScope.raw(use: suspend (DataStore<Preferences>) -> T): T {
        val job = Job(coroutineContext.job)
        val store = PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            scope = CoroutineScope(coroutineContext + job),
        ) { file }
        return use(store).also { job.cancelAndJoin() }
    }

    @Test
    fun `nothing is known at first`() = runTest { assertNull(opened { it.load() }) }

    @Test
    fun `everything comes back after a restart, and what was not there is still not`() = runTest {
        val one = Ability.entries.map { full.copy(abilities = setOf(it)) }
        // One that can do nothing more is not one that has said nothing yet
        val none = full.copy(abilities = emptySet())
        for (watch in listOf(full, bare, none, full.copy(today = Today(LocalDate.of(2026, 1, 1)))) + one) {
            opened { it.save(watch) }
            assertEquals(watch, opened { it.load() })
        }
        opened { it.save(null) }
        assertNull(opened { it.load() })
    }

    /** The keys are written out: they are what lies on somebody's phone, and must not change with the code. */
    private suspend fun TestScope.leftBy001() = raw { store ->
        store.edit {
            it[stringPreferencesKey("watch.id")] = "a"
            it[stringPreferencesKey("watch.name")] = "Janus"
            it[stringPreferencesKey("watch.model")] = "Model"
            it[stringPreferencesKey("watch.firmware")] = "1.0"
            it[stringPreferencesKey("watch.serial")] = "S-1"
            it[booleanPreferencesKey("keep_connected")] = false
            it[longPreferencesKey("synced_at")] = 1_798_094_700_123
            it[intPreferencesKey("battery.percent")] = 57
            it[stringPreferencesKey("battery.charge")] = "CHARGING"
            it[booleanPreferencesKey("battery.external_power")] = true
            it[longPreferencesKey("today.day")] = LocalDate.of(2026, 12, 24).toEpochDay()
            it[intPreferencesKey("today.steps")] = 0
            it[intPreferencesKey("today.step_goal")] = 8000
            it[intPreferencesKey("today.distance_m")] = 12
            it[intPreferencesKey("today.active_kcal")] = 34
            it[intPreferencesKey("today.heart_bpm")] = 60
            it[longPreferencesKey("today.heart_at")] = 1_798_094_400
        }
    }

    @Test
    fun `a file of 0_0_1 is still that watch, which has said nothing yet of what it can do`() = runTest {
        leftBy001()
        val before = full.identity.copy(bootManager = null)
        assertEquals(full.copy(identity = before, abilities = null), opened { it.load() })
    }

    @Test
    fun `a file of 0_0_2 is still that watch, which has said nothing yet of its boot manager`() = runTest {
        leftBy001()
        raw { store -> store.edit { it[stringSetPreferencesKey("watch.abilities")] = setOf("LOCATE", "SETTINGS") } }
        val before = full.copy(
            identity = full.identity.copy(bootManager = null),
            abilities = setOf(Ability.LOCATE, Ability.SETTINGS),
        )
        assertEquals(before, opened { it.load() })
        // And once it has said it, that is kept, until it says nothing of it again
        opened { it.save(full) }
        assertEquals("0.0.2-1a2b3c4+debug", opened { it.load() }?.identity?.bootManager)
        opened { it.save(before) }
        assertEquals(before, opened { it.load() })
    }

    @Test
    fun `what only a newer version knows a watch can do is left out`() = runTest {
        opened { it.save(full) }
        raw { store -> store.edit { it[stringSetPreferencesKey("watch.abilities")] = setOf("MEDIA", "FLY") } }
        assertEquals(full.copy(abilities = setOf(Ability.MEDIA)), opened { it.load() })
    }

    @Test
    fun `a file that cannot be read is no watch and no crash`() = runTest {
        opened { it.save(full) }
        file.writeBytes(byteArrayOf(-1, 2, 3))
        assertNull(opened { it.load() })
        opened { it.save(bare) }
        assertEquals(bare, opened { it.load() })
    }
}

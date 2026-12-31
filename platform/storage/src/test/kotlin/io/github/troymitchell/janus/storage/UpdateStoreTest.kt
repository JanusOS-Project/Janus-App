// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.storage

import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import io.github.troymitchell.janus.model.KnownUpdates
import io.github.troymitchell.janus.model.LookProblem
import io.github.troymitchell.janus.model.NewVersion
import io.github.troymitchell.janus.model.Program
import java.io.File
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class UpdateStoreTest {
    @get:Rule
    val folder = TemporaryFolder()
    private val file get() = File(folder.root, "updates.preferences_pb")

    private val full = KnownUpdates(
        list = """{"format": 2, "changes": "夜间更省电 \u0001"}""",
        readAt = Instant.ofEpochMilli(1_798_668_727_123),
        lookedAt = Instant.ofEpochMilli(1_798_755_127_456),
        problem = LookProblem.NO_LIST,
        newerFormat = 3,
        told = setOf(
            NewVersion(Program.APP, "0.0.3"),
            NewVersion(Program.JANUS_OS, "0.0.3"),
            NewVersion(Program.BOOT_MANAGER, "0.0.3-1a2b3c4+debug"),
        ),
        seen = setOf(NewVersion(Program.JANUS_OS, "0.0.3")),
    )

    /** Open the file as a new process would, and let go of it afterwards. */
    private suspend fun <T> TestScope.opened(use: suspend (PreferencesUpdateStore) -> T): T =
        raw { use(PreferencesUpdateStore(it)) }

    private suspend fun <T> TestScope.raw(use: suspend (DataStore<Preferences>) -> T): T {
        val job = Job(coroutineContext.job)
        val store = PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            scope = CoroutineScope(coroutineContext + job),
        ) { file }
        return use(store).also { job.cancelAndJoin() }
    }

    @Test
    fun `nothing is known at first, as after an update from 0_0_2`() = runTest {
        assertEquals(KnownUpdates(), opened { it.load() })
    }

    @Test
    fun `everything comes back after a restart, and what is gone does not`() = runTest {
        val problems = LookProblem.entries.map { full.copy(problem = it) }
        for (updates in problems + listOf(full, KnownUpdates(), full.copy(problem = null, newerFormat = null))) {
            opened { it.save(updates) }
            assertEquals(updates, opened { it.load() })
        }
    }

    /** The keys are written out: they are what lies on somebody's phone, and must not change with the code. */
    @Test
    fun `a file of 0_0_3 is read, and what only a newer version knows is left out`() = runTest {
        raw { store ->
            store.edit {
                it[stringPreferencesKey("list")] = full.list.orEmpty()
                it[longPreferencesKey("read_at")] = 1_798_668_727_123
                it[longPreferencesKey("looked_at")] = 1_798_755_127_456
                it[stringPreferencesKey("problem")] = "NO_LIST"
                it[intPreferencesKey("newer_format")] = 3
                it[stringSetPreferencesKey("told")] = setOf(
                    "APP 0.0.3",
                    "JANUS_OS 0.0.3",
                    "BOOT_MANAGER 0.0.3-1a2b3c4+debug",
                    "BOOT_LOADER 0.0.3",
                    "",
                    "APP",
                )
                it[stringSetPreferencesKey("seen")] = setOf("JANUS_OS 0.0.3", "BOOT_LOADER 0.0.3")
            }
        }
        assertEquals(full, opened { it.load() })
        // It went wrong, whatever it was
        raw { store -> store.edit { it[stringPreferencesKey("problem")] = "TOO_LATE" } }
        assertEquals(LookProblem.FAILED, opened { it.load() }.problem)
    }

    @Test
    fun `a list as long as one may be is kept`() = runTest {
        val long = full.copy(list = "表".repeat(512 * 1024 / 3))
        opened { it.save(long) }
        assertEquals(long, opened { it.load() })
    }

    @Test
    fun `a file that cannot be read is nothing known, and no crash`() = runTest {
        opened { it.save(full) }
        file.writeBytes(byteArrayOf(-1, 2, 3))
        assertEquals(KnownUpdates(), opened { it.load() })
        opened { it.save(full) }
        assertEquals(full, opened { it.load() })
    }

    @Test
    fun `a phone that does not give the file out is nothing known, and no crash`() = runTest {
        file.mkdir()
        assertEquals(KnownUpdates(), opened { it.load() })
    }
}

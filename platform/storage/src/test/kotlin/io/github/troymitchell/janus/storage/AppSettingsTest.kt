// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.storage

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import io.github.troymitchell.janus.model.UpdateGroup
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AppSettingsTest {
    @get:Rule
    val folder = TemporaryFolder()

    /** What one start of the app does with the file. */
    private suspend fun <T> TestScope.store(use: suspend (DataStore<Preferences>) -> T): T {
        val scope = CoroutineScope(coroutineContext + Job())
        val store = PreferenceDataStoreFactory.create(scope = scope) { File(folder.root, "app.preferences_pb") }
        return use(store).also { scope.coroutineContext.job.cancelAndJoin() }
    }

    private suspend fun <T> TestScope.opened(use: suspend (PreferencesAppSettings) -> T): T =
        store { use(PreferencesAppSettings(it)) }

    @Test
    fun `the developer options are off until somebody turns them on, and stay so`() = runTest {
        assertFalse(opened { it.developer.first() })
        opened { it.setDeveloper(true) }
        assertTrue(opened { it.developer.first() })
        opened { it.setDeveloper(false) }
        assertFalse(opened { it.developer.first() })
    }

    /** Whose newer versions the app looks for by itself. */
    private suspend fun TestScope.looked() =
        opened { settings -> UpdateGroup.entries.filter { settings.looksForUpdates(it).first() } }

    @Test
    fun `the app looks for updates by itself only once somebody has turned that on`() = runTest {
        assertEquals(emptyList<UpdateGroup>(), looked())
        // As 0.0.2 leaves the file of somebody who was there before
        opened { it.setDeveloper(true) }
        assertEquals(emptyList<UpdateGroup>(), looked())
        for (group in UpdateGroup.entries) {
            opened { it.setLooksForUpdates(group, true) }
            assertEquals("and not for the other", listOf(group), looked())
            assertTrue(opened { it.developer.first() })
            opened { it.setLooksForUpdates(group, false) }
            assertEquals(emptyList<UpdateGroup>(), looked())
        }
    }

    /** The file of 0.0.3, which had one switch for all, with that one as somebody left it. */
    private suspend fun TestScope.leave(on: Boolean) = store { store ->
        store.edit {
            it.clear()
            it[booleanPreferencesKey("looks_for_updates")] = on
        }
    }

    @Test
    fun `whoever had the one switch of 0_0_3 on has both on, and can turn off each`() = runTest {
        leave(on = true)
        assertEquals(UpdateGroup.entries, looked())
        for (group in UpdateGroup.entries) {
            leave(on = true)
            opened { it.setLooksForUpdates(group, false) }
            assertEquals("the other stays on", UpdateGroup.entries - group, looked())
            opened { it.setLooksForUpdates(group, true) }
            assertEquals(UpdateGroup.entries, looked())
        }
        for (group in UpdateGroup.entries) opened { it.setLooksForUpdates(group, false) }
        assertEquals("nothing of before turns one on again", emptyList<UpdateGroup>(), looked())
        leave(on = false)
        assertEquals(emptyList<UpdateGroup>(), looked())
    }
}

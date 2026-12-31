// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.storage

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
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

    /** What one start of the app does with it. */
    private suspend fun <T> TestScope.opened(use: suspend (PreferencesAppSettings) -> T): T {
        val scope = CoroutineScope(coroutineContext + Job())
        val store = PreferenceDataStoreFactory.create(scope = scope) { File(folder.root, "app.preferences_pb") }
        return use(PreferencesAppSettings(store)).also { scope.coroutineContext.job.cancelAndJoin() }
    }

    @Test
    fun `the developer options are off until somebody turns them on, and stay so`() = runTest {
        assertFalse(opened { it.developer.first() })
        opened { it.setDeveloper(true) }
        assertTrue(opened { it.developer.first() })
        opened { it.setDeveloper(false) }
        assertFalse(opened { it.developer.first() })
    }

    @Test
    fun `the app looks for updates by itself only once somebody has turned that on`() = runTest {
        assertFalse(opened { it.looksForUpdates.first() })
        // As 0.0.2 leaves the file of somebody who was there before
        opened { it.setDeveloper(true) }
        assertFalse(opened { it.looksForUpdates.first() })
        opened { it.setLooksForUpdates(true) }
        assertTrue(opened { it.looksForUpdates.first() })
        assertTrue(opened { it.developer.first() })
        opened { it.setLooksForUpdates(false) }
        assertFalse(opened { it.looksForUpdates.first() })
    }
}

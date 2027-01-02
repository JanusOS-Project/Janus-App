// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.storage

import android.content.Context
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import io.github.troymitchell.janus.model.DayHeart
import io.github.troymitchell.janus.model.HeartBucket
import io.github.troymitchell.janus.model.HeartRange
import io.github.troymitchell.janus.model.HistoryCursor
import io.github.troymitchell.janus.model.RestingRate
import io.github.troymitchell.janus.model.WatchId
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A history is kept for years, so every version ever released has to open in the current one. The
 * exported schemas in schemas/ are those versions. With a new one: export it, write the migration, and
 * nothing here changes.
 */
@RunWith(RobolectricTestRunner::class)
class MigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        HistoryDatabase::class.java,
    )

    @Test
    fun `a database of every version opens and keeps its steps`() {
        for (version in 1..HistoryDatabase.VERSION) {
            val name = "from-$version.db"
            helper.createDatabase(name, version).use {
                it.execSQL(
                    "INSERT INTO steps (watch, start, `offset`, steps, day, hour) " +
                        "VALUES ('a', 1798081200, 0, 42, 20811, 3)",
                )
                it.execSQL("INSERT INTO cursor (watch, history, next) VALUES ('a', 7, 1798082100)")
            }
            helper.runMigrationsAndValidate(name, HistoryDatabase.VERSION, true).use { database ->
                database.query("SELECT steps FROM steps JOIN cursor USING (watch) WHERE next = 1798082100").use {
                    assertEquals(true, it.moveToFirst())
                    assertEquals(42, it.getInt(0))
                }
            }
        }
    }

    @Test
    fun `a history from before the heart rate takes one, beside the steps it has`() = runTest {
        helper.createDatabase("old.db", 1).use {
            it.execSQL(
                "INSERT INTO steps (watch, start, `offset`, steps, day, hour) VALUES ('a', 1798081200, 0, 42, 20811, 3)",
            )
            it.execSQL("INSERT INTO cursor (watch, history, next) VALUES ('a', 7, 1798082100)")
        }
        helper.runMigrationsAndValidate("old.db", 2, true).close()
        // As the app opens it, without the helper
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = Room.databaseBuilder(context, HistoryDatabase::class.java, "old.db").build()
        val store = RoomHistoryStore(database.history())
        val watch = WatchId("a")
        val day = LocalDate.of(2026, 12, 24)
        assertNull("the heart rate is read from its start", store.heartCursor(watch))
        assertEquals(DayHeart(day, null, null), store.heartDays(day, day).first().single())
        val start = Instant.ofEpochSecond(1_798_081_200)
        val cursor = HistoryCursor(7, start.plusSeconds(900))
        val quarter = HeartBucket(start, ZoneOffset.UTC, low = 58, high = 74, mean = 63, count = 4, resting = null)
        store.putHeart(watch, listOf(quarter), listOf(RestingRate(day, 57)), cursor)
        assertEquals(DayHeart(day, HeartRange(58, 74), 57), store.heartDays(day, day).first().single())
        assertEquals(42, store.days(day, day).first().single().steps)
        assertEquals(cursor, store.cursor(watch))
        database.close()
    }
}

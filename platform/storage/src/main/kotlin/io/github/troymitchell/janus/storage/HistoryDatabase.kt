// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.storage

import androidx.room.AutoMigration
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** A quarter of an hour of one watch. */
@Entity(tableName = "steps", primaryKeys = ["watch", "start"], indices = [Index("day")])
internal data class StepRow(
    val watch: String,
    /** Unix time in seconds. */
    val start: Long,
    /** The watch's local time less UTC then, in seconds. */
    val offset: Int,
    val steps: Int,
    /**
     * The watch's local day, counted from 1970, and the hour of it. They follow from [start] and
     * [offset] and are here because everything asked for is by them.
     */
    val day: Long,
    val hour: Int,
)

/** Up to where the copy of a watch's history is complete. */
@Entity(tableName = "cursor")
internal data class CursorRow(
    @PrimaryKey val watch: String,
    val history: Long,
    /** Unix time in seconds. */
    val next: Long,
)

/** As [StepRow], for what was measured of the heart rate. All rates are in beats per minute. */
@Entity(tableName = "heart", primaryKeys = ["watch", "start"], indices = [Index("day")])
internal data class HeartRow(
    val watch: String,
    val start: Long,
    val offset: Int,
    val low: Int,
    val high: Int,
    val mean: Int,
    val count: Int,
    val resting: Int?,
    val day: Long,
    val hour: Int,
)

/** The last word of a watch on its resting rate of a day. */
@Entity(tableName = "resting", primaryKeys = ["day", "watch"])
internal data class RestingRow(val watch: String, val day: Long, val bpm: Int)

/** As [CursorRow], for the heart rate. */
@Entity(tableName = "heart_cursor")
internal data class HeartCursorRow(
    @PrimaryKey val watch: String,
    val history: Long,
    val next: Long,
)

internal data class StepsOfDay(val day: Long, val steps: Int)

internal data class StepsOfHour(val hour: Int, val steps: Int)

/** [low] and [high] are both there or both not. */
internal data class HeartOfDay(val day: Long, val low: Int?, val high: Int?, val resting: Int?)

internal data class HeartOfHour(val hour: Int, val low: Int, val high: Int)

@Dao
internal interface HistoryDao {
    @Upsert
    suspend fun putSteps(rows: List<StepRow>)

    @Upsert
    suspend fun putCursor(cursor: CursorRow)

    @Query("DELETE FROM steps WHERE watch = :watch AND start >= :from")
    suspend fun dropSteps(watch: String, from: Long)

    /** All of it or nothing: a crash in between would lose a page for good. */
    @Transaction
    suspend fun put(rows: List<StepRow>, cursor: CursorRow) {
        val before = cursor(cursor.watch)
        if (before != null && before.history == cursor.history && cursor.next < before.next) {
            dropSteps(cursor.watch, cursor.next)
        }
        putSteps(rows)
        putCursor(cursor)
    }

    @Query("SELECT * FROM cursor WHERE watch = :watch")
    suspend fun cursor(watch: String): CursorRow?

    @Query("SELECT day, SUM(steps) AS steps FROM steps WHERE day BETWEEN :first AND :last GROUP BY day")
    fun days(first: Long, last: Long): Flow<List<StepsOfDay>>

    @Query("SELECT hour, SUM(steps) AS steps FROM steps WHERE day = :day GROUP BY hour")
    fun hours(day: Long): Flow<List<StepsOfHour>>

    @Query("SELECT MIN(day) FROM steps")
    fun firstDay(): Flow<Long?>

    @Upsert
    suspend fun putHeartRows(rows: List<HeartRow>)

    @Upsert
    suspend fun putResting(rows: List<RestingRow>)

    @Upsert
    suspend fun putHeartCursor(cursor: HeartCursorRow)

    @Query("DELETE FROM heart WHERE watch = :watch AND start >= :from")
    suspend fun dropHeart(watch: String, from: Long)

    @Query("DELETE FROM resting WHERE watch = :watch AND day > :day")
    suspend fun dropResting(watch: String, day: Long)

    /** As [put]. */
    @Transaction
    suspend fun putHeart(rows: List<HeartRow>, resting: List<RestingRow>, cursor: HeartCursorRow) {
        val before = heartCursor(cursor.watch)
        if (before != null && before.history == cursor.history && cursor.next < before.next) {
            dropHeart(cursor.watch, cursor.next)
            // A watch may be up to 14 hours ahead of UTC: its day there is this one or the next
            dropResting(cursor.watch, Math.floorDiv(cursor.next, SECONDS_OF_DAY) + 1)
        }
        putHeartRows(rows)
        putResting(resting)
        putHeartCursor(cursor)
    }

    @Query("SELECT * FROM heart_cursor WHERE watch = :watch")
    suspend fun heartCursor(watch: String): HeartCursorRow?

    /** A day may have only one of the two: who wears the watch for a short time has no resting rate. */
    @Query(
        """
        SELECT day, MIN(low) AS low, MAX(high) AS high, MIN(bpm) AS resting FROM (
            SELECT day, low, high, NULL AS bpm FROM heart WHERE day BETWEEN :first AND :last
            UNION ALL
            SELECT day, NULL, NULL, bpm FROM resting WHERE day BETWEEN :first AND :last
        ) GROUP BY day
        """,
    )
    fun heartDays(first: Long, last: Long): Flow<List<HeartOfDay>>

    @Query("SELECT hour, MIN(low) AS low, MAX(high) AS high FROM heart WHERE day = :day GROUP BY hour")
    fun heartHours(day: Long): Flow<List<HeartOfHour>>

    @Query("SELECT MIN(day) FROM (SELECT MIN(day) AS day FROM heart UNION ALL SELECT MIN(day) FROM resting)")
    fun firstHeartDay(): Flow<Long?>
}

private const val SECONDS_OF_DAY = 86_400L

@Database(
    entities = [StepRow::class, CursorRow::class, HeartRow::class, RestingRow::class, HeartCursorRow::class],
    version = HistoryDatabase.VERSION,
    autoMigrations = [
        // The heart rate: new tables, and none of the old ones is touched
        AutoMigration(from = 1, to = 2),
    ],
)
internal abstract class HistoryDatabase : RoomDatabase() {
    abstract fun history(): HistoryDao

    companion object {
        const val VERSION = 2
        const val NAME = "history.db"
    }
}

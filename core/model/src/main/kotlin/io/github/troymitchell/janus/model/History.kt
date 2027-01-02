// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.model

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.flow.Flow

/** Steps counted in a quarter of an hour, in the local time the watch had then. */
data class StepBucket(val start: Instant, val offset: ZoneOffset, val steps: Int)

data class DaySteps(val day: LocalDate, val steps: Int)

/** Steps by the hour of the watch's day. [hour] is 0 to 23. */
data class HourSteps(val hour: Int, val steps: Int)

/**
 * The heart rate of a quarter of an hour, in the local time the watch had then. All rates are in beats per minute.
 * There is one only where something was measured, so [count] is at least 1.
 */
data class HeartBucket(
    val start: Instant,
    val offset: ZoneOffset,
    val low: Int,
    val high: Int,
    val mean: Int,
    val count: Int,
    /** The mean of what was measured at rest. Null: nothing was. */
    val resting: Int?,
)

/**
 * The resting heart rate of a day of the watch, in beats per minute. The watch says it: the phone does not work it out
 * from the [HeartBucket]s. That of today moves until the day is over.
 */
data class RestingRate(val day: LocalDate, val bpm: Int)

/** From the lowest to the highest heart rate that was measured, in beats per minute. They may be the same. */
data class HeartRange(val low: Int, val high: Int)

/** Null is "not measured", never 0. */
data class DayHeart(val day: LocalDate, val range: HeartRange?, val resting: Int?)

/** The heart rate by the hour of the watch's day. [hour] is 0 to 23. */
data class HourHeart(val hour: Int, val range: HeartRange?)

/** What the interface reads. Everything is on the phone and there without a watch. */
interface ActivityHistory {
    /** Every day from [first] to [last], both included. A day without steps has 0. */
    fun days(first: LocalDate, last: LocalDate): Flow<List<DaySteps>>

    /** The 24 hours of a day. */
    fun hours(day: LocalDate): Flow<List<HourSteps>>

    /** The first day there is anything of, or null. */
    fun firstDay(): Flow<LocalDate?>

    /** Every day from [first] to [last], both included, also those on which nothing was measured. */
    fun heartDays(first: LocalDate, last: LocalDate): Flow<List<DayHeart>>

    /** The 24 hours of a day. */
    fun heartHours(day: LocalDate): Flow<List<HourHeart>>

    /** The first day there is a heart rate of, or null. */
    fun firstHeartDay(): Flow<LocalDate?>
}

/** Where a copy of a watch's history stands. */
data class HistoryCursor(val historyId: Long, val next: Instant)

/** What the sync writes. A platform keeps it (platform:storage). */
interface HistoryStore : ActivityHistory {
    suspend fun cursor(watch: WatchId): HistoryCursor?

    /**
     * Buckets replace those with the same start, and the cursor moves with them or not at all. A
     * cursor that goes back within the same history means that the watch's clock did, and that the
     * watch has dropped what would lie in the future. So does the store: this watch's buckets from
     * the cursor on go before [buckets] come.
     */
    suspend fun put(watch: WatchId, buckets: List<StepBucket>, cursor: HistoryCursor)

    /** As [cursor], for the heart rate. It is a copy of its own, with a position of its own. */
    suspend fun heartCursor(watch: WatchId): HistoryCursor?

    /**
     * As [put], for the heart rate. A rate in [resting] replaces that of the same day, and a day that is not in it
     * stays. A cursor that goes back within the same history takes along the days after it too.
     */
    suspend fun putHeart(
        watch: WatchId,
        buckets: List<HeartBucket>,
        resting: List<RestingRate>,
        cursor: HistoryCursor,
    )
}

/** What is remembered of the known watch between two starts of the app. */
data class KnownWatch(
    val identity: WatchIdentity,
    val keepConnected: Boolean,
    val syncedAt: Instant?,
    val battery: Battery?,
    val today: Today?,
    /** Null: not heard yet, or by a version of this app that did not keep it. */
    val abilities: Set<Ability>?,
)

interface KnownWatchStore {
    suspend fun load(): KnownWatch?

    suspend fun save(watch: KnownWatch?)
}

// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.fakes

import io.github.troymitchell.janus.model.ActivityHistory
import io.github.troymitchell.janus.model.AppSettings
import io.github.troymitchell.janus.model.DayHeart
import io.github.troymitchell.janus.model.DaySteps
import io.github.troymitchell.janus.model.HeartBucket
import io.github.troymitchell.janus.model.HeartRange
import io.github.troymitchell.janus.model.HistoryCursor
import io.github.troymitchell.janus.model.HistoryStore
import io.github.troymitchell.janus.model.HourHeart
import io.github.troymitchell.janus.model.HourSteps
import io.github.troymitchell.janus.model.KnownUpdates
import io.github.troymitchell.janus.model.KnownWatch
import io.github.troymitchell.janus.model.KnownWatchStore
import io.github.troymitchell.janus.model.RestingRate
import io.github.troymitchell.janus.model.StepBucket
import io.github.troymitchell.janus.model.UpdateGroup
import io.github.troymitchell.janus.model.UpdateStore
import io.github.troymitchell.janus.model.WatchId
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** The settings of the app, gone with the process. */
class InMemoryAppSettings(developer: Boolean = false, looksFor: Set<UpdateGroup> = emptySet()) : AppSettings {
    override val developer = MutableStateFlow(developer)

    /** Whose switch is on. */
    val looksFor = MutableStateFlow(looksFor)

    override suspend fun setDeveloper(on: Boolean) {
        developer.value = on
    }

    override fun looksForUpdates(group: UpdateGroup) = looksFor.map { group in it }.distinctUntilChanged()

    override suspend fun setLooksForUpdates(group: UpdateGroup, on: Boolean) =
        looksFor.update { if (on) it + group else it - group }
}

/** The rules for days and hours in a few lines, to compare a real store with. */
class InMemoryHistoryStore : HistoryStore {
    private data class Content(
        val buckets: Map<Pair<WatchId, Instant>, StepBucket> = emptyMap(),
        val cursors: Map<WatchId, HistoryCursor> = emptyMap(),
        val hearts: Map<Pair<WatchId, Instant>, HeartBucket> = emptyMap(),
        val resting: Map<Pair<WatchId, LocalDate>, Int> = emptyMap(),
        val heartCursors: Map<WatchId, HistoryCursor> = emptyMap(),
    )

    private val content = MutableStateFlow(Content())

    val buckets: List<StepBucket> get() = content.value.buckets.values.sortedBy(StepBucket::start)
    val hearts: List<HeartBucket> get() = content.value.hearts.values.sortedBy(HeartBucket::start)

    /** Of all watches, by day. */
    val resting: List<RestingRate>
        get() = content.value.resting.map { (key, bpm) -> RestingRate(key.second, bpm) }.sortedBy(RestingRate::day)

    /** How often steps were put. */
    var puts = 0
        private set

    /** How often a heart rate was. */
    var heartPuts = 0
        private set

    override suspend fun cursor(watch: WatchId) = content.value.cursors[watch]

    override suspend fun put(watch: WatchId, buckets: List<StepBucket>, cursor: HistoryCursor) {
        puts++
        content.update {
            val back = cursor.isBackFrom(it.cursors[watch])
            val kept = it.buckets.filterNot { (key, _) -> back && key.first == watch && key.second >= cursor.next }
            it.copy(
                buckets = kept + buckets.associateBy { bucket -> watch to bucket.start },
                cursors = it.cursors + (watch to cursor),
            )
        }
    }

    override suspend fun heartCursor(watch: WatchId) = content.value.heartCursors[watch]

    override suspend fun putHeart(
        watch: WatchId,
        buckets: List<HeartBucket>,
        resting: List<RestingRate>,
        cursor: HistoryCursor,
    ) {
        heartPuts++
        content.update {
            val back = cursor.isBackFrom(it.heartCursors[watch])
            // No watch is further ahead of UTC than a day
            val last = cursor.next.atOffset(ZoneOffset.UTC).toLocalDate().plusDays(1)
            val kept = it.hearts.filterNot { (key, _) -> back && key.first == watch && key.second >= cursor.next }
            val rates = it.resting.filterNot { (key, _) -> back && key.first == watch && key.second > last }
            it.copy(
                hearts = kept + buckets.associateBy { bucket -> watch to bucket.start },
                resting = rates + resting.associate { rate -> (watch to rate.day) to rate.bpm },
                heartCursors = it.heartCursors + (watch to cursor),
            )
        }
    }

    private fun HistoryCursor.isBackFrom(before: HistoryCursor?) =
        before != null && before.historyId == historyId && next < before.next

    override fun days(first: LocalDate, last: LocalDate) = content.map { daysOf(it.buckets.values, first, last) }

    override fun hours(day: LocalDate) = content.map { hoursOf(it.buckets.values, day) }

    override fun firstDay() = content.map { content -> content.buckets.values.minOfOrNull(StepBucket::day) }

    override fun heartDays(first: LocalDate, last: LocalDate) =
        content.map { heartDaysOf(it.hearts.values, it.rates, first, last) }

    override fun heartHours(day: LocalDate) = content.map { heartHoursOf(it.hearts.values, day) }

    override fun firstHeartDay() = content.map { firstHeartDayOf(it.hearts.values, it.rates) }

    private val Content.rates get() = resting.map { (key, bpm) -> RestingRate(key.second, bpm) }
}

class InMemoryKnownWatchStore(var known: KnownWatch? = null) : KnownWatchStore {
    /** How often something was saved. */
    var saves = 0
        private set

    override suspend fun load() = known

    override suspend fun save(watch: KnownWatch?) {
        known = watch
        saves++
    }
}

class InMemoryUpdateStore(var known: KnownUpdates = KnownUpdates()) : UpdateStore {
    /** Nothing can be written any more. */
    var full = false

    override suspend fun load() = known

    override suspend fun save(updates: KnownUpdates) {
        if (full) throw IOException("no room")
        known = updates
    }
}

/** An [ActivityHistory] of buckets that do not change. */
internal class FixedHistory(
    private val buckets: List<StepBucket>,
    private val hearts: List<HeartBucket>,
    private val resting: List<RestingRate>,
) : ActivityHistory {
    override fun days(first: LocalDate, last: LocalDate): Flow<List<DaySteps>> =
        MutableStateFlow(daysOf(buckets, first, last))

    override fun hours(day: LocalDate): Flow<List<HourSteps>> = MutableStateFlow(hoursOf(buckets, day))

    override fun firstDay(): Flow<LocalDate?> = MutableStateFlow(buckets.minOfOrNull(StepBucket::day))

    override fun heartDays(first: LocalDate, last: LocalDate): Flow<List<DayHeart>> =
        MutableStateFlow(heartDaysOf(hearts, resting, first, last))

    override fun heartHours(day: LocalDate): Flow<List<HourHeart>> = MutableStateFlow(heartHoursOf(hearts, day))

    override fun firstHeartDay(): Flow<LocalDate?> = MutableStateFlow(firstHeartDayOf(hearts, resting))
}

private val StepBucket.local get() = start.atOffset(offset).toLocalDateTime()
private val StepBucket.day get() = local.toLocalDate()
private val HeartBucket.local get() = start.atOffset(offset).toLocalDateTime()
private val HeartBucket.day get() = local.toLocalDate()

private fun span(first: LocalDate, last: LocalDate) =
    generateSequence(first) { it.plusDays(1) }.takeWhile { it <= last }

private fun daysOf(buckets: Collection<StepBucket>, first: LocalDate, last: LocalDate): List<DaySteps> {
    val steps = buckets.groupBy(StepBucket::day).mapValues { (_, of) -> of.sumOf(StepBucket::steps) }
    return span(first, last).map { DaySteps(it, steps[it] ?: 0) }.toList()
}

private fun hoursOf(buckets: Collection<StepBucket>, day: LocalDate): List<HourSteps> {
    val steps = buckets.filter { it.day == day }.groupBy { it.local.hour }
    return List(24) { hour -> HourSteps(hour, steps[hour].orEmpty().sumOf(StepBucket::steps)) }
}

/** Null without any, which is where nothing was measured. */
private fun rangeOf(buckets: Collection<HeartBucket>?) =
    buckets?.ifEmpty { null }?.let { HeartRange(it.minOf(HeartBucket::low), it.maxOf(HeartBucket::high)) }

/** Who wore two watches on a day was at rest with the one that says less. */
private fun heartDaysOf(
    buckets: Collection<HeartBucket>,
    resting: Collection<RestingRate>,
    first: LocalDate,
    last: LocalDate,
): List<DayHeart> {
    val days = buckets.groupBy(HeartBucket::day)
    return span(first, last)
        .map { day ->
            DayHeart(day, rangeOf(days[day]), resting.filter { it.day == day }.minOfOrNull(RestingRate::bpm))
        }
        .toList()
}

private fun heartHoursOf(buckets: Collection<HeartBucket>, day: LocalDate): List<HourHeart> {
    val hours = buckets.filter { it.day == day }.groupBy { it.local.hour }
    return List(24) { HourHeart(it, rangeOf(hours[it])) }
}

private fun firstHeartDayOf(buckets: Collection<HeartBucket>, resting: Collection<RestingRate>) =
    (buckets.map(HeartBucket::day) + resting.map(RestingRate::day)).minOrNull()

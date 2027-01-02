// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.screens

import io.github.troymitchell.janus.model.ActivityHistory
import io.github.troymitchell.janus.model.DayHeart
import io.github.troymitchell.janus.model.HeartRange
import io.github.troymitchell.janus.model.HeartRate
import io.github.troymitchell.janus.model.HourHeart
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn

/** @property days all of the span, also those on which nothing was measured and those after today */
internal data class HeartView(
    val span: Span,
    val days: List<DayHeart>,
    val hours: List<HourHeart>,
) : Span by span {
    private val day: DayHeart? get() = days.firstOrNull { it.day == chosen }
    val heart: HeartRange? get() = day?.range
    val resting: Int? get() = day?.resting

    /** The hour with the highest rate, null if nothing was measured. */
    val highest: HourHeart? get() = hours.filter { it.range != null }.maxByOrNull { it.range!!.high }

    /** One for the days and the hours, so that a bar means the same in both and nothing moves with the chosen day. */
    val scale: IntProgression? get() = scaleOf(days.mapNotNull { it.range })
    val restingScale: IntProgression? get() = scaleOf(days.mapNotNull { it.resting }.map { HeartRange(it, it) })
}

private fun HeartRange?.with(bpm: Int) =
    this?.let { HeartRange(minOf(it.low, bpm), maxOf(it.high, bpm)) } ?: HeartRange(bpm, bpm)

/** These hours of [day] with [latest], which the watch tells before it gives the quarter of an hour it belongs to. */
internal fun List<HourHeart>.with(latest: HeartRate?, day: LocalDate, zone: ZoneId): List<HourHeart> {
    val at = latest?.at?.atZone(zone)?.takeIf { it.toLocalDate() == day } ?: return this
    return map { if (it.hour == at.hour) HourHeart(it.hour, it.range.with(latest.bpm)) else it }
}

/** The same for a page, or the latest could be outside of what the page says of its day. */
internal fun HeartView.with(latest: HeartRate?, zone: ZoneId): HeartView {
    val day = latest?.at?.atZone(zone)?.toLocalDate() ?: return this
    return copy(
        days = days.map { if (it.day == day) it.copy(range = it.range.with(latest.bpm)) else it },
        hours = hours.with(latest, chosen, zone),
    )
}

/**
 * Round numbers from below the lowest to above the highest of [ranges], two to four of them. Null without any.
 * The first and the last are where the chart begins and ends, which is why no bar reaches them.
 */
internal fun scaleOf(ranges: List<HeartRange>): IntProgression? {
    if (ranges.isEmpty()) return null
    val lowest = ranges.minOf { it.low } - 1
    val highest = ranges.maxOf { it.high } + 1
    fun from(step: Int) = Math.floorDiv(lowest, step) * step
    fun to(step: Int) = -Math.floorDiv(-highest, step) * step
    val steps = sequenceOf(10, 20, 30, 40) + generateSequence(50) { it * 2 }
    val step = steps.first { (to(it) - from(it)) / it <= 3 }
    return from(step)..to(step) step step
}

/** Which days one looks at, and the heart rate of them. A choice of its own beside that of the steps. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class HeartModel(
    private val history: ActivityHistory,
    today: Flow<LocalDate>,
    firstDay: () -> DayOfWeek,
    scope: CoroutineScope,
) {
    private val span = SpanModel(today, firstDay)

    /** Null until the first read. [None] if the phone has no heart rate at all, of whichever watch. */
    val view: StateFlow<Shown?> = span.from(history.firstHeartDay())
        .flatMapLatest { span -> if (span == null) flowOf(None) else read(span) }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    sealed interface Shown

    data object None : Shown

    data class Days(val view: HeartView) : Shown

    private fun read(span: ChosenSpan): Flow<Shown> =
        combine(history.heartDays(span.first, span.last), history.heartHours(span.chosen)) { days, hours ->
            Days(HeartView(span, days, hours))
        }

    fun show(range: Range) = span.show(range)

    fun choose(day: LocalDate) = span.choose(day)

    /** Who opens the page comes from today's card. */
    fun chooseToday() = span.chooseToday()

    /** One week or month earlier (-1) or later (1). */
    fun turn(by: Long) {
        (view.value as? Days)?.let { span.turn(it.view, by) }
    }
}

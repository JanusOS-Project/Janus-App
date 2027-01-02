// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.screens

import io.github.troymitchell.janus.model.ActivityHistory
import io.github.troymitchell.janus.model.DaySteps
import io.github.troymitchell.janus.model.HourSteps
import java.time.DayOfWeek
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn

/**
 * @property days all of the span. Those after today are there with 0: the chart keeps its place for them.
 * @property average of the days that are over, from the first the phone knows. Null without one.
 * @property best null if all days are 0
 */
internal data class ActivityView(
    val span: Span,
    val days: List<DaySteps>,
    val hours: List<HourSteps>,
    val average: Int?,
    val best: DaySteps?,
) : Span by span {
    val steps: Int get() = days.firstOrNull { it.day == chosen }?.steps ?: 0

    /** The hour with the most steps, null if there were none. */
    val busiest: HourSteps? get() = hours.maxByOrNull { it.steps }?.takeIf { it.steps > 0 }
}

/** Which days one looks at, and the steps of them. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class ActivityModel(
    private val history: ActivityHistory,
    today: Flow<LocalDate>,
    firstDay: () -> DayOfWeek,
    scope: CoroutineScope,
) {
    private val span = SpanModel(today, firstDay)

    /** Null until the first read. [None] if the phone has no steps at all. */
    val view: StateFlow<Shown?> = span.from(history.firstDay())
        .flatMapLatest { span -> if (span == null) flowOf(None) else read(span) }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    sealed interface Shown

    data object None : Shown

    data class Days(val view: ActivityView) : Shown

    private fun read(span: ChosenSpan): Flow<Shown> =
        combine(history.days(span.first, span.last), history.hours(span.chosen)) { days, hours ->
            val over = days.filter { it.day >= span.oldest && it.day < span.today }
            Days(
                ActivityView(
                    span,
                    days,
                    hours,
                    average = if (over.isEmpty()) null else (over.sumOf { it.steps.toLong() } / over.size).toInt(),
                    best = days.maxByOrNull { it.steps }?.takeIf { it.steps > 0 },
                ),
            )
        }

    fun show(range: Range) = span.show(range)

    fun choose(day: LocalDate) = span.choose(day)

    /** One week or month earlier (-1) or later (1). */
    fun turn(by: Long) {
        (view.value as? Days)?.let { span.turn(it.view, by) }
    }
}

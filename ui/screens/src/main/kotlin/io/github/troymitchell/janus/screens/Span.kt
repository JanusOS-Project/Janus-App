// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.troymitchell.janus.glass.control.RoundButton
import io.github.troymitchell.janus.glass.control.Segments
import io.github.troymitchell.janus.glass.control.Symbols
import io.github.troymitchell.janus.glass.control.Text
import io.github.troymitchell.janus.glass.theme.Janus
import io.github.troymitchell.janus.glass.theme.Space
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update

internal enum class Range { WEEK, MONTH }

/** The days of a page from [first] to [last], a week or a month, and the one of them that is looked at. */
internal interface Span {
    val range: Range
    val first: LocalDate
    val last: LocalDate
    val today: LocalDate
    val chosen: LocalDate

    /** There is something before, or after, and a button that leads there. */
    val earlier: Boolean
    val later: Boolean
}

/** @property oldest the first day there is anything of */
internal data class ChosenSpan(
    override val range: Range,
    override val first: LocalDate,
    override val last: LocalDate,
    override val today: LocalDate,
    override val chosen: LocalDate,
    val oldest: LocalDate,
) : Span {
    override val earlier get() = first > oldest
    override val later get() = last < today
}

/** What the user has chosen on a page of days. [today] changes at midnight. */
internal class SpanModel(private val today: Flow<LocalDate>, private val firstDay: () -> DayOfWeek) {
    /** [day] null: today, whichever day that is. */
    private data class Choice(val range: Range = Range.WEEK, val day: LocalDate? = null)

    private val choice = MutableStateFlow(Choice())

    /** Null while there is no [oldest] day. */
    fun from(oldest: Flow<LocalDate?>): Flow<ChosenSpan?> =
        combine(choice, today.distinctUntilChanged(), oldest) { choice, now, first ->
            val chosen = minOf(choice.day ?: now, now)
            val (from, to) = bounds(choice.range, chosen)
            first?.let { ChosenSpan(choice.range, from, to, now, chosen, it) }
        }

    private fun bounds(range: Range, day: LocalDate): Pair<LocalDate, LocalDate> = when (range) {
        Range.WEEK -> day.with(TemporalAdjusters.previousOrSame(firstDay())).let { it to it.plusDays(6) }
        Range.MONTH -> day.withDayOfMonth(1) to day.with(TemporalAdjusters.lastDayOfMonth())
    }

    fun show(range: Range) = choice.update { it.copy(range = range) }

    fun choose(day: LocalDate) = choice.update { it.copy(day = day) }

    fun chooseToday() = choice.update { it.copy(day = null) }

    /** The same day one week or month earlier (-1) or later (1) than in [now], and never one that has not come. */
    fun turn(now: Span, by: Long) {
        val day = if (now.range == Range.WEEK) now.chosen.plusWeeks(by) else now.chosen.plusMonths(by)
        choice.update { it.copy(day = if (day >= now.today) null else day) }
    }
}

@Composable
internal fun dayName(day: LocalDate, today: LocalDate, formats: Formats): String = when (day) {
    today -> stringResource(R.string.activity_today)
    today.minusDays(1) -> stringResource(R.string.activity_yesterday)
    else -> formats.day(day)
}

/** What stands below [day] in a chart of these days, empty for most of a month. */
internal fun Span.mark(day: LocalDate, formats: Formats): String = when {
    range == Range.WEEK -> formats.weekdayMark(day)

    // Every seventh day, so that the same weekday stands below each other mark
    day.dayOfMonth % 7 == 1 -> formats.dayOfMonth(day)

    else -> ""
}

/** Which week or month: in the middle of the screen, where the thumb is, not above the chart. */
@Composable
internal fun Turner(span: Span, formats: Formats, onRange: (Range) -> Unit, onTurn: (Long) -> Unit) = Column(
    Modifier.fillMaxWidth().padding(vertical = Space.hair),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(Space.small),
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Space.card),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RoundButton(Symbols.Back, stringResource(R.string.range_earlier), { onTurn(-1) }, enabled = span.earlier)
        Segments(
            listOf(
                stringResource(R.string.range_week),
                stringResource(R.string.range_month),
            ),
            span.range.ordinal,
            { onRange(Range.entries[it]) },
            Modifier.weight(1f),
        )
        RoundButton(Symbols.Chevron, stringResource(R.string.range_later), { onTurn(1) }, enabled = span.later)
    }
    Text(
        if (span.range == Range.WEEK) formats.days(span.first, span.last) else formats.month(span.first),
        style = Janus.type.label,
        color = Janus.colors.quiet,
    )
}

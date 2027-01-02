// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.troymitchell.janus.glass.control.Card
import io.github.troymitchell.janus.glass.control.EmptyState
import io.github.troymitchell.janus.glass.control.Symbol
import io.github.troymitchell.janus.glass.control.Symbols
import io.github.troymitchell.janus.glass.control.Text
import io.github.troymitchell.janus.glass.figure.Bar
import io.github.troymitchell.janus.glass.figure.BarChart
import io.github.troymitchell.janus.glass.figure.Level
import io.github.troymitchell.janus.glass.figure.RollingNumber
import io.github.troymitchell.janus.glass.figure.Scale
import io.github.troymitchell.janus.glass.theme.Janus
import io.github.troymitchell.janus.glass.theme.Space
import io.github.troymitchell.janus.model.HeartRange
import io.github.troymitchell.janus.model.HeartRate
import io.github.troymitchell.janus.model.HourHeart
import java.time.LocalDate
import java.time.ZonedDateTime

/** A day of which nothing is known. */
private const val NONE = "–"

/**
 * What Today says of the heart rate.
 *
 * @property latest the last one the watch has measured, which may be of an earlier day
 * @property day that of [hours]
 */
internal data class HeartToday(val latest: HeartRate?, val day: LocalDate, val hours: List<HourHeart>)

/** From the lowest of them to the highest. */
private fun rangeOf(hours: List<HourHeart>): HeartRange? = hours.mapNotNull { it.range }.ifEmpty { null }
    ?.let { ranges -> HeartRange(ranges.minOf { it.low }, ranges.maxOf { it.high }) }

@Composable
private fun bpm(range: HeartRange, formats: Formats): String =
    stringResource(R.string.heart_bpm, formats.range(range.low, range.high))

/** As a sentence has it: nobody reads "bpm" aloud. */
@Composable
private fun beats(range: HeartRange, formats: Formats): String = if (range.low == range.high) {
    stringResource(R.string.heart_beats, formats.number(range.low))
} else {
    stringResource(R.string.heart_beats_range, formats.number(range.low), formats.number(range.high))
}

@Composable
private fun beats(bpm: Int, formats: Formats): String = beats(HeartRange(bpm, bpm), formats)

/** From the lowest to the highest. What has not come yet has no bar, and where nothing was measured is a dot. */
private fun bar(range: HeartRange?, come: Boolean, label: String, spoken: String) =
    Bar(range?.high ?: 0.takeIf { come }, label, spoken, from = range?.low ?: 0)

/** Should the watch be ahead, what it measured is shown. */
private fun HourHeart.bar(come: Boolean, formats: Formats, spoken: String) =
    bar(range, come, if (hour % 6 == 0) formats.hour(hour) else "", spoken)

@Composable
private fun HeartChart(
    bars: List<Bar>,
    chosen: Int?,
    onChoose: ((Int) -> Unit)?,
    name: String,
    scale: IntProgression?,
    formats: Formats,
    height: Dp,
    numbers: Boolean = true,
) = BarChart(
    bars,
    chosen,
    onChoose,
    name,
    height = height,
    scale = scale?.let { lines ->
        Scale(lines.first, lines.last, if (numbers) lines.map { Level(it, formats.number(it)) } else emptyList())
    },
    color = Janus.colors.heart,
    quiet = Janus.colors.heartQuiet,
)

/** The latest one and the day, small: the way to all of it is a tap. */
@Composable
internal fun HeartCard(heart: HeartToday, now: ZonedDateTime, formats: Formats, onOpen: () -> Unit) {
    val title = stringResource(R.string.heart)
    val today = now.toLocalDate()
    val hours = heart.hours.with(heart.latest, heart.day, now.zone)
    val range = rangeOf(hours)
    Card(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, onOpen) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Space.small),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Symbol(Symbols.Heart, null, size = 18.dp, color = Janus.colors.heart)
            Text(title, Modifier.weight(1f), Janus.type.headline)
            Symbol(Symbols.Chevron, null, size = 16.dp, color = Janus.colors.quiet)
        }
        heart.latest?.let {
            val ago = formats.ago(it.at, now)
            val spoken = stringResource(R.string.activity_spoken, beats(it.bpm, formats), ago)
            Row(
                Modifier.padding(top = Space.small).clearAndSetSemantics { contentDescription = spoken },
                horizontalArrangement = Arrangement.spacedBy(Space.small),
            ) {
                val small = SpanStyle(fontSize = Janus.type.figure.fontSize * .56f, color = Janus.colors.quiet)
                Text(
                    formats.rate(it.bpm, stringResource(R.string.heart_unit), small),
                    Modifier.alignByBaseline(),
                    Janus.type.figure,
                )
                Text(ago, Modifier.alignByBaseline(), Janus.type.label, Janus.colors.quiet)
            }
        }
        if (range != null) {
            val day = dayName(heart.day, today, formats)
            val spoken = stringResource(R.string.activity_spoken, day, beats(range, formats))
            Text(
                stringResource(R.string.activity_spoken, day, bpm(range, formats)),
                Modifier.padding(top = Space.hair).clearAndSetSemantics { contentDescription = spoken },
                Janus.type.label,
                Janus.colors.quiet,
            )
        }
        val scale = scaleOf(listOfNotNull(range))
        if (scale != null) {
            Box(Modifier.padding(top = Space.card).clearAndSetSemantics {}) {
                val bars = hours.map { it.bar(heart.day < today || it.hour <= now.hour, formats, "") }
                HeartChart(bars, null, null, title, scale, formats, height = 64.dp, numbers = false)
            }
        }
    }
}

/** [latest] is the last one the watch has measured. */
@Composable
internal fun HeartScreen(
    shown: HeartModel.Shown?,
    latest: HeartRate?,
    now: ZonedDateTime,
    formats: Formats,
    onRange: (Range) -> Unit,
    onDay: (LocalDate) -> Unit,
    onTurn: (Long) -> Unit,
) = Page(stringResource(R.string.heart)) {
    when (shown) {
        null -> return@Page

        HeartModel.None -> EmptyState(
            Symbols.Heart,
            stringResource(R.string.heart_none_title),
            stringResource(R.string.heart_none_text),
            Modifier.align(Alignment.CenterHorizontally).padding(vertical = Space.target),
        )

        is HeartModel.Days -> {
            val view = shown.view.with(latest, now.zone)
            Days(view, formats, onDay)
            Turner(view, formats, onRange, onTurn)
            HoursOfDay(view, latest, now, formats)
            Resting(view, formats, onDay)
        }
    }
    // The one place that says it. Nowhere does the app call a rate good or bad
    Text(
        stringResource(R.string.heart_not_medical),
        Modifier.padding(horizontal = Space.margin, vertical = Space.small),
        Janus.type.label,
        Janus.colors.quiet,
    )
}

/** The chosen day from its lowest to its highest, and the days around it. */
@Composable
private fun Days(view: HeartView, formats: Formats, onDay: (LocalDate) -> Unit) = Card(Modifier.fillMaxWidth()) {
    val name = dayName(view.chosen, view.today, formats)
    val range = view.heart
    val none = stringResource(R.string.heart_none)
    val said = stringResource(R.string.activity_spoken, name, range?.let { beats(it, formats) } ?: none)
    Column(
        Modifier.padding(bottom = Space.medium).clearAndSetSemantics {
            contentDescription = said
            liveRegion = LiveRegionMode.Polite
        },
    ) {
        Text(name, style = Janus.type.label, color = Janus.colors.quiet)
        Row(horizontalArrangement = Arrangement.spacedBy(Space.small)) {
            RollingNumber(
                range?.let { formats.range(it.low, it.high) } ?: NONE,
                Janus.type.hero.copy(
                    fontSize = Janus.type.hero.fontSize * .68f,
                    lineHeight = Janus.type.hero.lineHeight * .7f,
                ),
                // The unit keeps its room, and a long range gets smaller
                Modifier.alignByBaseline().weight(1f, fill = false),
                value = range?.high,
            )
            Text(
                if (range == null) none else stringResource(R.string.heart_unit),
                Modifier.alignByBaseline(),
                Janus.type.body,
                Janus.colors.quiet,
            )
        }
    }
    val bars = view.days.map {
        bar(
            it.range,
            come = it.day <= view.today,
            view.mark(it.day, formats),
            stringResource(
                R.string.activity_spoken,
                dayName(it.day, view.today, formats),
                it.range?.let { range -> beats(range, formats) } ?: none,
            ),
        )
    }
    val title = if (view.range == Range.WEEK) R.string.heart_chart_week else R.string.heart_chart_month
    DayChart(bars, view, onDay, stringResource(title), view.scale, formats, height = 168.dp)
}

/** A chart with a bar for each day of [view], which chooses one. */
@Composable
private fun DayChart(
    bars: List<Bar>,
    view: HeartView,
    onDay: (LocalDate) -> Unit,
    name: String,
    scale: IntProgression?,
    formats: Formats,
    height: Dp,
) = HeartChart(
    bars,
    view.days.indexOfFirst { it.day == view.chosen }.takeIf { it >= 0 },
    { index -> onDay(view.days[index].day) },
    name,
    scale,
    formats,
    height,
)

@Composable
private fun HoursOfDay(view: HeartView, latest: HeartRate?, now: ZonedDateTime, formats: Formats) =
    Card(Modifier.fillMaxWidth()) {
        var chosen by remember(view.chosen) { mutableStateOf<Int?>(null) }
        val none = stringResource(R.string.heart_none)
        val highest = view.highest
        val hour = chosen?.let { view.hours.getOrNull(it) }

        @Composable
        fun span(hour: Int) =
            stringResource(R.string.activity_hour, formats.hourSpoken(hour), formats.hourSpoken(hour + 1))

        @Composable
        fun of(hour: HourHeart, rate: String?) =
            stringResource(R.string.activity_spoken, span(hour.hour), rate ?: none)

        // What one sees, and what one hears in its place
        val (text, spoken) = when {
            hour != null -> of(hour, hour.range?.let { bpm(it, formats) }) to
                of(hour, hour.range?.let { beats(it, formats) })

            latest != null && view.chosen == view.today -> {
                val ago = formats.ago(latest.at, now)
                val rate = HeartRange(latest.bpm, latest.bpm)
                stringResource(R.string.heart_latest, bpm(rate, formats), ago) to
                    stringResource(R.string.heart_latest, beats(rate, formats), ago)
            }

            highest != null -> stringResource(
                R.string.heart_hours_highest,
                formats.hourSpoken(highest.hour),
                formats.hourSpoken(highest.hour + 1),
            ).let { it to it }

            else -> stringResource(R.string.heart_hours_none).let { it to it }
        }
        Text(stringResource(R.string.activity_hours), Modifier.semantics { heading() }, Janus.type.headline)
        Text(
            text,
            Modifier.padding(bottom = Space.card).clearAndSetSemantics {
                contentDescription = spoken
                liveRegion = LiveRegionMode.Polite
            },
            Janus.type.label,
            Janus.colors.quiet,
        )
        val bars = view.hours.map {
            val come = view.chosen < view.today || it.hour <= now.hour
            it.bar(come, formats, of(it, it.range?.let { range -> beats(range, formats) }))
        }
        val title = stringResource(R.string.heart_chart_hours)
        HeartChart(bars, chosen, { chosen = it }, title, view.scale, formats, height = Space.target * 2)
    }

/** The resting rate of the chosen day, and those of the days around it. The watch says them, and not of every day. */
@Composable
private fun Resting(view: HeartView, formats: Formats, onDay: (LocalDate) -> Unit) {
    // A watch may measure the one and never know the other
    if (view.days.all { it.resting == null }) return
    Card(Modifier.fillMaxWidth()) {
        val name = dayName(view.chosen, view.today, formats)
        val none = stringResource(R.string.heart_resting_none)
        val rate = view.resting
        val spoken = stringResource(R.string.activity_spoken, name, rate?.let { beats(it, formats) } ?: none)
        Text(stringResource(R.string.heart_resting), Modifier.semantics { heading() }, Janus.type.headline)
        Text(
            stringResource(
                R.string.activity_spoken,
                name,
                rate?.let { bpm(HeartRange(it, it), formats) } ?: none,
            ),
            Modifier.padding(bottom = Space.card).clearAndSetSemantics {
                contentDescription = spoken
                liveRegion = LiveRegionMode.Polite
            },
            Janus.type.label,
            Janus.colors.quiet,
        )
        val bars = view.days.map { day ->
            bar(
                day.resting?.let { HeartRange(it, it) },
                come = day.day <= view.today,
                view.mark(day.day, formats),
                stringResource(
                    R.string.activity_spoken,
                    dayName(day.day, view.today, formats),
                    day.resting?.let { beats(it, formats) } ?: none,
                ),
            )
        }
        val title = if (view.range == Range.WEEK) R.string.heart_resting_week else R.string.heart_resting_month
        DayChart(bars, view, onDay, stringResource(title), view.restingScale, formats, height = Space.target * 2)
    }
}

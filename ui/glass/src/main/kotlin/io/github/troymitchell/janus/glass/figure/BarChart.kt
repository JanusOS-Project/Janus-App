// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.glass.figure

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import io.github.troymitchell.janus.glass.theme.Janus
import io.github.troymitchell.janus.glass.theme.Space
import io.github.troymitchell.janus.glass.theme.Springs
import kotlin.math.min

/**
 * [value] null: that time has not come yet, its place stays empty. 0: there is nothing of that time, a dot.
 * [label] stands below the bar, empty for most of many. [spoken] says all of it: when, and how much.
 *
 * @property from more than 0: the bar hangs between this, the lowest, and [value], the highest
 */
@Immutable
data class Bar(val value: Int?, val label: String, val spoken: String, val from: Int = 0)

/** A line across the chart to compare with, with its name and number. */
@Immutable
data class Level(val value: Int, val label: String)

/**
 * What the chart goes from and to, where that is not from 0 to the highest bar. Each of [levels] is a fine line
 * with its [Level.label] beside the chart, where no bar runs into it. Without levels it is only the picture.
 */
@Immutable
data class Scale(val lowest: Int, val highest: Int, val levels: List<Level> = emptyList())

/**
 * One series over time. The chosen bar has the full color, the others a quiet step of it; its number
 * belongs above the chart, in the text of the caller, and no other bar needs one. Touch or slide
 * over the bars, or use the arrow keys. Without [onChoose] it is a picture.
 *
 * @param scale for bars that hang between two values, which say nothing by their height alone
 * @param color of the chosen bar, [quiet] of the others
 */
@Composable
fun BarChart(
    bars: List<Bar>,
    chosen: Int?,
    onChoose: ((Int) -> Unit)?,
    name: String,
    modifier: Modifier = Modifier,
    height: Dp = 168.dp,
    level: Level? = null,
    scale: Scale? = null,
    color: Color = Janus.colors.motion,
    quiet: Color = Janus.colors.motionQuiet,
) {
    val large = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val below = 18.dp * large + Space.small
    val above = when {
        level != null -> 18.dp * large + Space.card

        // Half of the number beside the highest line
        scale?.levels.orEmpty().isNotEmpty() -> 9.dp * large

        else -> Space.hair
    }
    Beside(scale, above, below, modifier.fillMaxWidth().height(height + below + above)) {
        Plot(bars, chosen, onChoose, name, above, below, level, scale, color, quiet)
    }
}

/** The bars, with [above] them the name of the [level] and [below] them their own. */
@Composable
private fun Plot(
    bars: List<Bar>,
    chosen: Int?,
    onChoose: ((Int) -> Unit)?,
    name: String,
    above: Dp,
    below: Dp,
    level: Level?,
    scale: Scale?,
    color: Color,
    quiet: Color,
) {
    val colors = Janus.colors
    val haptics = Janus.haptics
    val measurer = rememberTextMeasurer(64)
    val mirrored = LocalLayoutDirection.current == LayoutDirection.Rtl
    val choose by rememberUpdatedState(onChoose)
    val current by rememberUpdatedState(chosen)
    val count = bars.size

    // Bars grow from the ground, those that hang from their middle, or change from what stood there if
    // there were as many
    val arrive = remember { Animatable(0f) }
    var from by remember { mutableStateOf(emptyList<Part>()) }
    var to by remember { mutableStateOf(emptyList<Part>()) }
    val lowest = scale?.lowest ?: 0
    val top = (scale?.highest ?: maxOf(bars.maxOfOrNull { it.value ?: 0 } ?: 0, level?.value ?: 0, 1)).toFloat()
    val parts = bars.map { bar ->
        fun share(value: Int) = (value - lowest) / (top - lowest)
        bar.value?.takeIf { it > 0 }?.let { Part(share(maxOf(bar.from, lowest)), share(it)) } ?: None
    }

    /** What [of] is by now. One that was not there comes as it does at first. */
    fun now(index: Int, of: Part): Part {
        val before = from.getOrNull(index)?.takeIf { it != None } ?: of.shut()
        return Part(lerp(before.start, of.start, arrive.value), lerp(before.end, of.end, arrive.value))
    }
    LaunchedEffect(parts) {
        if (parts == to) return@LaunchedEffect
        from = if (to.size != parts.size) {
            emptyList()
        } else {
            to.mapIndexed { index, of -> if (of == None) of else now(index, of) }
        }
        to = parts
        arrive.snapTo(0f)
        arrive.animateTo(1f, Springs.arrive())
    }

    fun pick(index: Int) {
        if (index == current || bars.getOrNull(index)?.value == null) return
        haptics.tick()
        choose?.invoke(index)
    }

    val interactions = remember { MutableInteractionSource() }
    Box(
        Modifier.fillMaxSize()
            .semantics {
                contentDescription = name
                isTraversalGroup = true
            }
            .then(
                if (onChoose == null) Modifier else Modifier.picks(count, mirrored, interactions, { current }, ::pick),
            )
            .drawBehind {
                val plotTop = above.toPx()
                val ground = size.height - below.toPx()
                val room = ground - plotTop
                val least = (if (scale == null) 3.dp else 4.dp).toPx()
                val slot = size.width / count.coerceAtLeast(1)
                val wide = min(24.dp.toPx(), slot * .62f)
                fun middle(index: Int) = (index + .5f) * slot
                fun x(start: Float) = if (mirrored) size.width - start else start

                drawLine(colors.hairline, Offset(0f, ground), Offset(size.width, ground), 1.dp.toPx())
                bars.forEachIndexed { index, bar ->
                    val part = to.getOrNull(index)?.takeIf { it != None }?.let { now(index, it) } ?: parts[index].shut()
                    val here = index == chosen
                    val center = x(middle(index))
                    if ((bar.value ?: 0) > 0) {
                        val start = part.start.coerceAtLeast(0f) * room
                        val end = part.end.coerceAtLeast(0f) * room
                        val tall = (end - start).coerceAtLeast(least)
                        // One that hangs is round at both ends, and a single value lies in the middle of its bar
                        val hangs = bar.from > 0
                        val upper = ground - if (hangs) (start + end + tall) / 2 else tall
                        val round = CornerRadius(min(5.dp.toPx(), wide / 2).coerceAtMost(if (hangs) tall / 2 else tall))
                        val foot = if (hangs) round else CornerRadius.Zero
                        val shape = Path().apply {
                            val place = Rect(Offset(center - wide / 2, upper), Size(wide, tall))
                            addRoundRect(RoundRect(place, round, round, foot, foot))
                        }
                        drawPath(shape, if (here || chosen == null) color else quiet)
                    } else if (bar.value != null) {
                        // Nothing that day: a dot on the ground, so that the finger finds the day
                        drawCircle(
                            if (here) colors.quiet else colors.hairline,
                            1.5.dp.toPx(),
                            Offset(
                                center,
                                ground - 5.dp.toPx(),
                            ),
                        )
                    }
                }
                // The names below. Large text may not have room for all: then every second one stays, and so on
                val names = bars.indices.filter { bars[it].label.isNotEmpty() }.map { index ->
                    val here = index == chosen
                    val style = Janus.type.tabular.copy(
                        color = if (here) colors.ink else colors.quiet,
                        fontWeight = if (here) FontWeight.W600 else FontWeight.W400,
                    )
                    val text = measurer.measure(bars[index].label, style, maxLines = 1, softWrap = false)
                    text to
                        (
                            middle(
                                index,
                            ) - text.size.width / 2f
                            ).coerceIn(0f, (size.width - text.size.width).coerceAtLeast(0f))
                }
                val every = generateSequence(1) { it + 1 }.first { step ->
                    (step..names.lastIndex step step).all {
                        names[it].second >=
                            names[it - step].let { (text, start) -> start + text.size.width } + Space.hair.toPx()
                    }
                }
                for (index in names.indices step every) {
                    val (text, start) = names[index]
                    drawText(
                        text,
                        topLeft = Offset(
                            if (mirrored) size.width - start - text.size.width else start,
                            ground + Space.small.toPx(),
                        ),
                    )
                }
                if (level != null) {
                    val y = ground - level.value / top * room
                    val dashes = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))
                    drawLine(
                        colors.quiet,
                        Offset(0f, y),
                        Offset(size.width, y),
                        1.25.dp.toPx(),
                        alpha = .75f,
                        pathEffect = dashes,
                    )
                    // Its name stands above the chart like a key: next to the line, a high bar would run into it
                    val text = measurer.measure(
                        level.label,
                        Janus.type.label.copy(color = colors.quiet),
                        maxLines = 1,
                        softWrap = false,
                    )
                    val key = 19.dp.toPx()
                    val left = if (mirrored) 0f else size.width - text.size.width
                    drawText(text, topLeft = Offset(left, 0f))
                    val start = if (mirrored) left + text.size.width + 6.dp.toPx() else left - 6.dp.toPx() - key
                    drawLine(
                        colors.quiet,
                        Offset(start, text.size.height / 2f),
                        Offset(
                            start + key,
                            text.size.height / 2f,
                        ),
                        1.25.dp.toPx(),
                        alpha = .75f,
                        pathEffect = dashes,
                    )
                }
            },
    ) {
        // Nothing to see here: each bar as TalkBack finds it, as wide as its slot and as high as the chart
        Layout(
            {
                if (onChoose != null) {
                    bars.forEachIndexed { index, bar ->
                        Box(
                            Modifier.semantics {
                                contentDescription = bar.spoken
                                selected = index == chosen
                                role = Role.Button
                                onClick {
                                    pick(index)
                                    true
                                }
                            },
                        )
                    }
                }
            },
            Modifier.matchParentSize(),
        ) { measurables, constraints ->
            val slot = constraints.maxWidth / measurables.size.coerceAtLeast(1)
            val placed = measurables.map { it.measure(Constraints.fixed(slot, constraints.maxHeight)) }
            layout(constraints.maxWidth, constraints.maxHeight) {
                placed.forEachIndexed { index, bar -> bar.placeRelative(index * slot, 0) }
            }
        }
    }
}

/** From where to where a bar goes, in shares of the chart's height. */
private data class Part(val start: Float, val end: Float) {
    /** As it is before it has grown: on the ground, or a line in the middle of where it hangs. */
    fun shut() = if (start <= 0f) Part(0f, 0f) else ((start + end) / 2).let { Part(it, it) }
}

/** No bar: that time has not come, or there is nothing of it. */
private val None = Part(-1f, -1f)

/** The lines of a [scale] with their numbers at the end, and the chart in what that leaves. */
@Composable
private fun Beside(scale: Scale?, above: Dp, below: Dp, modifier: Modifier, chart: @Composable () -> Unit) {
    val levels = scale?.levels.orEmpty()
    if (scale == null || levels.isEmpty()) return Box(modifier) { chart() }
    val measurer = rememberTextMeasurer()
    val style = Janus.type.tabular.copy(color = Janus.colors.quiet)
    val line = Janus.colors.hairline
    val mirrored = LocalLayoutDirection.current == LayoutDirection.Rtl
    val texts = levels.sortedBy { it.value }.map {
        it to measurer.measure(it.label, style, maxLines = 1, softWrap = false)
    }
    val wide = with(LocalDensity.current) { texts.maxOf { (_, text) -> text.size.width }.toDp() }
    Box(
        modifier.drawBehind {
            val ground = size.height - below.toPx()
            val room = ground - above.toPx()
            val plot = size.width - wide.toPx() - Space.small.toPx()
            var free = Float.POSITIVE_INFINITY
            texts.forEach { (level, text) ->
                val y = ground - (level.value - scale.lowest) / (scale.highest - scale.lowest).toFloat() * room
                // The ground is a line already
                if (level.value > scale.lowest) {
                    val start = if (mirrored) size.width - plot else 0f
                    drawLine(line, Offset(start, y), Offset(start + plot, y), 1.dp.toPx())
                }
                // Large text may not have room for every number
                val upper = y - text.size.height / 2f
                if (upper + text.size.height > free) return@forEach
                free = upper
                drawText(text, topLeft = Offset(if (mirrored) 0f else size.width - text.size.width, upper))
            }
        },
    ) {
        Box(Modifier.fillMaxSize().padding(end = wide + Space.small)) { chart() }
    }
}

@Composable
private fun Modifier.picks(
    count: Int,
    mirrored: Boolean,
    interactions: MutableInteractionSource,
    current: () -> Int?,
    pick: (Int) -> Unit,
): Modifier {
    val choose by rememberUpdatedState(pick)
    return this
        .onKeyEvent { event ->
            val by = when (event.key) {
                Key.DirectionRight -> if (mirrored) -1 else 1
                Key.DirectionLeft -> if (mirrored) 1 else -1
                else -> return@onKeyEvent false
            }
            if (event.type == KeyEventType.KeyDown) {
                choose(((current() ?: if (by > 0) -1 else count) + by).coerceIn(0, count - 1))
            }
            true
        }
        .indication(interactions, LocalIndication.current)
        .focusable(interactionSource = interactions)
        .pointerInput(count, mirrored) {
            if (count == 0) return@pointerInput
            fun at(x: Float) = ((if (mirrored) size.width - x else x) / size.width * count).toInt().coerceIn(
                0,
                count - 1,
            )
            awaitEachGesture {
                val down = awaitFirstDown()
                val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                if (drag != null) {
                    choose(at(drag.position.x))
                    horizontalDrag(drag.id) {
                        choose(at(it.position.x))
                        it.consume()
                    }
                } else if (currentEvent.changes.none { it.isConsumed || it.pressed }) {
                    choose(at(down.position.x))
                }
            }
        }
}

// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.fakes

import io.github.troymitchell.janus.model.HeartBucket
import io.github.troymitchell.janus.model.RestingRate
import io.github.troymitchell.janus.model.StepBucket
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/** A wearer: up at about seven, to work and back on weekdays, a longer walk at the weekend. */
internal object PlayHistory {
    private const val QUARTER = 15L

    /** The quarters from [first] up to [now]. A day is always the same, whatever the range. */
    fun buckets(first: LocalDate, now: Instant, zone: ZoneId): List<StepBucket> =
        days(first, now, zone).flatMap { day(it, zone) }.filter { it.start < now }.toList()

    private fun days(first: LocalDate, now: Instant, zone: ZoneId): Sequence<LocalDate> {
        val today = now.atZone(zone).toLocalDate()
        return generateSequence(first) { it.plusDays(1) }.takeWhile { it <= today }
    }

    private fun day(day: LocalDate, zone: ZoneId): List<StepBucket> {
        val random = Random(day.toEpochDay())
        val weekend = day.dayOfWeek in setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
        // Now and then a day in bed, now and then a hike
        val vigor = when (random.nextInt(20)) {
            0 -> 0.25
            1 -> 2.1
            else -> random.nextDouble(0.7, 1.35)
        }
        // Hour of the day, how many steps at its height, how wide in hours
        val walks = if (weekend) {
            listOf(Walk(10.5, 420, 1.4), Walk(15.0 + random.nextDouble(2.0), 760, 1.1), Walk(20.0, 160, 1.0))
        } else {
            listOf(Walk(8.2, 880, 0.4), Walk(12.6, 520, 0.4), Walk(18.3, 940, 0.5), Walk(20.8, 220, 0.8))
        }
        return (0 until 24 * 60 / QUARTER.toInt()).mapNotNull { quarter ->
            val hour = quarter * QUARTER / 60.0
            val awake = hour in 6.75..23.25
            val base = if (awake && random.nextInt(3) > 0) random.nextInt(4, 70) else 0
            val steps = walks.sumOf { it.at(hour) } * vigor * random.nextDouble(0.75, 1.25) + base
            if (!awake || steps < 1) return@mapNotNull null
            val start = day.atTime(LocalTime.ofSecondOfDay(quarter * QUARTER * 60)).atZone(zone)
            StepBucket(start.toInstant(), start.offset, steps.toInt())
        }
    }

    /** What a watch measured meanwhile: calm at night, more with every walk, and nothing while it is charged. */
    fun heart(first: LocalDate, now: Instant, zone: ZoneId): List<HeartBucket> =
        days(first, now, zone).flatMap { heartOf(it, zone) }.filter { it.start < now }.toList()

    /** The resting rate of most days: on some the watch was not worn for long enough. */
    fun resting(first: LocalDate, now: Instant, zone: ZoneId): List<RestingRate> = days(first, now, zone).mapNotNull {
        val random = Random(it.toEpochDay() + 1)
        val rate = 57 + 3 * sin(it.toEpochDay() / 9.0) + random.nextInt(-1, 2)
        RestingRate(it, rate.roundToInt()).takeIf { random.nextInt(10) > 0 }
    }.toList()

    private fun heartOf(day: LocalDate, zone: ZoneId): List<HeartBucket> {
        val random = Random(day.toEpochDay() + 2)
        val charged = random.nextInt(7, 22) * 60
        val steps = day(day, zone).associate { it.start to it.steps }
        return (0 until 24 * 60 step QUARTER.toInt()).mapNotNull { minute ->
            val start = day.atTime(LocalTime.of(minute / 60, minute % 60)).atZone(zone)
            val walked = steps[start.toInstant()] ?: 0
            val asleep = minute < 7 * 60 || minute > 23 * 60
            val rate = (if (asleep) 52 else 70) + walked / 17 + random.nextInt(-3, 6)
            val low = rate - random.nextInt(2, if (asleep) 4 else 9)
            val high = rate + random.nextInt(2, if (asleep) 6 else 13)
            if (minute in charged..charged + 75) return@mapNotNull null
            HeartBucket(start.toInstant(), start.offset, low, high, rate, 3, rate.takeIf { !asleep && walked < 60 })
        }
    }

    private class Walk(val hour: Double, val steps: Int, val width: Double) {
        fun at(hour: Double): Double {
            val away = (hour - this.hour) / width
            return steps * exp(-away * away)
        }
    }
}

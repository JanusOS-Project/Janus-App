// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.watch

import io.github.troymitchell.janus.model.Charge
import io.github.troymitchell.janus.model.DayPeriod
import io.github.troymitchell.janus.model.HeartBucket
import io.github.troymitchell.janus.model.LinkException
import io.github.troymitchell.janus.model.Playing
import io.github.troymitchell.janus.model.Problem
import io.github.troymitchell.janus.model.RestingRate
import io.github.troymitchell.janus.model.SettingsChange
import io.github.troymitchell.janus.model.StepBucket
import io.github.troymitchell.janus.model.WatchSettings
import io.github.troymitchell.janus.protocol.SessionEnd
import janus.companion.v1.Battery
import janus.companion.v1.Bucket
import janus.companion.v1.HapticsSettings
import janus.companion.v1.HeartBucket as HeartBucketSchema
import janus.companion.v1.HeartRate
import janus.companion.v1.HeartSettings
import janus.companion.v1.LocaleSettings
import janus.companion.v1.MediaState
import janus.companion.v1.MediaStatus
import janus.companion.v1.QuietSettings
import janus.companion.v1.RestingRate as RestingRateSchema
import janus.companion.v1.Settings
import janus.companion.v1.SitSettings
import janus.companion.v1.TimeSettings
import janus.companion.v1.Today
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class TranslationTest {
    @Test
    fun `a battery keeps to 0 to 100 and does not guess about its charger`() {
        val battery = Battery(percent = 130).toModel()
        assertEquals(100, battery.percent)
        assertEquals(Charge.UNKNOWN, battery.charge)
        assertNull(battery.externalPower)
    }

    @Test
    fun `a day that is no date is no today, and a heart that does not beat was not measured`() {
        assertNull(Today(day = 0).toModel())
        assertNull(Today(day = 20261332).toModel())
        assertNull(Today(day = -1).toModel())
        val today = Today(day = 20261224, heart = HeartRate(0, 5)).toModel()!!
        assertEquals(LocalDate.of(2026, 12, 24), today.day)
        assertNull(today.heart)
        assertNull(today.steps)
    }

    @Test
    fun `a bucket has the time and the offset the watch had`() {
        assertEquals(
            StepBucket(Instant.ofEpochSecond(1_798_093_800), ZoneOffset.ofHoursMinutes(-3, -30), 96),
            Bucket(1_798_093_800, 96, -210).toModel(),
        )
        // After 2038 a uint32 looks negative
        assertEquals(4_000_000_000L, Bucket(4_000_000_000L.toInt(), 1, 0).toModel().start.epochSecond)
        for (bad in listOf(Bucket(0, 1, 841), Bucket(0, 1, -841), Bucket(0, -1, 0))) {
            assertEquals(Problem.FAILED, assertThrows(LinkException::class.java) { bad.toModel() }.problem)
        }
    }

    @Test
    fun `a quarter's heart rate has its lowest, mean and highest in this order, and the rest only if there is one`() {
        val at = 1_798_093_800
        val good = HeartBucketSchema(at, -210, low = 58, high = 74, mean = 63, count = 4, resting = 59)
        val offset = ZoneOffset.ofHoursMinutes(-3, -30)
        val model = HeartBucket(Instant.ofEpochSecond(at.toLong()), offset, 58, 74, 63, 4, 59)
        assertEquals(model, good.toModel())
        assertEquals(model.copy(resting = null), good.copy(resting = null).toModel())
        val one = good.copy(low = 63, high = 63, count = 1, resting = null)
        assertEquals(63, one.toModel().high)
        val bad = listOf(
            good.copy(low = 0),
            good.copy(high = 62),
            good.copy(mean = 57),
            good.copy(high = -1),
            good.copy(count = 0),
            good.copy(resting = 0),
            good.copy(resting = 75),
            good.copy(utc_offset_min = 841),
        )
        for (bucket in bad) {
            val problem = assertThrows("$bucket", LinkException::class.java) { bucket.toModel() }.problem
            assertEquals(Problem.FAILED, problem)
        }
    }

    @Test
    fun `a resting rate is of a day and more than 0, or there is none`() {
        assertEquals(RestingRate(LocalDate.of(2026, 12, 24), 57), RestingRateSchema(20261224, 57).toModel())
        for (none in listOf(
            RestingRateSchema(20261224, 0),
            RestingRateSchema(20260230, 57),
            RestingRateSchema(0, 57),
        )) {
            assertNull("$none", none.toModel())
        }
    }

    @Test
    fun `whether the heart rate is measured by itself is on, off or no question of this watch`() {
        for (on in listOf(true, false)) {
            val schema = Settings(heart = HeartSettings(on))
            assertEquals(WatchSettings(automaticHeartRate = on), schema.toModel(emptyList()))
            assertEquals(schema, SettingsChange(automaticHeartRate = on).toSchema())
        }
        assertNull(Settings(heart = HeartSettings()).toModel(emptyList()).automaticHeartRate)
        assertNull(SettingsChange(vibration = true).toSchema().heart)
    }

    @Test
    fun `only what is to change is sent`() {
        val settings = SettingsChange(screenTimeout = 0).toSchema()
        assertEquals(0, settings.display?.timeout_s)
        assertNull(settings.display?.brightness)
        assertNull(settings.locale)
        assertNull(settings.device)
        assertNull(settings.goals)
        assertNull(settings.time)
        assertEquals(WatchSettings(), Settings().toModel(emptyList()))
    }

    @Test
    fun `who sets the clock is on, off or no question of this watch`() {
        for (automatic in listOf(true, false)) {
            val schema = Settings(time = TimeSettings(automatic))
            assertEquals(WatchSettings(automaticTime = automatic), schema.toModel(emptyList()))
            assertEquals(schema, SettingsChange(automaticTime = automatic).toSchema())
        }
        assertNull(Settings(time = TimeSettings()).toModel(emptyList()).automaticTime)
    }

    @Test
    fun `whose language it is, is the phone's, the user's or no question of this watch`() {
        for (automatic in listOf(true, false)) {
            val schema = Settings(locale = LocaleSettings(language = "zh", automatic = automatic))
            assertEquals(
                WatchSettings(language = "zh", automaticLanguage = automatic),
                schema.toModel(emptyList()),
            )
            assertEquals(schema, SettingsChange(language = "zh", automaticLanguage = automatic).toSchema())
        }
        // Alone each of them means something else
        assertEquals(Settings(locale = LocaleSettings(language = "zh")), SettingsChange(language = "zh").toSchema())
        assertEquals(
            Settings(locale = LocaleSettings(automatic = true)),
            SettingsChange(automaticLanguage = true).toSchema(),
        )
        val without = Settings(locale = LocaleSettings(language = "zh")).toModel(emptyList())
        assertNull(without.automaticLanguage)
    }

    @Test
    fun `calm and the reminder are translated both ways, and a watch without them has none`() {
        val night = DayPeriod(LocalTime.of(22, 0), LocalTime.of(7, 0))
        val whole = Settings(
            quiet = QuietSettings(automatic = true, from_min = 1320, to_min = 420),
            haptics = HapticsSettings(on = false),
            sit = SitSettings(on = true, interval_min = 50, from_min = 0, to_min = 1439),
        )
        val day = DayPeriod(LocalTime.MIDNIGHT, LocalTime.of(23, 59))
        val model = whole.toModel(emptyList())
        assertEquals(
            WatchSettings(
                quietDaily = true,
                quietHours = night,
                vibration = false,
                sitReminder = true,
                sitInterval = 50,
                sitHours = day,
            ),
            model,
        )
        val change = SettingsChange(
            quietDaily = true,
            quietHours = night,
            vibration = false,
            sitReminder = true,
            sitInterval = 50,
            sitHours = day,
        )
        assertEquals(whole, change.toSchema())
        // Each of them alone, and a period always whole
        assertEquals(
            Settings(quiet = QuietSettings(from_min = 1320, to_min = 420)),
            SettingsChange(quietHours = night).toSchema(),
        )
        assertEquals(Settings(quiet = QuietSettings(false)), SettingsChange(quietDaily = false).toSchema())
        assertEquals(Settings(haptics = HapticsSettings(true)), SettingsChange(vibration = true).toSchema())
        assertEquals(Settings(sit = SitSettings(interval_min = 90)), SettingsChange(sitInterval = 90).toSchema())
        assertEquals(WatchSettings(), Settings(QuietSettings()).toModel(emptyList()))
    }

    private fun Settings(quiet: QuietSettings) = Settings(display = null, quiet = quiet)

    @Test
    fun `a period with a minute that no day has, or without one of its ends, is none`() {
        for ((from, to) in listOf(1440 to 420, 1320 to 1440, -1 to 420, 1320 to null, null to 420)) {
            val settings = Settings(quiet = QuietSettings(true, from, to), sit = SitSettings(true, 60, from, to))
            val model = settings.toModel(emptyList())
            assertNull("$from to $to", model.quietHours)
            assertNull("$from to $to", model.sitHours)
            assertEquals(true, model.quietDaily)
        }
    }

    @Test
    fun `a track is told as it is by now, and as long as the watch allows`() {
        val track = Playing.Track("Title", playing = true, position = 10_000, at = 5_000, speed = 1.5f, length = 60_000)
        assertEquals(13_000, track.toSchema(7_000).position_ms)
        assertEquals(150, track.toSchema(7_000).rate_percent)
        // Not past its end, and a clock that seems to go back does no harm
        assertEquals(60_000, track.toSchema(500_000).position_ms)
        assertEquals(0, track.toSchema(-100_000).position_ms)
        assertEquals(10_000, track.copy(playing = false).toSchema(7_000).position_ms)
        assertEquals(0, track.copy(length = null).toSchema(7_000).duration_ms)
        // Longer than 24 days would not fit into an Int
        val month = track.copy(length = 30L * 86_400_000, position = 29L * 86_400_000, playing = false).toSchema(0)
        assertEquals(29L * 86_400_000, month.position_ms.toUInt().toLong())

        val long = "é".repeat(200)
        val texts = Playing.Track(long, long, long, long, playing = false).toSchema(0)
        assertEquals(
            listOf(47, 31, 63, 15),
            listOf(texts.title, texts.artist, texts.line, texts.player).map {
                it.length
            },
        )
        val odd = Playing.Track(" A\nB\tC\u0000 ", playing = false).toSchema(0)
        assertEquals("A B C", odd.title)
    }

    @Test
    fun `a track without a known title has the name of its player`() {
        val track = Playing.Track(null, line = "la la", player = "Player", playing = true).toSchema(0)
        assertEquals("Player", track.title)
        assertEquals("la la", track.line)
        assertEquals("Player", Playing.Track(" ", player = "Player", playing = true).toSchema(0).title)
        assertEquals(MediaState(status = MediaStatus.MEDIA_STATUS_NOTHING), Playing.Nothing.toSchema(0))
        assertEquals(MediaState(status = MediaStatus.MEDIA_STATUS_NOT_ALLOWED), Playing.NotAllowed.toSchema(0))
    }

    @Test
    fun `the radio's reason for a lost connection is kept`() {
        val refused = LinkException(Problem.KEY_REFUSED, "status 5")
        assertEquals(Problem.KEY_REFUSED, SessionEnd.Lost(refused).toLinkException().problem)
        assertEquals(Problem.NOT_REACHED, SessionEnd.Lost(null).toLinkException().problem)
    }
}

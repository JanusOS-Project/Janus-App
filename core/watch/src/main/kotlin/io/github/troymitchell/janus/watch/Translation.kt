// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.watch

import io.github.troymitchell.janus.model.Battery
import io.github.troymitchell.janus.model.Charge
import io.github.troymitchell.janus.model.DayPeriod
import io.github.troymitchell.janus.model.HeartRate
import io.github.troymitchell.janus.model.Language
import io.github.troymitchell.janus.model.LinkException
import io.github.troymitchell.janus.model.Playing
import io.github.troymitchell.janus.model.Problem
import io.github.troymitchell.janus.model.SettingsChange
import io.github.troymitchell.janus.model.StepBucket
import io.github.troymitchell.janus.model.Today
import io.github.troymitchell.janus.model.WatchSettings
import io.github.troymitchell.janus.protocol.BadAnswerException
import io.github.troymitchell.janus.protocol.CloseReason
import io.github.troymitchell.janus.protocol.MediaService
import io.github.troymitchell.janus.protocol.NoAnswerException
import io.github.troymitchell.janus.protocol.PROTOCOL_MAJOR
import io.github.troymitchell.janus.protocol.RefusedException
import io.github.troymitchell.janus.protocol.SessionEnd
import io.github.troymitchell.janus.protocol.SessionEndedException
import io.github.troymitchell.janus.protocol.SessionException
import io.github.troymitchell.janus.protocol.Status
import io.github.troymitchell.janus.protocol.VersionException
import io.github.troymitchell.janus.protocol.cutTo
import janus.companion.v1.Battery as BatterySchema
import janus.companion.v1.Bucket
import janus.companion.v1.ChargeState
import janus.companion.v1.DeviceSettings
import janus.companion.v1.DisplaySettings
import janus.companion.v1.GoalSettings
import janus.companion.v1.HapticsSettings
import janus.companion.v1.LocaleSettings
import janus.companion.v1.MediaState
import janus.companion.v1.MediaStatus
import janus.companion.v1.QuietSettings
import janus.companion.v1.Settings
import janus.companion.v1.SitSettings
import janus.companion.v1.TimeSettings
import janus.companion.v1.Today as TodaySchema
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import kotlin.math.roundToInt

/*
 * Between the schemas and the model. A value that is not there stays away, and one that cannot be is
 * dropped: never a 0 in its place.
 */

internal fun BatterySchema.toModel() = Battery(
    percent = percent.coerceIn(0, 100),
    charge = when (state) {
        ChargeState.CHARGE_STATE_UNKNOWN -> Charge.UNKNOWN
        ChargeState.CHARGE_STATE_NOT_CHARGING -> Charge.NOT_CHARGING
        ChargeState.CHARGE_STATE_CHARGING -> Charge.CHARGING
        ChargeState.CHARGE_STATE_FULL -> Charge.FULL
    },
    externalPower = external_power,
)

/** Null if the day is no date, as on a watch whose clock was never set. */
internal fun TodaySchema.toModel(): Today? {
    val date = try {
        LocalDate.of(day / 10_000, day / 100 % 100, day % 100)
    } catch (_: DateTimeException) {
        return null
    }
    return Today(
        day = date,
        steps = steps,
        stepGoal = step_goal,
        distanceMeters = distance_m,
        activeKcal = active_kcal,
        heart = heart?.takeIf { it.bpm > 0 }?.let { HeartRate(it.bpm, it.measured_at.toInstant()) },
    )
}

internal fun Bucket.toModel(): StepBucket {
    // The specification's range. Anything else is no answer to work with
    if (utc_offset_min !in -840..840 || steps < 0) throw LinkException(Problem.FAILED, "a bad bucket")
    return StepBucket(start.toInstant(), ZoneOffset.ofTotalSeconds(utc_offset_min * 60), steps)
}

private fun Int.toInstant() = Instant.ofEpochSecond(toUInt().toLong())

internal fun Settings?.toModel(languages: List<Language>) = WatchSettings(
    name = this?.device?.name,
    brightness = this?.display?.brightness,
    raiseToWake = this?.display?.raise_to_wake,
    screenTimeout = this?.display?.timeout_s,
    language = this?.locale?.language,
    automaticLanguage = this?.locale?.automatic,
    hour12 = this?.locale?.hour12,
    automaticTime = this?.time?.automatic,
    stepGoal = this?.goals?.steps,
    quietDaily = this?.quiet?.automatic,
    quietHours = period(this?.quiet?.from_min, this?.quiet?.to_min),
    vibration = this?.haptics?.on,
    sitReminder = this?.sit?.on,
    sitInterval = this?.sit?.interval_min,
    sitHours = period(this?.sit?.from_min, this?.sit?.to_min),
    languages = languages,
)

/** Null without both of its moments, and if one of them is no minute of a day. */
private fun period(from: Int?, to: Int?): DayPeriod? {
    val day = 0..<24 * 60
    if (from == null || to == null || from !in day || to !in day) return null
    return DayPeriod(LocalTime.of(from / 60, from % 60), LocalTime.of(to / 60, to % 60))
}

private val LocalTime.minuteOfDay get() = hour * 60 + minute

/** A group without a value is left out, as an encoder of the watch's side would. */
internal fun SettingsChange.toSchema() = Settings(
    display = DisplaySettings(brightness = brightness, raise_to_wake = raiseToWake, timeout_s = screenTimeout)
        .takeIf { it != DisplaySettings() },
    locale = LocaleSettings(language, hour12, automaticLanguage).takeIf { it != LocaleSettings() },
    device = DeviceSettings(name).takeIf { it != DeviceSettings() },
    goals = GoalSettings(stepGoal).takeIf { it != GoalSettings() },
    time = TimeSettings(automaticTime).takeIf { it != TimeSettings() },
    quiet = QuietSettings(quietDaily, quietHours?.from?.minuteOfDay, quietHours?.to?.minuteOfDay)
        .takeIf { it != QuietSettings() },
    haptics = HapticsSettings(vibration).takeIf { it != HapticsSettings() },
    sit = SitSettings(sitReminder, sitInterval, sitHours?.from?.minuteOfDay, sitHours?.to?.minuteOfDay)
        .takeIf { it != SitSettings() },
)

/** What plays, as the watch shall see it at [now] on the clock of the track. */
internal fun Playing.toSchema(now: Long): MediaState = when (this) {
    Playing.NotAllowed -> MediaState(status = MediaStatus.MEDIA_STATUS_NOT_ALLOWED)

    Playing.Nothing -> MediaState(status = MediaStatus.MEDIA_STATUS_NOTHING)

    is Playing.Track -> {
        val passed = if (playing) ((now - at) * speed).toLong() else 0
        val longest = length?.coerceIn(0, UINT_MAX) ?: 0
        val name = player.tidied(MediaService.PLAYER_MAX)
        MediaState(
            status = MediaStatus.MEDIA_STATUS_TRACK,
            playing = playing,
            // The page of a player without any title is better than an empty one
            title = title.tidied(MediaService.TITLE_MAX).ifEmpty { name },
            artist = artist.tidied(MediaService.ARTIST_MAX),
            player = name,
            position_ms = (position + passed).coerceIn(0, if (longest > 0) longest else UINT_MAX).toInt(),
            duration_ms = longest.toInt(),
            rate_percent = (speed * 100).roundToInt().coerceIn(1, 1000),
            volume = volume?.coerceIn(0, 100),
            can_next = canNext,
            can_previous = canPrevious,
            cover = cover?.number ?: 0,
            line = line.tidied(MediaService.LINE_MAX),
        )
    }
}

private const val UINT_MAX = 0xffff_ffffL

/** A player writes what it likes: in one line, and as long as the schema allows. */
private fun String?.tidied(bytes: Int) =
    orEmpty().map { if (it.isISOControl() || it.isWhitespace()) ' ' else it }.joinToString("").trim().cutTo(bytes)

internal fun SessionEnd.toLinkException(): LinkException {
    val problem = when (this) {
        is SessionEnd.Lost -> (cause as? LinkException)?.problem ?: Problem.NOT_REACHED

        is SessionEnd.Closed -> when (reason) {
            CloseReason.FORGOTTEN, CloseReason.SECURITY -> Problem.KEY_REFUSED

            CloseReason.VERSION -> Problem.APP_TOO_OLD

            CloseReason.DONE, CloseReason.RESTART, CloseReason.OVERLOAD -> Problem.NOT_REACHED

            CloseReason.PROTOCOL, CloseReason.SEQUENCE, CloseReason.TOO_LONG, CloseReason.NO_HELLO ->
                Problem.FAILED
        }
    }
    return LinkException(problem, "session ended: $this", (this as? SessionEnd.Lost)?.cause)
}

internal fun SessionException.toLinkException(): LinkException = when (this) {
    is SessionEndedException -> end.toLinkException()

    is NoAnswerException -> LinkException(Problem.NOT_REACHED, "$message", this)

    is BadAnswerException -> LinkException(Problem.FAILED, "$message", this)

    is RefusedException -> {
        val no = status in setOf(Status.UNKNOWN, Status.INVALID, Status.DENIED, Status.NOT_FOUND)
        LinkException(if (no) Problem.REFUSED_BY_WATCH else Problem.FAILED, "$message", this)
    }

    is VersionException -> {
        // One that does not say which must be newer: there is none older than the first
        val older = theirs?.let { it < PROTOCOL_MAJOR } ?: false
        LinkException(if (older) Problem.WATCH_TOO_OLD else Problem.APP_TOO_OLD, "$message", this)
    }
}

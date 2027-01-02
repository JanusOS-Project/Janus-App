// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.model

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/** Names a watch for good on this phone. Only the radio that made it can read it. */
@JvmInline
value class WatchId(val value: String)

/** A watch nearby that takes a companion. */
data class FoundWatch(
    val id: WatchId,
    val name: String,
    /** Received strength in dBm, for sorting and for a picture of near and far. */
    val signal: Int,
    /** This phone has its key already. */
    val paired: Boolean,
)

/** What a watch is. It says so itself on every connection. */
data class WatchIdentity(
    val id: WatchId,
    val name: String,
    val model: String,
    val firmware: String,
    /** Null if the watch has none. */
    val serial: String?,
    /**
     * The version of the boot manager, JBM, that starts [firmware]. Null: the watch does not say. No JanusOS before
     * 0.0.2 does, and a later one not if it cannot tell. It is never the one that was there before.
     */
    val bootManager: String? = null,
)

enum class Charge { UNKNOWN, NOT_CHARGING, CHARGING, FULL }

data class Battery(
    val percent: Int,
    val charge: Charge,
    /** Null if the watch cannot tell. */
    val externalPower: Boolean?,
)

data class HeartRate(val bpm: Int, val at: Instant)

/**
 * The watch's own day. Null is "this watch does not measure it" or "not heard yet", never 0:
 * the interface shows nothing for it. [heart] is the last one measured, which may be of an earlier day.
 */
data class Today(
    val day: LocalDate,
    val steps: Int? = null,
    val stepGoal: Int? = null,
    val distanceMeters: Int? = null,
    val activeKcal: Int? = null,
    val heart: HeartRate? = null,
)

data class Language(val code: String, val name: String)

/** A part of every day, to the minute. If [to] is before [from] it ends on the next day. They are never the same. */
data class DayPeriod(val from: LocalTime, val to: LocalTime)

/** The watch's settings as the watch has them. Null: this watch does not have that setting. */
data class WatchSettings(
    val name: String? = null,
    val brightness: Int? = null,
    val raiseToWake: Boolean? = null,
    /** Seconds until the screen turns off, 0 for the watch's own choice. */
    val screenTimeout: Int? = null,
    /** The code of one of [languages]. */
    val language: String? = null,
    /** [language] is the phone's, as far as the watch has it. False: the user has chosen it. */
    val automaticLanguage: Boolean? = null,
    val hour12: Boolean? = null,
    /** The phone sets the clock and the zone. False: the user of the watch does. */
    val automaticTime: Boolean? = null,
    val stepGoal: Int? = null,
    /** Do Not Disturb goes on and off by itself, by [quietHours]. Not whether it is on now. */
    val quietDaily: Boolean? = null,
    val quietHours: DayPeriod? = null,
    val vibration: Boolean? = null,
    /** The watch reminds its user to get up, within [sitHours]. */
    val sitReminder: Boolean? = null,
    /** Minutes without a walk before it does, 15 to 240. */
    val sitInterval: Int? = null,
    val sitHours: DayPeriod? = null,
    /** The watch measures the heart rate by itself, now and then while it is worn. */
    val automaticHeartRate: Boolean? = null,
    /** Those the watch has, for a choice of [language]. */
    val languages: List<Language> = emptyList(),
)

/** What to change: only what is not null. */
data class SettingsChange(
    val name: String? = null,
    val brightness: Int? = null,
    val raiseToWake: Boolean? = null,
    val screenTimeout: Int? = null,
    /**
     * Alone it is the phone's language, which a watch refuses once its user has chosen one. Together with
     * [automaticLanguage] false it is the user's choice. A watch without that setting takes it either way.
     */
    val language: String? = null,
    val automaticLanguage: Boolean? = null,
    val hour12: Boolean? = null,
    val automaticTime: Boolean? = null,
    val stepGoal: Int? = null,
    val quietDaily: Boolean? = null,
    val quietHours: DayPeriod? = null,
    val vibration: Boolean? = null,
    val sitReminder: Boolean? = null,
    val sitInterval: Int? = null,
    val sitHours: DayPeriod? = null,
    val automaticHeartRate: Boolean? = null,
)

/**
 * An optional part of a watch. A watch says by itself which it has, and the interface offers no other. A set of
 * them that is null has not been heard yet, which is something else than a watch without any.
 */
enum class Ability {
    LOCATE,
    SETTINGS,
    HISTORY,

    /** It shows what the phone plays, and has buttons for it. */
    MEDIA,

    /**
     * It measures the heart rate. With a [WatchSession] this is only that the watch can be asked for it: whether it has
     * the sensor is known from [WatchSession.heart]. In a [WatchSnapshot] it is known.
     */
    HEART,
}

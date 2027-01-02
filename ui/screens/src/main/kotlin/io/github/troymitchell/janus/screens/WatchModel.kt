// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.screens

import io.github.troymitchell.janus.model.Outcome
import io.github.troymitchell.janus.model.Problem
import io.github.troymitchell.janus.model.SettingsChange
import io.github.troymitchell.janus.model.WatchCenter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the user wants of the known watch, and what of it is still open. */
internal class WatchModel(private val center: WatchCenter, private val scope: CoroutineScope) {
    private val wished = MutableStateFlow(SettingsChange())
    private val refusals = Channel<Problem>(1, BufferOverflow.DROP_OLDEST)

    /** Asked for and not confirmed: only what is not null. */
    val wishes: StateFlow<SettingsChange> = wished.asStateFlow()

    /** Something the user asked for did not happen. */
    val failures: Flow<Problem> = refusals.receiveAsFlow()

    fun connect(on: Boolean) = center.keepConnected(on)

    fun sync() = ask { center.sync() }

    fun change(change: SettingsChange) {
        wished.update { it + change }
        scope.launch {
            val outcome = center.change(change)
            // A later wish for the same setting stays open: its own answer is still to come
            wished.update { it - change }
            if (outcome is Outcome.Failed) refusals.trySend(outcome.problem)
        }
    }

    fun locate(on: Boolean) = ask { center.locate(on) }

    fun forget() = ask { center.forget() }

    private fun ask(what: suspend () -> Outcome) {
        scope.launch {
            val outcome = what()
            if (outcome is Outcome.Failed) refusals.trySend(outcome.problem)
        }
    }
}

private operator fun SettingsChange.plus(other: SettingsChange) = SettingsChange(
    name = other.name ?: name,
    brightness = other.brightness ?: brightness,
    raiseToWake = other.raiseToWake ?: raiseToWake,
    screenTimeout = other.screenTimeout ?: screenTimeout,
    // Back to the phone's language: the one chosen before is not wished any more
    language = other.language ?: language.takeIf { other.automaticLanguage != true },
    automaticLanguage = other.automaticLanguage ?: automaticLanguage,
    hour12 = other.hour12 ?: hour12,
    automaticTime = other.automaticTime ?: automaticTime,
    stepGoal = other.stepGoal ?: stepGoal,
    quietDaily = other.quietDaily ?: quietDaily,
    quietHours = other.quietHours ?: quietHours,
    vibration = other.vibration ?: vibration,
    sitReminder = other.sitReminder ?: sitReminder,
    sitInterval = other.sitInterval ?: sitInterval,
    sitHours = other.sitHours ?: sitHours,
    automaticHeartRate = other.automaticHeartRate ?: automaticHeartRate,
)

/** Without what [other] has with the same value. */
private operator fun SettingsChange.minus(other: SettingsChange) = SettingsChange(
    name = name.takeIf { it != other.name },
    brightness = brightness.takeIf { it != other.brightness },
    raiseToWake = raiseToWake.takeIf { it != other.raiseToWake },
    screenTimeout = screenTimeout.takeIf { it != other.screenTimeout },
    language = language.takeIf { it != other.language },
    automaticLanguage = automaticLanguage.takeIf { it != other.automaticLanguage },
    hour12 = hour12.takeIf { it != other.hour12 },
    automaticTime = automaticTime.takeIf { it != other.automaticTime },
    stepGoal = stepGoal.takeIf { it != other.stepGoal },
    quietDaily = quietDaily.takeIf { it != other.quietDaily },
    quietHours = quietHours.takeIf { it != other.quietHours },
    vibration = vibration.takeIf { it != other.vibration },
    sitReminder = sitReminder.takeIf { it != other.sitReminder },
    sitInterval = sitInterval.takeIf { it != other.sitInterval },
    sitHours = sitHours.takeIf { it != other.sitHours },
    automaticHeartRate = automaticHeartRate.takeIf { it != other.automaticHeartRate },
)

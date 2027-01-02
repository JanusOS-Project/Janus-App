// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.troymitchell.janus.model.ActivityHistory
import io.github.troymitchell.janus.model.AppSettings
import io.github.troymitchell.janus.model.BrowserLoan
import io.github.troymitchell.janus.model.FirmwareRunner
import io.github.troymitchell.janus.model.HourHeart
import io.github.troymitchell.janus.model.HourSteps
import io.github.troymitchell.janus.model.Updates
import io.github.troymitchell.janus.model.WatchCenter
import java.time.ZonedDateTime
import java.time.temporal.WeekFields
import java.util.Locale
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** Owns the state holders for as long as the activity is there, also while it is made anew. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class JanusModel(
    val center: WatchCenter,
    history: ActivityHistory,
    settings: AppSettings,
    runner: FirmwareRunner,
    updates: Updates,
    browser: BrowserLoan,
    now: () -> ZonedDateTime,
) : ViewModel() {
    /** The day on the phone. The interface moves it on at midnight. */
    val today = MutableStateFlow(now().toLocalDate())

    val pairing = PairingModel(center, viewModelScope)
    val watch = WatchModel(center, viewModelScope)
    val firmware = FirmwareModel(settings, runner, viewModelScope) { now().toInstant() }
    val updates = UpdatesModel(updates, browser, settings, viewModelScope)
    val activity = ActivityModel(history, today, ::firstDay, viewModelScope)
    val heart = HeartModel(history, today, ::firstDay, viewModelScope)

    private fun firstDay() = WeekFields.of(Locale.getDefault()).firstDayOfWeek

    /** The day the watch shows. */
    private val shown = center.watch.map { it?.today?.day }.distinctUntilChanged()

    /** The hours of it. */
    val hours: StateFlow<List<HourSteps>> = shown.flatMapLatest { history.hours(it ?: today.value) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val heartHours: StateFlow<List<HourHeart>> = shown.flatMapLatest { history.heartHours(it ?: today.value) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
}

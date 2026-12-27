// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.troymitchell.janus.glass.control.BarAction
import io.github.troymitchell.janus.glass.control.ConfirmSheet
import io.github.troymitchell.janus.glass.control.FactRow
import io.github.troymitchell.janus.glass.control.Group
import io.github.troymitchell.janus.glass.control.LinkRow
import io.github.troymitchell.janus.glass.control.SwitchRow
import io.github.troymitchell.janus.glass.control.Symbols
import io.github.troymitchell.janus.glass.control.Text
import io.github.troymitchell.janus.glass.theme.Janus
import io.github.troymitchell.janus.glass.theme.Space
import io.github.troymitchell.janus.model.Ability
import io.github.troymitchell.janus.model.WatchSnapshot
import java.time.LocalDate

@Composable
internal fun WatchScreen(
    watch: WatchSnapshot,
    condition: Condition,
    face: WatchFace,
    today: LocalDate,
    formats: Formats,
    actions: Actions,
    onDetail: (Route) -> Unit,
    /** Whether the app may see what plays. */
    music: Boolean,
    onNotifications: () -> Unit,
    onLanguage: (() -> Unit)?,
    onUnpair: () -> Unit,
) {
    val connected = condition.connected
    var asking by remember { mutableStateOf(false) }
    Page(stringResource(R.string.place_watch), title = null) {
        val tall = (LocalWindowInfo.current.containerDpSize.height * .36f).coerceIn(210.dp, 330.dp)
        val spoken = if (face.steps == null) {
            stringResource(R.string.watch_picture, face.time)
        } else {
            stringResource(R.string.watch_picture_steps, face.time, face.steps)
        }
        WatchFigure(face, spoken, Modifier.align(Alignment.CenterHorizontally).height(tall), awake = connected)
        Column(
            Modifier.fillMaxWidth().padding(bottom = Space.small),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(watch.identity.name, Modifier.semantics { heading() }, Janus.type.title, align = TextAlign.Center)
            val battery = watch.battery
            val state = when {
                watch.locating && connected -> stringResource(R.string.watch_finding)

                connected && battery != null -> conditionName(condition) + stringResource(R.string.state_gap) +
                    batteryText(battery, formats)

                else -> conditionName(condition)
            }
            Text(state, color = Janus.colors.quiet, align = TextAlign.Center)
            if (condition is Condition.Searching) {
                Text(
                    stringResource(R.string.link_searching_note, formats.moment(condition.since, today)),
                    style = Janus.type.label,
                    color = Janus.colors.quiet,
                    align = TextAlign.Center,
                )
            }
        }
        if (condition.needsUser) Notice(condition, actions)
        Column(Modifier.padding(top = Space.small), verticalArrangement = Arrangement.spacedBy(Space.large)) {
            Group(title = stringResource(R.string.watch_group)) {
                // Every watch so far has some, so the row waits in its place also for one that has not said so yet
                val settings = feature(Ability.SETTINGS, watch, condition)
                if (settings != Feature.NOT_SUPPORTED) {
                    FeatureRow(stringResource(R.string.watch_settings), settings) { onDetail(Route.SETTINGS) }
                }
                LinkRow(stringResource(R.string.watch_about), { onDetail(Route.ABOUT) })
            }
            ThisApp(
                condition != Condition.Off,
                actions.connect,
                feature(Ability.MEDIA, watch, condition),
                music,
                onNotifications,
                onLanguage,
                onDetail,
            )
            Group {
                LinkRow(stringResource(R.string.watch_unpair), { asking = true })
            }
        }
    }
    ConfirmSheet(
        asking,
        stringResource(R.string.watch_unpair_title, watch.identity.name),
        stringResource(R.string.watch_unpair_text),
        stringResource(R.string.watch_unpair),
        stringResource(R.string.watch_unpair_keep),
        onConfirm = {
            asking = false
            onUnpair()
        },
        onClose = { asking = false },
    )
}

/** Leads to what one can only do with the watch connected. Without it the row stays in its place and says why. */
@Composable
private fun FeatureRow(title: String, feature: Feature, value: String? = null, onClick: () -> Unit) {
    val ready = feature == Feature.READY
    LinkRow(
        title,
        onClick,
        value = value.takeIf { ready },
        note = if (ready) null else stringResource(R.string.watch_away),
        enabled = ready,
    )
}

/** What belongs to the app. */
@Composable
private fun ThisApp(
    keep: Boolean,
    onKeep: (Boolean) -> Unit,
    music: Feature,
    musicAllowed: Boolean,
    onNotifications: () -> Unit,
    onLanguage: (() -> Unit)?,
    onDetail: (Route) -> Unit,
) = Group(title = stringResource(R.string.this_app)) {
    val context = LocalContext.current
    val version = remember(context) { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
    SwitchRow(stringResource(R.string.watch_keep), keep, onKeep, note = stringResource(R.string.watch_keep_note))
    if (music.present) {
        FeatureRow(
            stringResource(R.string.music),
            music,
            stringResource(if (musicAllowed) R.string.music_on else R.string.music_off),
        ) { onDetail(Route.MUSIC) }
    }
    LinkRow(stringResource(R.string.this_app_notifications), onNotifications)
    if (onLanguage != null) LinkRow(stringResource(R.string.this_app_language), onLanguage)
    if (version != null) FactRow(stringResource(R.string.this_app_version), version)
    LinkRow(stringResource(R.string.this_app_privacy), { onDetail(Route.PRIVACY) })
    LinkRow(stringResource(R.string.this_app_licences), { onDetail(Route.LICENCES) })
}

/** The main action of this place. Only a connected watch can be asked to make itself heard. */
@Composable
internal fun watchAction(
    watch: WatchSnapshot,
    condition: Condition,
    actions: Actions,
): BarAction? = when {
    condition == Condition.Off -> BarAction(stringResource(R.string.action_connect), Symbols.Watch) {
        actions.connect(true)
    }

    feature(Ability.LOCATE, watch, condition) != Feature.READY -> null

    watch.locating -> BarAction(stringResource(R.string.action_stop), Symbols.Stop) { actions.locate(false) }

    else -> BarAction(stringResource(R.string.action_find), Symbols.Find) { actions.locate(true) }
}

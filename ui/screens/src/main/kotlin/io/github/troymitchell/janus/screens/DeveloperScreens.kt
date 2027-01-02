// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.screens

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.min
import io.github.troymitchell.janus.glass.control.ButtonKind
import io.github.troymitchell.janus.glass.control.ChoiceRow
import io.github.troymitchell.janus.glass.control.ConfirmSheet
import io.github.troymitchell.janus.glass.control.FactRow
import io.github.troymitchell.janus.glass.control.GlassSheet
import io.github.troymitchell.janus.glass.control.Group
import io.github.troymitchell.janus.glass.control.LinkRow
import io.github.troymitchell.janus.glass.control.SolidButton
import io.github.troymitchell.janus.glass.control.SwitchRow
import io.github.troymitchell.janus.glass.control.Symbol
import io.github.troymitchell.janus.glass.control.Symbols
import io.github.troymitchell.janus.glass.control.Text
import io.github.troymitchell.janus.glass.control.turning
import io.github.troymitchell.janus.glass.figure.ProgressRing
import io.github.troymitchell.janus.glass.figure.RollingNumber
import io.github.troymitchell.janus.glass.theme.Janus
import io.github.troymitchell.janus.glass.theme.Space
import io.github.troymitchell.janus.glass.theme.Springs
import io.github.troymitchell.janus.model.FirmwareEnd
import io.github.troymitchell.janus.model.FirmwareFile
import io.github.troymitchell.janus.model.FirmwareProblem
import io.github.troymitchell.janus.model.FirmwareStep
import io.github.troymitchell.janus.model.FirmwareTarget
import io.github.troymitchell.janus.model.WatchAfter
import io.github.troymitchell.janus.model.WatchProgram

/** One switch, and what it brings. While it is off, nothing here tells what that is. */
@Composable
internal fun DeveloperScreen(on: Boolean, onSwitch: (Boolean) -> Unit, onFirmware: () -> Unit) =
    Page(stringResource(R.string.developer)) {
        Group(Modifier.padding(top = Space.small)) {
            SwitchRow(
                stringResource(R.string.developer_use),
                on,
                onSwitch,
                note = stringResource(R.string.developer_note),
            )
        }
        if (on) {
            Group(Modifier.padding(top = Space.medium)) { LinkRow(stringResource(R.string.firmware), onFirmware) }
        }
    }

/** What the user can do on the page. */
internal class FirmwareActions(
    val pick: () -> Unit,
    val choose: (FirmwareTarget) -> Unit,
    val start: (FirmwareTarget) -> Unit,
    val stop: () -> Unit,
    val done: () -> Unit,
    val again: () -> Unit,
)

/**
 * From a file to a program that runs, one step after the other on one page. [watch] is the name of the known watch.
 * [notice] stands where the watches do while the phone cannot look for any.
 */
@Composable
internal fun FirmwareScreen(
    view: FirmwareView,
    watch: String?,
    formats: Formats,
    actions: FirmwareActions,
    notice: (@Composable () -> Unit)?,
) {
    // What was asked is what is done, whatever comes near meanwhile
    var asking by remember { mutableStateOf<FirmwareTarget?>(null) }
    val haptics = Janus.haptics
    StepPage(
        stringResource(R.string.firmware),
        if (view is FirmwareView.UnderWay) Modifier.keepScreenOn() else Modifier,
        buttons = {
            when (view) {
                is FirmwareView.NoFile -> SolidButton(
                    stringResource(if (view.problem == null) R.string.firmware_pick else R.string.firmware_pick_other),
                    actions.pick,
                    Modifier.fillMaxWidth(),
                    kind = ButtonKind.MAIN,
                    enabled = !view.reading,
                )

                is FirmwareView.Ready -> SolidButton(
                    stringResource(R.string.firmware_run),
                    { asking = view.target },
                    Modifier.fillMaxWidth(),
                    kind = ButtonKind.MAIN,
                    enabled = view.target != null && notice == null,
                )

                is FirmwareView.UnderWay -> StopButton(view.step, actions.stop)

                is FirmwareView.Over -> {
                    val well = (view.end as? FirmwareEnd.Runs)?.sent == true
                    if (!well) {
                        SolidButton(
                            stringResource(R.string.pair_again),
                            actions.again,
                            Modifier.fillMaxWidth(),
                            kind = ButtonKind.MAIN,
                        )
                    }
                    SolidButton(
                        stringResource(R.string.firmware_done),
                        actions.done,
                        Modifier.fillMaxWidth(),
                        kind = if (well) ButtonKind.MAIN else ButtonKind.PLAIN,
                    )
                }
            }
        },
    ) {
        AnimatedContent(
            view,
            Modifier.fillMaxWidth(),
            transitionSpec = { fadeIn(Springs.travel()) togetherWith fadeOut(Springs.answer()) },
            contentKey = { if (it is FirmwareView.Over) FirmwareView.UnderWay::class else it::class },
            label = "step",
        ) { shown ->
            val side by animateDpAsState(ringSide(shown is FirmwareView.Over), Springs.travel(), label = "ring")
            Column(verticalArrangement = Arrangement.spacedBy(Space.card)) {
                when (shown) {
                    is FirmwareView.NoFile -> NoFile(shown)
                    is FirmwareView.Ready -> Ready(shown, watch, actions, notice)
                    is FirmwareView.UnderWay -> UnderWay(shown, side, formats)
                    is FirmwareView.Over -> Over(shown, side, watch != null, haptics::done)
                }
            }
        }
    }
    val program = (view as? FirmwareView.Ready)?.program
    ConfirmSheet(
        asking != null && program != null,
        program?.let { stringResource(R.string.firmware_ask, it.name()) }.orEmpty(),
        listOfNotNull(
            // That it is gone after a restart is only half of it then
            stringResource(R.string.firmware_changes).takeIf { program?.leavesFlash == false },
            stringResource(R.string.firmware_ask_text),
        ).joinToString("\n\n"),
        stringResource(R.string.firmware_run),
        stringResource(R.string.pair_cancel),
        onConfirm = {
            asking?.let(actions.start)
            asking = null
        },
        onClose = { asking = null },
    )
}

/** Not while the watch is brought back: that is what it was asked for. */
@Composable
private fun StopButton(step: FirmwareStep, onStop: () -> Unit) {
    if (step == FirmwareStep.Returning) return
    val waits = step == FirmwareStep.Starting
    SolidButton(
        stringResource(if (waits) R.string.firmware_stop_waiting else R.string.action_stop),
        onStop,
        Modifier.fillMaxWidth(),
    )
}

@Composable
private fun NoFile(view: FirmwareView.NoFile) = Group(Modifier.padding(top = Space.small)) {
    Column(Modifier.fillMaxWidth().padding(Space.margin), verticalArrangement = Arrangement.spacedBy(Space.small)) {
        val problem = view.problem
        when {
            view.reading -> Text(stringResource(R.string.firmware_reading), color = Janus.colors.quiet)

            problem == null -> Text(stringResource(R.string.firmware_what))

            else -> {
                Text(
                    stringResource(R.string.firmware_no),
                    Modifier.semantics { heading() },
                    Janus.type.headline,
                )
                Text(
                    stringResource(problem.why.words),
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = Janus.colors.quiet,
                )
            }
        }
    }
}

@Composable
private fun ColumnScope.Ready(
    view: FirmwareView.Ready,
    watch: String?,
    actions: FirmwareActions,
    notice: (@Composable () -> Unit)?,
) {
    var choosing by remember { mutableStateOf(false) }
    Group(Modifier.padding(top = Space.small)) {
        // One row of the group, for there is no line between the two
        Column(Modifier.fillMaxWidth().padding(Space.margin), Arrangement.spacedBy(Space.medium)) {
            Text(view.program.name(), Modifier.semantics { heading() }, Janus.type.figure)
            if (view.program.leavesFlash == false) {
                Row(horizontalArrangement = Arrangement.spacedBy(Space.card)) {
                    Symbol(Symbols.Warning, null, color = Janus.colors.warning)
                    Text(stringResource(R.string.firmware_changes), Modifier.weight(1f))
                }
            }
        }
        view.program.model?.let { FactRow(stringResource(R.string.firmware_made_for), it) }
        LinkRow(stringResource(R.string.firmware_pick_other), actions.pick)
    }
    if (notice != null) return notice()
    Group(Modifier.padding(top = Space.medium), title = stringResource(R.string.firmware_on)) {
        val target = view.target
        when {
            target == null -> Column(
                Modifier.fillMaxWidth().padding(Space.margin),
                verticalArrangement = Arrangement.spacedBy(Space.hair),
            ) {
                Text(stringResource(R.string.link_searching))
                Text(stringResource(R.string.firmware_none), style = Janus.type.label, color = Janus.colors.quiet)
            }

            view.around.size > 1 -> LinkRow(
                target.name(watch),
                { choosing = true },
                value = target.note(),
            )

            else -> FactRow(target.name(watch), target.note())
        }
    }
    GlassSheet(choosing && view.around.size > 1, stringResource(R.string.firmware_on), { choosing = false }) {
        view.around.forEach {
            ChoiceRow(it.name(watch), it == view.target, {
                actions.choose(it)
                choosing = false
            }, note = it.note())
        }
    }
}

/** An end has the most to say: on a small phone the ring gives way to that, so that the buttons stay free. */
@Composable
private fun ringSide(ended: Boolean): Dp {
    val screen = LocalWindowInfo.current.containerDpSize.height
    val side = (screen * .3f).coerceIn(180.dp, 260.dp)
    return if (ended) min(side, max(screen - 535.dp, 104.dp)) else side
}

/** What stands in the ring, and what it means. The two change together, and the ring stays. */
@Composable
private fun ColumnScope.Ring(
    most: Dp,
    progress: Float?,
    title: String,
    text: String?,
    color: Color = Janus.colors.ink,
    content: @Composable () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val side = min(maxWidth - 24.dp, most)
        val thickness = side * .06f
        ProgressRing(progress, Modifier.padding(vertical = Space.medium).size(side), thickness, color) {
            Column(
                Modifier.padding(horizontal = thickness + side * .08f),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) { content() }
        }
    }
    Column(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Space.small),
    ) {
        Text(title, Modifier.semantics { heading() }, Janus.type.headline, align = TextAlign.Center)
        if (text != null) Quiet(text)
    }
}

@Composable
private fun Quiet(text: String) = Text(
    text,
    Modifier.fillMaxWidth(),
    Janus.type.body.copy(lineBreak = LineBreak.Heading.copy(strictness = LineBreak.Strictness.Strict)),
    Janus.colors.quiet,
    TextAlign.Center,
)

@Composable
private fun ColumnScope.UnderWay(view: FirmwareView.UnderWay, side: Dp, formats: Formats) {
    val step = view.step
    val percent = when (step) {
        is FirmwareStep.Sending -> step.percent
        FirmwareStep.Starting -> 100
        else -> null
    }
    Ring(side, percent?.let { it / 100f }, stringResource(step.title), step.text?.let { stringResource(it) }) {
        when (step) {
            is FirmwareStep.Comparing -> RollingNumber(
                step.number.chunked(3).joinToString(" "),
                Janus.type.hero,
                // One figure after the other, as it is compared
                Modifier.clearAndSetSemantics { contentDescription = step.number.toList().joinToString(" ") },
                value = null,
            )

            is FirmwareStep.Sending -> RollingNumber(
                formats.percent(step.percent),
                Janus.type.hero,
                value = step.percent,
            )

            else -> Symbol(Symbols.Sync, null, Modifier.turning(true), 44.dp)
        }
    }
    view.secondsLeft?.let { left ->
        Text(
            pluralStringResource(R.plurals.firmware_seconds, left, formats.number(left)),
            Modifier.fillMaxWidth(),
            Janus.type.label,
            Janus.colors.quiet,
            TextAlign.Center,
        )
    }
}

@Composable
private fun ColumnScope.Over(view: FirmwareView.Over, side: Dp, known: Boolean, onWell: () -> Unit) {
    val end = view.end
    val runs = end as? FirmwareEnd.Runs
    val well = runs?.sent == true
    LaunchedEffect(well) { if (well) onWell() }
    val title = when (end) {
        is FirmwareEnd.Runs -> stringResource(R.string.firmware_runs, name(end.program, end.version))
        FirmwareEnd.Silent -> stringResource(R.string.firmware_silent)
        is FirmwareEnd.Failed -> stringResource(end.problem.title)
    }
    val text = when (end) {
        is FirmwareEnd.Runs -> stringResource(
            if (end.sent) R.string.firmware_runs_text else R.string.firmware_other_text,
        )

        FirmwareEnd.Silent -> stringResource(R.string.firmware_silent_text)

        is FirmwareEnd.Failed -> listOfNotNull(end.problem.text, end.watch.text).map { stringResource(it) }
            .joinToString(stringResource(R.string.sentence_gap))
    }
    Ring(side, if (well) 1f else 0f, title, text, if (well) Janus.colors.motion else Janus.colors.warning) {
        Symbol(
            if (well) Symbols.Check else Symbols.Warning,
            null,
            size = 64.dp,
            color = if (well) Janus.colors.ink else Janus.colors.warning,
        )
    }
    // Pairing it would replace the watch that this phone knows. One that is made to be installed has the address
    // and the keys of the installed one, and so is that watch to this phone
    if (well && known && runs.program == WatchProgram.JANUS_OS && view.program.leavesFlash != false) {
        Quiet(stringResource(R.string.firmware_runs_known))
    }
    (end as? FirmwareEnd.Failed)?.takeIf { it.problem !in PLAIN }?.detail?.let {
        Text(it, Modifier.fillMaxWidth(), Janus.type.tabular, Janus.colors.quiet, TextAlign.Center)
    }
}

/** Where the words are all there is to say. The library's name for the reason would only puzzle whoever reads it. */
private val PLAIN = setOf(
    FirmwareProblem.STOPPED,
    FirmwareProblem.OTHER_BOOT_MANAGER,
    FirmwareProblem.BATTERY_LOW,
    FirmwareProblem.BOOT_MANAGER_IN_RAM,
    FirmwareProblem.NOT_POWERED_OFF,
)

/** JanusOS 0.0.9, as far as it says so. */
@Composable
private fun FirmwareFile.Program.name() = name(program, version)

@Composable
private fun name(program: WatchProgram?, version: String?) =
    listOfNotNull(program?.advertised ?: stringResource(R.string.firmware_unknown), version).joinToString(" ")

/** The known watch by the name that its user has given it. */
@Composable
private fun FirmwareTarget.name(watch: String?) = watch?.takeIf { known } ?: program?.advertised.orEmpty()

/** Two with the same name are told apart by the end of their address. */
@Composable
private fun FirmwareTarget.note() =
    if (known) stringResource(R.string.link_connected) else id.value.takeLast(5)

@get:StringRes
private val FirmwareFile.Why?.words
    get() = when (this) {
        null -> R.string.firmware_no_unreadable
        FirmwareFile.Why.NO_PACKAGE -> R.string.firmware_no_package
        FirmwareFile.Why.BROKEN -> R.string.firmware_no_broken
        FirmwareFile.Why.TO_INSTALL -> R.string.firmware_no_install
        FirmwareFile.Why.TOO_LARGE -> R.string.firmware_no_large
    }

@get:StringRes
private val FirmwareStep.title
    get() = when (this) {
        FirmwareStep.Connecting -> R.string.link_connecting
        FirmwareStep.Waiting -> R.string.firmware_waiting
        is FirmwareStep.Comparing -> R.string.pair_compare
        FirmwareStep.Restarting -> R.string.firmware_restarting
        is FirmwareStep.Sending -> R.string.firmware_sending
        FirmwareStep.Starting -> R.string.firmware_starting
        FirmwareStep.Returning, is FirmwareStep.Ended -> R.string.firmware_returning
    }

@get:StringRes
private val FirmwareStep.text
    get() = when (this) {
        FirmwareStep.Connecting, is FirmwareStep.Sending -> R.string.pair_connecting_text

        FirmwareStep.Waiting -> R.string.firmware_waiting_text

        is FirmwareStep.Comparing ->
            if (by == WatchProgram.BOOT_MANAGER) R.string.firmware_compare_boot_text else R.string.firmware_compare_text

        FirmwareStep.Restarting, FirmwareStep.Starting, FirmwareStep.Returning, is FirmwareStep.Ended -> null
    }

@get:StringRes
private val FirmwareProblem.title
    get() = when (this) {
        FirmwareProblem.STOPPED -> R.string.firmware_stopped
        FirmwareProblem.BATTERY_LOW -> R.string.firmware_battery_title
        FirmwareProblem.BOOT_MANAGER_IN_RAM -> R.string.firmware_in_ram_title
        FirmwareProblem.NOT_POWERED_OFF -> R.string.firmware_stays_on_title
        else -> R.string.problem_failed_title
    }

@get:StringRes
private val FirmwareProblem.text
    get() = when (this) {
        FirmwareProblem.STOPPED, FirmwareProblem.FAILED -> null
        FirmwareProblem.REFUSED -> R.string.firmware_refused
        FirmwareProblem.NOBODY -> R.string.firmware_nobody
        FirmwareProblem.BUSY -> R.string.firmware_busy
        FirmwareProblem.NOT_REACHED -> R.string.firmware_not_reached
        FirmwareProblem.OLD_KEY -> R.string.firmware_old_key
        FirmwareProblem.LOST -> R.string.firmware_lost
        FirmwareProblem.OTHER_MODEL -> R.string.firmware_other_model
        FirmwareProblem.NOT_OFFERED -> R.string.firmware_not_offered
        FirmwareProblem.OLD_BOOT_MANAGER -> R.string.firmware_old_helper
        FirmwareProblem.OTHER_BOOT_MANAGER -> R.string.firmware_other_helper
        FirmwareProblem.BATTERY_LOW -> R.string.firmware_battery_text
        FirmwareProblem.BOOT_MANAGER_IN_RAM -> R.string.firmware_in_ram_text
        FirmwareProblem.NOT_POWERED_OFF -> R.string.firmware_stays_on_text
        FirmwareProblem.NOT_TAKEN -> R.string.firmware_not_taken
        FirmwareProblem.NOT_TRUSTED -> R.string.firmware_not_trusted
    }

@get:StringRes
private val WatchAfter.text
    get() = when (this) {
        WatchAfter.AS_BEFORE -> R.string.firmware_after_before
        WatchAfter.JANUS_OS_AGAIN -> R.string.firmware_after_janus
        WatchAfter.IN_MENU -> R.string.firmware_after_menu
        WatchAfter.UNKNOWN -> R.string.firmware_after_unknown
    }

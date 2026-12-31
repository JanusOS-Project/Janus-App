// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.troymitchell.janus.glass.control.ButtonKind
import io.github.troymitchell.janus.glass.control.FactRow
import io.github.troymitchell.janus.glass.control.FoldRow
import io.github.troymitchell.janus.glass.control.GlassSheet
import io.github.troymitchell.janus.glass.control.Group
import io.github.troymitchell.janus.glass.control.SolidButton
import io.github.troymitchell.janus.glass.control.SwitchRow
import io.github.troymitchell.janus.glass.control.Text
import io.github.troymitchell.janus.glass.control.withText
import io.github.troymitchell.janus.glass.theme.Janus
import io.github.troymitchell.janus.glass.theme.Space
import io.github.troymitchell.janus.model.Program
import io.github.troymitchell.janus.model.Release
import io.github.troymitchell.janus.model.UpdateState
import java.time.LocalDate

/** What the user can do on the page. */
internal class UpdatesActions(
    val look: () -> Unit,
    val daily: (Boolean) -> Unit,
    /** The page that needs the watch is open, here or soon somewhere else. */
    val lend: () -> Unit,
    val pages: PageAccess,
)

/** The three in the order in which somebody looks for them. Of the setup helper few have heard. */
private val Parts = listOf(
    Program.APP to R.string.this_app,
    Program.JANUS_OS to R.string.about_firmware,
    Program.BOOT_MANAGER to R.string.about_helper,
)

/** The page behind a button, once it was tapped. [closed]: no browser on this phone has opened it. */
private data class Going(val page: String, val way: Way, val closed: Boolean = false)

/**
 * Whether there is something newer of this app and of what runs on the watch. [condition] is that of the known watch,
 * null without one. Nothing is downloaded or installed here: a button leads to a page in the browser.
 */
@Composable
internal fun UpdatesScreen(
    state: UpdateState,
    daily: Boolean,
    condition: Condition?,
    today: LocalDate,
    formats: Formats,
    actions: UpdatesActions,
    notice: Actions,
) {
    val views = Program.entries.associateWith { partView(it, state.programs.getValue(it)) }
    val lent = condition == Condition.WithBrowser
    // One button stands out: the way back, or the first with which something gets newer, or else the one that finds out
    val main = Parts.map { it.first }.takeUnless { lent }
        ?.firstOrNull { views.getValue(it).way in setOf(Way.DOWNLOAD, Way.INSTALL) }
    var going by remember { mutableStateOf<Going?>(null) }
    val scroll = rememberScrollState()
    // Whoever comes back from the browser finds the way to go on, wherever on the page they were
    LaunchedEffect(lent) { if (lent) scroll.scrollTo(0) }

    Page(stringResource(R.string.updates), scroll = scroll) {
        if (condition != null && lent) Notice(condition, notice)
        Column(Modifier.padding(top = Space.small), verticalArrangement = Arrangement.spacedBy(Space.large)) {
            Parts.forEach { (program, title) ->
                val page = state.programs.getValue(program).page
                val about = R.string.about_helper_what.takeIf { program == Program.BOOT_MANAGER }
                Part(
                    stringResource(title),
                    about?.let { stringResource(it) },
                    views.getValue(program),
                    formats,
                    program == main,
                ) { way ->
                    // The way to the watch says first what will happen
                    val opened = way == Way.DOWNLOAD && actions.pages.open(page)
                    if (!opened) going = Going(page, way, closed = way == Way.DOWNLOAD)
                }
            }
            Look(lookView(state), today, formats, main == null && !lent, actions.look)
            Group {
                SwitchRow(
                    stringResource(R.string.updates_daily),
                    daily,
                    actions.daily,
                    note = stringResource(R.string.updates_daily_note),
                )
            }
        }
    }
    GoingSheet(going, condition, formats, actions) { going = it }
}

/** One of the three: which version there is, how it stands, what is new, and what one can do. */
@Composable
private fun Part(
    title: String,
    /** What it is, if that needs to be said. */
    about: String?,
    view: PartView,
    formats: Formats,
    main: Boolean,
    onWay: (Way) -> Unit,
) = Group(title = title) {
    val row = Modifier.fillMaxWidth().padding(Space.margin)
    if (about != null) Text(about, row, color = Janus.colors.quiet)
    if (view.installed != null) FactRow(stringResource(R.string.this_app_version), view.installed)
    val newer = view.newer
    val says = if (newer == null) {
        stringResource(view.says)
    } else {
        stringResource(view.says, newer.version, formats.date(newer.date))
    }
    val button: @Composable () -> Unit = {
        if (view.way != null) {
            SolidButton(
                stringResource(view.way.label),
                { onWay(view.way) },
                Modifier.fillMaxWidth(),
                kind = if (main) ButtonKind.MAIN else ButtonKind.PLAIN,
            )
        }
    }
    val changes = newer?.lines().orEmpty()
    if (changes.isEmpty()) {
        Column(row, Arrangement.spacedBy(Space.medium)) {
            Text(says)
            button()
        }
    } else {
        Text(says, row)
        FoldRow(stringResource(R.string.updates_changes), changes.joinToString("\n") { "\u2022\u00A0$it" })
        Column(row) { button() }
    }
}

/** In the language of the texts around them, which need not be the phone's. */
@Composable
private fun Release.lines(): List<String>? =
    if (stringResource(R.string.updates_changes_language) == "zh") changes?.chinese else changes?.english

/** Of when all of this is, why the last look brought nothing, and the button for the next one. */
@Composable
private fun Look(
    view: LookView,
    today: LocalDate,
    formats: Formats,
    main: Boolean,
    onLook: () -> Unit,
) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(Space.card)) {
    val asOf = view.asOf?.let { stringResource(R.string.today_as_of, formats.moment(it, today)) }
    val problem = view.problem?.let { stringResource(it) }
    if (asOf != null || problem != null) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = Space.margin)
                .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            Arrangement.spacedBy(Space.hair),
        ) {
            if (problem != null) Text(problem)
            if (asOf != null) Text(asOf, color = Janus.colors.quiet)
        }
    }
    SolidButton(
        stringResource(if (view.running) R.string.updates_looking else R.string.updates_look),
        onLook,
        Modifier.fillMaxWidth(),
        kind = if (main) ButtonKind.MAIN else ButtonKind.PLAIN,
        enabled = !view.running,
    )
}

/**
 * What will happen on the way to the page, before it does. The watch is let go of only once a browser has opened it. A
 * computer needs the watch as much as a browser here, so to share the address lets go of it too.
 */
@Composable
private fun GoingSheet(
    going: Going?,
    condition: Condition?,
    formats: Formats,
    actions: UpdatesActions,
    onGoing: (Going?) -> Unit,
) {
    // While it goes away it still says what it did
    val shown = kept(going) ?: return
    val toWatch = shown.way != Way.DOWNLOAD
    fun gone() {
        if (toWatch) actions.lend()
        onGoing(null)
    }

    fun open() = if (actions.pages.open(shown.page, bluetooth = true)) gone() else onGoing(shown.copy(closed = true))
    GlassSheet(
        going != null,
        stringResource(if (toWatch) R.string.updates_go else R.string.updates_closed),
        { onGoing(null) },
    ) {
        val quiet = Janus.colors.quietOnGlass
        Column(Modifier.padding(horizontal = 24.dp), Arrangement.spacedBy(Space.card)) {
            if (toWatch) {
                if (condition == Condition.Lent) {
                    Text(stringResource(R.string.updates_go_busy), color = quiet)
                    return@Column
                }
                // With the connection switched off there is nothing to let go of, and nothing to take back
                val holds = condition != null && condition != Condition.Off
                val back = stringResource(R.string.updates_go_back, stringResource(R.string.link_take_back))
                listOfNotNull(
                    stringResource(R.string.updates_go_disconnect).takeIf { holds },
                    stringResource(R.string.updates_go_browser),
                    stringResource(R.string.updates_go_choose),
                    back.takeIf { holds },
                ).forEachIndexed { index, text -> Step(formats.number(index + 1), text) }
                SolidButton(
                    stringResource(R.string.updates_go_open),
                    ::open,
                    Modifier.fillMaxWidth().padding(top = Space.small),
                    kind = ButtonKind.MAIN,
                )
            }
            if (shown.closed) {
                Text(
                    stringResource(R.string.updates_closed_text),
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            Column(Modifier.padding(top = Space.small)) {
                Text(
                    stringResource(if (toWatch) R.string.updates_go_computer else R.string.updates_elsewhere),
                    color = quiet,
                )
                Text(shown.page.removePrefix("https://"))
            }
            SolidButton(stringResource(R.string.updates_share), {
                actions.pages.share(shown.page)
                gone()
            }, Modifier.fillMaxWidth())
        }
    }
}

/** One step of what will happen. The number is read with it. */
@Composable
private fun Step(number: String, text: String) = Row(
    Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
    Arrangement.spacedBy(Space.card),
) {
    // As wide for each, so that the words begin below each other
    Text(number, Modifier.widthIn(min = 14.dp.withText()), Janus.type.headline)
    Text(text, Modifier.weight(1f))
}

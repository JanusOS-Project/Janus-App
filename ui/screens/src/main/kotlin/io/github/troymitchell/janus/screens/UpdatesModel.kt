// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.screens

import androidx.annotation.StringRes
import io.github.troymitchell.janus.model.AppSettings
import io.github.troymitchell.janus.model.BrowserLoan
import io.github.troymitchell.janus.model.LookProblem
import io.github.troymitchell.janus.model.LookState
import io.github.troymitchell.janus.model.NewVersion
import io.github.troymitchell.janus.model.Program
import io.github.troymitchell.janus.model.ProgramState
import io.github.troymitchell.janus.model.Release
import io.github.troymitchell.janus.model.Standing
import io.github.troymitchell.janus.model.Unknown
import io.github.troymitchell.janus.model.UpdateGroup
import io.github.troymitchell.janus.model.UpdateState
import io.github.troymitchell.janus.model.Updates
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The pages about newer versions, and the signs that lead to them. */
internal class UpdatesModel(
    private val updates: Updates,
    private val browser: BrowserLoan,
    private val settings: AppSettings,
    private val scope: CoroutineScope,
) {
    val state: StateFlow<UpdateState> get() = updates.state

    /** What is newer and was not on its page yet. */
    val unseen: StateFlow<Set<NewVersion>> = updates.unseen.stateIn(scope, SharingStarted.Eagerly, emptySet())

    private val switches = UpdateGroup.entries.associateWith {
        settings.looksForUpdates(it).stateIn(scope, SharingStarted.Eagerly, false)
    }

    /** Whether it looks once a day for what is in [group]. */
    fun daily(group: UpdateGroup): StateFlow<Boolean> = switches.getValue(group)

    fun look() = updates.look()

    fun setDaily(group: UpdateGroup, on: Boolean) {
        scope.launch { settings.setLooksForUpdates(group, on) }
    }

    fun seen(versions: Set<NewVersion>) {
        scope.launch { updates.seen(versions) }
    }

    fun lend() = browser.lend()

    fun takeBack() = browser.takeBack()
}

/** The name of its page, and of the row that leads there. */
@get:StringRes
internal val UpdateGroup.title: Int
    get() = when (this) {
        UpdateGroup.APP -> R.string.updates_app
        UpdateGroup.WATCH -> R.string.updates_watch
    }

/** What can be done about one of them. All but the last is done in a browser. */
internal enum class Way(@param:StringRes val label: Int) {
    /** The page of this app's releases. */
    DOWNLOAD(R.string.updates_download),

    /** The page that installs JanusOS, which needs the watch. */
    INSTALL(R.string.updates_install),

    /** The same page, as it can ask the watch what this app cannot. */
    ASK(R.string.updates_ask),

    /** The page about this app, which has to be newer first. */
    APP(R.string.updates_app),
}

/** What the page says of one of [Program]. */
internal data class PartView(
    val installed: String?,
    /** One sentence. That of a [newer] one has its version and its day in it. */
    @param:StringRes val says: Int,
    val newer: Release? = null,
    val way: Way? = null,
)

/** Every [Standing] has its sentence, and only [Standing.Newest] says that there is nothing newer. */
internal fun partView(program: Program, state: ProgramState): PartView {
    val app = program == Program.APP
    val installed = state.installed?.takeIf(String::isNotBlank)
    return when (val standing = state.standing) {
        Standing.Behind -> PartView(
            installed,
            R.string.updates_behind,
            state.newest,
            if (app) Way.DOWNLOAD else Way.INSTALL,
        )

        Standing.Newest -> PartView(installed, R.string.updates_newest)

        is Standing.NotKnown -> when (standing.why) {
            Unknown.NOT_LOOKED -> PartView(installed, R.string.updates_not_looked)

            Unknown.LOOK_FAILED -> PartView(installed, R.string.updates_look_failed)

            Unknown.APP_TOO_OLD -> if (app) {
                PartView(installed, R.string.updates_app_old, way = Way.DOWNLOAD)
            } else {
                PartView(installed, R.string.updates_after_app, way = Way.APP)
            }

            Unknown.NO_WATCH -> PartView(installed, R.string.updates_no_watch)

            Unknown.NOT_SAID -> if (app) {
                PartView(installed, R.string.updates_app_not_readable, way = Way.DOWNLOAD)
            } else {
                PartView(installed, R.string.updates_not_said, way = Way.ASK)
            }

            Unknown.NOT_READABLE -> if (app) {
                PartView(installed, R.string.updates_app_not_readable, way = Way.DOWNLOAD)
            } else {
                PartView(installed, R.string.updates_not_readable, way = Way.ASK)
            }

            Unknown.WATCH_NOT_LISTED -> PartView(installed, R.string.updates_not_listed)

            Unknown.NO_RELEASE -> PartView(installed, R.string.updates_no_release)
        }
    }
}

/** How the last look went. One is for all, so each page says the same of it. */
internal data class LookView(
    val running: Boolean,
    /** Why it brought nothing, and what helps. */
    @param:StringRes val problem: Int?,
    /** The day that all on the page is of. Null: there is nothing on it that has one. */
    val asOf: Instant?,
)

internal fun lookView(state: UpdateState): LookView = LookView(
    running = state.look == LookState.Running,
    problem = when ((state.look as? LookState.Failed)?.problem) {
        null -> null
        LookProblem.NO_NETWORK -> R.string.updates_no_network
        LookProblem.NO_LIST -> R.string.updates_no_list
        LookProblem.FAILED -> R.string.updates_failed
    },
    asOf = state.readAt,
)

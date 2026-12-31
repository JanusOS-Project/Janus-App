// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.fakes

import io.github.troymitchell.janus.model.Changes
import io.github.troymitchell.janus.model.LookProblem
import io.github.troymitchell.janus.model.LookState
import io.github.troymitchell.janus.model.NewVersion
import io.github.troymitchell.janus.model.Program
import io.github.troymitchell.janus.model.ProgramState
import io.github.troymitchell.janus.model.Release
import io.github.troymitchell.janus.model.Standing
import io.github.troymitchell.janus.model.Unknown
import io.github.troymitchell.janus.model.UpdateState
import io.github.troymitchell.janus.model.Updates
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * [Updates] that play for screens. Nothing goes on by itself: a look begins and stays so until whoever shows it sets
 * [state]. [untold] and [unseen] are set in the same way.
 */
class PlayUpdates(state: UpdateState = NOT_LOOKED) : Updates {
    override val state = MutableStateFlow(state)
    override val untold = MutableStateFlow(emptySet<NewVersion>())
    override val unseen = MutableStateFlow(state.newVersions())

    /** How often the user has asked for a look. */
    var looks = 0
        private set

    override fun look() {
        looks++
        state.update { it.copy(look = LookState.Running) }
    }

    override suspend fun told(versions: Set<NewVersion>) = untold.update { it - versions }

    override suspend fun seen(versions: Set<NewVersion>) {
        told(versions)
        unseen.update { it - versions }
    }

    companion object {
        private fun UpdateState.newVersions() = programs.mapNotNull { (program, state) ->
            state.newest?.takeIf { state.standing == Standing.Behind }?.let { NewVersion(program, it.version) }
        }.toSet()

        private const val INSTALL_PAGE = "https://janusos-project.github.io/Janus-WebOTA/"
        private const val APP_PAGE = "https://github.com/JanusOS-Project/Janus-App/releases"
        private val PAGES = Program.entries.associateWith { if (it == Program.APP) APP_PAGE else INSTALL_PAGE }

        /** What is installed, and what the list has. The played releases are none that will ever be. */
        private val INSTALLED =
            mapOf(Program.APP to "0.0.3", Program.BOOT_MANAGER to "0.0.2", Program.JANUS_OS to "0.0.2")
        private val CHANGES = Changes(
            english = listOf("The page of the week begins on the day you choose", "The battery lasts longer at night"),
            chinese = listOf("每周从哪天开始可以自己选", "夜间更省电"),
        )
        private val RELEASES = mapOf(
            Program.APP to Release("0.0.4", LocalDate.of(2026, 12, 20), changes = null),
            Program.BOOT_MANAGER to
                Release("0.0.3", LocalDate.of(2026, 12, 14), Changes(listOf("Starts faster"), listOf("启动更快"))),
            Program.JANUS_OS to Release("0.0.3", LocalDate.of(2026, 12, 21), CHANGES),
        )

        private fun all(state: (Program) -> ProgramState) = Program.entries.associateWith(state)

        private fun notKnown(why: Unknown, installed: Map<Program, String> = INSTALLED) =
            all { ProgramState(installed[it], null, Standing.NotKnown(why), PAGES.getValue(it)) }

        private fun behind(program: Program) =
            ProgramState(INSTALLED[program], RELEASES[program], Standing.Behind, PAGES.getValue(program))

        private fun newest(program: Program) = RELEASES.getValue(program).let {
            ProgramState(it.version, it, Standing.Newest, PAGES.getValue(program))
        }

        /** As it is after the app was installed. */
        val NOT_LOOKED = UpdateState(notKnown(Unknown.NOT_LOOKED))

        /** The states by name, as [PlayScene.named] has the watches. */
        fun named(now: Instant): Map<String, UpdateState> {
            val before = now.minusSeconds(9 * 24 * 3600)
            val read = UpdateState(all(::behind), lookedAt = now, readAt = now)

            /** The watch has said less than it could, or the list has nothing for it. The app is [newest]. */
            fun watch(state: (Program) -> ProgramState) =
                read.copy(programs = all { if (it == Program.APP) newest(it) else state(it) })

            fun unknown(program: Program, why: Unknown, installed: String?, known: Boolean) = ProgramState(
                installed,
                RELEASES[program].takeIf { known },
                Standing.NotKnown(why),
                PAGES.getValue(program),
            )
            val none = notKnown(Unknown.LOOK_FAILED)
            return mapOf(
                "not-looked" to NOT_LOOKED,
                "looking" to NOT_LOOKED.copy(look = LookState.Running),
                "behind" to read,
                "newest" to read.copy(programs = all(::newest)),
                "looking-again" to read.copy(look = LookState.Running, lookedAt = before, readAt = before),
                // JanusOS from before 0.0.2, which does not know its boot manager
                "not-said" to watch {
                    if (it == Program.JANUS_OS) {
                        behind(it).copy(installed = "0.0.1")
                    } else {
                        unknown(it, Unknown.NOT_SAID, null, known = true)
                    }
                },
                "not-readable" to watch { unknown(it, Unknown.NOT_READABLE, "mine", known = true) },
                "watch-not-listed" to watch { unknown(it, Unknown.WATCH_NOT_LISTED, INSTALLED[it], known = false) },
                "no-watch" to watch { unknown(it, Unknown.NO_WATCH, null, known = false) },
                "no-release" to read.copy(programs = notKnown(Unknown.NO_RELEASE)),
                "app-too-old" to read.copy(programs = notKnown(Unknown.APP_TOO_OLD), readAt = null),
                "no-network" to read.copy(look = LookState.Failed(LookProblem.NO_NETWORK), readAt = before),
                "no-network-at-first" to
                    UpdateState(none, LookState.Failed(LookProblem.NO_NETWORK), lookedAt = now),
                "no-list" to UpdateState(none, LookState.Failed(LookProblem.NO_LIST), lookedAt = now),
                "failed" to UpdateState(none, LookState.Failed(LookProblem.FAILED), lookedAt = now),
            )
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.screens

import io.github.troymitchell.janus.model.AppSettings
import io.github.troymitchell.janus.model.FirmwareEnd
import io.github.troymitchell.janus.model.FirmwareFile
import io.github.troymitchell.janus.model.FirmwareRun
import io.github.troymitchell.janus.model.FirmwareRunner
import io.github.troymitchell.janus.model.FirmwareStep
import io.github.troymitchell.janus.model.FirmwareTarget
import io.github.troymitchell.janus.model.WatchId
import java.time.Duration
import java.time.Instant
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** One step on the way from a file to a program that runs. */
internal sealed interface FirmwareView {
    /** Nothing to run yet. [problem]: why the last file is none that could. */
    data class NoFile(val reading: Boolean = false, val problem: FileProblem? = null) : FirmwareView

    /** [target] is the one it goes to, of those [around]. Null while there is none. */
    data class Ready(
        val program: FirmwareFile.Program,
        val around: List<FirmwareTarget> = emptyList(),
        val target: FirmwareTarget? = null,
    ) : FirmwareView

    /** [secondsLeft] for the user to answer on the watch. Null while nothing is asked. */
    data class UnderWay(val step: FirmwareStep, val secondsLeft: Int? = null) : FirmwareView

    data class Over(val end: FirmwareEnd, val program: FirmwareFile.Program) : FirmwareView
}

/** Why a file cannot be run. Null as the [why]: the phone could not even read it. */
internal data class FileProblem(val why: FirmwareFile.Why?)

/** The developer options, and a program on its way to a watch. What is under way is not here: it outlives this. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class FirmwareModel(
    private val settings: AppSettings,
    private val runner: FirmwareRunner,
    private val scope: CoroutineScope,
    private val now: () -> Instant,
) {
    private val file = MutableStateFlow<FirmwareView>(FirmwareView.NoFile())
    private val chosen = MutableStateFlow<WatchId?>(null)
    private var reading: Job? = null

    /** Whether the user has the developer options on. */
    val developer: StateFlow<Boolean> = settings.developer.stateIn(scope, SharingStarted.Eagerly, false)

    /** Looks for watches while somebody sees that there is a program for one. */
    val view: StateFlow<FirmwareView> = combine(runner.run, file, ::Pair)
        .flatMapLatest { (run, file) ->
            when {
                run != null -> underWay(run)
                file is FirmwareView.Ready -> around(file)
                else -> flowOf(file)
            }
        }
        // As long as it takes to turn the phone: Android does not let an app look around often
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), runner.run.value?.let(::atOnce) ?: file.value)

    private fun atOnce(run: FirmwareRun) = when (val step = run.step) {
        is FirmwareStep.Ended -> FirmwareView.Over(step.end, run.program)
        else -> FirmwareView.UnderWay(step)
    }

    private fun underWay(run: FirmwareRun): Flow<FirmwareView> = when (val step = run.step) {
        is FirmwareStep.Comparing -> flow {
            while (true) {
                val left = Duration.between(now(), step.until).seconds.coerceAtLeast(0)
                emit(FirmwareView.UnderWay(step, left.toInt()))
                delay(1.seconds)
            }
        }

        else -> flowOf(atOnce(run))
    }

    /** The one that was shown stays the one, however near the others come. */
    private fun around(file: FirmwareView.Ready) = combine(runner.targets(), chosen) { around, id ->
        val target = around.find { it.id == id } ?: around.firstOrNull()
        if (target != null) chosen.value = target.id
        file.copy(around = around, target = target)
    }

    /** To turn them off ends what they have begun: nothing of it is anywhere then. */
    fun setDeveloper(on: Boolean) {
        scope.launch { settings.setDeveloper(on) }
        if (on) return
        forget()
        runner.stop()
        scope.launch {
            runner.run.first { it == null || it.step is FirmwareStep.Ended }
            runner.dismiss()
        }
    }

    /** The user has picked a file. [read] gives null if it cannot be read. */
    fun open(read: suspend () -> ByteArray?) {
        reading?.cancel()
        reading = scope.launch {
            file.value = FirmwareView.NoFile(reading = true)
            file.value = when (val what = read()?.let { runner.read(it) }) {
                is FirmwareFile.Program -> FirmwareView.Ready(what)
                is FirmwareFile.Refused -> FirmwareView.NoFile(problem = FileProblem(what.why))
                null -> FirmwareView.NoFile(problem = FileProblem(null))
            }
        }
    }

    fun choose(target: FirmwareTarget) {
        chosen.value = target.id
    }

    fun start(target: FirmwareTarget) {
        (file.value as? FirmwareView.Ready)?.let { runner.start(it.program, target) }
    }

    fun stop() = runner.stop()

    /** The end was read, and with it the file is done. */
    fun done() {
        forget()
        runner.dismiss()
    }

    /** The end was read. The same file once more. */
    fun again() {
        // This may be another model than the one that has read it
        runner.run.value?.let { file.value = FirmwareView.Ready(it.program) }
        runner.dismiss()
    }

    private fun forget() {
        reading?.cancel()
        file.value = FirmwareView.NoFile()
        chosen.value = null
    }
}

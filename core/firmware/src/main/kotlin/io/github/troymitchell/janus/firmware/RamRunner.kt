// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.firmware

import com.dokar.quickjs.QuickJsException
import io.github.troymitchell.janus.model.FirmwareEnd
import io.github.troymitchell.janus.model.FirmwareFile
import io.github.troymitchell.janus.model.FirmwareProblem
import io.github.troymitchell.janus.model.FirmwareRun
import io.github.troymitchell.janus.model.FirmwareRunner
import io.github.troymitchell.janus.model.FirmwareStep
import io.github.troymitchell.janus.model.FirmwareTarget
import io.github.troymitchell.janus.model.LinkException
import io.github.troymitchell.janus.model.LinkState
import io.github.troymitchell.janus.model.PhoneClock
import io.github.troymitchell.janus.model.SerialRadio
import io.github.troymitchell.janus.model.WatchAfter
import io.github.troymitchell.janus.model.WatchCenter
import io.github.troymitchell.janus.model.WatchLoan
import io.github.troymitchell.janus.model.WatchProgram
import kotlin.time.TimeSource
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Programs into the RAM of a watch: docs/architecture.md, "A program in RAM". What is said to the watch is the
 * library's business. Here is what the library cannot know: which file and which watch, whose radio it is,
 * and where the watch is found again after a restart.
 *
 * [scope] owns what is under way. [log] gets reasons: no address, and no key.
 */
class RamRunner internal constructor(
    private val scope: CoroutineScope,
    private val center: WatchCenter,
    private val loan: WatchLoan,
    private val radio: SerialRadio,
    private val clock: PhoneClock,
    private val log: (String) -> Unit,
    private val time: TimeSource,
    private val thread: () -> CoroutineDispatcher,
) : FirmwareRunner {
    constructor(
        scope: CoroutineScope,
        center: WatchCenter,
        loan: WatchLoan,
        radio: SerialRadio,
        clock: PhoneClock,
        log: (String) -> Unit,
    ) : this(scope, center, loan, radio, clock, log, TimeSource.Monotonic, ::scriptThread)

    private val runs = MutableStateFlow<FirmwareRun?>(null)
    override val run = runs.asStateFlow()

    /** Completes when the one that is under way shall come to an end. */
    private var stop = Job()
    private var work: Job? = null

    override suspend fun read(file: ByteArray): FirmwareFile {
        if (file.size > FirmwareFile.MOST_BYTES) return FirmwareFile.Refused(FirmwareFile.Why.TOO_LARGE)
        var said: Said? = null
        try {
            onThread { thread ->
                withEngine(thread) { js ->
                    coroutineScope { Host(this, time, file) { said = it }.install(js) }
                    js.run("import { describe } from 'firmware/start.js'; await describe();")
                }
            }
        } catch (e: QuickJsException) {
            // Such as one that needs more memory than there is
            log("a file that cannot be read: ${e.message}")
        }
        return said?.toFile(file) ?: FirmwareFile.Refused(FirmwareFile.Why.BROKEN)
    }

    private fun Said.toFile(file: ByteArray): FirmwareFile = when {
        what == "bad" && text("reason") == "not-a-zip" -> FirmwareFile.Refused(FirmwareFile.Why.NO_PACKAGE)

        what != "file" -> FirmwareFile.Refused(FirmwareFile.Why.BROKEN)

        text("kind") == null -> FirmwareFile.Refused(FirmwareFile.Why.NO_PACKAGE)

        text("kind") != "ram" -> FirmwareFile.Refused(FirmwareFile.Why.TO_INSTALL)

        else -> FirmwareFile.Program(
            program = when (text("program")) {
                "janus" -> WatchProgram.JANUS_OS
                "jbm" -> WatchProgram.BOOT_MANAGER
                else -> null
            },
            version = text("version"),
            model = text("model"),
            leavesFlash = flag("leavesFlash"),
            file = file,
        )
    }

    override fun targets(): Flow<List<FirmwareTarget>> =
        combine(center.watch, radio.programs().onStart { emit(emptyList()) }) { watch, around ->
            val known = watch?.takeIf { it.link is LinkState.Connected }?.identity?.id
            listOfNotNull(known?.let { FirmwareTarget(it, null, known = true) }) +
                around.filter { it.id != known }.map { FirmwareTarget(it.id, it.program, known = false) }
        }.distinctUntilChanged()

    @Synchronized
    override fun start(program: FirmwareFile.Program, target: FirmwareTarget) {
        if (work?.isActive == true) return
        val stop = Job().also { this.stop = it }
        runs.value = FirmwareRun(program, target, FirmwareStep.Connecting)
        work = scope.launch { step(FirmwareStep.Ended(carry(program, target, stop))) }
    }

    private suspend fun carry(program: FirmwareFile.Program, target: FirmwareTarget, stop: CompletableJob) = try {
        loan.borrow(target.id) { loan ->
            loan.recalled.invokeOnCompletion { stop.complete() }
            onThread { Passage(radio, clock, time, log, it, program, target, loan.key, ::step).go(stop) }
        }
    } catch (e: LinkException) {
        log("${e.problem}: ${e.message}")
        FirmwareEnd.Failed(FirmwareProblem.LOST, e.message, WatchAfter.UNKNOWN)
    } catch (e: QuickJsException) {
        log("the script failed: ${e.message}")
        FirmwareEnd.Failed(FirmwareProblem.FAILED, e.message, WatchAfter.UNKNOWN)
    }

    @Synchronized
    override fun stop() {
        stop.complete()
    }

    @Synchronized
    override fun dismiss() {
        if (runs.value?.step is FirmwareStep.Ended) runs.value = null
    }

    private fun step(step: FirmwareStep) = runs.update { it?.copy(step = step) }

    private suspend fun <T> onThread(work: suspend (CoroutineDispatcher) -> T): T {
        val thread = thread()
        try {
            return work(thread)
        } finally {
            (thread as? ExecutorCoroutineDispatcher)?.close()
        }
    }
}

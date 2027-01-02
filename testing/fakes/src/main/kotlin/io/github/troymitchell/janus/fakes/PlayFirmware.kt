// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.fakes

import io.github.troymitchell.janus.model.FirmwareEnd
import io.github.troymitchell.janus.model.FirmwareFile
import io.github.troymitchell.janus.model.FirmwareProblem
import io.github.troymitchell.janus.model.FirmwareRun
import io.github.troymitchell.janus.model.FirmwareRunner
import io.github.troymitchell.janus.model.FirmwareStep
import io.github.troymitchell.janus.model.FirmwareTarget
import io.github.troymitchell.janus.model.WatchAfter
import io.github.troymitchell.janus.model.WatchId
import io.github.troymitchell.janus.model.WatchProgram
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * A [FirmwareRunner] that plays for screens. Nothing goes on by itself: [step] is set by whoever shows it. Any file is
 * [file], and [around] are the watches.
 */
class PlayFirmware(
    var file: FirmwareFile = PROGRAM,
    around: List<FirmwareTarget> = listOf(KNOWN),
    step: FirmwareStep? = null,
) : FirmwareRunner {
    val around = MutableStateFlow(around)
    override val run = MutableStateFlow(step?.let { FirmwareRun(PROGRAM, around.firstOrNull() ?: NEAR, it) })

    /** How often the user has asked to stop. */
    var stops = 0
        private set

    override suspend fun read(file: ByteArray) = this.file

    override fun targets() = around

    override fun start(program: FirmwareFile.Program, target: FirmwareTarget) {
        if (run.value?.step.let { it == null || it is FirmwareStep.Ended }) {
            run.value = FirmwareRun(program, target, FirmwareStep.Connecting)
        }
    }

    fun step(step: FirmwareStep) = run.update { it?.copy(step = step) }

    override fun stop() {
        stops++
        step(FirmwareStep.Ended(STOPPED))
    }

    override fun dismiss() = run.update { it?.takeIf { run -> run.step !is FirmwareStep.Ended } }

    companion object {
        val PROGRAM =
            FirmwareFile.Program(WatchProgram.JANUS_OS, "0.0.9-1a2b3c4+ram", "HK10 Pro Max", true, ByteArray(0))

        /** Made to be installed, and in a package for RAM all the same. */
        val CHANGES =
            FirmwareFile.Program(WatchProgram.JANUS_OS, "0.0.9-1a2b3c4", "HK10 Pro Max", false, ByteArray(0))
        val KNOWN = FirmwareTarget(WatchId("play"), null, known = true)
        val NEAR = FirmwareTarget(WatchId("play:7B:E1"), WatchProgram.BOOT_MANAGER, known = false)
        val STOPPED = FirmwareEnd.Failed(FirmwareProblem.STOPPED, null, WatchAfter.JANUS_OS_AGAIN)

        /** The steps by name, as [PlayScene.named] has the watches. */
        fun named(now: Instant): Map<String, FirmwareStep> = mapOf(
            "connecting" to FirmwareStep.Connecting,
            "comparing" to FirmwareStep.Comparing("428613", now.plusSeconds(24), WatchProgram.JANUS_OS),
            "comparing-boot" to FirmwareStep.Comparing("428613", now.plusSeconds(24), WatchProgram.BOOT_MANAGER),
            "waiting" to FirmwareStep.Waiting,
            "restarting" to FirmwareStep.Restarting,
            "sending" to FirmwareStep.Sending(64),
            "starting" to FirmwareStep.Starting,
            "returning" to FirmwareStep.Returning,
            "runs" to FirmwareStep.Ended(FirmwareEnd.Runs(WatchProgram.JANUS_OS, "0.0.9-1a2b3c4+ram", sent = true)),
            "runs-another" to
                FirmwareStep.Ended(FirmwareEnd.Runs(WatchProgram.JANUS_OS, "0.0.1", sent = false)),
            "silent" to FirmwareStep.Ended(FirmwareEnd.Silent),
            "stopped" to FirmwareStep.Ended(STOPPED),
            "refused" to FirmwareStep.Ended(
                FirmwareEnd.Failed(FirmwareProblem.REFUSED, "number-refused", WatchAfter.AS_BEFORE),
            ),
            "busy" to FirmwareStep.Ended(
                FirmwareEnd.Failed(FirmwareProblem.BUSY, "watch-busy", WatchAfter.AS_BEFORE),
            ),
            "not-taken" to FirmwareStep.Ended(
                FirmwareEnd.Failed(FirmwareProblem.NOT_TAKEN, "package-not-taken (9)", WatchAfter.IN_MENU),
            ),
            "old-helper" to FirmwareStep.Ended(
                FirmwareEnd.Failed(FirmwareProblem.OLD_BOOT_MANAGER, "jbm-behind", WatchAfter.JANUS_OS_AGAIN),
            ),
            "other-helper" to FirmwareStep.Ended(
                FirmwareEnd.Failed(FirmwareProblem.OTHER_BOOT_MANAGER, "jbm-foreign", WatchAfter.AS_BEFORE),
            ),
            "battery-low" to FirmwareStep.Ended(
                FirmwareEnd.Failed(FirmwareProblem.BATTERY_LOW, "stock-battery-low (79)", WatchAfter.AS_BEFORE),
            ),
            "in-ram" to FirmwareStep.Ended(
                FirmwareEnd.Failed(FirmwareProblem.BOOT_MANAGER_IN_RAM, "jbm-in-ram", WatchAfter.IN_MENU),
            ),
            "stays-on" to FirmwareStep.Ended(
                FirmwareEnd.Failed(FirmwareProblem.NOT_POWERED_OFF, "not-powered-off", WatchAfter.IN_MENU),
            ),
            "old-key" to FirmwareStep.Ended(
                FirmwareEnd.Failed(FirmwareProblem.OLD_KEY, "disconnected, status 5", WatchAfter.AS_BEFORE),
            ),
        )
    }
}

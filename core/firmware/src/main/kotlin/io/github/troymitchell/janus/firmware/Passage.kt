// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.firmware

import io.github.troymitchell.janus.model.FirmwareEnd
import io.github.troymitchell.janus.model.FirmwareFile
import io.github.troymitchell.janus.model.FirmwareProblem
import io.github.troymitchell.janus.model.FirmwareStep
import io.github.troymitchell.janus.model.FirmwareTarget
import io.github.troymitchell.janus.model.LinkException
import io.github.troymitchell.janus.model.PacketPipe
import io.github.troymitchell.janus.model.PhoneClock
import io.github.troymitchell.janus.model.Problem
import io.github.troymitchell.janus.model.SerialKey
import io.github.troymitchell.janus.model.SerialRadio
import io.github.troymitchell.janus.model.WatchAfter
import io.github.troymitchell.janus.model.WatchProgram
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One program on its way to one watch. The script says what is done and when it is over, and this gives it the
 * watch: found, connected, and found again after each restart. All of it is on [thread], the script's, so that
 * nothing here happens at the same time as anything else.
 */
internal class Passage(
    private val radio: SerialRadio,
    private val clock: PhoneClock,
    private val time: TimeSource,
    private val log: (String) -> Unit,
    private val thread: CoroutineDispatcher,
    private val program: FirmwareFile.Program,
    target: FirmwareTarget,
    private val key: SerialKey?,
    private val show: (FirmwareStep) -> Unit,
) {
    private val start = target.program ?: WatchProgram.JANUS_OS
    private val finder = Finder(target.id, start).apply {
        key?.bootAddress?.let { knows(WatchProgram.BOOT_MANAGER, radio.idOf(it)) }
    }
    private val end = CompletableDeferred<FirmwareEnd>()

    /** What answered the last connection. */
    private var answers = start

    /** Until its end, which comes soon once [stop] is complete. */
    suspend fun go(stop: Job): FirmwareEnd = withEngine(thread) { js ->
        coroutineScope {
            val host = Host(this, time, program.file, key, ::hear)
            val link = Link(this, host)
            host.link = link
            launch {
                stop.join()
                host.stop()
            }
            launch {
                try {
                    end.await()
                } finally {
                    link.disconnect()
                    host.end()
                }
            }
            link.begin()
            host.install(js)
            js.run("import { load } from 'firmware/start.js'; await load();")
            // The script does not come to its end before ours
            end.await().also { coroutineContext.cancelChildren() }
        }
    }

    /** What the library says of what it does: docs/library.md of janus-webota, "In an engine with a host around it". */
    private fun hear(said: Said) {
        when (said.what) {
            "progress" -> when (said.text("what")) {
                "connect" -> show(FirmwareStep.Connecting)

                "restart" -> show(FirmwareStep.Restarting)

                "prepare", "send" -> show(FirmwareStep.Sending(said.number("percent") ?: 0))

                "return" -> show(FirmwareStep.Returning)

                "start" -> {
                    finder.sent()
                    show(FirmwareStep.Starting)
                }
            }

            "busy" -> show(FirmwareStep.Waiting)

            "number" -> show(
                FirmwareStep.Comparing(
                    said.text("digits").orEmpty(),
                    clock.now().plusSeconds(said.number("seconds")?.toLong() ?: 0),
                    answers,
                ),
            )

            "result" -> ended(said, said.part("why"))
        }
    }

    private fun ended(said: Said, why: Said?) {
        val runs = when (said.text("now")) {
            "janus" -> WatchProgram.JANUS_OS
            "jbm" -> WatchProgram.BOOT_MANAGER
            else -> null
        }
        val reason = why?.text("reason")
        if (reason == null || reason in AFTER_ALL) {
            val end = runs?.let { FirmwareEnd.Runs(it, said.text("version"), sent = reason == null) }
            this.end.complete(end ?: FirmwareEnd.Silent)
            return
        }
        val after = when {
            said.flag("begun") != true -> WatchAfter.AS_BEFORE
            runs == WatchProgram.JANUS_OS -> WatchAfter.JANUS_OS_AGAIN
            runs == WatchProgram.BOOT_MANAGER -> WatchAfter.IN_MENU
            else -> WatchAfter.UNKNOWN
        }
        fail(problem(reason) ?: FirmwareProblem.FAILED, why.detail(), after)
    }

    private fun fail(problem: FirmwareProblem, detail: String?, watch: WatchAfter) {
        log("not run: $problem, $detail")
        end.complete(FirmwareEnd.Failed(problem, detail, watch))
    }

    /** The one connection, given to the script as up, bytes and gone, in this order each time. */
    private inner class Link(private val scope: CoroutineScope, private val host: Host) : Host.Link {
        private var connecting: Job? = null
        private var pipe: PacketPipe? = null
        private var reading: Job? = null

        private var wasUp = false

        /** The first contact, which has to come soon: the user is there and waits. */
        fun begin() {
            connecting = scope.launch {
                withTimeoutOrNull(FIRST) { connect(start) }
                    ?: fail(FirmwareProblem.NOT_REACHED, null, WatchAfter.AS_BEFORE)
            }
        }

        override fun reconnect(program: String) {
            connecting?.cancel()
            // For as long as it takes. The script knows when it was too long
            connecting = scope.launch {
                connect(if (program == "jbm") WatchProgram.BOOT_MANAGER else WatchProgram.JANUS_OS)
            }
        }

        private suspend fun connect(wanted: WatchProgram) {
            pipe?.close()
            reading?.join()
            var refused = 0
            while (true) {
                val found = finder.find(radio.programs(), wanted)
                finder.tries(found.id)
                try {
                    val new = radio.open(found.id)
                    finder.reached(found)
                    answers = found.program
                    pipe = new
                    wasUp = true
                    // The library knows the programs by these names
                    host.up(found.program.advertised, new.packetSize)
                    reading = scope.launch { read(new) }
                    return
                } catch (e: LinkException) {
                    log("not connected: ${e.problem}, ${e.message}")
                    if (e.problem == Problem.KEY_REFUSED && ++refused == REFUSALS) {
                        val now = when {
                            !wasUp -> WatchAfter.AS_BEFORE
                            found.program == WatchProgram.BOOT_MANAGER -> WatchAfter.IN_MENU
                            else -> WatchAfter.UNKNOWN
                        }
                        return fail(FirmwareProblem.OLD_KEY, e.message, now)
                    }
                    delay(AGAIN)
                }
            }
        }

        private suspend fun read(pipe: PacketPipe) {
            try {
                pipe.incoming.collect(host::came)
            } catch (e: LinkException) {
                log("the connection has ended: ${e.message}")
            } finally {
                pipe.close()
                host.gone()
            }
        }

        override suspend fun send(packet: ByteArray) = checkNotNull(pipe) { "not connected" }.send(packet)

        override fun disconnect() {
            connecting?.cancel()
            pipe?.close()
        }
    }

    private companion object {
        /** A watch that was just connected needs a moment before it can be found again. */
        val FIRST = 40.seconds

        /** A system that drops a key the watch refuses gets through with the next attempt. Others never do. */
        const val REFUSALS = 3

        /** Between two attempts. Android refuses an app that looks around too often. */
        val AGAIN = 3.seconds
    }
}

/** The library's reasons that say what became of a program that was sent whole. The end has them, and no problem. */
internal val AFTER_ALL = setOf("ram-silent", "other-version")

/** The library's name for a reason, the watch's own number for it, and its own words. */
internal fun Said.detail() =
    listOfNotNull(text("reason"), number("code")?.let { "($it)" }, text("text")).joinToString(" ")

/**
 * The library's reasons (webota/lib/reasons.js) in the words of the model. Null: not here yet, as after a new version of
 * the library, and `ReasonsTest` says so. One for which there is nothing better to say is [FirmwareProblem.FAILED] on
 * purpose, and its name is on the page beside it.
 */
internal fun problem(reason: String): FirmwareProblem? = when (reason) {
    "stopped", "aborted", "watch-stopped" -> FirmwareProblem.STOPPED

    "number-refused" -> FirmwareProblem.REFUSED

    "number-nobody" -> FirmwareProblem.NOBODY

    "watch-busy", "not-at-menu", "checking", "jbm-starting" -> FirmwareProblem.BUSY

    "not-back", "connect-failed" -> FirmwareProblem.NOT_REACHED

    "link-gone", "link-failed", "not-connected", "no-answer" -> FirmwareProblem.LOST

    "package-model", "wrong-watch" -> FirmwareProblem.OTHER_MODEL

    "no-ram-load" -> FirmwareProblem.NOT_OFFERED

    // Of what is to be installed, which the app does not ask for yet. They have words because the user can help it
    "jbm-behind" -> FirmwareProblem.OLD_BOOT_MANAGER

    "jbm-foreign" -> FirmwareProblem.OTHER_BOOT_MANAGER

    "stock-battery-low" -> FirmwareProblem.BATTERY_LOW

    "jbm-in-ram" -> FirmwareProblem.BOOT_MANAGER_IN_RAM

    "not-powered-off" -> FirmwareProblem.NOT_POWERED_OFF

    "package-refused", "start-refused", "image-refused", "image-bad", "packet-refused", "end-refused",
    "package-not-taken",
    -> FirmwareProblem.NOT_TAKEN

    "in-between", "session-version", "not-trusted", "another-watch" -> FirmwareProblem.NOT_TRUSTED

    // The watch did or said something else than it should
    "link-changed", "bad-answer", "restart-refused", "button-refused", "number-needed", "no-screen", "screen-missing",
    "screen-other", "watch-failed", "watch-said", "came-broken", "menu-asked", "menu-keys", "janus-damaged",
    "failed-trials", "not-installed", "not-jbm", "not-janus", "busy", "no-such-action",
    -> FirmwareProblem.FAILED

    // The file, which was read before, and the word of the user, which was asked for before
    "not-a-zip", "zip-broken", "zip-method", "no-control-packet", "no-image", "bad-image", "bad-sys", "no-package",
    "package-kind", "package-unchecked", "fit-unknown",
    -> FirmwareProblem.FAILED

    // Never said of a program for the RAM, but of what is written to a watch or read from it, and by a browser
    "table-unknown", "not-stock", "at-menu", "not-taken-over", "taken-over", "flash-unknown", "flash-unreadable",
    "jbm-too-old", "needs-sys", "other-watch", "model-missing", "package-model-missing", "package-not-linked",
    "not-agreed", "charger", "battery-unknown", "battery-low", "original-bad", "tables-bad", "tables-broken",
    "backup-refused", "page-bad", "read-failed", "pages-missing", "file-not-written", "not-a-backup", "manifest-bad",
    "download-failed", "package-altered", "named-other", "named-unknown", "model-other", "model-unknown",
    "connect-taken", "pick-again", "jbm-stayed", "jbm-newest", "jbm-unknown",
    -> FirmwareProblem.FAILED

    else -> null
}

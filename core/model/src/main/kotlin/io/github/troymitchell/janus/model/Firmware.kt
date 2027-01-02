// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.model

import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Runs a program from a file in the RAM of a watch: docs/architecture.md, "A program in RAM". For whoever has the
 * developer options on.
 *
 * Nothing here throws for what a file or a watch is like. What is under way belongs to the process and not to a page.
 */
interface FirmwareRunner {
    /** What is under way, or how the last one has ended. Null before the first one and after [dismiss]. */
    val run: StateFlow<FirmwareRun?>

    /** What the file is. */
    suspend fun read(file: ByteArray): FirmwareFile

    /** The watches it could run on: the known one if it is connected, then those around. Looks while collected. */
    fun targets(): Flow<List<FirmwareTarget>>

    /** Send it and have it run. Does nothing while another one is under way. */
    fun start(program: FirmwareFile.Program, target: FirmwareTarget)

    /** Give up. The watch is brought back to where it was as far as that goes, which takes a while. */
    fun stop()

    /** The user has seen the end. Does nothing before it. */
    fun dismiss()
}

sealed interface FirmwareFile {
    /** One that can run from RAM. What it does not say is null. */
    class Program(
        val program: WatchProgram?,
        val version: String?,
        /** The watch it was made for, by its name. One that nobody has a name for by what the package calls it. */
        val model: String?,
        /**
         * Whether the flash of the watch stays as it is while this runs. False for a JanusOS that is made to be
         * installed: it saves settings, and may change what is installed. Null if nobody can tell.
         */
        val leavesFlash: Boolean?,
        val file: ByteArray,
    ) : FirmwareFile

    data class Refused(val why: Why) : FirmwareFile

    enum class Why {
        /** No package at all. */
        NO_PACKAGE,

        /** A package, but not all of it, or not as it was made. */
        BROKEN,

        /** One to be installed. The web page does that. */
        TO_INSTALL,

        /** More than any watch has room for. */
        TOO_LARGE,
    }

    companion object {
        /** A watch has less RAM than this. Nobody needs to read more of a file. */
        const val MOST_BYTES = 16 * 1024 * 1024
    }
}

data class FirmwareTarget(
    val id: WatchId,
    /** Null: the known watch, whose name is known better. */
    val program: WatchProgram?,
    /** Connected now and paired with this phone. It asks nothing. */
    val known: Boolean,
)

data class FirmwareRun(
    val program: FirmwareFile.Program,
    val target: FirmwareTarget,
    val step: FirmwareStep,
)

sealed interface FirmwareStep {
    /** Looking for the watch, and asking it who may connect. */
    data object Connecting : FirmwareStep

    /** The watch is busy with something else, and is waited for. */
    data object Waiting : FirmwareStep

    /**
     * Both show [number], six digits. The user allows it on the watch until [until]. [by] is the program of the watch
     * that asks: the screen may be dark to the boot manager, which takes the watch's two keys for a yes as well.
     */
    data class Comparing(val number: String, val until: Instant, val by: WatchProgram) : FirmwareStep

    /** The watch goes from JanusOS to its boot manager. */
    data object Restarting : FirmwareStep

    data class Sending(val percent: Int) : FirmwareStep

    /** All of it is there. Waiting for a program to answer. */
    data object Starting : FirmwareStep

    /** Given up or failed. The watch is brought back. */
    data object Returning : FirmwareStep

    data class Ended(val end: FirmwareEnd) : FirmwareStep
}

sealed interface FirmwareEnd {
    /** What answers now. [sent] is false if it is not what was in the file. */
    data class Runs(val program: WatchProgram, val version: String?, val sent: Boolean) : FirmwareEnd

    /** All of it was sent, and nothing that has proven to be the watch answers. */
    data object Silent : FirmwareEnd

    data class Failed(
        val problem: FirmwareProblem,
        /** More about it for a developer: a name for the reason, or the watch's own words. Never translated. */
        val detail: String?,
        val watch: WatchAfter,
    ) : FirmwareEnd
}

enum class FirmwareProblem {
    /** By the user, here. */
    STOPPED,

    /** By the user, on the watch. */
    REFUSED,

    /** Nobody answered on the watch. */
    NOBODY,

    /** The watch does something else, and cannot ask its user or take a program now. */
    BUSY,

    /** The watch was not there, or did not come back. */
    NOT_REACHED,

    /**
     * The phone has a key for where the watch answers, and what runs there does not know it, as a program from before
     * 0.0.1 or somebody else's. The phone's system then ends each connection by itself, until the user removes that
     * watch in its settings.
     */
    OLD_KEY,

    /** The connection ended in the middle. */
    LOST,

    /** The program is made for another model. */
    OTHER_MODEL,

    /** The boot manager on the watch takes no program into the RAM. */
    NOT_OFFERED,

    /**
     * The boot manager on the watch is from before 0.0.1, and JanusOS is not installed through it. The web page brings
     * a new one, once. The app does not. A program for the RAM goes through the old one too.
     */
    OLD_BOOT_MANAGER,

    /**
     * The boot manager on the watch is one for watches with another screen: it stays dark here, and nothing is installed
     * through it. The web page puts the watch's own firmware back and then brings the right one. The app does not. A
     * program for the RAM goes through the wrong one too.
     */
    OTHER_BOOT_MANAGER,

    /**
     * The firmware of the watch's maker takes nothing on so little charge. It does not say how much there is. The app
     * sends nothing to that firmware: the words are there for when the library says it.
     */
    BATTERY_LOW,

    /** The boot manager that answers was itself loaded into the RAM, and the one that is installed is another. */
    BOOT_MANAGER_IN_RAM,

    /** Somebody wanted to turn the watch off, and it stays on: it might not turn on again. */
    NOT_POWERED_OFF,

    /** The watch does not take this program. */
    NOT_TAKEN,

    /** The other side is not the watch it was, or somebody is in between. */
    NOT_TRUSTED,
    FAILED,
}

/** How the watch is after it did not work. */
enum class WatchAfter {
    /** Nothing was done to it. */
    AS_BEFORE,

    /** JanusOS was running before, and does again. */
    JANUS_OS_AGAIN,

    /** In the menu of its boot manager, which waits for its user. */
    IN_MENU,

    /** A restart brings back what is installed. */
    UNKNOWN,
}

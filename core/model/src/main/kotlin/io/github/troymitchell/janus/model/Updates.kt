// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.model

import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Whether there is a newer version of this app, and of what runs on the known watch: docs/architecture.md, "Updates".
 * It only looks. Nothing is downloaded or installed here.
 *
 * Nothing here throws. A look belongs to the process and not to a page.
 */
interface Updates {
    val state: StateFlow<UpdateState>

    /**
     * Look now, as the user wants it, whatever [AppSettings.looksForUpdates] says. Returns at once, and [state] says how
     * it goes. Does nothing while a look is under way.
     */
    fun look()

    /**
     * What a notification has still to tell: each version of each program once. Nothing of a group for which
     * [AppSettings.looksForUpdates] is off, and nothing as long as nobody can be told of anything.
     */
    val untold: Flow<Set<NewVersion>>

    /** These are told. Returns once that is kept: who shows the notification after it never tells of a version twice. */
    suspend fun told(versions: Set<NewVersion>)

    /**
     * What is newer, and what the user has not seen on the page yet: each version of each program once, whether told of
     * or not, and whatever [AppSettings.looksForUpdates] says.
     */
    val unseen: Flow<Set<NewVersion>>

    /** The user has these before them on the page, and need not be told of them any more either. */
    suspend fun seen(versions: Set<NewVersion>)
}

/** What somebody brings up to date in one go. Each has its own page, its own switch and its own notification. */
enum class UpdateGroup {
    /** This app, by the phone alone. */
    APP,

    /** What runs on the watch, by the page that installs it. */
    WATCH,
}

/** What is released by itself. In this order somebody brings them up to date: JanusOS may need a newer boot manager. */
enum class Program(val group: UpdateGroup) {
    APP(UpdateGroup.APP),

    /** JBM. To users it is the setup helper. */
    BOOT_MANAGER(UpdateGroup.WATCH),
    JANUS_OS(UpdateGroup.WATCH),
}

data class NewVersion(val program: Program, val version: String)

data class UpdateState(
    /** Always all of [Program]. */
    val programs: Map<Program, ProgramState>,
    val look: LookState = LookState.Idle,
    /** When the last look began that has come to an end, whatever it brought. Null: there was none. */
    val lookedAt: Instant? = null,
    /** Of when [programs] is: the last time that a list was read, perhaps long before [lookedAt]. Null: never. */
    val readAt: Instant? = null,
)

data class ProgramState(
    /**
     * The version in use, as the program says it itself: 0.0.2, or 0.0.2-1a2b3c4 for a build before it. Of the watch it
     * is the last word, also while it is away. Null: it has not said it, or there is no watch.
     */
    val installed: String?,
    /** The newest release that is no pre-release. It may be there while [standing] is not known. Null: none is known. */
    val newest: Release?,
    val standing: Standing,
    /** Where a browser finds it, and more than the app knows. Always there, also if nothing is known. */
    val page: String,
)

/** How the version in use stands to the newest release. */
sealed interface Standing {
    /** [ProgramState.newest] is newer. */
    data object Behind : Standing

    /** There is none that is newer. */
    data object Newest : Standing

    /** Nobody can tell, and never say that it is the newest then. */
    data class NotKnown(val why: Unknown) : Standing
}

enum class Unknown {
    /** Nobody has looked yet. */
    NOT_LOOKED,

    /** Somebody has looked, and no list was ever read: [LookState.Failed]. */
    LOOK_FAILED,

    /** The list has a form that only a newer version of this app can read. [ProgramState.page] of the app has one. */
    APP_TOO_OLD,

    /** No watch is known. */
    NO_WATCH,

    /**
     * The watch has not said this version. No JanusOS before 0.0.2 says that of its boot manager. The page can look,
     * once the watch is connected there.
     */
    NOT_SAID,

    /** The watch or the app says something that is no version. */
    NOT_READABLE,

    /** The list has nothing for a watch of this name. */
    WATCH_NOT_LISTED,

    /** The list has no release of this program that is no pre-release, or none for this watch. */
    NO_RELEASE,
}

data class Release(
    /** Three numbers, such as 0.0.2. */
    val version: String,
    val date: LocalDate,
    /** What is new in it. Null: the list does not say, as of this app. */
    val changes: Changes?,
)

/** One line for each change, in the words of who made the release. */
data class Changes(val english: List<String>, val chinese: List<String>)

sealed interface LookState {
    data object Idle : LookState

    data object Running : LookState

    /** The last look brought nothing. What was read before still counts, with its [UpdateState.readAt]. */
    data class Failed(val problem: LookProblem) : LookState
}

enum class LookProblem {
    /** The address was not reached, or the connection was lost on the way. */
    NO_NETWORK,

    /** Something has answered, and it was no list: a page that wants somebody to log in, an error, half a file. */
    NO_LIST,

    /** Anything else. The log has more. */
    FAILED,
}

/** The only thing that this app asks of the network: the list of all releases. platform:updates does it. */
interface ReleaseSource {
    /**
     * Throws nothing for what networks are like, and comes to an end by itself in less than a minute. Ends at once with
     * the coroutine that has called it.
     */
    suspend fun fetch(): Fetched
}

sealed interface Fetched {
    /** What was at the address. Nobody has looked yet whether it is a list. */
    class Answer(val bytes: ByteArray) : Fetched

    data class Failed(val problem: LookProblem) : Fetched
}

/** What is remembered of the looks between two starts of the app. */
data class KnownUpdates(
    /** The last list that could be read, as it came. */
    val list: String? = null,
    val readAt: Instant? = null,
    val lookedAt: Instant? = null,
    /** What was wrong with the last look. Null: nothing. */
    val problem: LookProblem? = null,
    /** The last list that came was of this format, which was too new to be read. Null: it was read. */
    val newerFormat: Int? = null,
    val told: Set<NewVersion> = emptySet(),
    val seen: Set<NewVersion> = emptySet(),
)

/** A platform keeps it (platform:storage). */
interface UpdateStore {
    /** With nothing in it if there is nothing, or if it cannot be read. */
    suspend fun load(): KnownUpdates

    suspend fun save(updates: KnownUpdates)
}

// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.updates

import io.github.troymitchell.janus.model.AppSettings
import io.github.troymitchell.janus.model.Fetched
import io.github.troymitchell.janus.model.KnownUpdates
import io.github.troymitchell.janus.model.LookProblem
import io.github.troymitchell.janus.model.LookState
import io.github.troymitchell.janus.model.NewVersion
import io.github.troymitchell.janus.model.PhoneClock
import io.github.troymitchell.janus.model.Program
import io.github.troymitchell.janus.model.ProgramState
import io.github.troymitchell.janus.model.ReleaseSource
import io.github.troymitchell.janus.model.Standing
import io.github.troymitchell.janus.model.Unknown
import io.github.troymitchell.janus.model.UpdateGroup
import io.github.troymitchell.janus.model.UpdateState
import io.github.troymitchell.janus.model.UpdateStore
import io.github.troymitchell.janus.model.Updates
import io.github.troymitchell.janus.model.WatchIdentity
import java.io.IOException
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Looks into the list of releases and compares: docs/architecture.md, "Updates".
 *
 * [app] is the version of this app, and [watch] the known watch, also while it is away. [log] gets why a look brought
 * nothing.
 */
class LiveUpdates(
    private val scope: CoroutineScope,
    private val releases: ReleaseSource,
    private val store: UpdateStore,
    private val settings: AppSettings,
    private val clock: PhoneClock,
    app: String,
    watch: Flow<WatchIdentity?>,
    private val log: (String) -> Unit = {},
) : Updates {
    /** What is kept, the list in it as it reads, and whether somebody is looking for a new one. */
    private data class Own(
        val known: KnownUpdates = KnownUpdates(),
        val list: ReleaseList? = null,
        val looking: Boolean = false,
    )

    private val own = MutableStateFlow(Own())
    private val shown = MutableStateFlow(stateOf(Own(), app, null))
    private val loaded = CompletableDeferred<Unit>()
    private val ready = CompletableDeferred<Unit>()

    /** One writes at a time, so that the store has the last of them in the end. */
    private val writing = Mutex()

    override val state: StateFlow<UpdateState> = shown.asStateFlow()

    /** The groups whose switch is on. */
    private val wanted: Flow<Set<UpdateGroup>> = UpdateGroup.entries
        .map { group -> settings.looksForUpdates(group).map { if (it) setOf(group) else emptySet() } }
        .let { switches -> combine(switches) { on -> on.flatMap { it }.toSet() } }

    override val untold: Flow<Set<NewVersion>> =
        combine(wanted, shown, own) { wanted, state, own ->
            (state.newVersions() - own.known.told).filter { it.program.group in wanted }.toSet()
        }.distinctUntilChanged()

    override val unseen: Flow<Set<NewVersion>> =
        combine(shown, own) { state, own -> state.newVersions() - own.known.seen }.distinctUntilChanged()

    init {
        // What a switch was at the start is no wish of now
        for (group in UpdateGroup.entries) {
            scope.launch {
                settings.looksForUpdates(group).distinctUntilChanged().drop(1).collect { if (it) look(byHand = false) }
            }
        }
        scope.launch {
            val known = store.load()
            // A list that an older version of this app could read this one can as well, unless the file is damaged
            own.value = Own(known, (known.list?.let(ReleaseList::read) as? Reading.Read)?.list)
            loaded.complete(Unit)
            combine(own, watch.distinctUntilChanged()) { own, watch -> stateOf(own, app, watch) }.collect {
                shown.value = it
                ready.complete(Unit)
            }
        }
    }

    /** Wait until [state] has what was read before this start of the app. */
    suspend fun awaitReady() = ready.await()

    override fun look() {
        scope.launch { look(byHand = true) }
    }

    /** The user has opened the app. Looks if they want that, and if a day has passed since the last look. */
    fun opened() = lookNowAndThen()

    /** The known watch is connected, perhaps with another version than before. The same as [opened]. */
    fun watchConnected() = lookNowAndThen()

    private fun lookNowAndThen() {
        scope.launch { if (wanted.first().isNotEmpty()) look(byHand = false) }
    }

    private suspend fun look(byHand: Boolean) {
        loaded.await()
        val now = clock.now()

        fun Own.mayLook() = !looking && (byHand || known.isDue(now))
        if (!own.getAndUpdate { if (it.mayLook()) it.copy(looking = true) else it }.mayLook()) return
        // Before anything else: also a process that ends in the middle has looked
        writing.withLock { save(own.value.known.copy(lookedAt = now, problem = LookProblem.FAILED)) }
        val answer = releases.fetch()
        val text = (answer as? Fetched.Answer)?.bytes?.decode()
        val reading = text?.let(ReleaseList::read)
        change { before ->
            val looked = before.known.copy(lookedAt = now, problem = null)
            when (reading) {
                is Reading.Read ->
                    Own(looked.copy(list = text, readAt = now, newerFormat = null), reading.list)

                // What was read before stays, for the day that the list can be read again. Until then it does not count
                is Reading.TooNew -> Own(looked.copy(newerFormat = reading.format), before.list)

                else -> Own(
                    looked.copy(problem = (answer as? Fetched.Failed)?.problem ?: LookProblem.NO_LIST),
                    before.list,
                )
            }
        }
        log(
            when (reading) {
                is Reading.Read -> "looked for updates"
                is Reading.TooNew -> "looked for updates: a list of format ${reading.format}"
                is Reading.Broken -> "looked for updates: no list, ${reading.what}"
                null -> "looked for updates: ${own.value.known.problem}"
            },
        )
    }

    override suspend fun told(versions: Set<NewVersion>) {
        loaded.await()
        change { it.copy(known = it.known.copy(told = it.known.told + versions)) }
    }

    override suspend fun seen(versions: Set<NewVersion>) {
        loaded.await()
        change { it.copy(known = it.known.copy(told = it.known.told + versions, seen = it.known.seen + versions)) }
    }

    private suspend fun change(change: (Own) -> Own) = writing.withLock { save(own.updateAndGet(change).known) }

    /** A phone without room for it goes on with what it has in memory. */
    private suspend fun save(known: KnownUpdates) = try {
        store.save(known)
    } catch (e: IOException) {
        log("not kept what is known of updates: ${e.javaClass.simpleName}")
    }

    private companion object {
        /** Between two looks that nobody has asked for by hand. */
        val PAUSE: Duration = Duration.ofHours(24)

        /**
         * By the clock on the wall, as a phone sleeps for most of a day. If the clock was put back the last look lies
         * ahead: up to a day it is waited for as any other, and one that lies further ahead does not count.
         */
        fun KnownUpdates.isDue(now: Instant) = lookedAt?.let { Duration.between(it, now).abs() > PAUSE } ?: true

        fun stateOf(own: Own, app: String, watch: WatchIdentity?): UpdateState {
            val known = own.known
            val without = when {
                known.newerFormat.let { it != null && it > ReleaseList.FORMAT } -> Unknown.APP_TOO_OLD
                own.list != null -> null
                known.problem != null -> Unknown.LOOK_FAILED
                else -> Unknown.NOT_LOOKED
            }
            // A list that does not count any more says nothing at all
            val list = own.list?.takeIf { without == null }
            return UpdateState(
                programs = Program.entries.associateWith { program ->
                    if (program ==
                        Program.APP
                    ) {
                        appState(list, app, without)
                    } else {
                        watchState(program, list, watch, without)
                    }
                },
                look = when {
                    own.looking -> LookState.Running
                    else -> known.problem?.let(LookState::Failed) ?: LookState.Idle
                },
                lookedAt = known.lookedAt,
                readAt = known.readAt.takeIf { own.list != null },
            )
        }

        private fun UpdateState.newVersions(): Set<NewVersion> = programs.mapNotNull { (program, state) ->
            state.newest?.takeIf { state.standing == Standing.Behind }?.let { NewVersion(program, it.version) }
        }.toSet()
    }
}

/** Null: it is no text, and so no list. */
private fun ByteArray.decode(): String? = try {
    decodeToString(throwOnInvalidSequence = true)
} catch (_: CharacterCodingException) {
    null
}

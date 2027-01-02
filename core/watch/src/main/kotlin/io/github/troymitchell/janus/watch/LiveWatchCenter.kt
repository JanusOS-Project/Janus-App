// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.watch

import io.github.troymitchell.janus.model.Ability
import io.github.troymitchell.janus.model.FoundWatch
import io.github.troymitchell.janus.model.HistoryStore
import io.github.troymitchell.janus.model.KnownWatch
import io.github.troymitchell.janus.model.KnownWatchStore
import io.github.troymitchell.janus.model.LinkException
import io.github.troymitchell.janus.model.LinkState
import io.github.troymitchell.janus.model.Loan
import io.github.troymitchell.janus.model.Outcome
import io.github.troymitchell.janus.model.PairingStep
import io.github.troymitchell.janus.model.PhoneClock
import io.github.troymitchell.janus.model.PhoneLanguage
import io.github.troymitchell.janus.model.Problem
import io.github.troymitchell.janus.model.Radio
import io.github.troymitchell.janus.model.RadioState
import io.github.troymitchell.janus.model.SerialKey
import io.github.troymitchell.janus.model.SettingsChange
import io.github.troymitchell.janus.model.SyncState
import io.github.troymitchell.janus.model.WatchCenter
import io.github.troymitchell.janus.model.WatchDriver
import io.github.troymitchell.janus.model.WatchId
import io.github.troymitchell.janus.model.WatchLoan
import io.github.troymitchell.janus.model.WatchSession
import io.github.troymitchell.janus.model.WatchSnapshot
import java.time.Duration
import java.time.Instant
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toKotlinDuration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The connection to the one known watch: docs/architecture.md, "The life of a connection".
 *
 * One coroutine in [scope] takes the wishes one after the other and owns the work for the current
 * one. Nothing else opens or closes a pipe. [visible] says whether the user looks at the app, which
 * decides how much the watch has to tell. [log] gets why something ended: no health data, no address.
 */
class LiveWatchCenter(
    private val scope: CoroutineScope,
    private val bluetooth: Radio,
    private val driver: WatchDriver,
    private val history: HistoryStore,
    private val known: KnownWatchStore,
    private val clock: PhoneClock,
    private val language: PhoneLanguage,
    private val visible: StateFlow<Boolean>,
    private val log: (String) -> Unit = {},
) : WatchCenter,
    WatchLoan {
    private val snapshot = MutableStateFlow<WatchSnapshot?>(null)
    private val ringing = MutableStateFlow<Instant?>(null)
    private val ready = CompletableDeferred<Unit>()

    override val radio: StateFlow<RadioState> get() = bluetooth.state
    override val watch: StateFlow<WatchSnapshot?> = snapshot.asStateFlow()
    override val ringUntil: StateFlow<Instant?> = ringing.asStateFlow()

    private sealed interface Wish {
        class Keep(val on: Boolean) : Wish

        class Pair(val pairing: Pairing) : Wish

        class GiveUp(val pairing: Pairing) : Wish

        class Forget(val done: CompletableDeferred<Unit>) : Wish

        class Lend(val lending: Lending) : Wish
    }

    private class Lending(val id: WatchId?) : Loan {
        @Volatile
        override var key: SerialKey? = null
        override val recalled = Job()

        /** The radio is the borrower's. */
        val given = Job()

        /** The borrower uses it no more. */
        val over = Job()

        /** The borrower is not asked any more. */
        val revoked = Job()
    }

    private class Pairing(val id: WatchId) {
        val steps = Channel<PairingStep>(Channel.UNLIMITED)

        /** The two know each other, and to give up changes nothing any more. */
        @Volatile
        var done = false

        fun end(step: PairingStep) {
            steps.trySend(step)
            steps.close()
        }
    }

    private val wishes = Channel<Wish>(Channel.UNLIMITED)

    /** The user wants it now, not when the waiting is over. */
    private val hurry = Channel<Unit>(Channel.CONFLATED)

    /** The watch that is connected. */
    private val attendance = MutableStateFlow<Attendance?>(null)

    /** Set before the work is cancelled: the watch shall forget the phone, not just be left. */
    @Volatile
    private var forgetting = false

    /**
     * The watch was lent since it was last connected. It may run a program that knows no phone, and after the next
     * restart know this one again.
     */
    private var strange = false

    init {
        scope.launch { own() }
        scope.launch {
            ringing.collectLatest { until ->
                if (until == null) return@collectLatest
                delay(Duration.between(clock.now(), until).toKotlinDuration())
                ringing.compareAndSet(until, null)
            }
        }
    }

    /** Wait until [watch] is known: before that null means "not read yet". */
    suspend fun awaitReady() = ready.await()

    override fun nearby(): Flow<List<FoundWatch>> = bluetooth.nearby()

    /**
     * Once the watch has answered to its first Hello it is the known one, and giving up has no effect
     * any more: both sides have the key.
     */
    override fun pair(id: WatchId): Flow<PairingStep> = flow {
        val pairing = Pairing(id)
        wishes.send(Wish.Pair(pairing))
        try {
            for (step in pairing.steps) emit(step)
        } finally {
            wishes.trySend(Wish.GiveUp(pairing))
        }
    }

    override suspend fun forget(): Outcome {
        val done = CompletableDeferred<Unit>()
        wishes.send(Wish.Forget(done))
        done.await()
        return Outcome.Done
    }

    override fun keepConnected(on: Boolean) {
        if (on) hurry.trySend(Unit)
        wishes.trySend(Wish.Keep(on))
    }

    override suspend fun <T> borrow(id: WatchId?, use: suspend (Loan) -> T): T {
        val lending = Lending(id)
        wishes.send(Wish.Lend(lending))
        try {
            lending.given.join()
            return coroutineScope {
                val work = async { use(lending) }
                lending.revoked.invokeOnCompletion { work.cancel() }
                try {
                    work.await()
                } catch (e: CancellationException) {
                    // It is the loan that is over, and not whoever borrows
                    coroutineContext.ensureActive()
                    throw LinkException(Problem.NOT_CONNECTED, "the radio was taken back", e)
                }
            }
        } finally {
            lending.over.complete()
        }
    }

    override suspend fun sync(): Outcome = withWatch { it.sync() }

    override suspend fun locate(on: Boolean): Outcome = withWatch {
        it.session.locate(if (on) LOCATE else Duration.ZERO)
        Outcome.Done
    }

    override suspend fun change(change: SettingsChange): Outcome = withWatch {
        it.change(change)
        Outcome.Done
    }

    override fun stopRinging() {
        ringing.value = null
    }

    private suspend fun withWatch(action: suspend (Attendance) -> Outcome): Outcome {
        val here = attendance.value
        if (here == null) {
            hurry.trySend(Unit)
            val blocked = snapshot.value?.link as? LinkState.Blocked
            return Outcome.Failed(blocked?.reason ?: Problem.NOT_CONNECTED)
        }
        return try {
            action(here)
        } catch (e: LinkException) {
            log("refused: ${e.message}")
            Outcome.Failed(e.problem)
        }
    }

    /** The owner. */
    private suspend fun own(): Unit = coroutineScope {
        snapshot.value = known.load()?.toSnapshot(clock.now())
        ready.complete(Unit)
        launch { remember() }
        var work = launch { resume() }
        var pairing: Pairing? = null
        var lending: Lending? = null

        // Whatever is done now. Who has the radio is asked for it first, as there may be a watch to bring back
        suspend fun end() {
            lending?.let {
                it.recalled.complete()
                withTimeoutOrNull(RECALL) { it.over.join() }
            }
            lending = null
            work.cancelAndJoin()
        }
        for (wish in wishes) {
            when (wish) {
                is Wish.Keep -> {
                    val link = snapshot.value?.link ?: continue
                    if (wish.on == (link != LinkState.Off) && pairing?.done != false) continue
                    end()
                    pairing.giveUp()
                    link(if (wish.on) LinkState.Searching(clock.now()) else LinkState.Off)
                    work = launch { resume() }
                }

                is Wish.Pair -> {
                    end()
                    pairing.giveUp()
                    pairing = wish.pairing
                    work = launch { pairAndKeep(wish.pairing) }
                }

                is Wish.GiveUp -> if (wish.pairing === pairing && !wish.pairing.done) {
                    work.cancelAndJoin()
                    pairing = null
                    work = launch { resume() }
                }

                is Wish.Forget -> {
                    forgetting = true
                    end()
                    forgetting = false
                    pairing.giveUp()
                    snapshot.value?.let { bluetooth.unpair(it.identity.id) }
                    snapshot.value = null
                    known.save(null)
                    work = launch { resume() }
                    wish.done.complete(Unit)
                }

                is Wish.Lend -> if (!wish.lending.over.isCompleted) {
                    // While there is somebody to ask
                    val key = wish.lending.id?.let { serialKey(it) }
                    end()
                    pairing.giveUp()
                    pairing = null
                    if (snapshot.value?.link != LinkState.Off) {
                        link(if (wish.lending.id == null) LinkState.WithBrowser else LinkState.Lent)
                    }
                    lending = wish.lending.also { it.key = key }
                    work = launch { lend(wish.lending) }
                }
            }
        }
    }

    /** Null if [id] is not the watch that is connected, or if it gives none. Then its user is asked on the watch. */
    private suspend fun serialKey(id: WatchId): SerialKey? {
        if (snapshot.value?.identity?.id != id) return null
        val session = attendance.value?.session ?: return null
        return try {
            withTimeoutOrNull(KEY) { session.serialKey() }
        } catch (e: LinkException) {
            log("no key for the serial service: ${e.message}")
            null
        }
    }

    private suspend fun lend(lending: Lending) {
        try {
            lending.given.complete()
            lending.over.join()
        } finally {
            lending.revoked.complete()
            withContext(NonCancellable) { lending.over.join() }
        }
        strange = true
        resume()
    }

    private fun Pairing?.giveUp() {
        if (this != null && !done) end(PairingStep.Failed(Problem.NOT_CONNECTED))
    }

    /** Go on with the known watch, if there is one and the user wants it. */
    private suspend fun resume() {
        val watch = snapshot.value ?: return
        if (watch.link != LinkState.Off) keep(watch.identity.id, null)
    }

    private suspend fun pairAndKeep(pairing: Pairing) {
        // The known watch, if there is one, is not connected meanwhile
        val again = snapshot.value?.identity?.id == pairing.id
        snapshot.value?.takeIf { it.link != LinkState.Off }?.let {
            link(if (again) LinkState.Connecting else LinkState.Searching(clock.now()))
        }
        pairing.steps.trySend(PairingStep.Connecting)
        val session = try {
            connect(pairing.id, mayPair = true) { pairing.steps.trySend(it) }
        } catch (e: LinkException) {
            log("pairing: ${e.problem}, ${e.message}")
            pairing.end(PairingStep.Failed(e.problem))
            pairing.done = true
            resume()
            return
        }
        pairing.done = true
        val before = snapshot.value?.takeIf { again }
        snapshot.value = (before ?: WatchSnapshot(session.identity, LinkState.Connecting))
        keep(pairing.id, session) { pairing.end(PairingStep.Paired(session.identity)) }
    }

    private suspend fun connect(
        id: WatchId,
        mayPair: Boolean,
        onStep: (PairingStep) -> Unit = {},
    ): WatchSession {
        val pipe = bluetooth.open(id, mayPair) { onStep(PairingStep.Comparing) }
        onStep(PairingStep.SettingUp)
        var opened = false
        try {
            return driver.open(pipe, id).also { opened = true }
        } finally {
            if (!opened) pipe.close()
        }
    }

    /** Keep a connection for as long as this runs, beginning with [first] if there is one. */
    private suspend fun keep(id: WatchId, first: WatchSession?, onReady: () -> Unit = {}): Nothing = coroutineScope {
        val backoff = Backoff()
        // Also if it is just being tried: nobody who looks waits for minutes after that has failed
        launch { opened().collect { backoff.reset() } }
        keep(id, first, backoff, onReady)
    }

    private suspend fun keep(id: WatchId, first: WatchSession?, backoff: Backoff, onReady: () -> Unit): Nothing {
        var searching = LinkState.Searching(clock.now())
        var session = first
        while (true) {
            // To look now and then whether a refused key is good again is nothing to show
            val quiet = snapshot.value?.link is LinkState.Blocked
            val problem = try {
                if (session == null) {
                    if (!quiet) link(searching)
                    awaitNearby(id, backoff)
                    if (!quiet) link(LinkState.Connecting)
                    session = connect(id, mayPair = false)
                }
                try {
                    stay(session, backoff, onReady)
                } finally {
                    session = null
                    searching = LinkState.Searching(clock.now())
                }
            } catch (e: LinkException) {
                log("${e.problem}: ${e.message}")
                e.problem
            }
            when (problem) {
                Problem.KEY_REFUSED, Problem.APP_TOO_OLD, Problem.WATCH_TOO_OLD -> {
                    link(LinkState.Blocked(problem))
                    if (!hurried(strange && problem == Problem.KEY_REFUSED)) continue
                    link(searching)
                    backoff.reset()
                }

                else -> {
                    if (!quiet) link(searching)
                    pause(backoff)
                }
            }
        }
    }

    /** The user opens the app, from now on. */
    private fun opened(): Flow<Unit> = visible.drop(1).filter { it }.map { }

    /** Wait for the user. With [look] the time or a look at the app is enough, which is no wish: false. */
    private suspend fun hurried(look: Boolean): Boolean {
        hurry.tryReceive()
        val wished = hurry.receiveAsFlow().map { true }
        if (!look) return wished.first()
        val looked = opened().map { false }
        return withTimeoutOrNull(LOOK) { merge(wished, looked).first() } ?: false
    }

    /** Bluetooth may go and come back meanwhile. Nobody waits longer for having waited for it. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun awaitNearby(id: WatchId, backoff: Backoff) {
        bluetooth.state.mapLatest { state ->
            if (state == RadioState.READY) bluetooth.awaitNearby(id, visible) else backoff.reset()
            state == RadioState.READY
        }.first { it }
    }

    private suspend fun pause(backoff: Backoff) {
        hurry.tryReceive()
        val hurried = withTimeoutOrNull(backoff.next()) {
            merge(
                hurry.receiveAsFlow(),
                opened(),
                bluetooth.state.drop(1).filter { it == RadioState.READY }.map { },
            ).first()
        }
        if (hurried != null) backoff.reset()
    }

    /** With the watch until the session ends, which throws a [LinkException]. */
    private suspend fun stay(session: WatchSession, backoff: Backoff, onReady: () -> Unit): Nothing {
        val here = Attendance(session, snapshot, history, clock, language, visible, ::ring)
        snapshot.update {
            it?.copy(
                identity = session.identity,
                abilities = session.abilities.sure(it.abilities),
                link = LinkState.Connected(clock.now()),
            )
        }
        strange = false
        log("connected")
        try {
            coroutineScope {
                launch {
                    delay(SETTLED)
                    backoff.reset()
                }
                attendance.value = here
                here.attend(onReady)
            }
        } finally {
            attendance.value = null
            snapshot.update { it?.copy(sync = SyncState.Idle, locating = false) }
            onReady()
            withContext(NonCancellable) { leave(session) }
        }
    }

    private suspend fun leave(session: WatchSession) {
        if (forgetting) {
            withTimeoutOrNull(FAREWELL) {
                try {
                    session.forget()
                } catch (e: LinkException) {
                    log("the watch was not told: ${e.message}")
                }
            }
        }
        session.close()
    }

    private fun link(state: LinkState) = snapshot.update { it?.copy(link = state) }

    private fun ring(duration: Duration) {
        ringing.value = if (duration.isZero) null else clock.now() + duration
    }

    /**
     * Keep the store in step. What the user has chosen is written at once. What the watch says comes
     * again with the next connection and waits until it is quiet.
     */
    private suspend fun remember() {
        var saved = snapshot.value?.toKnown()
        snapshot.map { it?.toKnown() }.distinctUntilChanged().collectLatest { now ->
            if (now == saved) return@collectLatest
            val chosen = now?.identity != saved?.identity || now?.keepConnected != saved?.keepConnected
            if (!chosen) delay(QUIET)
            known.save(now)
            saved = now
        }
    }

    private companion object {
        /** The longest the protocol allows. The user stops it on either side. */
        val LOCATE: Duration = Duration.ofSeconds(30)

        /** A session that lasted this long was no failure. */
        val SETTLED = 1.minutes

        val QUIET = 5.seconds

        /** How long to try to tell the watch before the phone forgets it alone. */
        val FAREWELL = 5.seconds

        /** For the watch to give the key of its serial service. */
        val KEY = 5.seconds

        /** For whoever has the radio to bring a watch back from what was done with it. */
        val RECALL = 45.seconds

        /** Between two looks at a watch that may know this phone again. */
        val LOOK = 5.minutes
    }
}

/** Without the heart rate, unless the watch had one [before]: it is known only once the watch has given it. */
private fun Set<Ability>.sure(before: Set<Ability>?) =
    if (Ability.HEART in before.orEmpty()) this else this - Ability.HEART

private fun KnownWatch.toSnapshot(now: Instant) = WatchSnapshot(
    identity = identity,
    link = if (keepConnected) LinkState.Searching(now) else LinkState.Off,
    abilities = abilities,
    battery = battery,
    today = today,
    syncedAt = syncedAt,
    heardAt = syncedAt,
)

private fun WatchSnapshot.toKnown() = KnownWatch(
    identity = identity,
    keepConnected = link != LinkState.Off,
    syncedAt = syncedAt,
    battery = battery,
    today = today,
    abilities = abilities,
)

// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.updates

import io.github.troymitchell.janus.model.BrowserLoan
import io.github.troymitchell.janus.model.LinkException
import io.github.troymitchell.janus.model.LinkState
import io.github.troymitchell.janus.model.PhoneClock
import io.github.troymitchell.janus.model.WatchLoan
import io.github.troymitchell.janus.model.WatchSnapshot
import java.time.Duration
import java.time.Instant
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Borrows the watch from its owner and does nothing with it, so that a browser on this phone finds it. */
class LiveBrowserLoan(
    scope: CoroutineScope,
    private val loan: WatchLoan,
    private val watch: StateFlow<WatchSnapshot?>,
    private val clock: PhoneClock,
    private val log: (String) -> Unit = {},
) : BrowserLoan {
    /** When the user has last sent the watch to a browser. Null: it is not there. */
    private val since = MutableStateFlow<Instant?>(null)

    init {
        // To take it back ends the loan, wherever that is
        scope.launch { since.map { it != null }.distinctUntilChanged().collectLatest { if (it) hold() } }
    }

    override fun lend() {
        when (watch.value?.link) {
            // A second loan would take the watch from a program that is on its way, which it may be while this is off
            null, LinkState.Off, LinkState.Lent -> return

            else -> since.value = clock.now()
        }
    }

    override fun takeBack() {
        since.value = null
    }

    private suspend fun hold() = try {
        loan.borrow(null) { loan ->
            coroutineScope {
                // The user wants something else of the watch, and that ends this as takeBack() does
                val recall = launch {
                    loan.recalled.join()
                    takeBack()
                }
                waitForTheEnd()
                recall.cancel()
            }
        }
        log("a browser has the watch no more")
    } catch (e: LinkException) {
        takeBack()
        log("a browser has the watch no more: ${e.message}")
    }

    /**
     * A delay stands still while the phone sleeps, and the clock on the wall can be put back. So the time is over by
     * whichever of the two says so first.
     */
    private suspend fun waitForTheEnd() {
        var begun: Instant? = null
        var minutes = 0L
        while (true) {
            val last = since.value ?: return
            if (last != begun) {
                begun = last
                minutes = 0
            }
            val over = minutes >= TIME.toMinutes() || Duration.between(last, clock.now()) >= TIME
            // Unless the user has sent it there again in this moment
            if (over && since.compareAndSet(last, null)) return
            delay(1.minutes)
            minutes++
        }
    }

    companion object {
        /**
         * To install JanusOS for the first time takes ten minutes, and the page waits ten more for somebody to choose
         * the watch again. This is enough for that and for a second try. Whoever forgets to come back is without the
         * watch no longer than this.
         */
        val TIME: Duration = Duration.ofMinutes(30)
    }
}

// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.updates

import io.github.troymitchell.janus.fakes.FakePhoneClock
import io.github.troymitchell.janus.fakes.FakePhoneLanguage
import io.github.troymitchell.janus.fakes.FakePhoneMedia
import io.github.troymitchell.janus.fakes.FakeRadio
import io.github.troymitchell.janus.fakes.FakeWatch
import io.github.troymitchell.janus.fakes.InMemoryHistoryStore
import io.github.troymitchell.janus.fakes.InMemoryKnownWatchStore
import io.github.troymitchell.janus.model.LinkState
import io.github.troymitchell.janus.model.Problem
import io.github.troymitchell.janus.model.WatchSnapshot
import io.github.troymitchell.janus.watch.JanusDriver
import io.github.troymitchell.janus.watch.LiveWatchCenter
import io.github.troymitchell.janus.watch.PhoneIdentity
import java.time.Duration
import java.time.Instant
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toKotlinDuration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A browser has the watch for a while, with the real owner of the connection beside it. */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveBrowserLoanTest {
    private class World(private val test: TestScope) {
        private val radio = FakeRadio()
        val watch = FakeWatch(test.backgroundScope, { Instant.EPOCH.plusMillis(test.currentTime) })
        val clock = FakePhoneClock { test.currentTime }
        private val known = InMemoryKnownWatchStore()
        private var process = newProcess()
        var center = newCenter()
        var browser = newBrowser()

        private fun newProcess() = CoroutineScope(
            test.backgroundScope.coroutineContext + SupervisorJob(test.backgroundScope.coroutineContext.job),
        )

        private fun newCenter() = LiveWatchCenter(
            scope = process,
            bluetooth = radio,
            driver = JanusDriver(
                process,
                PhoneIdentity("Test", "Janus", "1.0"),
                FakePhoneMedia { test.currentTime },
            ) { true },
            history = InMemoryHistoryStore(),
            known = known,
            clock = clock,
            language = FakePhoneLanguage(),
            visible = MutableStateFlow(true),
        )

        private fun newBrowser() = LiveBrowserLoan(process, center, center.watch, clock)

        /** The system ends the app, and starts it again. */
        fun restart() {
            process.cancel()
            test.runCurrent()
            process = newProcess()
            center = newCenter()
            browser = newBrowser()
        }

        val link get() = center.watch.value?.link

        /** What the user has decided: *Stay connected*. */
        val wanted get() = known.known?.keepConnected

        suspend fun paired() = apply {
            radio.bring(watch)
            center.pair(watch.id).toList()
            pass(SOON)
            assertConnected()
        }

        /** [paired], and the watch is with a browser. */
        suspend fun lent() = paired().apply {
            browser.lend()
            pass(SOON)
            assertWithBrowser()
        }

        fun bring() = radio.bring(watch)
        fun take() = radio.take(watch)

        fun pass(time: Duration) {
            test.advanceTimeBy(time.toKotlinDuration())
            test.runCurrent()
        }

        fun assertConnected() = assertTrue("$link", link is LinkState.Connected && watch.connected)

        fun assertWithBrowser() {
            assertEquals(LinkState.WithBrowser, link)
            assertFalse("the browser could not find it", watch.connected)
        }
    }

    @Test
    fun `the watch is let go of, and is back after one press`() = runTest {
        val world = World(this).lent()
        assertEquals("the user's own setting stays", true, world.wanted)
        world.pass(Duration.ofMinutes(7))
        world.assertWithBrowser()
        world.browser.takeBack()
        world.pass(SOON)
        world.assertConnected()
        world.pass(Duration.ofHours(2))
        world.assertConnected()
    }

    @Test
    fun `who comes back at once has the watch at once`() = runTest {
        val world = World(this).paired()
        world.browser.lend()
        world.browser.takeBack()
        world.pass(SOON)
        world.assertConnected()
        // Between the wish and the end of the connection
        world.browser.lend()
        runCurrent()
        world.browser.takeBack()
        world.pass(SOON)
        world.assertConnected()
        // The last word counts
        repeat(5) {
            world.browser.takeBack()
            world.browser.lend()
        }
        world.pass(SOON)
        world.assertWithBrowser()
    }

    @Test
    fun `who never comes back has the watch after half an hour`() = runTest {
        val world = World(this).lent()
        world.pass(LiveBrowserLoan.TIME - SOON - Duration.ofSeconds(1))
        world.assertWithBrowser()
        world.pass(Duration.ofMinutes(1) + SOON)
        world.assertConnected()
    }

    @Test
    fun `to send it there again begins the time anew, and lets nothing slip in between`() = runTest {
        val world = World(this).lent()
        val links = mutableListOf<LinkState?>()
        val watching = launch { world.center.watch.collect { links += it?.link } }
        repeat(3) {
            world.pass(Duration.ofMinutes(25))
            world.browser.lend()
        }
        world.pass(Duration.ofMinutes(25))
        assertEquals(setOf<LinkState?>(LinkState.WithBrowser), links.toSet())
        watching.cancel()
        world.pass(Duration.ofMinutes(7))
        world.assertConnected()
    }

    @Test
    fun `a phone that has slept takes the watch back soon after it wakes`() = runTest {
        val world = World(this).lent()
        world.clock.sleep(Duration.ofHours(8))
        world.pass(Duration.ofMinutes(1) + SOON)
        world.assertConnected()
    }

    @Test
    fun `a clock that is put back does not keep the watch away`() = runTest {
        val world = World(this).lent()
        world.clock.change(by = Duration.ofDays(-400))
        world.pass(Duration.ofMinutes(28))
        world.assertWithBrowser()
        world.pass(Duration.ofMinutes(3))
        world.assertConnected()
    }

    @Test
    fun `an app that is ended meanwhile looks for the watch when it starts again`() = runTest {
        val world = World(this).lent()
        world.restart()
        runCurrent()
        assertTrue("${world.link}", world.link is LinkState.Searching || world.link is LinkState.Connecting)
        world.pass(SOON)
        world.assertConnected()
    }

    @Test
    fun `a watch that is gone meanwhile is looked for`() = runTest {
        val world = World(this).lent()
        world.take()
        world.browser.takeBack()
        world.pass(Duration.ofMinutes(3))
        assertTrue("${world.link}", world.link is LinkState.Searching)
        world.bring()
        world.pass(SOON)
        world.assertConnected()
        // Gone before it was sent there
        world.take()
        world.pass(SOON)
        world.browser.lend()
        world.pass(SOON)
        world.assertWithBrowser()
        world.bring()
        world.pass(Duration.ofMinutes(5))
        world.assertWithBrowser()
        world.browser.takeBack()
        world.pass(SOON)
        world.assertConnected()
    }

    @Test
    fun `a program on its way to the watch is not disturbed`() = runTest {
        // With the connection switched off it stays so, and the program goes to the watch all the same
        for ((on, link) in listOf(true to LinkState.Lent, false to LinkState.Off)) {
            val world = World(this).paired()
            world.center.keepConnected(on)
            val done = CompletableDeferred<Unit>()
            var recalled = false
            val program = async {
                world.center.borrow(world.watch.id) {
                    it.recalled.invokeOnCompletion { recalled = true }
                    done.await()
                }
            }
            world.pass(SOON)
            assertEquals(link, world.link)
            world.browser.lend()
            world.pass(Duration.ofMinutes(5))
            assertEquals(link, world.link)
            assertFalse(recalled)
            done.complete(Unit)
            world.pass(SOON)
            assertTrue(program.isCompleted)
            if (on) world.assertConnected() else assertEquals(LinkState.Off, world.link)
        }
    }

    @Test
    fun `a program that is sent to the watch takes it from the browser, and not back to it`() = runTest {
        val world = World(this).lent()
        val done = CompletableDeferred<Unit>()
        val program = async { world.center.borrow(world.watch.id) { done.await() } }
        world.pass(SOON)
        assertEquals(LinkState.Lent, world.link)
        world.browser.takeBack()
        world.pass(Duration.ofMinutes(40))
        assertEquals("the browser's time is not the program's", LinkState.Lent, world.link)
        done.complete(Unit)
        world.pass(SOON)
        assertTrue(program.isCompleted)
        world.assertConnected()
        world.browser.lend()
        world.pass(SOON)
        world.assertWithBrowser()
    }

    @Test
    fun `a connection that the user has switched off stays off`() = runTest {
        val world = World(this).paired()
        world.center.keepConnected(false)
        world.pass(SOON)
        world.browser.lend()
        world.pass(SOON)
        assertEquals("the browser finds it anyway", LinkState.Off, world.link)
        world.browser.takeBack()
        world.pass(Duration.ofHours(1))
        assertEquals(LinkState.Off, world.link)
        assertEquals(false, world.wanted)
        assertFalse(world.watch.connected)
    }

    @Test
    fun `to switch the connection off meanwhile is the user's word`() = runTest {
        val world = World(this).lent()
        world.center.keepConnected(false)
        world.pass(SOON)
        assertEquals(LinkState.Off, world.link)
        world.pass(Duration.ofHours(1))
        assertEquals(LinkState.Off, world.link)
        world.center.keepConnected(true)
        world.pass(SOON)
        world.assertConnected()
        world.pass(Duration.ofHours(1))
        world.assertConnected()
    }

    @Test
    fun `without a watch there is nothing to let go of`() = runTest {
        val world = World(this)
        world.browser.lend()
        world.pass(SOON)
        assertNull(world.center.watch.value)
        // And nothing is left of it when there is one
        world.paired()
        world.pass(Duration.ofMinutes(1))
        world.assertConnected()
        world.browser.lend()
        world.pass(SOON)
        world.center.forget()
        world.pass(Duration.ofHours(1))
        assertNull(world.center.watch.value)
        world.paired()
    }

    @Test
    fun `a watch that this app cannot talk to is let go of as well`() = runTest {
        val world = World(this).paired()
        world.watch.forgetPhone()
        world.pass(SOON)
        assertEquals(LinkState.Blocked(Problem.KEY_REFUSED), world.link)
        world.browser.lend()
        world.pass(SOON)
        world.assertWithBrowser()
        world.browser.takeBack()
        world.pass(SOON)
        assertEquals(LinkState.Blocked(Problem.KEY_REFUSED), world.link)
    }

    private companion object {
        /** Enough to connect, or to let go. */
        val SOON: Duration = Duration.ofSeconds(8)
    }
}

// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.watch

import io.github.troymitchell.janus.fakes.FakeWatch
import io.github.troymitchell.janus.model.LinkException
import io.github.troymitchell.janus.model.LinkState
import io.github.troymitchell.janus.model.Loan
import io.github.troymitchell.janus.model.PairingStep
import io.github.troymitchell.janus.model.Problem
import io.github.troymitchell.janus.model.WatchId
import io.github.troymitchell.janus.protocol.Status
import io.github.troymitchell.janus.protocol.UpdateService
import janus.companion.v1.BeginUpdateResponse
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The radio is somebody else's for a while. */
class LoanTest {
    /** Somebody who has the radio until [done], or until it is wanted back if [polite]. */
    private inner class Borrower(test: TestScope, world: World, id: WatchId? = world.watch.id, polite: Boolean = true) {
        var loan: Loan? = null
        val done = CompletableDeferred<Unit>()
        var connectedThen: Boolean? = null
        val end: Deferred<Result<String>> = test.async {
            runCatching {
                world.center.borrow(id) {
                    loan = it
                    connectedThen = world.watch.connected
                    if (polite) it.recalled.invokeOnCompletion { done.complete(Unit) }
                    done.await()
                    "done"
                }
            }
        }
    }

    private fun World.givesKey() = apply {
        watch.services += UpdateService.ID
        watch.serialKey = { BeginUpdateResponse(KEY.toByteString(), ADDRESS.toByteString(), valid_s = 600) }
    }

    @Test
    fun `a connected watch gives its key, and is left alone until the radio is back`() = runTest {
        val world = World(this).givesKey().paired()
        val borrower = Borrower(this, world)
        world.pass(1.seconds)
        assertEquals(LinkState.Lent, world.link)
        assertEquals(false, borrower.connectedThen)
        assertArrayEquals(KEY, borrower.loan?.key?.bytes)
        assertArrayEquals(ADDRESS, borrower.loan?.key?.bootAddress)
        val (opened, awaited) = world.radio.opened to world.radio.awaited
        world.pass(10.minutes)
        assertEquals(opened to awaited, world.radio.opened to world.radio.awaited)
        borrower.done.complete(Unit)
        world.pass(5.seconds)
        assertEquals("done", borrower.end.await().getOrThrow())
        world.assertConnected()
        assertFalse("the key is in the log", world.log.any { "key" in it })
    }

    @Test
    fun `for a browser the watch is asked for nothing, and is left alone as well`() = runTest {
        val world = World(this).givesKey().paired()
        val borrower = Borrower(this, world, id = null)
        world.pass(1.seconds)
        assertEquals(LinkState.WithBrowser, world.link)
        assertNull(checkNotNull(borrower.loan).key)
        assertFalse("it would let nobody else in", "BeginUpdate" in world.watch.asked)
        assertFalse(world.watch.connected)
        val opened = world.radio.opened
        world.pass(10.minutes)
        assertEquals(opened, world.radio.opened)
        assertEquals("what the user has decided stays", true, world.known.known?.keepConnected)
        borrower.done.complete(Unit)
        world.pass(5.seconds)
        world.assertConnected()
    }

    @Test
    fun `without a watch the radio is lent all the same`() = runTest {
        val world = World(this)
        val borrower = Borrower(this, world)
        world.pass(1.seconds)
        assertNull(checkNotNull(borrower.loan).key)
        borrower.done.complete(Unit)
        assertEquals("done", borrower.end.await().getOrThrow())
        assertNull(world.center.watch.value)
        assertEquals(0, world.radio.awaited)
    }

    @Test
    fun `for another watch the known one gives no key, and is not connected either`() = runTest {
        val world = World(this).givesKey().paired()
        val borrower = Borrower(this, world, WatchId("another"))
        world.pass(1.seconds)
        assertNull(checkNotNull(borrower.loan).key)
        assertEquals(false, borrower.connectedThen)
        assertFalse("BeginUpdate" in world.watch.asked)
        borrower.done.complete(Unit)
        world.pass(5.seconds)
        world.assertConnected()
    }

    @Test
    fun `a watch that gives no key is lent without one`() = runTest {
        val refusals: List<FakeWatch.() -> Unit> = listOf(
            { services -= UpdateService.ID },
            { script.refusals[UpdateService.BEGIN] = Status.FAILED },
            { script.unanswered += UpdateService.BEGIN },
            { serialKey = { BeginUpdateResponse(ByteArray(3).toByteString()) } },
        )
        for (refuse in refusals) {
            val world = World(this).givesKey().apply { watch.refuse() }.paired()
            val borrower = Borrower(this, world)
            world.pass(6.seconds)
            assertNull(checkNotNull(borrower.loan).key)
            borrower.done.complete(Unit)
            world.pass(5.seconds)
            world.assertConnected()
        }
    }

    @Test
    fun `the connection may go at every packet while the key is asked for`() = runTest {
        for (packets in 0..12) {
            val world = World(this).givesKey().paired()
            world.watch.loseAfter(packets)
            val borrower = Borrower(this, world)
            world.pass(8.seconds)
            assertEquals("lost after $packets", LinkState.Lent, world.link)
            assertFalse(world.watch.connected)
            assertTrue(borrower.loan != null)
            borrower.done.complete(Unit)
            world.pass(5.seconds)
            world.assertConnected()
        }
    }

    @Test
    fun `the radio comes back however the borrower ends`() = runTest {
        val world = World(this).givesKey().paired()
        val failure = runCatching { world.center.borrow(world.watch.id) { error("a mistake") } }
        assertEquals("a mistake", failure.exceptionOrNull()?.message)
        world.pass(5.seconds)
        world.assertConnected()

        val work = launch { world.center.borrow(world.watch.id) { awaitCancellation() } }
        world.pass(1.seconds)
        assertEquals(LinkState.Lent, world.link)
        work.cancelAndJoin()
        world.pass(5.seconds)
        world.assertConnected()

        // Before it even had it: the watch is still asked for its key
        world.watch.script.unanswered += UpdateService.BEGIN
        val hasty = launch { world.center.borrow(world.watch.id) { error("never") } }
        world.pass(1.seconds)
        hasty.cancelAndJoin()
        world.pass(10.seconds)
        world.assertConnected()
    }

    @Test
    fun `what the user wants meanwhile is done after the borrower has come to its end`() = runTest {
        val wishes = mapOf<String, suspend World.() -> Unit>(
            "off" to { center.keepConnected(false) },
            "forget" to { center.forget() },
            "pair" to { launch { center.pair(WatchId("away")).toList() } },
        )
        for ((name, wish) in wishes) {
            val world = World(this).givesKey().paired()
            var brought = false
            val end = async {
                world.center.borrow(world.watch.id) {
                    it.recalled.join()
                    // To bring a watch back takes a while
                    delay(20.seconds)
                    brought = true
                }
            }
            world.pass(1.seconds)
            val wished = launch { world.wish() }
            world.pass(10.seconds)
            assertEquals(name, LinkState.Lent, world.link)
            world.pass(11.seconds)
            assertTrue(name, brought && end.isCompleted)
            when (name) {
                "off" -> assertEquals(LinkState.Off, world.link)

                "forget" -> assertNull(world.center.watch.value)

                // It is not there, so the known one is looked for again
                "pair" -> world.assertConnected()
            }
            wished.cancelAndJoin()
        }
    }

    @Test
    fun `a borrower that does not end loses the radio`() = runTest {
        val world = World(this).givesKey().paired()
        val borrower = Borrower(this, world, polite = false)
        world.pass(1.seconds)
        world.center.keepConnected(false)
        world.pass(44.seconds)
        assertTrue(borrower.end.isActive)
        world.pass(2.seconds)
        assertEquals(Problem.NOT_CONNECTED, (borrower.end.await().exceptionOrNull() as LinkException).problem)
        assertEquals(LinkState.Off, world.link)
    }

    @Test
    fun `a second one waits for the first to come to its end`() = runTest {
        val world = World(this).givesKey().paired()
        val first = Borrower(this, world)
        world.pass(1.seconds)
        val second = Borrower(this, world)
        world.pass(1.seconds)
        assertEquals("done", first.end.await().getOrThrow())
        assertEquals(LinkState.Lent, world.link)
        second.done.complete(Unit)
        world.pass(5.seconds)
        world.assertConnected()
    }

    @Test
    fun `a watch that nobody wants connected stays so`() = runTest {
        val world = World(this).givesKey().paired()
        world.center.keepConnected(false)
        world.pass(1.seconds)
        val borrower = Borrower(this, world)
        world.pass(1.seconds)
        assertEquals(LinkState.Off, world.link)
        borrower.done.complete(Unit)
        world.pass(1.minutes)
        assertEquals(LinkState.Off, world.link)
        assertFalse(world.watch.connected)
    }

    @Test
    fun `the app may be stopped in the middle, and then goes on as if nothing was`() = runTest {
        val world = World(this).givesKey().paired()
        supervisorScope {
            Borrower(this@runTest, world)
            world.pass(20.seconds)
            assertEquals(LinkState.Lent, world.link)
            world.restartApp()
            world.pass(5.seconds)
            world.assertConnected()
        }
    }

    @Test
    fun `a program from RAM knows no phone, and the key is good again after it`() = runTest {
        val world = World(this).givesKey().paired()
        val borrower = Borrower(this, world)
        world.pass(1.seconds)
        world.watch.knowsPhone = false
        borrower.done.complete(Unit)
        world.pass(5.seconds)
        assertEquals(LinkState.Blocked(Problem.KEY_REFUSED), world.link)
        assertTrue(world.watch.id in world.radio.keys)
        // It is looked for now and then, without a word
        val states = mutableSetOf<LinkState>()
        val watching = launch { world.center.watch.collect { it?.link?.let(states::add) } }
        world.pass(11.minutes)
        assertEquals(setOf<LinkState>(LinkState.Blocked(Problem.KEY_REFUSED)), states)
        watching.cancelAndJoin()
        world.watch.knowsPhone = true
        world.pass(5.minutes)
        world.assertConnected()
    }

    @Test
    fun `whoever opens the app does not wait for the next look`() = runTest {
        val world = World(this).givesKey().paired()
        world.visible.value = false
        val borrower = Borrower(this, world)
        world.pass(1.seconds)
        world.watch.knowsPhone = false
        borrower.done.complete(Unit)
        world.pass(10.seconds)
        assertEquals(LinkState.Blocked(Problem.KEY_REFUSED), world.link)
        world.watch.knowsPhone = true
        world.visible.value = true
        world.pass(5.seconds)
        world.assertConnected()
    }

    @Test
    fun `a key that was refused without a loan is not tried again`() = runTest {
        val world = World(this).givesKey().paired()
        world.watch.forgetPhone()
        world.pass(10.seconds)
        assertEquals(LinkState.Blocked(Problem.KEY_REFUSED), world.link)
        val opened = world.radio.opened
        world.pass(60.minutes)
        assertEquals(opened, world.radio.opened)
    }

    @Test
    fun `to pair with the program in RAM works as ever`() = runTest {
        val world = World(this).givesKey().paired()
        val borrower = Borrower(this, world)
        world.pass(1.seconds)
        world.watch.knowsPhone = false
        borrower.done.complete(Unit)
        world.pass(5.seconds)
        assertTrue(world.pair().last() is PairingStep.Paired)
        world.pass(1.seconds)
        world.assertConnected()
    }

    private companion object {
        val KEY = ByteArray(32) { it.toByte() }
        val ADDRESS = byteArrayOf(-15, 1, 2, 3, 4, 5)
    }
}

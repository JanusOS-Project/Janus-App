// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.troymitchell.janus.fakes.FakePhoneClock
import io.github.troymitchell.janus.fakes.FakeReleaseSource
import io.github.troymitchell.janus.fakes.InMemoryAppSettings
import io.github.troymitchell.janus.fakes.InMemoryUpdateStore
import io.github.troymitchell.janus.fakes.PlayWatchCenter
import io.github.troymitchell.janus.model.LinkState
import io.github.troymitchell.janus.model.LookState
import io.github.troymitchell.janus.model.Program
import io.github.troymitchell.janus.model.Standing
import io.github.troymitchell.janus.model.Unknown
import io.github.troymitchell.janus.model.UpdateGroup
import io.github.troymitchell.janus.updates.LiveUpdates
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(application = PlayApplication::class)
class GraphTest {
    private suspend fun offers(vararg scenes: String) =
        takesMusic(scenes.map { PlayWatchCenter(it).watch.value }.asFlow()).toList()

    @Test
    fun `Android hears of music only by the word of a watch, and once for each change`() = runTest {
        assertEquals(emptyList<Boolean>(), offers("no-watch", "not-heard"))
        assertEquals(listOf(false), offers("not-heard", "plain", "plain-searching", "no-watch"))
        assertEquals(listOf(true), offers("searching", "connected", "no-watch", "not-heard", "syncing"))
        assertEquals(listOf(false, true, false), offers("plain", "connected", "plain"))
    }

    @Test
    fun `it looks for newer versions as the app is opened or a watch connected, and never else`() = runTest {
        val source = FakeReleaseSource()
        val clock = FakePhoneClock { testScheduler.currentTime }
        val visible = MutableStateFlow(false)
        val watch = PlayWatchCenter("searching").watch
        val updates = LiveUpdates(
            scope = backgroundScope,
            releases = source,
            store = InMemoryUpdateStore(),
            settings = InMemoryAppSettings(looksFor = UpdateGroup.entries.toSet()),
            clock = clock,
            app = "0.0.2",
            watch = watch.map { it?.identity },
        )
        backgroundScope.launch { updates.attend(visible, watch) }

        /** How often it has looked in all, a while after something has happened. */
        fun after(time: Duration, happens: () -> Unit): Int {
            advanceTimeBy(time)
            happens()
            runCurrent()
            return source.asked
        }

        fun connect() {
            watch.value = watch.value?.copy(link = LinkState.Connected(clock.now()))
        }
        assertEquals("the phone has started, and nobody is there", 0, after(0.seconds) {})
        assertEquals(1, after(0.seconds) { visible.value = true })
        assertEquals("it stays open for days", 1, after(100.hours) {})
        assertEquals(2, after(0.seconds) { connect() })
        assertEquals(
            "the watch goes on telling",
            2,
            after(100.hours) {
                watch.value = watch.value?.copy(battery = null)
            },
        )
        assertEquals(2, after(0.seconds) { watch.value = watch.value?.copy(link = LinkState.Searching(clock.now())) })
        assertEquals("connected again", 3, after(0.seconds) { connect() })
        assertEquals("closed", 3, after(100.hours) { visible.value = false })
        assertEquals("and opened", 4, after(0.seconds) { visible.value = true })
        assertEquals("within the day", 4, after(23.hours) { connect() })
        assertEquals("unpaired", 4, after(100.hours) { watch.value = null })
    }

    /** With all that is real on this phone but the network. There is no Bluetooth here. */
    @Test
    fun `the app is put together so that it looks only once the switch is on`() = runBlocking {
        val scope = CoroutineScope(Dispatchers.Default + Job())
        val source = FakeReleaseSource()
        val visible = MutableStateFlow(false)
        val graph = LiveGraph(app, scope, visible, { false }, ActivityDialogs(), source)
        withTimeout(30.seconds) {
            graph.awaitReady()
            visible.value = true
            // Long enough for a look, if there were one
            delay(1.seconds)
            assertEquals(0, source.asked)
            assertEquals(
                Standing.NotKnown(Unknown.NOT_LOOKED),
                graph.updates.state.value.programs[Program.APP]?.standing,
            )
            val version = app.packageManager.getPackageInfo(app.packageName, 0).versionName
            assertEquals(version, graph.updates.state.value.programs[Program.APP]?.installed)

            graph.settings.setLooksForUpdates(UpdateGroup.APP, true)
            // Closed and opened, until somebody has seen it
            while (source.asked == 0) {
                visible.value = !visible.value
                delay(50.milliseconds)
            }
            graph.updates.state.first { it.look != LookState.Running }
            assertEquals(1, source.asked)
        }
        scope.coroutineContext.job.cancelAndJoin()
    }
}

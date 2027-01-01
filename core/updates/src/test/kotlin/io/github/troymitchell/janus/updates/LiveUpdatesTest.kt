// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.updates

import io.github.troymitchell.janus.fakes.FakePhoneClock
import io.github.troymitchell.janus.fakes.FakeReleaseSource
import io.github.troymitchell.janus.fakes.InMemoryAppSettings
import io.github.troymitchell.janus.fakes.InMemoryUpdateStore
import io.github.troymitchell.janus.model.Fetched
import io.github.troymitchell.janus.model.KnownUpdates
import io.github.troymitchell.janus.model.LookProblem
import io.github.troymitchell.janus.model.LookState
import io.github.troymitchell.janus.model.NewVersion
import io.github.troymitchell.janus.model.Program
import io.github.troymitchell.janus.model.Standing
import io.github.troymitchell.janus.model.Unknown
import io.github.troymitchell.janus.model.UpdateGroup
import io.github.troymitchell.janus.model.WatchId
import io.github.troymitchell.janus.model.WatchIdentity
import java.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toKotlinDuration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LiveUpdatesTest {
    /** A phone with the app on it, a watch, and the list on the network. */
    private class World(private val test: TestScope, switches: Set<UpdateGroup> = emptySet()) {
        constructor(test: TestScope, switch: Boolean) : this(test, if (switch) BOTH else emptySet())

        val clock = FakePhoneClock { test.currentTime }
        val source = FakeReleaseSource(releases(jbm = "0.0.3", janusos = "0.0.4", app = "0.0.5"))
        val store = InMemoryUpdateStore()
        val settings = InMemoryAppSettings(looksFor = switches)
        val watch = MutableStateFlow<WatchIdentity?>(watch("0.0.3", "0.0.2"))
        val log = mutableListOf<String>()
        private var process = newProcess()
        var updates = newUpdates("0.0.3")

        private fun newProcess() =
            CoroutineScope(test.backgroundScope.coroutineContext + Job(test.backgroundScope.coroutineContext.job))

        private fun newUpdates(app: String) =
            LiveUpdates(process, source, store, settings, clock, app, watch, log::add).also { test.runCurrent() }

        /** The system has ended the app, and somebody opens it again, perhaps after an update. */
        fun restart(app: String = "0.0.3") {
            process.cancel()
            test.runCurrent()
            process = newProcess()
            updates = newUpdates(app)
        }

        fun look() {
            updates.look()
            test.runCurrent()
        }

        fun open() {
            updates.opened()
            test.runCurrent()
        }

        fun pass(time: Duration) {
            test.advanceTimeBy(time.toKotlinDuration())
            test.runCurrent()
        }

        val state get() = updates.state.value
        fun of(program: Program) = state.programs.getValue(program)
        fun standings() = Program.entries.map { of(it).standing }
        suspend fun turn(on: Boolean, groups: Set<UpdateGroup> = BOTH) {
            for (group in groups) settings.setLooksForUpdates(group, on)
            test.runCurrent()
        }

        suspend fun untold() = updates.untold.first()
        suspend fun unseen() = updates.unseen.first()

        companion object {
            val BOTH = UpdateGroup.entries.toSet()

            fun watch(janusos: String, jbm: String?, model: String = WATCH) =
                WatchIdentity(WatchId("a"), "Janus", model, janusos, null, jbm)
        }
    }

    private fun Unknown.forAll() = List(3) { Standing.NotKnown(this) }

    private val all = setOf(
        NewVersion(Program.APP, "0.0.5"),
        NewVersion(Program.BOOT_MANAGER, "0.0.3"),
        NewVersion(Program.JANUS_OS, "0.0.4"),
    )

    // What there is to know

    @Test
    fun `before the first look nothing is known, and the way to each page is there`() = runTest {
        val world = World(this)
        assertEquals(Unknown.NOT_LOOKED.forAll(), world.standings())
        assertEquals(listOf("0.0.3", "0.0.2", "0.0.3"), Program.entries.map { world.of(it).installed })
        assertEquals(listOf(APP_PAGE, INSTALL_PAGE, INSTALL_PAGE), Program.entries.map { world.of(it).page })
        assertNull(world.state.lookedAt)
        assertNull(world.state.readAt)
        assertEquals(LookState.Idle, world.state.look)
        assertEquals("nobody has asked for it", 0, world.source.asked)
    }

    @Test
    fun `a look finds what is newer, each program by itself`() = runTest {
        val world = World(this)
        world.look()
        assertEquals(List(3) { Standing.Behind }, world.standings())
        assertEquals(listOf("0.0.5", "0.0.3", "0.0.4"), Program.entries.map { world.of(it).newest?.version })
        assertEquals("$APP_PAGE/tag/v0.0.5", world.of(Program.APP).page)
        assertEquals(INSTALL_PAGE, world.of(Program.JANUS_OS).page)
        assertEquals(world.clock.now(), world.state.lookedAt)
        assertEquals(world.clock.now(), world.state.readAt)
        // The watch gets a new boot manager, and then JanusOS from its maker's own build
        world.watch.value = World.watch("0.0.3", "0.0.3")
        runCurrent()
        assertEquals(listOf(Standing.Behind, Standing.Newest, Standing.Behind), world.standings())
        world.watch.value = World.watch("0.0.4-1a2b3c4", "0.0.3")
        runCurrent()
        assertEquals("a build before a release is older", Standing.Behind, world.of(Program.JANUS_OS).standing)
        world.watch.value = World.watch("0.0.5-1a2b3c4-dirty", "0.0.3")
        runCurrent()
        assertEquals(Standing.Newest, world.of(Program.JANUS_OS).standing)
        assertEquals("one look is enough for all of it", 1, world.source.asked)
    }

    @Test
    fun `the app compares as the others do, also a development build`() = runTest {
        val world = World(this)
        world.look()
        for ((app, standing) in listOf(
            "0.0.4" to Standing.Behind,
            "0.0.5-1a2b3c4" to Standing.Behind,
            "0.0.5" to Standing.Newest,
            "0.0.6-1a2b3c4-dirty" to Standing.Newest,
            "" to Standing.NotKnown(Unknown.NOT_SAID),
            "next" to Standing.NotKnown(Unknown.NOT_READABLE),
        )) {
            world.restart(app)
            assertEquals(app, standing, world.of(Program.APP).standing)
        }
    }

    @Test
    fun `what is not known is never the newest, and says why`() = runTest {
        val world = World(this)
        world.source.put(releases(jbm = "0.0.1", janusos = "0.0.1", app = "0.0.3"))
        world.look()
        fun both() = listOf(Program.BOOT_MANAGER, Program.JANUS_OS).map { world.of(it).standing }
        assertEquals(List(2) { Standing.Newest }, both())
        // From before 0.0.2, or it cannot tell
        world.watch.value = World.watch("0.0.1", null)
        runCurrent()
        assertEquals(listOf(Standing.NotKnown(Unknown.NOT_SAID), Standing.Newest), both())
        assertNull(world.of(Program.BOOT_MANAGER).installed)
        assertEquals("but it is there", "0.0.1", world.of(Program.BOOT_MANAGER).newest?.version)
        world.watch.value = World.watch("", "")
        runCurrent()
        assertEquals(List(2) { Standing.NotKnown(Unknown.NOT_SAID) }, both())
        world.watch.value = World.watch("test", "mine 0.0.9")
        runCurrent()
        assertEquals(List(2) { Standing.NotKnown(Unknown.NOT_READABLE) }, both())
        world.watch.value = World.watch("0.0.9", "0.0.9", model = "Fake Watch 2")
        runCurrent()
        assertEquals(List(2) { Standing.NotKnown(Unknown.WATCH_NOT_LISTED) }, both())
        world.watch.value = null
        runCurrent()
        assertEquals(List(2) { Standing.NotKnown(Unknown.NO_WATCH) }, both())
        assertEquals("the app is on the phone all the same", Standing.Newest, world.of(Program.APP).standing)
    }

    /** The library of this app may know a watch long before there is a release for it. */
    @Test
    fun `a watch that the list does not have yet hears of no version, until the list has one for it`() = runTest {
        val (old, new) = "hk10promaxplus" to "hk10ultra3"
        val names = mapOf(old to "HK10 Pro Max+", new to "HK10 ULTRA3")
        val world = World(this, setOf(UpdateGroup.WATCH))
        fun both() = listOf(Program.BOOT_MANAGER, Program.JANUS_OS).map { world.of(it).standing }
        world.watch.value = World.watch("0.0.2", "0.0.2", model = "HK10 ULTRA3")
        val others = listOf(entry("0.0.9", model = old))
        world.source.put(list(jbm = others, janusos = others, watches = names - new))
        world.look()
        assertEquals(List(2) { Standing.NotKnown(Unknown.WATCH_NOT_LISTED) }, both())
        assertEquals(listOf(null, null), listOf(Program.BOOT_MANAGER, Program.JANUS_OS).map { world.of(it).newest })
        assertEquals(emptySet<NewVersion>(), world.untold())
        // Its boot manager is released first
        val first = listOf(entry("0.0.3", model = new))
        world.source.put(list(jbm = first, janusos = others, watches = names))
        world.look()
        assertEquals(listOf(Standing.Behind, Standing.NotKnown(Unknown.NO_RELEASE)), both())
        world.source.put(list(jbm = first, janusos = listOf(entry("0.0.2", model = new)), watches = names))
        world.look()
        assertEquals(listOf(Standing.Behind, Standing.Newest), both())
        assertEquals(setOf(NewVersion(Program.BOOT_MANAGER, "0.0.3")), world.untold())
    }

    @Test
    fun `a list without the app, or with pre-releases alone, makes nothing the newest`() = runTest {
        val world = World(this)
        world.source.put(list(jbm = listOf(entry("0.0.9", pre = true)), janusos = listOf(entry("0.0.3")), app = null))
        world.look()
        val none = Standing.NotKnown(Unknown.NO_RELEASE)
        assertEquals(listOf(none, none, Standing.Newest), world.standings())
        assertEquals(APP_PAGE, world.of(Program.APP).page)
    }

    @Test
    fun `the way to the app leads to its own releases, whatever the list says`() = runTest {
        val world = World(this)
        val elsewhere = listOf(
            "https://example.org/janus.apk",
            "http://github.com/JanusOS-Project/Janus-App/releases/tag/v1",
            "https://github.com/JanusOS-Project/Janus-App.evil/releases/tag/v1",
            "$APP_PAGE/tag/../../../../evil",
            "$APP_PAGE/download/v0.0.5/janus.apk",
            "javascript:alert(1)",
            "",
        )
        for (page in elsewhere) {
            world.source.put(list(app = app("0.0.5", page)))
            world.look()
            assertEquals(page, APP_PAGE, world.of(Program.APP).page)
            assertEquals(Standing.Behind, world.of(Program.APP).standing)
        }
    }

    // What a look can bring

    @Test
    fun `without a network the last list still counts, with the time it is of`() = runTest {
        val world = World(this)
        world.look()
        val read = world.clock.now()
        world.source.answer = Fetched.Failed(LookProblem.NO_NETWORK)
        world.pass(Duration.ofDays(3))
        world.look()
        assertEquals(LookState.Failed(LookProblem.NO_NETWORK), world.state.look)
        assertEquals(List(3) { Standing.Behind }, world.standings())
        assertEquals(read, world.state.readAt)
        assertEquals(world.clock.now(), world.state.lookedAt)
        val before = world.state
        world.restart()
        assertEquals("the same after a new start", before, world.state)
    }

    @Test
    fun `a first look that brings nothing is no knowledge`() = runTest {
        for (problem in LookProblem.entries) {
            val world = World(this)
            world.source.answer = Fetched.Failed(problem)
            world.look()
            assertEquals(Unknown.LOOK_FAILED.forAll(), world.standings())
            assertEquals(LookState.Failed(problem), world.state.look)
            assertNull(world.state.readAt)
        }
    }

    @Test
    fun `what is no list replaces nothing`() = runTest {
        val world = World(this)
        world.look()
        val before = world.state
        val newer = releases(jbm = "0.0.8", janusos = "0.0.8", app = "0.0.8").trim()
        val wrong = listOf(
            "<html>Log in</html>".encodeToByteArray(),
            ByteArray(0),
            newer.encodeToByteArray().copyOf(newer.length / 2),
            // Whole, but for one letter that is no text
            newer.encodeToByteArray().also { it[newer.indexOf("New in") + 1] = -1 },
        )
        for (bytes in wrong) {
            world.source.answer = Fetched.Answer(bytes)
            world.pass(Duration.ofMinutes(1))
            world.look()
            assertEquals(before.programs, world.state.programs)
            assertEquals(before.readAt, world.state.readAt)
            assertEquals(LookState.Failed(LookProblem.NO_LIST), world.state.look)
            world.restart()
            assertEquals(before.programs, world.state.programs)
        }
        world.source.put(newer)
        world.look()
        assertEquals("0.0.8", world.of(Program.APP).newest?.version)
        assertEquals(LookState.Idle, world.state.look)
    }

    @Test
    fun `a list for a newer app is a reason of its own, and ends when it can be read again`() = runTest {
        val world = World(this)
        world.source.put(releases(jbm = "0.0.2", janusos = "0.0.3", app = "0.0.3"))
        world.look()
        assertEquals(List(3) { Standing.Newest }, world.standings())
        world.source.put(list(format = "3"))
        world.look()
        assertEquals("what is there now may be newer", Unknown.APP_TOO_OLD.forAll(), world.standings())
        assertEquals("no mistake of anybody", LookState.Idle, world.state.look)
        assertEquals("the way to a newer one", APP_PAGE, world.of(Program.APP).page)
        assertTrue(Program.entries.all { world.of(it).newest == null })
        // Neither a new start nor a phone without a network makes the old list good again
        world.source.answer = Fetched.Failed(LookProblem.NO_NETWORK)
        world.look()
        world.restart()
        assertEquals(Unknown.APP_TOO_OLD.forAll(), world.standings())
        world.source.put(releases(jbm = "0.0.2", janusos = "0.0.3", app = "0.0.3"))
        world.look()
        assertEquals(List(3) { Standing.Newest }, world.standings())
    }

    @Test
    fun `a file that is damaged is no list, and no crash`() = runTest {
        val world = World(this)
        world.look()
        world.store.known = world.store.known.copy(list = world.store.known.list?.dropLast(9))
        world.restart()
        assertEquals(Unknown.NOT_LOOKED.forAll(), world.standings())
        assertNull(world.state.readAt)
    }

    // When it looks

    @Test
    fun `by itself it looks only if the user wants that`() = runTest {
        val world = World(this)
        world.open()
        world.updates.watchConnected()
        world.pass(Duration.ofDays(30))
        world.open()
        assertEquals("off from the start", 0, world.source.asked)
        world.turn(on = true)
        assertEquals("who turns it on does not wait for a day", 1, world.source.asked)
        world.pass(Duration.ofDays(30))
        assertEquals("no time makes it look", 1, world.source.asked)
        world.open()
        assertEquals(2, world.source.asked)
        world.turn(on = false)
        world.pass(Duration.ofDays(2))
        world.open()
        assertEquals(2, world.source.asked)
        world.look()
        assertEquals("by hand it always does", 3, world.source.asked)
    }

    @Test
    fun `to turn the switch on looks only if the last look is older than a day`() = runTest {
        val world = World(this)
        world.look()
        world.pass(Duration.ofHours(23))
        world.turn(on = true)
        assertEquals("yesterday's is good enough", 1, world.source.asked)
        world.turn(on = false)
        world.pass(Duration.ofHours(2))
        world.turn(on = true)
        assertEquals(2, world.source.asked)
        repeat(3) {
            world.turn(on = false)
            world.turn(on = true)
        }
        assertEquals("a switch that is played with asks once", 2, world.source.asked)
        world.pass(Duration.ofDays(2))
        world.restart()
        assertEquals("a new start of the app turns nothing on", 2, world.source.asked)
    }

    @Test
    fun `once a day and no more, whatever happens and whatever came of it`() = runTest {
        for (answer in listOf(null, Fetched.Failed(LookProblem.NO_NETWORK), Fetched.Answer(byteArrayOf(1)))) {
            val world = World(this, switch = true)
            if (answer != null) world.source.answer = answer
            world.open()
            assertEquals(1, world.source.asked)
            repeat(24) {
                world.pass(Duration.ofHours(1))
                world.open()
                world.updates.watchConnected()
                if (it % 5 == 0) world.restart()
                runCurrent()
            }
            assertEquals("a day to the second is not more than one", 1, world.source.asked)
            world.pass(Duration.ofSeconds(1))
            world.updates.watchConnected()
            runCurrent()
            assertEquals(2, world.source.asked)
        }
    }

    @Test
    fun `one switch is enough to look, and one look is for both`() = runTest {
        for (group in UpdateGroup.entries) {
            val world = World(this, setOf(group))
            world.open()
            assertEquals("$group", 1, world.source.asked)
            assertEquals("all of the list is read", List(3) { Standing.Behind }, world.standings())
            world.pass(Duration.ofHours(23))
            // The other one as well, and no second look for it on the same day
            world.turn(on = true)
            world.open()
            world.updates.watchConnected()
            runCurrent()
            assertEquals("$group, and then both", 1, world.source.asked)
            world.pass(Duration.ofHours(2))
            world.open()
            world.updates.watchConnected()
            runCurrent()
            assertEquals("a day later there is one for both", 2, world.source.asked)
            world.turn(on = false, groups = setOf(group))
            world.pass(Duration.ofDays(2))
            world.open()
            assertEquals("the other one is still on", 3, world.source.asked)
        }
    }

    @Test
    fun `a look by hand counts for the day as well`() = runTest {
        val world = World(this, switch = true)
        world.look()
        world.pass(Duration.ofHours(23))
        world.open()
        assertEquals(1, world.source.asked)
        world.look()
        world.pass(Duration.ofHours(23))
        world.open()
        assertEquals(2, world.source.asked)
    }

    @Test
    fun `a clock that is put back stops nothing for ever, and lets nobody look all the time`() = runTest {
        for (back in listOf(Duration.ofSeconds(1), Duration.ofHours(20), Duration.ofDays(1), Duration.ofDays(9000))) {
            val world = World(this, switch = true)
            world.open()
            world.clock.change(by = back.negated())
            // Looked at each hour for four days
            repeat(96) {
                world.open()
                world.pass(Duration.ofHours(1))
            }
            val asked = world.source.asked - 1
            assertTrue("$back: $asked in four days", asked in 2..4)
        }
    }

    @Test
    fun `a clock that is set right again and again is no reason to look`() = runTest {
        val world = World(this, switch = true)
        world.open()
        repeat(23) {
            world.pass(Duration.ofHours(1))
            world.clock.change(by = Duration.ofMinutes(-61))
            world.open()
        }
        assertEquals(1, world.source.asked)
    }

    @Test
    fun `a clock that is put forward lets it look once`() = runTest {
        val world = World(this, switch = true)
        world.open()
        world.clock.change(by = Duration.ofDays(400))
        repeat(5) { world.open() }
        assertEquals(2, world.source.asked)
        // And back to the true time
        world.clock.change(by = Duration.ofDays(-400))
        repeat(5) { world.open() }
        assertEquals(3, world.source.asked)
    }

    @Test
    fun `there is never more than one look at a time`() = runTest {
        val world = World(this, switch = true)
        world.source.takes = 8.seconds
        world.open()
        world.updates.watchConnected()
        world.look()
        world.look()
        assertEquals(LookState.Running, world.state.look)
        assertEquals(1, world.source.waiting)
        assertNull("not before it is over", world.state.lookedAt)
        assertEquals(Unknown.NOT_LOOKED.forAll(), world.standings())
        world.pass(Duration.ofSeconds(9))
        assertEquals(1, world.source.asked)
        assertEquals(LookState.Idle, world.state.look)
        assertNotNull(world.state.lookedAt)
        world.look()
        assertEquals("and the next one can begin", 2, world.source.asked)
    }

    @Test
    fun `an app that is ended in the middle has looked`() = runTest {
        val world = World(this, switch = true)
        world.source.takes = 1.hours
        world.open()
        repeat(5) {
            world.restart()
            world.open()
        }
        assertEquals("not at each start again", 1, world.source.asked)
        assertEquals(LookState.Failed(LookProblem.FAILED), world.state.look)
        assertEquals(Unknown.LOOK_FAILED.forAll(), world.standings())
    }

    @Test
    fun `a phone without room looks all the same`() = runTest {
        val world = World(this, switch = true)
        world.store.full = true
        world.open()
        world.open()
        assertEquals(1, world.source.asked)
        assertEquals(List(3) { Standing.Behind }, world.standings())
        world.updates.told(all)
        assertEquals(emptySet<NewVersion>(), world.untold())
    }

    @Test
    fun `an app that asks before the store was read waits for it`() = runTest {
        val world = World(this, switch = true)
        world.look()
        world.pass(Duration.ofHours(1))
        // Asked in the same moment as it is made, before any of its own work was done
        val again = LiveUpdates(
            backgroundScope,
            world.source,
            world.store,
            world.settings,
            world.clock,
            "0.0.3",
            world.watch,
        )
        again.opened()
        assertEquals(Unknown.NOT_LOOKED.forAll(), again.state.value.programs.values.map { it.standing })
        again.awaitReady()
        assertEquals(world.state, again.state.value)
        runCurrent()
        assertEquals(1, world.source.asked)
    }

    // What is to be told

    @Test
    fun `each version of each program is told once, and only if the user wants that`() = runTest {
        val world = World(this)
        world.look()
        assertEquals("the switch is off", emptySet<NewVersion>(), world.untold())
        world.turn(on = true)
        assertEquals(all, world.untold())
        world.updates.told(setOf(NewVersion(Program.APP, "0.0.5")))
        assertEquals(all - NewVersion(Program.APP, "0.0.5"), world.untold())
        world.restart()
        assertEquals(all - NewVersion(Program.APP, "0.0.5"), world.untold())
        world.updates.told(all)
        for (day in 1..3) {
            world.pass(Duration.ofDays(2))
            world.open()
            assertEquals(1 + day, world.source.asked)
            assertEquals(emptySet<NewVersion>(), world.untold())
        }
        // The same number of another program is another version
        world.source.put(releases(jbm = "0.0.4", janusos = "0.0.4", app = "0.0.5"))
        world.look()
        assertEquals(setOf(NewVersion(Program.BOOT_MANAGER, "0.0.4")), world.untold())
        world.updates.told(world.untold())
        // One that is withdrawn and comes back is not told again
        world.source.put(releases(jbm = "0.0.3", janusos = "0.0.4", app = "0.0.5"))
        world.look()
        assertEquals(emptySet<NewVersion>(), world.untold())
        world.source.put(releases(jbm = "0.0.4", janusos = "0.0.4", app = "0.0.5"))
        world.look()
        assertEquals(emptySet<NewVersion>(), world.untold())
    }

    @Test
    fun `each switch is for its own versions`() = runTest {
        val world = World(this)
        world.look()
        for (group in UpdateGroup.entries) {
            world.turn(on = true, groups = setOf(group))
            assertEquals(all.filter { it.program.group == group }.toSet(), world.untold())
            assertEquals("the sign in the app is for all", all, world.unseen())
            world.turn(on = false)
            assertEquals(emptySet<NewVersion>(), world.untold())
        }
    }

    @Test
    fun `a version stays unseen until somebody has seen it, told or not, whatever the switch says`() = runTest {
        for (switch in listOf(false, true)) {
            val world = World(this, switch)
            assertEquals(emptySet<NewVersion>(), world.unseen())
            world.look()
            assertEquals(all, world.unseen())
            world.updates.told(all)
            assertEquals("a notification can be wiped away unread", all, world.unseen())
            val app = setOf(NewVersion(Program.APP, "0.0.5"))
            world.updates.seen(app)
            assertEquals(all - app, world.unseen())
            world.restart()
            assertEquals(all - app, world.unseen())
            world.updates.seen(all)
            assertEquals(emptySet<NewVersion>(), world.unseen())
            world.source.put(releases(jbm = "0.0.3", janusos = "0.0.4", app = "0.0.6"))
            world.look()
            assertEquals(setOf(NewVersion(Program.APP, "0.0.6")), world.unseen())
        }
    }

    @Test
    fun `what somebody has seen is not told any more`() = runTest {
        val world = World(this, switch = true)
        world.look()
        world.updates.seen(all)
        assertEquals(emptySet<NewVersion>(), world.untold())
        world.restart()
        assertEquals(emptySet<NewVersion>(), world.untold())
    }

    @Test
    fun `nothing is told of what is not known, or is the newest`() = runTest {
        val world = World(this, switch = true)
        world.watch.value = World.watch("0.0.4", null)
        world.open()
        assertEquals(setOf(NewVersion(Program.APP, "0.0.5")), world.untold())
        world.watch.value = null
        runCurrent()
        assertEquals(setOf(NewVersion(Program.APP, "0.0.5")), world.untold())
        assertEquals(setOf(NewVersion(Program.APP, "0.0.5")), world.unseen())
        world.source.put(list(format = "3"))
        world.look()
        assertEquals(emptySet<NewVersion>(), world.untold())
        assertEquals(emptySet<NewVersion>(), world.unseen())
    }

    @Test
    fun `what is told while a look is under way stays told`() = runTest {
        val world = World(this, switch = true)
        world.open()
        world.source.takes = 5.minutes
        world.look()
        world.updates.told(all)
        world.pass(Duration.ofMinutes(6))
        assertEquals(LookState.Idle, world.state.look)
        world.restart()
        assertEquals(emptySet<NewVersion>(), world.untold())
        assertEquals(KnownUpdates().copy(told = all).told, world.store.known.told)
    }

    @Test
    fun `the log says what came of it and nothing of the watch`() = runTest {
        val world = World(this)
        world.look()
        world.source.put("<html>")
        world.look()
        world.source.answer = Fetched.Failed(LookProblem.NO_NETWORK)
        world.look()
        assertEquals(3, world.log.size)
        assertTrue(world.log.toString(), world.log.none { WATCH in it || "0.0.3" in it })
    }
}

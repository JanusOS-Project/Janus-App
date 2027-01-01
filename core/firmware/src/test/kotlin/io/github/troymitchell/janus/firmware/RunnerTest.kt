// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.firmware

import com.dokar.quickjs.binding.function
import io.github.troymitchell.janus.fakes.FakePhoneClock
import io.github.troymitchell.janus.fakes.FakeRadio.Answer
import io.github.troymitchell.janus.fakes.FakeSerialRadio
import io.github.troymitchell.janus.fakes.FakeSerialWatch
import io.github.troymitchell.janus.fakes.MadeProgram
import io.github.troymitchell.janus.fakes.PlayScene
import io.github.troymitchell.janus.fakes.PlayWatchCenter
import io.github.troymitchell.janus.model.FirmwareEnd
import io.github.troymitchell.janus.model.FirmwareFile
import io.github.troymitchell.janus.model.FirmwareProblem
import io.github.troymitchell.janus.model.FirmwareStep
import io.github.troymitchell.janus.model.FirmwareTarget
import io.github.troymitchell.janus.model.Loan
import io.github.troymitchell.janus.model.WatchAfter
import io.github.troymitchell.janus.model.WatchId
import io.github.troymitchell.janus.model.WatchLoan
import io.github.troymitchell.janus.model.WatchProgram
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The whole way against a watch that nobody has paired: the library in its engine, in virtual time. */
@OptIn(ExperimentalCoroutinesApi::class)
class RunnerTest {
    private class World(val test: TestScope, val watch: FakeSerialWatch, vararg others: FakeSerialWatch) {
        val radio = FakeSerialRadio(watch, *others)
        val steps = mutableListOf<FirmwareStep>()
        val log = mutableListOf<String>()
        val recalled = Job()
        val runner = RamRunner(
            scope = test.backgroundScope,
            center = PlayWatchCenter(PlayScene(link = null)),
            loan = object : WatchLoan {
                override suspend fun <T> borrow(id: WatchId?, use: suspend (Loan) -> T) = use(object : Loan {
                    override val key = null
                    override val recalled = this@World.recalled
                })
            },
            radio = radio,
            clock = FakePhoneClock { test.currentTime },
            log = log::add,
            time = test.testScheduler.timeSource,
            thread = { StandardTestDispatcher(test.testScheduler) },
        )

        init {
            test.backgroundScope.launch { runner.run.collect { run -> run?.let { steps += it.step } } }
        }

        suspend fun file(bytes: ByteArray = MadeProgram.forRam()) = runner.read(bytes) as FirmwareFile.Program

        suspend fun start(program: WatchProgram, file: ByteArray = MadeProgram.forRam()) {
            watch.start(program)
            runner.start(file(file), FirmwareTarget(watch.idIn(program), program, known = false))
        }

        suspend fun failed(problem: FirmwareProblem, after: WatchAfter) {
            val end = end() as FirmwareEnd.Failed
            assertEquals("$end, $log, ${watch.log}", problem to after, end.problem to end.watch)
        }

        suspend fun until(what: (FirmwareStep) -> Boolean): FirmwareStep = withTimeout(10.minutes) {
            runner.run.mapNotNull { it?.step }.first(what)
        }

        suspend fun end() = (until { it is FirmwareStep.Ended } as FirmwareStep.Ended).end
    }

    private fun world(watch: (TestScope) -> FakeSerialWatch, run: suspend World.() -> Unit) = runTest {
        World(this, watch(this)).run()
    }

    private val empty: (TestScope) -> FakeSerialWatch = { FakeSerialWatch(it.backgroundScope, installed = null) }
    private val whole: (TestScope) -> FakeSerialWatch = {
        FakeSerialWatch(it.backgroundScope, WatchId("ours"), bootId = WatchId("boot"))
    }

    @Test
    fun `a file says what it is`() = world(watch = empty) {
        val program = file()
        assertEquals(WatchProgram.JANUS_OS, program.program)
        assertEquals("0.0.9", program.version)
        assertEquals("HK10 Pro Max+", program.model)
        val boot = file(MadeProgram.forRam(MadeProgram.bytes("Janus Boot Manager 0.1.0"), model = null))
        assertEquals(WatchProgram.BOOT_MANAGER, boot.program)
        assertEquals("0.1.0", boot.version)
        assertEquals(null, boot.model)
        // By the library's names. A model it has none for is shown as the package has it
        assertEquals("HK10 Pro Max", file(MadeProgram.forRam(model = "hk10promax")).model)
        assertEquals("HK10 ULTRA3", file(MadeProgram.forRam(model = "hk10ultra3")).model)
        assertEquals("newwatch2", file(MadeProgram.forRam(model = "newwatch2")).model)
        val unknown = file(MadeProgram.forRam(MadeProgram.bytes("Something else")))
        assertEquals(null, unknown.program)
    }

    @Test
    fun `a file says whether it leaves the flash alone`() = world(watch = empty) {
        val said = mapOf(
            "JanusOS 0.0.9" to false,
            "JanusOS 0.0.9-1a2b3c4+trace" to false,
            "JanusOS 0.0.9-1a2b3c4+ram" to true,
            "JanusOS 0.0.9-1a2b3c4+ramtrace" to true,
            "JanusOS 0.0.9-1a2b3c4+record" to true,
            "JanusOS" to null,
            "Janus Boot Manager 0.1.0" to null,
            "Something else" to null,
        )
        for ((name, leaves) in said) {
            assertEquals(name, leaves, file(MadeProgram.forRam(MadeProgram.bytes(name))).leavesFlash)
        }
    }

    @Test
    fun `what cannot run from RAM is refused with its reason`() = world(watch = empty) {
        val whole = MadeProgram.forRam()
        val files = mapOf(
            ByteArray(0) to FirmwareFile.Why.NO_PACKAGE,
            ByteArray(5000) { it.toByte() } to FirmwareFile.Why.NO_PACKAGE,
            whole.copyOf(whole.size / 2) to FirmwareFile.Why.NO_PACKAGE,
            MadeProgram.zip("holiday.jpg" to ByteArray(100)) to FirmwareFile.Why.BROKEN,
            MadeProgram.toInstall() to FirmwareFile.Why.TO_INSTALL,
            ByteArray(FirmwareFile.MOST_BYTES + 1) to FirmwareFile.Why.TOO_LARGE,
        )
        for ((file, why) in files) assertEquals(FirmwareFile.Refused(why), runner.read(file))
        // Damaged in the middle, where the list of files at the end is still whole
        val damaged = whole.copyOf().also { it.fill(7, 1000, 3000) }
        assertEquals(FirmwareFile.Refused(FirmwareFile.Why.BROKEN), runner.read(damaged))
    }

    @Test
    fun `a watch with the boot manager alone runs the program`() = world(watch = empty) {
        start(WatchProgram.BOOT_MANAGER)
        assertEquals(FirmwareEnd.Runs(WatchProgram.JANUS_OS, "0.0.9", sent = true), end())
        assertArrayEquals(MadeProgram.bytes(), watch.received)
        val compared = steps.filterIsInstance<FirmwareStep.Comparing>()
        assertEquals(watch.numbers, compared.map { it.number })
        assertEquals(WatchProgram.BOOT_MANAGER, compared.single().by)
        val percents = steps.filterIsInstance<FirmwareStep.Sending>().map { it.percent }
        assertTrue("$percents", percents.size > 5 && percents == percents.sorted())
        assertEquals(FirmwareStep.Starting, steps[steps.lastIndex - 1])
        // The program that was sent knows the key, is asked who it is, and nothing else
        assertEquals(listOf("runs JANUS_OS 0.0.9", "known"), watch.log.takeLast(2))
        assertFalse(watch.connected)
        assertEquals(1, watch.numbers.size)
    }

    @Test
    fun `from JanusOS the watch goes by its boot manager, at another address and with one number`() = world(
        watch = whole,
    ) {
        start(WatchProgram.JANUS_OS)
        assertEquals(FirmwareEnd.Runs(WatchProgram.JANUS_OS, "0.0.9", sent = true), end())
        assertEquals(1, watch.numbers.size)
        assertTrue("$steps", FirmwareStep.Restarting in steps)
    }

    @Test
    fun `a watch that is not there is said to be so, and nothing else happened`() = world(watch = empty) {
        runner.start(file(), FirmwareTarget(watch.id, WatchProgram.BOOT_MANAGER, known = false))
        failed(FirmwareProblem.NOT_REACHED, WatchAfter.AS_BEFORE)
    }

    @Test
    fun `what the watch's user says no to is not asked again`() = world(watch = whole) {
        for ((answer, problem) in mapOf(
            Answer.NO to FirmwareProblem.REFUSED,
            Answer.NOTHING to FirmwareProblem.NOBODY,
        )) {
            watch.script.answer = answer
            start(WatchProgram.JANUS_OS)
            failed(problem, WatchAfter.AS_BEFORE)
            test.testScheduler.advanceTimeBy(5.minutes)
        }
        assertEquals(2, watch.numbers.size)
        assertEquals(2, radio.opened)
    }

    @Test
    fun `a watch that is busy is waited for, and then it asks`() = world(watch = empty) {
        watch.script.busy = 2
        start(WatchProgram.BOOT_MANAGER)
        assertEquals(FirmwareEnd.Runs(WatchProgram.JANUS_OS, "0.0.9", sent = true), end())
        val waited = steps.indexOf(FirmwareStep.Waiting)
        assertTrue("$steps", waited > 0 && steps[waited + 1] is FirmwareStep.Comparing)
        assertEquals(1, watch.numbers.size)
    }

    @Test
    fun `a program for another model is not sent`() = world(watch = whole) {
        watch.script.model = "hk10promax"
        start(WatchProgram.JANUS_OS)
        failed(FirmwareProblem.OTHER_MODEL, WatchAfter.AS_BEFORE)
        assertFalse("${watch.log}", watch.log.any { "restarts" in it })
        start(WatchProgram.JANUS_OS, MadeProgram.forRam(model = "hk10promax"))
        assertEquals(FirmwareEnd.Runs(WatchProgram.JANUS_OS, "0.0.9", sent = true), end())
    }

    /** Each says which watch it is, in its own boot manager as in JanusOS. */
    @Test
    fun `an ULTRA3 takes what is made for it, and neither it nor another what is made for the other kind`() {
        val kinds = listOf(
            "hk10ultra3" to "hk10promaxplus",
            "hk10promaxplus" to "hk10ultra3",
            "hk10promax" to "hk10ultra3",
        )
        for ((model, other) in kinds) {
            for (from in WatchProgram.entries) {
                world(watch = whole) {
                    watch.script.model = model
                    start(from, MadeProgram.forRam(model = other))
                    failed(FirmwareProblem.OTHER_MODEL, WatchAfter.AS_BEFORE)
                    assertEquals("for $other, on $model in $from", null, watch.received)
                    assertFalse("${watch.log}", watch.log.any { "restarts" in it })
                    start(from, MadeProgram.forRam(model = model))
                    assertEquals(FirmwareEnd.Runs(WatchProgram.JANUS_OS, "0.0.9", sent = true), end())
                }
            }
        }
    }

    /**
     * It is dark there and installs nothing, and until there is a release for the watch it is all its owner can have.
     * Nobody has looked for releases here, and the program does not wait for that.
     */
    @Test
    fun `through a boot manager for other watches an ULTRA3 takes a program into its RAM`() = world(watch = empty) {
        watch.script.ownName = "HK10 ULTRA3"
        start(WatchProgram.BOOT_MANAGER, MadeProgram.forRam(model = "hk10ultra3"))
        assertEquals(FirmwareEnd.Runs(WatchProgram.JANUS_OS, "0.0.9", sent = true), end())
        assertArrayEquals(MadeProgram.bytes(), watch.received)
    }

    @Test
    fun `a boot manager that takes no program says so, and JanusOS runs again if it did before`() = world(
        watch = whole,
    ) {
        watch.script.takesPrograms = false
        start(WatchProgram.JANUS_OS)
        failed(FirmwareProblem.NOT_OFFERED, WatchAfter.JANUS_OS_AGAIN)
        test.testScheduler.advanceTimeBy(1.minutes)
        assertEquals(WatchProgram.JANUS_OS to "0.0.1", watch.running)
        start(WatchProgram.BOOT_MANAGER)
        failed(FirmwareProblem.NOT_OFFERED, WatchAfter.AS_BEFORE)
        // One that does, but not this one
        watch.script.takesPrograms = true
        watch.script.refusesPackage = true
        start(WatchProgram.BOOT_MANAGER)
        failed(FirmwareProblem.NOT_TAKEN, WatchAfter.IN_MENU)
        assertEquals("package-refused (8)", (end() as FirmwareEnd.Failed).detail)
    }

    /** The library writes nothing to a watch with a table that no watch can have. The RAM is open on any. */
    @Test
    fun `whatever table the watch has, it takes a program into its RAM`() {
        val today = FakeSerialWatch.tableOf(0x2c0000, 0x4c0000)
        val old = FakeSerialWatch.tableOf(0xa40000, 0xc40000)
        val mixed = FakeSerialWatch.tableOf(0x2c0000, 0xc40000)
        val tables = mapOf(
            "today's places" to today,
            "the old places" to old,
            "one place of each" to mixed,
            "places that nobody knows" to FakeSerialWatch.tableOf(0x700000, 0x900000),
            "no table that can be read" to ByteArray(old.size) { 0x5a },
            "nothing to say" to ByteArray(0),
        )
        for ((what, table) in tables) {
            runTest {
                withEngine(StandardTestDispatcher(testScheduler)) { js ->
                    val said = mutableListOf<Boolean>()
                    js.function("table") { table.asUByteArray() }
                    js.function("say") { (yes) -> said += yes as Boolean }
                    js.run(
                        "import { strangeTable, takenOver } from 'webota/lib/watches.js';" +
                            "say(takenOver(table())); say(strangeTable(table()));",
                    )
                    val ours = table === today || table === old
                    assertEquals("$what, to the library", listOf(ours, table === mixed), said)
                }
            }
            for (from in WatchProgram.entries) {
                world(watch = whole) {
                    watch.script.table = table
                    start(from)
                    assertEquals(
                        "$what, from $from: ${watch.log}",
                        FirmwareEnd.Runs(WatchProgram.JANUS_OS, "0.0.9", sent = true),
                        end(),
                    )
                }
            }
        }
    }

    @Test
    fun `stopped at any step, the watch is where it was`() {
        val steps = mapOf<String, (FirmwareStep) -> Boolean>(
            "at once" to { true },
            "with the number" to { it is FirmwareStep.Comparing },
            "in the restart" to { it is FirmwareStep.Restarting },
            "at the first byte" to { it is FirmwareStep.Sending },
            "in the middle" to { it is FirmwareStep.Sending && it.percent > 40 },
        )
        for ((name, step) in steps) {
            world(watch = whole) {
                start(WatchProgram.JANUS_OS)
                until(step)
                runner.stop()
                val end = end() as FirmwareEnd.Failed
                assertEquals("$name: $end, ${watch.log}", FirmwareProblem.STOPPED, end.problem)
                test.testScheduler.advanceTimeBy(1.minutes)
                assertEquals("$name: $end, ${watch.log}", WatchProgram.JANUS_OS to "0.0.1", watch.running)
                assertFalse(name, watch.connected)
                val touched = watch.log.any { "BOOT_MANAGER" in it }
                assertEquals(name, if (touched) WatchAfter.JANUS_OS_AGAIN else WatchAfter.AS_BEFORE, end.watch)
            }
        }
    }

    @Test
    fun `a radio that is wanted back is given back as with Stop`() = world(watch = whole) {
        start(WatchProgram.JANUS_OS)
        until { it is FirmwareStep.Sending }
        recalled.complete()
        failed(FirmwareProblem.STOPPED, WatchAfter.JANUS_OS_AGAIN)
    }

    @Test
    fun `once all of it is there, there is nothing to stop`() = world(watch = whole) {
        watch.script.silent = true
        start(WatchProgram.JANUS_OS)
        until { it is FirmwareStep.Starting }
        runner.stop()
        assertEquals(FirmwareEnd.Silent, end())
    }

    /** What is said of the watch at the end has to be true, wherever the connection goes. */
    @Test
    fun `the connection may go at any moment`() {
        val small = MadeProgram.forRam(MadeProgram.bytes(size = 9_000))
        for (from in WatchProgram.entries) {
            var frame = 1
            var reached = true
            while (reached) {
                world(watch = whole) {
                    watch.script.loseAfter = frame
                    start(from, small)
                    val end = end()
                    val about = "from $from, lost at frame $frame: $end, $steps, $log, ${watch.log}"
                    test.testScheduler.advanceTimeBy(1.minutes)
                    assertFalse(about, watch.connected)
                    when (end) {
                        is FirmwareEnd.Runs -> assertEquals(about, end.program to end.version, watch.running)

                        is FirmwareEnd.Silent -> throw AssertionError(about)

                        is FirmwareEnd.Failed -> {
                            val runs = watch.running?.first
                            when (end.watch) {
                                WatchAfter.AS_BEFORE -> assertEquals(about, from, runs)
                                WatchAfter.JANUS_OS_AGAIN -> assertEquals(about, WatchProgram.JANUS_OS, runs)
                                WatchAfter.IN_MENU -> assertEquals(about, WatchProgram.BOOT_MANAGER, runs)
                                WatchAfter.UNKNOWN -> throw AssertionError(about)
                            }
                        }
                    }
                    reached = watch.script.loseAfter == null
                }
                frame++
            }
        }
    }

    @Test
    fun `a program that does not answer, or not as itself, is not said to run`() = world(watch = whole) {
        watch.script.silent = true
        start(WatchProgram.BOOT_MANAGER)
        assertEquals(FirmwareEnd.Silent, end())
        watch.script.silent = false
        watch.script.crashes = true
        start(WatchProgram.BOOT_MANAGER)
        assertEquals(FirmwareEnd.Runs(WatchProgram.JANUS_OS, "0.0.1", sent = false), end())
    }

    @Test
    fun `a watch that has lost the key asks once more, but what was sent asks nobody`() = world(watch = whole) {
        watch.script.losesKey = true
        start(WatchProgram.JANUS_OS)
        // The second number gave a new key, and the next restart takes that as well: nothing proves who answers
        assertEquals(FirmwareEnd.Silent, end())
        assertEquals(2, watch.numbers.size)
        // First by JanusOS, and then by the boot manager, whose screen may be dark
        val asked = steps.filterIsInstance<FirmwareStep.Comparing>().map { it.by }
        assertEquals(listOf(WatchProgram.JANUS_OS, WatchProgram.BOOT_MANAGER), asked)
    }

    @Test
    fun `a watch that does not come back is waited for, not for ever`() = world(watch = whole) {
        watch.script.staysAway = true
        start(WatchProgram.JANUS_OS)
        failed(FirmwareProblem.NOT_REACHED, WatchAfter.UNKNOWN)
    }

    @Test
    fun `connecting is tried again while nobody was asked`() = world(watch = whole) {
        radio.failing = 3
        start(WatchProgram.JANUS_OS)
        assertEquals(FirmwareEnd.Runs(WatchProgram.JANUS_OS, "0.0.9", sent = true), end())
    }

    @Test
    fun `a system that hangs up for its old key is not tried for ever, one that drops the key gets on`() {
        val always = Int.MAX_VALUE
        // At first, when the boot manager was reached for, and when the program should say who it is
        val cases = listOf(
            WatchProgram.JANUS_OS to WatchAfter.AS_BEFORE,
            WatchProgram.BOOT_MANAGER to WatchAfter.IN_MENU,
        )
        for ((program, after) in cases) {
            world(watch = whole) {
                watch.script.oldKeys[program] = always
                start(WatchProgram.JANUS_OS)
                failed(FirmwareProblem.OLD_KEY, after)
            }
            world(watch = whole) {
                watch.script.oldKeys[program] = 1
                start(WatchProgram.JANUS_OS)
                assertEquals(FirmwareEnd.Runs(WatchProgram.JANUS_OS, "0.0.9", sent = true), end())
            }
        }
        world(watch = empty) {
            watch.script.samePlace = true
            watch.script.oldKeys[WatchProgram.JANUS_OS] = always
            start(WatchProgram.BOOT_MANAGER)
            failed(FirmwareProblem.OLD_KEY, WatchAfter.UNKNOWN)
            assertEquals(WatchProgram.JANUS_OS to "0.0.9", watch.running)
        }
    }

    @Test
    fun `another watch around is never taken for ours`() = runTest {
        val neighbor = FakeSerialWatch(backgroundScope, WatchId("neighbor"))
        neighbor.start(WatchProgram.BOOT_MANAGER)
        World(this, whole(this), neighbor).run {
            start(WatchProgram.JANUS_OS)
            assertEquals(FirmwareEnd.Runs(WatchProgram.JANUS_OS, "0.0.9", sent = true), end())
            assertEquals(listOf("runs BOOT_MANAGER ${FakeSerialWatch.BOOT_VERSION}"), neighbor.log)
        }
    }

    /** Where a program from RAM answers is new each time, so its name is all there is to look for. */
    @Test
    fun `another watch that comes meanwhile is asked for the key, and ours is found behind it`() = runTest {
        val neighbor = FakeSerialWatch(backgroundScope, WatchId("neighbor"))
        World(this, whole(this), neighbor).run {
            start(WatchProgram.JANUS_OS)
            until { it is FirmwareStep.Starting }
            neighbor.start(WatchProgram.JANUS_OS, "0.0.9")
            assertEquals(FirmwareEnd.Runs(WatchProgram.JANUS_OS, "0.0.9", sent = true), end())
            assertTrue("${watch.log}", watch.log.last() == "known")
            assertEquals(emptyList<String>(), neighbor.numbers)
        }
    }

    @Test
    fun `another watch alone is not said to run the program, and is left in peace`() = runTest {
        val neighbor = FakeSerialWatch(backgroundScope, WatchId("neighbor"))
        World(this, whole(this), neighbor).run {
            watch.script.silent = true
            start(WatchProgram.JANUS_OS)
            until { it is FirmwareStep.Starting }
            neighbor.start(WatchProgram.JANUS_OS, "0.0.9")
            val before = radio.opened
            assertEquals(FirmwareEnd.Silent, end())
            assertTrue("${radio.opened - before}", radio.opened - before in 1..9)
        }
    }

    @Test
    fun `from RAM to RAM again, each time at another place`() = world(watch = whole) {
        start(WatchProgram.JANUS_OS)
        end()
        val now = runner.targets().first { it.isNotEmpty() }.single()
        assertFalse("$now", now.id == watch.id)
        runner.start(file(), now)
        assertEquals(FirmwareEnd.Runs(WatchProgram.JANUS_OS, "0.0.9", sent = true), end())
        assertFalse(now.id in runner.targets().first { it.isNotEmpty() }.map { it.id })
    }

    /** What a release has for the RAM beside JanusOS. It answers where the one that is installed does. */
    @Test
    fun `the boot manager itself runs from RAM`() {
        val file = MadeProgram.forRam(MadeProgram.bytes("Janus Boot Manager 0.0.9"))
        for (from in WatchProgram.entries) {
            world(watch = whole) {
                start(from, file)
                assertEquals(FirmwareEnd.Runs(WatchProgram.BOOT_MANAGER, "0.0.9", sent = true), end())
                assertEquals(1, watch.numbers.size)
            }
        }
    }

    /** The installed JanusOS is not where the one in RAM was. */
    @Test
    fun `from RAM and stopped, the installed one is found at its own place`() = world(watch = whole) {
        start(WatchProgram.JANUS_OS, MadeProgram.forRam(MadeProgram.bytes("JanusOS 0.0.9-1a2b3c4+ram")))
        assertEquals(FirmwareEnd.Runs(WatchProgram.JANUS_OS, "0.0.9-1a2b3c4+ram", sent = true), end())
        val now = runner.targets().first { it.isNotEmpty() }.single()
        runner.start(file(), now)
        until { it is FirmwareStep.Sending }
        runner.stop()
        failed(FirmwareProblem.STOPPED, WatchAfter.JANUS_OS_AGAIN)
        assertEquals(WatchProgram.JANUS_OS to "0.0.1", watch.running)
        assertEquals(listOf(watch.id), runner.targets().first { it.isNotEmpty() }.map { it.id })
    }

    @Test
    fun `one at a time, and the end stays until it was seen`() = world(watch = whole) {
        start(WatchProgram.JANUS_OS)
        runner.dismiss()
        val first = checkNotNull(runner.run.value).program
        runner.start(file(), FirmwareTarget(watch.id, WatchProgram.JANUS_OS, known = false))
        assertTrue(first === runner.run.value?.program)
        end()
        assertTrue(runner.run.value != null)
        runner.dismiss()
        assertEquals(null, runner.run.first())
    }
}

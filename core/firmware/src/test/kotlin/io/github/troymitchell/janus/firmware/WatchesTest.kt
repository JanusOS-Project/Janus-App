// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.firmware

import com.dokar.quickjs.binding.function
import io.github.troymitchell.janus.fakes.MadeProgram
import io.github.troymitchell.janus.model.FirmwareProblem
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** The kinds of watch that the library knows, and what it says where a watch has something of another kind. */
class WatchesTest {
    /** The app offers no watch in the firmware of its maker. Should one be reached all the same, nothing goes to it. */
    @Test
    fun `a watch in its own firmware is known by its name, and gets nothing`() {
        val names = mapOf(
            "HK10 PRO MAX " to "hk10promax",
            "HK10 PRO MAX+" to "hk10promaxplus",
            "HK10 ULTRA3" to "hk10ultra3",
            "HK10 ULTRA4" to null,
        )
        for ((name, model) in names) {
            runTest {
                withEngine(StandardTestDispatcher(testScheduler)) { js ->
                    val sent = mutableListOf<ByteArray>()
                    val results = mutableListOf<Said>()
                    var host: Host? = null
                    host = Host(backgroundScope, testScheduler.timeSource, MadeProgram.forRam(model = model)) {
                        if (it.what != "result") return@Host
                        results += it
                        host?.end()
                    }
                    host.link = object : Host.Link {
                        override suspend fun send(packet: ByteArray) {
                            sent += packet
                        }

                        override fun disconnect() = Unit
                        override fun reconnect(program: String) = throw AssertionError("looks for $program")
                    }
                    host.up(name, 244)
                    host.install(js)
                    js.function("known") { (key) -> assertEquals(name, model, key) }
                    js.run(
                        "import { watchByName } from 'webota/lib/watches.js';" +
                            "import { load } from 'firmware/start.js';" +
                            "known(watchByName('$name')?.key ?? null); await load();",
                    )
                    val result = results.single()
                    assertEquals(name, "not-jbm", result.part("why")?.text("reason"))
                    assertEquals(name, "stock", result.text("now"))
                    assertFalse(name, checkNotNull(result.flag("begun")))
                    assertEquals(name, 0, sent.size)
                }
            }
        }
    }

    /**
     * There are two boot managers. One that is for other watches calls the watch unknown, and has read the name that the
     * watch's own firmware has for it.
     */
    @Test
    fun `a boot manager for other watches is found out by the watch's own name`() = runTest {
        val facts = mapOf(
            // The ULTRA3, in the one of the other two and in its own
            "'hk10ultra3', { model: 'unknown', vendor: { name: 'HK10 ULTRA3' } }" to FirmwareProblem.OTHER_BOOT_MANAGER,
            "'hk10ultra3', { model: 'hk10ultra3', vendor: { name: 'HK10 ULTRA3' } }" to null,
            // These two have the same one
            "'hk10promax', { model: 'hk10promax', vendor: { name: 'HK10 PRO MAX ' } }" to null,
            "'hk10promaxplus', { model: 'hk10promaxplus', vendor: { name: 'HK10 PRO MAX+' } }" to null,
        )
        withEngine(StandardTestDispatcher(testScheduler)) { js ->
            for ((watch, expected) in facts) {
                val reasons = mutableListOf<String>()
                js.function("reason") { (name) -> reasons += name as String }
                js.run(
                    "import { checkWatch, watchByKey } from 'webota/lib/watches.js';" +
                        "const is = (key, facts) => checkWatch(watchByKey(key), facts);" +
                        "for (const why of is($watch)) reason(why.reason);",
                )
                assertEquals(watch, listOfNotNull(expected), reasons.map(::problem))
            }
        }
    }
}

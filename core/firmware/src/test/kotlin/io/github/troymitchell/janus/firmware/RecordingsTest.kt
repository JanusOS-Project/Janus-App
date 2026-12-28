// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.firmware

import com.dokar.quickjs.binding.asyncFunction
import com.dokar.quickjs.binding.function
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The library in the app's engine, with the app's cryptography, says what it says elsewhere. */
class RecordingsTest {
    @Test
    fun `every recording is made again, byte for byte`() = runTest {
        val same = mutableMapOf<String, Boolean>()
        withEngine(StandardTestDispatcher(testScheduler), mapOf("node:fs" to FILES)) { js ->
            js.function("resource") { (name) -> resource(name as String).asUByteArray() }
            js.asyncFunction("sleep") { (ms) -> delay((ms as Number).toLong().milliseconds) }
            Host(this, testScheduler.timeSource, ByteArray(0)) { }.install(js)
            js.function("compared") { (name, equal) -> same[name as String] = equal as Boolean }
            js.run(PLAY)
        }
        assertTrue("$same", same.size > 25 && "host-from-janus" in same)
        assertEquals(emptySet<String>(), same.filterValues { !it }.keys)
    }

    private companion object {
        /** The recordings are files of the repository there, and resources here. */
        const val FILES = "export const readFileSync = (url) => resource(url.path);"

        /** What a browser has and the language does not. A timer that waits for an answer never has to go off. */
        const val PLAY = """
            globalThis.URL = class { constructor(path) { this.path = 'webota/test/' + path; } };
            globalThis.setTimeout = (fn, ms) => {
              const timer = { live: true };
              if (ms <= 500) sleep(ms).then(() => timer.live && fn());
              return timer;
            };
            globalThis.clearTimeout = (timer) => { if (timer) timer.live = false; };
            const { scenarios, recording } = await import('webota/test/scenarios.mjs');
            const { hostScenarios } = await import('webota/test/host-scenarios.mjs');
            const { webCrypto } = await import('firmware/crypto.js');
            const all = { ...await scenarios(), ...await hostScenarios(webCrypto(phone)) };
            for (const [name, now] of Object.entries(all)) {
              const then = recording(name);
              compared(name, then.length === now.length && then.every((byte, i) => byte === now[i]));
            }
        """
    }
}

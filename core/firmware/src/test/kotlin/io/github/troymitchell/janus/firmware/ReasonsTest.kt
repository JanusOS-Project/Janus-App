// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.firmware

import com.dokar.quickjs.binding.function
import io.github.troymitchell.janus.model.FirmwareProblem
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The library's own list, against what the app makes of it. */
class ReasonsTest {
    @Test
    fun `every reason of the library has its place, or is meant to have no words of its own`() = runTest {
        val reasons = mutableListOf<String>()
        withEngine(StandardTestDispatcher(testScheduler)) { js ->
            js.function("reason") { (name) -> reasons += name as String }
            js.run("import { REASONS } from 'webota/lib/reasons.js'; for (const name of REASONS) reason(name);")
        }
        assertTrue("$reasons", reasons.size > 80 && "jbm-behind" in reasons)
        val nowhere = reasons.filter { it !in AFTER_ALL && problem(it) == null }
        assertEquals("new in the library: give them a place in problem()", emptyList<String>(), nowhere)
    }

    /** Of the reasons that only an install has, the user can do something about these. */
    @Test
    fun `a boot manager that is too old for JanusOS, or for other watches, has words of its own`() {
        assertEquals(FirmwareProblem.OLD_BOOT_MANAGER, problem("jbm-behind"))
        assertEquals(FirmwareProblem.OTHER_BOOT_MANAGER, problem("jbm-foreign"))
        for (reason in listOf("table-unknown", "jbm-stayed", "jbm-newest", "jbm-unknown")) {
            assertEquals(reason, FirmwareProblem.FAILED, problem(reason))
        }
    }
}

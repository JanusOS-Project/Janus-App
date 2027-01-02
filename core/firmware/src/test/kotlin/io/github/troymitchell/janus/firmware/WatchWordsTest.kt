// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.firmware

import com.dokar.quickjs.binding.function
import io.github.troymitchell.janus.model.FirmwareProblem
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the boot manager says in English, as it comes to the app's page. That the library knows every sentence of every
 * boot manager is tested in janus-webota, against its source. Here are those that were not known once, fourteen of
 * them in boot managers that watches have: none of them may be lost again.
 */
class WatchWordsTest {
    @Test
    fun `each sentence comes to its words, also one that was cut`() = runTest {
        val come = mutableMapOf<String, Pair<FirmwareProblem?, String>>()
        withEngine(StandardTestDispatcher(testScheduler)) { js ->
            js.function("sentence") { (number) -> SENTENCES[(number as Number).toInt()].sent }
            js.function("why") { (sent, why) ->
                val said = Said(why as Map<*, *>)
                come[sent as String] = problem(said.text("reason").orEmpty()) to said.detail()
            }
            js.run(
                "import { watchWords } from 'webota/lib/watch-words.js';" +
                    "for (let i = 0; i < ${SENTENCES.size}; i++) { const s = sentence(i); why(s, watchWords(s)); }",
            )
        }
        assertEquals(18, SENTENCES.size)
        assertEquals("cut", 3, SENTENCES.count { it.cut })
        for (it in SENTENCES) assertEquals(it.sent, it.problem to it.detail, come[it.sent])
    }

    /** `WebWordsTest` in `ui:screens` has the words. */
    @Test
    fun `what the page has one word for is one problem here`() = runTest {
        val kinds = mutableMapOf<String, MutableSet<String>>()
        withEngine(StandardTestDispatcher(testScheduler)) { js ->
            js.function("reason") { (kind, name) -> kinds.getOrPut(kind as String, ::mutableSetOf) += name as String }
            js.run(
                "import { TROUBLES } from 'webota/page/troubles.js'; import { REASONS } from 'webota/lib/reasons.js';" +
                    "for (const kind in TROUBLES) for (const name of TROUBLES[kind]) reason(kind, name);" +
                    "for (const name of REASONS) reason('all', name);",
            )
        }
        val all = kinds.getValue("all")
        for ((kind, problem) in SAME) {
            val here = all.filterTo(mutableSetOf()) { problem(it) == problem }
            assertTrue(kind, here.isNotEmpty())
            assertEquals(kind, kinds[kind], here)
        }
    }

    private class Sentence(whole: String, val problem: FirmwareProblem, val detail: String) {
        val sent = whole.take(ROOM)
        val cut = whole.length > ROOM
    }

    private companion object {
        /** What the boot manager's view has room for. */
        const val ROOM = 63

        val SAME = mapOf(
            "battery" to FirmwareProblem.BATTERY_LOW,
            "inram" to FirmwareProblem.BOOT_MANAGER_IN_RAM,
            "power" to FirmwareProblem.NOT_POWERED_OFF,
        )

        /** Why its next start did not put the watch's own firmware back: a sentence around its reason. */
        fun notBack(reason: String, vararg texts: String) =
            texts.map { Sentence("Not restored: $it.", FirmwareProblem.FAILED, "$reason $it") }

        val SENTENCES = listOf(
            Sentence("This JBM runs from RAM.", FirmwareProblem.BOOT_MANAGER_IN_RAM, "jbm-in-ram"),
            Sentence(
                "Not powered off: this watch might not turn on again.",
                FirmwareProblem.NOT_POWERED_OFF,
                "not-powered-off",
            ),
            Sentence(
                "Connect to the watch from the web page on your phone.",
                FirmwareProblem.FAILED,
                "number-needed",
            ),
            Sentence("Its partition table is not one JBM knows.", FirmwareProblem.FAILED, "flash-unknown"),
            Sentence("Starting JanusOS failed (-5)", FirmwareProblem.FAILED, "watch-failed (-5)"),
            Sentence("Telling the watch's model failed (-5)", FirmwareProblem.FAILED, "watch-failed (-5)"),
            Sentence(
                "HK10 ULTRA3 needs a boot manager of its own.",
                FirmwareProblem.OTHER_BOOT_MANAGER,
                "jbm-foreign HK10 ULTRA3 needs a boot manager of its own.",
            ),
            // The longest name and number that a watch can have
            Sentence(
                "${"A".repeat(32)} (4294967295) is not a watch JBM knows.",
                FirmwareProblem.FAILED,
                "model-unknown ${"A".repeat(32)} (4294967295) is not a watch JB",
            ),
        ) + notBack(
            "tables-bad",
            "the backup table's block does not read",
            "the backup table's block holds something else",
            "the backup table did not write, nor erase again",
            "the backup table does not read, and neither JBM slot holds this JBM",
        ) + notBack(
            "taken-over",
            "JBM has begun to take the watch over",
            "the other JBM slot holds no JBM the record has",
            "the other JBM slot does not read",
            "the other JBM slot is not a JBM",
            "the other JBM slot is not what the record has",
            "the other JBM slot is this JBM's version, or none",
        )
    }
}

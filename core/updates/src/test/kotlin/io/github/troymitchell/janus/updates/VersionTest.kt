// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.updates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VersionTest {
    private fun version(text: String) = requireNotNull(Version.read(text)) { text }

    /** The same rows as in test/rules.test.mjs of the install page, which has to come to the same end. */
    @Test
    fun `by number, and a build is older than the release of its number`() {
        val up = listOf(
            "0.0.1-1a2b3c4", "0.0.1", "0.0.2-1a2b3c4", "0.0.2-dirty", "0.0.2", "0.0.9", "0.0.10-1a2b3c4+trace",
            "0.0.10", "0.1.0", "0.10.0", "1.0.0-1a2b3c4-dirty+debug", "1.0.0", "999999999.0.0",
        )
        for ((i, a) in up.withIndex()) {
            for ((k, b) in up.withIndex()) {
                assertEquals("$a, $b", i.compareTo(k), version(a).compareTo(version(b)).coerceIn(-1, 1))
            }
        }
    }

    /** As the page has it: the release itself has nothing behind its number. */
    @Test
    fun `a variant of a release is older than the release`() {
        assertEquals(-1, version("0.0.2+debug").compareTo(version("0.0.2")))
    }

    @Test
    fun `what is no version is none`() {
        val none = listOf(
            "", "0.0", "1", "0.0.2 ", "v0.0.2", "JanusOS 0.0.2", "0.0.2.1", "0.0.2-", "0.0.x", "0.0.2-a b", "dev",
            "0..2", "0.0.9999999999", "-1.0.0", "0.0.2\n",
        )
        for (text in none) assertNull(text, Version.read(text))
    }
}

// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.updates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class JsonTest {
    @Test
    fun `every kind of value is read as what it is`() {
        val read = readJson(
            """ {"text": "a \"b\" \\ \/ \b\f\n\r\t \u7f16\uD83D\ude00 手表", "one": 1, "less": -0.5e2, "no": null,
                "yes": true, "not": false, "none": [], "nothing": {}, "": [[1], {"a": [2, 3]}]} """,
        )
        assertEquals(
            mapOf(
                "text" to "a \"b\" \\ / \b\u000C\n\r\t 编\uD83D\uDE00 手表",
                "one" to 1L,
                "less" to -50.0,
                "no" to null,
                "yes" to true,
                "not" to false,
                "none" to emptyList<Any>(),
                "nothing" to emptyMap<String, Any>(),
                "" to listOf(listOf(1L), mapOf("a" to listOf(2L, 3L))),
            ),
            read,
        )
        assertEquals("alone", readJson("\"alone\""))
        // Longer than any number of ours, and no reason to fail
        assertEquals(1e30, readJson("1000000000000000000000000000000"))
    }

    @Test
    fun `what is no JSON is refused, wherever it ends`() {
        val whole = """{"a": [1, "b\u0041", true, null], "c": {"d": -1.5}}"""
        readJson(whole)
        // A number alone may end early and still be one
        for (length in whole.indices) {
            assertThrows("$length", NoJsonException::class.java) { readJson(whole.take(length)) }
        }
        val wrong = listOf(
            "", " ", "<html>", "{a: 1}", "{'a': 1}", "{\"a\" 1}", "{\"a\": 1,}", "[1,]", "[1 2]", "[1]]", "{} {}",
            "tru", "nul", "True", "01", "+1", "1.", ".5", "-", "1e", "NaN", "\"a\nb\"", "\"\\x\"", "\"\\u12g4\"",
            "\"\\u+123\"", "\"a", "[1}", "{\"a\": 1, \"a\": 2}", "\uFEFF{}", "// a\n{}",
        )
        for (text in wrong) assertThrows(text, NoJsonException::class.java) { readJson(text) }
    }

    @Test
    fun `a great many brackets are refused and end nothing`() {
        assertThrows(NoJsonException::class.java) { readJson("[".repeat(512 * 1024)) }
        assertThrows(NoJsonException::class.java) { readJson("{\"a\":".repeat(100_000)) }
        readJson("[".repeat(32) + "]".repeat(32))
    }
}

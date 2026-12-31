// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.updates

/** [text] is not JSON, or is deeper than anything that is meant for this app. */
internal class NoJsonException(what: String, at: Int) : Exception("$what at $at")

/**
 * [text] as maps, lists, strings, booleans, null, and for numbers a Long or a Double. No more and no less than what
 * RFC 8259 allows: what comes from the network is the list or it is not, and nothing is guessed. A name that comes twice
 * in an object is refused, as two readers could take another one each.
 *
 * Neither Kotlin nor what the app has for `core` reads JSON: that of Android is in no plain Kotlin, and Wire's is for
 * tests alone. It is little, and does not change.
 */
internal fun readJson(text: String): Any? = JsonReader(text).read()

private class JsonReader(private val text: String) {
    private var at = 0

    fun read(): Any? = value(0).also {
        skip()
        if (at < text.length) fail("more than one value")
    }

    private fun fail(what: String): Nothing = throw NoJsonException(what, at)

    private fun skip() {
        while (at < text.length && text[at] in " \t\r\n") at++
    }

    /** The next character that is no space, which stays. */
    private fun next(): Char {
        skip()
        return text.getOrElse(at) { fail("an end") }
    }

    private fun take(wanted: Char) {
        if (next() != wanted) fail("no $wanted")
        at++
    }

    private fun value(depth: Int): Any? {
        if (depth > DEEPEST) fail("too deep")
        return when (next()) {
            '{' -> members(depth)
            '[' -> elements(depth)
            '"' -> string()
            't' -> word("true", true)
            'f' -> word("false", false)
            'n' -> word("null", null)
            else -> number()
        }
    }

    private fun <T> word(word: String, value: T): T {
        if (!text.startsWith(word, at)) fail("no value")
        at += word.length
        return value
    }

    private fun members(depth: Int): Map<String, Any?> = buildMap {
        list('{', '}') {
            next()
            val name = string()
            take(':')
            if (name in this) fail("a name twice")
            put(name, value(depth + 1))
        }
    }

    private fun elements(depth: Int): List<Any?> = buildList { list('[', ']') { add(value(depth + 1)) } }

    /** What stands between [first] and [last], with commas in between and none at the end. */
    private inline fun list(first: Char, last: Char, one: () -> Unit) {
        take(first)
        if (next() != last) {
            one()
            while (next() == ',') {
                at++
                one()
            }
        }
        take(last)
    }

    private fun string(): String = buildString {
        if (text[at] != '"') fail("no string")
        at++
        while (true) {
            val here = text.getOrElse(at) { fail("an end") }
            at++
            when {
                here == '"' -> return@buildString
                here < ' ' -> fail("a character that has to be written out")
                here == '\\' -> append(escaped())
                else -> append(here)
            }
        }
    }

    private fun escaped(): Char {
        val letter = text.getOrElse(at) { fail("an end") }
        at++
        return when (letter) {
            '"', '\\', '/' -> letter

            'b' -> '\b'

            'f' -> '\u000C'

            'n' -> '\n'

            'r' -> '\r'

            't' -> '\t'

            'u' -> {
                val digits = fourDigits()
                at += digits.length
                digits.toInt(16).toChar()
            }

            else -> fail("no such character")
        }
    }

    private fun fourDigits(): String {
        val digits = text.substring(at, minOf(at + 4, text.length))
        if (digits.length < 4 || digits.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) fail("no number")
        return digits
    }

    private fun number(): Number {
        val found = NUMBER.matchAt(text, at)?.value ?: fail("no value")
        at += found.length
        return found.toLongOrNull() ?: found.toDouble()
    }

    private companion object {
        /** The list is 8 deep. Without a limit half a megabyte of brackets would be the end of the thread's stack. */
        const val DEEPEST = 32
        val NUMBER = Regex("""-?(?:0|[1-9][0-9]*)(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?""")
    }
}

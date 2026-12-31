// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.updates

/**
 * A version as our programs say it: three numbers, and what a build that is no release has behind them, `-1a2b3c4`,
 * `-1a2b3c4-dirty+trace` or `+debug`. Such a build is older than the release of its number. The install page compares in
 * the same way (`compareVersions` in lib/manifest.js of Janus-WebOTA), so that both say the same of a watch.
 */
internal class Version private constructor(
    private val numbers: List<Int>,
    private val rest: String,
) : Comparable<Version> {
    override fun compareTo(other: Version): Int =
        compareValuesBy(this, other, { it.numbers[0] }, { it.numbers[1] }, { it.numbers[2] }, { it.rest.isEmpty() }, {
            it.rest
        })

    companion object {
        // As many digits as an Int always holds
        private val FORM = Regex("""(\d{1,9})\.(\d{1,9})\.(\d{1,9})([-+][0-9A-Za-z.+-]+)?""")

        /** Null: [text] is no version. */
        fun read(text: String): Version? = FORM.matchEntire(text)?.destructured?.let { (major, minor, patch, rest) ->
            Version(listOf(major, minor, patch).map(String::toInt), rest)
        }
    }
}

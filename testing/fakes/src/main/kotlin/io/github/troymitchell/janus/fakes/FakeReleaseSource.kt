// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.fakes

import io.github.troymitchell.janus.model.Fetched
import io.github.troymitchell.janus.model.LookProblem
import io.github.troymitchell.janus.model.ReleaseSource
import kotlin.time.Duration
import kotlinx.coroutines.delay

/** The one address on the network, with [answer] at it. */
class FakeReleaseSource(var answer: Fetched = Fetched.Failed(LookProblem.NO_NETWORK)) : ReleaseSource {
    constructor(list: String) : this(Fetched.Answer(list.encodeToByteArray()))

    /** How long it takes for the answer. */
    var takes = Duration.ZERO

    /** How often it was asked, and how many are waiting now. */
    var asked = 0
        private set
    var waiting = 0
        private set

    /** What is there from now on. */
    fun put(list: String) {
        answer = Fetched.Answer(list.encodeToByteArray())
    }

    override suspend fun fetch(): Fetched {
        asked++
        waiting++
        try {
            delay(takes)
            return answer
        } finally {
            waiting--
        }
    }
}

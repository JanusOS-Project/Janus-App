// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.bluetooth

import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.delay

/**
 * When this app has begun to scan, whoever wanted it. The system takes no more than five scans of an app in half a
 * minute and does not tell the app that it has refused one, so there are never more than [MOST] here. One object for
 * all scans of the process. A process does not know of those before it: [results] asks again for that.
 */
internal class ScanStarts(private val clock: TimeSource.WithComparableMarks = TimeSource.Monotonic) {
    private val begun = mutableListOf<ComparableTimeMark>()

    /**
     * Wait until one more may begin, which it then does at once. The last one is kept for whoever is [eager], as there
     * is somebody who looks.
     */
    suspend fun take(eager: Boolean) {
        while (true) delay(waiting(if (eager) MOST else MOST - 1) ?: return)
    }

    /** How long until fewer than [most] are left in the half minute. Null: it is so, and the new one counts. */
    private fun waiting(most: Int): Duration? = synchronized(begun) {
        begun.removeAll { it.elapsedNow() >= PERIOD }
        val left = begun.getOrNull(begun.size - most)?.let { PERIOD - it.elapsedNow() }
        if (left == null) begun += clock.markNow()
        left
    }

    companion object {
        /** In which the system counts. */
        val PERIOD = 30.seconds

        /** One less than the system takes. */
        const val MOST = 4
    }
}

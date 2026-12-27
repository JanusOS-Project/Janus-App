// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus

import io.github.troymitchell.janus.fakes.PlayWatchCenter
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class GraphTest {
    private suspend fun offers(vararg scenes: String) =
        takesMusic(scenes.map { PlayWatchCenter(it).watch.value }.asFlow()).toList()

    @Test
    fun `Android hears of music only by the word of a watch, and once for each change`() = runTest {
        assertEquals(emptyList<Boolean>(), offers("no-watch", "not-heard"))
        assertEquals(listOf(false), offers("not-heard", "plain", "plain-searching", "no-watch"))
        assertEquals(listOf(true), offers("searching", "connected", "no-watch", "not-heard", "syncing"))
        assertEquals(listOf(false, true, false), offers("plain", "connected", "plain"))
    }
}

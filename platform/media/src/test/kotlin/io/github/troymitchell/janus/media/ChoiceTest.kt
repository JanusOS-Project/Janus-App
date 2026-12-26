// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.media

import io.github.troymitchell.janus.media.Player.Activity.NONE
import io.github.troymitchell.janus.media.Player.Activity.PAUSED
import io.github.troymitchell.janus.media.Player.Activity.PLAYING
import org.junit.Assert.assertEquals
import org.junit.Test

class ChoiceTest {
    private val choice = Choice()

    /** What each session does, in the system's order, and which one it is then. */
    private fun chosen(vararg players: Pair<String, Player.Activity>) =
        choice.of(players.map { (session, activity) -> Player(session, app = session, activity = activity) })?.session

    @Test
    fun `the one that plays, wherever the system has it`() {
        assertEquals("b", chosen("a" to PAUSED, "b" to PLAYING, "c" to PAUSED))
        assertEquals("c", chosen("a" to PAUSED, "b" to PAUSED, "c" to PLAYING))
    }

    @Test
    fun `it stays that one until it stops`() {
        assertEquals("a", chosen("a" to PLAYING))
        // A game makes its sounds, or a message is heard
        assertEquals("a", chosen("b" to PLAYING, "a" to PLAYING))
        assertEquals("a", chosen("a" to PLAYING, "b" to PAUSED))
        // The user starts another player, and the first one gives way a moment later
        assertEquals("a", chosen("b" to PLAYING, "a" to PLAYING))
        assertEquals("b", chosen("b" to PLAYING, "a" to PAUSED))
        assertEquals("b", chosen("b" to PLAYING, "a" to PLAYING))
    }

    @Test
    fun `if none plays it is the last one that did, as long as it has its track`() {
        chosen("a" to PLAYING, "b" to PAUSED, "c" to PAUSED)
        chosen("a" to PAUSED, "b" to PLAYING, "c" to PAUSED)
        assertEquals("b", chosen("a" to PAUSED, "b" to PAUSED, "c" to PAUSED))
        assertEquals("b", chosen("c" to PAUSED, "a" to PAUSED, "b" to PAUSED))
        assertEquals("then the one before", "a", chosen("c" to PAUSED, "a" to PAUSED, "b" to NONE))
        assertEquals("a", chosen("c" to PAUSED, "a" to PAUSED))
        assertEquals("c", chosen("c" to PAUSED))
    }

    @Test
    fun `nobody has seen one play, and the system's first is it`() {
        assertEquals("a", chosen("a" to PAUSED, "b" to PAUSED))
        assertEquals("a", Choice().of(listOf("a", "b").map { Player(it, it, activity = PLAYING) })?.session)
    }

    @Test
    fun `nothing to play is no choice`() {
        assertEquals(null, chosen())
        assertEquals(null, chosen("a" to NONE, "b" to NONE))
        assertEquals("a", chosen("a" to PLAYING))
        assertEquals(null, chosen("a" to NONE))
        assertEquals("a", chosen("a" to PAUSED))
    }
}

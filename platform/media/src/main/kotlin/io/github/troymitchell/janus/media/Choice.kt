// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.media

import io.github.troymitchell.janus.media.Player.Activity

/**
 * Which of several players the watch is a remote control for: the one that plays, and it stays that one
 * while it does. If none plays, the one that did last, else the first of the system.
 */
internal class Choice {
    /** When each of them last began, as a number that grows. */
    private val began = mutableMapOf<Any, Int>()
    private var count = 0
    private var playing = emptySet<Any>()
    private var chosen: Any? = null

    @Synchronized
    fun of(players: List<Player>): Player? {
        began.keys.retainAll(players.map { it.session }.toSet())
        val now = players.filter { it.activity == Activity.PLAYING }.map { it.session }
        // Of several that nobody has seen begin the system's first counts as the last
        for (session in now.reversed()) if (session !in playing) began[session] = ++count
        playing = now.toSet()
        val candidates = players.filter { it.activity == Activity.PLAYING }
            .ifEmpty { players.filter { it.activity == Activity.PAUSED } }
        val stays = candidates.firstOrNull { it.session == chosen && it.activity == Activity.PLAYING }
        return (stays ?: candidates.maxByOrNull { began[it.session] ?: 0 }).also { chosen = it?.session }
    }
}

// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.fakes

import io.github.troymitchell.janus.model.Problem
import io.github.troymitchell.janus.model.RadioState

/** What [PlayWatchCenter] plays. [named] has those worth a picture. */
data class PlayScene(
    /** Null: no watch is known yet. */
    val link: Link? = Link.CONNECTED,
    /** With [Link.BLOCKED]. */
    val problem: Problem = Problem.KEY_REFUSED,
    val radio: RadioState = RadioState.READY,
    val syncing: Boolean = false,
    /** Percent. */
    val battery: Int = 76,
    /** Days of history before today. Null: none, not even of today. */
    val days: Int? = 40,
    val ringing: Boolean = false,
    /** False: known, but not connected since the app remembers what a watch can do. */
    val heard: Boolean = true,
    /** A watch with nothing but what every one has: no music, heart rate, quiet hours, choice of vibration or reminder. */
    val plain: Boolean = false,
    /** The JanusOS it runs, and what it says of its boot manager. One from before 0.0.2 says nothing. */
    val firmware: String = "0.0.1-play",
    val bootManager: String? = null,
) {
    enum class Link { OFF, SEARCHING, CONNECTING, CONNECTED, LENT, WITH_BROWSER, BLOCKED }

    companion object {
        const val DEFAULT = "connected"

        /** By the name that `--es state` takes. Listed in docs/testing.md. */
        val named: Map<String, PlayScene> = buildMap {
            put("no-watch", PlayScene(link = null, days = null))
            put("bluetooth-off", PlayScene(link = null, days = null, radio = RadioState.OFF))
            put("not-allowed", PlayScene(link = null, days = null, radio = RadioState.NOT_ALLOWED))
            put("no-bluetooth", PlayScene(link = null, days = null, radio = RadioState.MISSING))
            put("off", PlayScene(link = Link.OFF))
            put("searching", PlayScene(link = Link.SEARCHING))
            put("not-heard", PlayScene(link = Link.SEARCHING, heard = false))
            put("connecting", PlayScene(link = Link.CONNECTING))
            put(DEFAULT, PlayScene())
            put("lent", PlayScene(link = Link.LENT))
            put("with-browser", PlayScene(link = Link.WITH_BROWSER))
            put("plain", PlayScene(plain = true))
            put("plain-searching", PlayScene(link = Link.SEARCHING, plain = true))
            for (problem in Problem.entries) {
                val name = problem.name.lowercase().replace('_', '-')
                put("blocked-$name", PlayScene(link = Link.BLOCKED, problem = problem))
            }
            put("boot-manager", PlayScene(firmware = "0.0.2", bootManager = "0.0.2"))
            put("boot-manager-unknown", PlayScene(firmware = "0.0.2"))
            put("syncing", PlayScene(syncing = true))
            put("low-battery", PlayScene(battery = 7))
            put("empty-history", PlayScene(days = null))
            put("full-year", PlayScene(days = 365))
            put("ringing", PlayScene(ringing = true))
        }
    }
}

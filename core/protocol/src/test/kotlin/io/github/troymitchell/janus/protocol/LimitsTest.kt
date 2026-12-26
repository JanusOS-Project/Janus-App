// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.protocol

import janus.companion.v1.FollowRequest
import janus.companion.v1.MediaAction
import janus.companion.v1.MediaCommand
import janus.companion.v1.MediaState
import janus.companion.v1.MediaStatus
import janus.companion.v1.QuietSettings
import janus.companion.v1.ReadCoverRequest
import janus.companion.v1.Settings
import janus.companion.v1.SitSettings
import org.junit.Assert.assertEquals
import org.junit.Test

/** Limits that the specification has only in words, at their edges. The vectors have a few of them. */
class LimitsTest {
    private fun taken(settings: Settings) = SettingsService.SET.accepts(settings)

    private fun taken(state: MediaState) = MediaService.SET_STATE.accepts(state)

    @Test
    fun `a period has two minutes of a day that are not the same`() {
        val periods = listOf(
            (0 to 1439) to true,
            (1439 to 0) to true,
            (1 to 0) to true,
            (0 to 0) to false,
            (600 to 600) to false,
            (0 to 1440) to false,
            (1440 to 0) to false,
            (-1 to 0) to false,
            // One alone goes with the watch's other one, which only the watch knows
            (600 to null) to true,
            (null to 600) to true,
            (null to 1440) to false,
            (null to null) to true,
        )
        for ((period, valid) in periods) {
            val (from, to) = period
            assertEquals("$period", valid, taken(Settings(quiet = QuietSettings(from_min = from, to_min = to))))
            assertEquals("$period", valid, taken(Settings(sit = SitSettings(from_min = from, to_min = to))))
        }
    }

    @Test
    fun `a reminder comes after 15 to 240 minutes`() {
        for ((minutes, valid) in listOf(14 to false, 15 to true, 50 to true, 240 to true, 241 to false, -1 to false)) {
            assertEquals("$minutes", valid, taken(Settings(sit = SitSettings(interval_min = minutes))))
        }
    }

    @Test
    fun `a volume is 0 to 100, and an action one that is known`() {
        fun taken(action: MediaAction, value: Int = 0) = MediaService.COMMAND.accepts(MediaCommand(action, value))
        for ((volume, valid) in listOf(0 to true, 100 to true, 101 to false, -1 to false)) {
            assertEquals("$volume", valid, taken(MediaAction.MEDIA_ACTION_VOLUME, volume))
            assertEquals("$volume", valid, taken(MediaState(status = MediaStatus.MEDIA_STATUS_TRACK, volume = volume)))
        }
        assertEquals(false, taken(MediaAction.MEDIA_ACTION_UNSPECIFIED))
        // Only the volume has a value
        assertEquals(true, taken(MediaAction.MEDIA_ACTION_NEXT, 500))
        assertEquals(false, taken(MediaState()))
    }

    @Test
    fun `texts are counted in bytes`() {
        fun state(title: String = "", artist: String = "", player: String = "", line: String = "") =
            MediaState(MediaStatus.MEDIA_STATUS_TRACK, title = title, artist = artist, player = player, line = line)
        assertEquals(true, taken(state("a".repeat(95), "a".repeat(63), "a".repeat(31), "a".repeat(127))))
        assertEquals(false, taken(state(title = "歌".repeat(32))))
        assertEquals(false, taken(state(artist = "a".repeat(64))))
        assertEquals(false, taken(state(player = "a".repeat(32))))
        assertEquals(false, taken(state(line = "a".repeat(128))))
    }

    @Test
    fun `bytes that are no text are not taken, and a mark for them that was meant is`() {
        fun taken(vararg title: Int) = MediaService.SET_STATE.take(
            byteArrayOf(8, 3, 0x1a, title.size.toByte()) + title.map(Int::toByte),
        )?.title
        assertEquals("歌", taken(0xE6, 0xAD, 0x8C))
        assertEquals(null, taken(0xE6, 0xAD))
        assertEquals("\uFFFD", taken(0xEF, 0xBF, 0xBD))
        assertEquals(null, taken(0xEF, 0xBF, 0xBD, 0xFF))
    }

    @Test
    fun `a piece of a cover has a byte at least, and whoever looks may want none`() {
        assertEquals(false, MediaService.READ_COVER.accepts(ReadCoverRequest(1, 0, 0)))
        assertEquals(true, MediaService.READ_COVER.accepts(ReadCoverRequest(1, 0, -1)))
        assertEquals(true, MediaService.FOLLOW.accepts(FollowRequest(on = true)))
    }
}

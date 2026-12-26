// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.media

import android.media.session.PlaybackState
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.troymitchell.janus.media.Player.Activity
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** How words of Android are taken. That they come is seen on a device: MediaTest in the app. */
@RunWith(AndroidJUnit4::class)
class AndroidPlayersTest {
    private fun state(state: Int, speed: Float = 1f) = PlaybackState.Builder().setState(state, 5_000, speed).build()

    @Test
    fun `whose user has pressed play plays, also while it waits`() {
        val playing = listOf(
            PlaybackState.STATE_PLAYING,
            PlaybackState.STATE_BUFFERING,
            PlaybackState.STATE_CONNECTING,
            PlaybackState.STATE_SKIPPING_TO_NEXT,
            PlaybackState.STATE_SKIPPING_TO_PREVIOUS,
            PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM,
            PlaybackState.STATE_FAST_FORWARDING,
            PlaybackState.STATE_REWINDING,
        )
        for (state in 0..11) {
            val expected = when (state) {
                in playing -> Activity.PLAYING
                PlaybackState.STATE_PAUSED -> Activity.PAUSED
                else -> Activity.NONE
            }
            assertEquals("$state", expected, state(state).activity(hasTrack = true))
        }
        assertEquals(Activity.NONE, null.activity(hasTrack = true))
        assertEquals("open and empty", Activity.NONE, state(PlaybackState.STATE_PAUSED).activity(hasTrack = false))
        assertEquals("a game", Activity.PLAYING, state(PlaybackState.STATE_PLAYING).activity(hasTrack = false))
    }

    @Test
    fun `a position goes on only while it plays`() {
        assertEquals(1.5f, state(PlaybackState.STATE_PLAYING, 1.5f).speed())
        assertEquals("a player that forgot to say", 1f, state(PlaybackState.STATE_PLAYING, 0f).speed())
        assertEquals(0f, state(PlaybackState.STATE_PAUSED, 1f).speed())
        assertEquals(0f, state(PlaybackState.STATE_BUFFERING, 1f).speed())
        assertEquals(-4f, state(PlaybackState.STATE_REWINDING, -4f).speed())
        assertEquals(0f, null.speed())
        val player = Player("a", "a", activity = Activity.PLAYING, position = 1_000, at = 500, speed = 2f)
        assertEquals(2_000L, player.position(1_000))
        assertEquals(null, player.copy(position = null).position(1_000))
    }

    @Test
    fun `each step of the phone's volume is itself again`() {
        for ((least, most) in listOf(0 to 15, 1 to 15, 0 to 25, 0 to 150, 0 to 1)) {
            assertEquals(0, percent(least, least, most))
            assertEquals(100, percent(most, least, most))
            assertEquals(least, step(0, least, most))
            assertEquals(most, step(100, least, most))
            if (most <=
                100
            ) {
                for (volume in least..most) assertEquals(volume, step(percent(volume, least, most), least, most))
            }
        }
        assertEquals("no steps at all", 0, percent(0, 0, 0))
    }
}

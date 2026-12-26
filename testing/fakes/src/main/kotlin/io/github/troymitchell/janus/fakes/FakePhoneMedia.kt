// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.fakes

import io.github.troymitchell.janus.model.CoverLimits
import io.github.troymitchell.janus.model.MediaAnswer
import io.github.troymitchell.janus.model.MediaOrder
import io.github.troymitchell.janus.model.PhoneMedia
import io.github.troymitchell.janus.model.Playing
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** A phone with one player, which plays what [track] says. */
class FakePhoneMedia(private val elapsedMillis: () -> Long = { 0 }) : PhoneMedia {
    override val allowed = MutableStateFlow(true)

    /** Null: nothing is ready to play. */
    val track = MutableStateFlow<Playing.Track?>(null)

    /** What it was told to do. */
    val orders = mutableListOf<MediaOrder>()

    /** It cannot do what it is told. */
    var stuck = false

    /** How many listen now. */
    var listeners = 0
        private set

    /** What the one who looks can use, null while nobody does. */
    var covers: CoverLimits? = null
        private set

    override fun playing(covers: StateFlow<CoverLimits?>): Flow<Playing> = channelFlow {
        listeners++
        try {
            coroutineScope {
                launch { covers.collect { this@FakePhoneMedia.covers = it } }
                combine(allowed, track) { allowed, track ->
                    if (allowed) track ?: Playing.Nothing else Playing.NotAllowed
                }.collect(::send)
            }
        } finally {
            listeners--
        }
    }

    override suspend fun order(order: MediaOrder): MediaAnswer {
        val now = track.value
        if (!allowed.value) return MediaAnswer.NOT_ALLOWED
        if (now == null && order != MediaOrder.Play) return MediaAnswer.NO_TRACK
        if (stuck) return MediaAnswer.FAILED
        orders += order
        track.value = when (order) {
            MediaOrder.Play -> now?.at(playing = true)
            MediaOrder.Pause -> now?.at(playing = false)
            is MediaOrder.Volume -> now?.copy(volume = order.percent)
            MediaOrder.Next, MediaOrder.Previous -> now
        }
        return MediaAnswer.DONE
    }

    /** The same place in the track, told by now. */
    private fun Playing.Track.at(playing: Boolean): Playing.Track {
        val passed = if (this.playing) ((clock() - at) * speed).toLong() else 0
        return copy(playing = playing, position = position + passed, at = clock())
    }

    override fun clock(): Long = elapsedMillis()
}

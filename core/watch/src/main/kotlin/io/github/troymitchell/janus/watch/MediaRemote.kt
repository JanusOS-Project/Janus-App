// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.watch

import io.github.troymitchell.janus.model.CoverLimits
import io.github.troymitchell.janus.model.MediaAnswer
import io.github.troymitchell.janus.model.MediaOrder
import io.github.troymitchell.janus.model.PhoneMedia
import io.github.troymitchell.janus.model.Playing
import io.github.troymitchell.janus.protocol.CloseReason
import io.github.troymitchell.janus.protocol.MediaService
import io.github.troymitchell.janus.protocol.NoAnswerException
import io.github.troymitchell.janus.protocol.PhoneSession
import io.github.troymitchell.janus.protocol.RefusedException
import io.github.troymitchell.janus.protocol.ServiceTable
import io.github.troymitchell.janus.protocol.SessionException
import io.github.troymitchell.janus.protocol.Status
import janus.companion.v1.FollowRequest
import janus.companion.v1.MediaAction
import janus.companion.v1.MediaCommand
import janus.companion.v1.MediaState
import janus.companion.v1.ReadCoverRequest
import janus.companion.v1.ReadCoverResponse
import kotlin.math.abs
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okio.ByteString.Companion.toByteString

/**
 * The watch as the remote control of what this phone plays, for one session. It hears one state at a
 * time, and of all that change meanwhile only the latest.
 */
internal class MediaRemote(private val media: PhoneMedia) {
    /** [following]: somebody looks at the watch's page of the player. [turn] counts how often that began. */
    private data class Now(val playing: Playing? = null, val following: Boolean = false, val turn: Int = 0)

    /** What the watch was told, and when. [state] is null if it did not take it. */
    private class Told(val now: Now, val state: MediaState?, val at: Long)

    private val now = MutableStateFlow(Now())
    private val covers = MutableStateFlow<CoverLimits?>(null)

    /** The longest payload that the watch takes. Before it has said so every one takes this much. */
    @Volatile
    private var room = 1000

    /** What the watch may ask. It does so from Hello on. */
    fun serve(table: ServiceTable) {
        table.on(MediaService.COMMAND, ::obey)
        table.on(MediaService.FOLLOW, ::follow)
        table.on(MediaService.READ_COVER, ::readCover)
    }

    /** Tell the watch what plays, until the session ends. Nothing listens to the players before or after. */
    suspend fun tell(session: PhoneSession) = coroutineScope {
        room = session.room
        val listening = launch {
            media.playing(covers).collect { playing -> now.update { it.copy(playing = playing) } }
        }
        try {
            send(session)
        } catch (_: NoAnswerException) {
            // As with any other request: a watch that does not answer is stuck
            session.close(CloseReason.OVERLOAD)
        } catch (_: SessionException) {
            // It is over
        }
        listening.cancel()
    }

    private suspend fun send(session: PhoneSession) {
        var told: Told? = null
        var tries = 0
        while (true) {
            val next = now.first { it.playing != null && it != told?.now }
            val at = media.clock()
            val state = checkNotNull(next.playing).toSchema(at)
            if (!isNews(told, next, state, at)) {
                told = told?.let { Told(next, it.state, it.at) }
                continue
            }
            told = try {
                session.ask(MediaService.SET_STATE, state)
                tries = 0
                Told(next, state, at)
            } catch (_: RefusedException) {
                if (++tries < TRIES) {
                    delay(PAUSE)
                    told
                } else {
                    tries = 0
                    Told(next, null, at)
                }
            }
        }
    }

    private fun isNews(told: Told?, next: Now, state: MediaState, at: Long): Boolean {
        val last = told?.state ?: return true
        if (next.following && next.turn != told.now.turn) return true
        if (state.forAnyone() != last.forAnyone()) return true
        if (!next.following) return false
        val passed = if (last.playing) (at - told.at) * last.rate_percent / 100 else 0
        // The watch does not count past the end either
        val end = last.duration_ms.toUInt().toLong().takeIf { it > 0 } ?: Long.MAX_VALUE
        val counted = (last.position_ms.toUInt().toLong() + passed).coerceAtMost(end)
        return state.copy(position_ms = 0) != last.copy(position_ms = 0) ||
            abs(state.position_ms.toUInt().toLong() - counted) > JUMP
    }

    /** What a watch hears of at once, also if nobody looks at it. */
    private fun MediaState.forAnyone() =
        copy(line = "", volume = null, duration_ms = 0, rate_percent = 0, position_ms = 0)

    private suspend fun obey(command: MediaCommand) {
        val order = when (command.action) {
            MediaAction.MEDIA_ACTION_PLAY -> MediaOrder.Play
            MediaAction.MEDIA_ACTION_PAUSE -> MediaOrder.Pause
            MediaAction.MEDIA_ACTION_NEXT -> MediaOrder.Next
            MediaAction.MEDIA_ACTION_PREVIOUS -> MediaOrder.Previous
            MediaAction.MEDIA_ACTION_VOLUME -> MediaOrder.Volume(command.value_)
            MediaAction.MEDIA_ACTION_UNSPECIFIED -> throw RefusedException(Status.INVALID, "action")
        }
        when (media.order(order)) {
            MediaAnswer.DONE -> Unit
            MediaAnswer.NOT_ALLOWED -> throw RefusedException(Status.DENIED, "no access")
            MediaAnswer.NO_TRACK -> throw RefusedException(Status.NOT_FOUND, "no track")
            MediaAnswer.FAILED -> throw RefusedException(Status.FAILED, "player")
        }
    }

    private fun follow(request: FollowRequest) {
        val edge = request.cover_edge.toUInt().coerceAtMost(EDGE_MAX).toInt()
        val bytes = request.cover_bytes.toUInt().coerceAtMost(BYTES_MAX).toInt()
        covers.value = CoverLimits(edge, bytes).takeIf { request.on && edge > 0 && bytes > 0 }
        now.update {
            it.copy(following = request.on, turn = if (request.on && !it.following) it.turn + 1 else it.turn)
        }
    }

    private fun readCover(request: ReadCoverRequest): ReadCoverResponse {
        val cover = (now.value.playing as? Playing.Track)?.cover?.takeIf { it.number == request.cover }
            ?: throw RefusedException(Status.NOT_FOUND, "another cover")
        val offset = request.offset.toUInt()
        val total = cover.jpeg.size
        if (offset >= total.toUInt()) throw RefusedException(Status.INVALID, "offset")
        val size = minOf(request.size.toUInt(), MediaService.PIECE_MAX.toUInt(), (room - AROUND).toUInt()).toInt()
        val from = offset.toInt()
        return ReadCoverResponse(total, cover.jpeg.toByteString(from, minOf(size, total - from)))
    }

    private companion object {
        /** A position further than this from where the watch counts has jumped, in ms. */
        const val JUMP = 1000

        /** How often one state is offered to a watch that refuses, and how long it is left alone between. */
        const val TRIES = 3
        val PAUSE = 2.seconds

        /** Whatever a watch says it can use: nobody has more pixels to look at, or memory to waste. */
        const val EDGE_MAX = 1024u
        const val BYTES_MAX = 512u * 1024u

        /** More than what stands around the data in the message of a piece. */
        const val AROUND = 16
    }
}

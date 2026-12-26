// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.media

import io.github.troymitchell.janus.media.Player.Activity
import io.github.troymitchell.janus.model.Cover
import io.github.troymitchell.janus.model.CoverLimits
import io.github.troymitchell.janus.model.MediaAnswer
import io.github.troymitchell.janus.model.MediaOrder
import io.github.troymitchell.janus.model.Playing
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select

/**
 * Out of what all players say, what this phone plays. It knows no Android: the players, the [clock] in
 * ms and the [worker], on which covers are made, come from outside.
 */
internal class NowPlaying(
    private val players: Players,
    private val worker: CoroutineDispatcher,
    private val clock: () -> Long,
) {
    private val choice = Choice()

    /** By package. They outlive a connection, so that a song in the middle still has its title after it. */
    private val titles = mutableMapOf<String, Titles>()
    private val covers = Covers()

    /** What is to be seen, but for its cover. */
    private class Seen(val track: Any, val playing: Playing.Track, val picture: Picture?, val reviewAt: Long?)

    /** A cover to be made, and what became of it. */
    private class Order(val track: Any, val picture: Picture, val limits: CoverLimits?, val since: Long) {
        fun isFor(track: Any, picture: Picture, limits: CoverLimits?) =
            this.track == track && this.picture === picture && this.limits == limits
    }

    private class Done(val order: Order, val cover: Cover?)

    /** See [io.github.troymitchell.janus.model.PhoneMedia.playing]. Ends when the access is gone. */
    fun playing(limits: StateFlow<CoverLimits?>): Flow<Playing> = channelFlow { watch(limits) }
        // Only the last one counts for whoever is slow
        .buffer(Channel.CONFLATED)
        .distinctUntilChanged()

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun ProducerScope<Playing>.watch(limits: StateFlow<CoverLimits?>) {
        val words = Channel<List<Player>>(Channel.CONFLATED)
        val listening = launch {
            players.all.collect(words::send)
            words.close()
        }
        val orders = MutableStateFlow<Order?>(null)
        val made = Channel<Done>(Channel.CONFLATED)
        val making = launch(worker) {
            orders.filterNotNull().collect { made.send(Done(it, covers.of(it.picture, it.limits))) }
        }
        val wanted = Channel<CoverLimits?>(Channel.CONFLATED)
        val looking = launch { limits.collect(wanted::send) }

        var all: List<Player>? = null
        var seen: Seen? = null
        var room = limits.value
        var shown: Done? = null
        try {
            while (true) {
                val waiting = orders.value?.takeIf { it !== shown?.order && it.since + PATIENCE > clock() }
                val on = select {
                    words.onReceiveCatching { word ->
                        // Title, position and state of one step come one after the other
                        if (word.isSuccess) delay(SETTLED)
                        val latest = words.tryReceive()
                        all = latest.getOrNull() ?: word.getOrNull()
                        word.isSuccess
                    }
                    wanted.onReceive { true.also { _ -> room = it } }
                    made.onReceive { true.also { _ -> shown = it } }
                    val next = listOfNotNull(seen?.reviewAt, waiting?.let { it.since + PATIENCE }).minOrNull()
                    if (next != null) onTimeout((next - clock()).coerceAtLeast(1)) { true }
                }
                if (!on) return
                // Nothing to say before the first word of the players
                val now = read(all ?: continue)
                seen = now
                if (now == null) {
                    send(Playing.Nothing)
                    continue
                }
                val picture = now.picture
                if (picture != null && !(orders.value?.isFor(now.track, picture, room) ?: false)) {
                    orders.value = Order(now.track, picture, room, clock())
                }
                if (isComing(now, orders.value, shown)) continue
                val ready = shown?.takeIf { it.order.track == now.track }
                // Some leave the picture out when they only change the line. The one before stays then, as it
                // does until another one is made
                send(now.playing.copy(cover = ready?.cover))
            }
        } finally {
            listOf(listening, making, looking).forEach { it.cancel() }
            synchronized(titles) { titles.values.forEach(Titles::leave) }
        }
    }

    /** A new track waits a moment for its cover, so that the watch does not have to draw it twice. */
    private fun isComing(now: Seen, order: Order?, shown: Done?) = now.picture != null && order != null &&
        shown?.order !== order && shown?.order?.track != now.track && clock() < order.since + PATIENCE

    /** Null: nothing is ready to play. */
    private fun read(all: List<Player>): Seen? = synchronized(titles) {
        val now = clock()
        // All of them, so that none has missed anything when it is its turn
        val readings = all.filter { it.activity != Activity.NONE }.associate { player ->
            player.session to titles.getOrPut(player.app, ::Titles).read(player.heard(now), now)
        }
        val player = choice.of(all) ?: return null
        val reading = readings.getValue(player.session)
        Seen(
            track = player.app to reading.track,
            playing = Playing.Track(
                title = reading.title,
                artist = reading.artist,
                line = reading.line,
                player = player.name,
                playing = player.activity == Activity.PLAYING,
                position = player.position ?: 0,
                at = player.at,
                speed = if (player.activity == Activity.PLAYING) player.speed else 1f,
                length = player.length,
                volume = player.volume,
                canNext = player.canNext,
                canPrevious = player.canPrevious,
            ),
            picture = player.picture,
            reviewAt = reading.reviewAt,
        )
    }

    private fun Player.heard(now: Long) = Heard(
        title = title,
        artist = artist,
        album = album,
        id = id,
        length = length,
        position = position(now),
        speed = if (activity == Activity.PLAYING) speed else 0f,
    )

    suspend fun order(order: MediaOrder): MediaAnswer {
        val player = choice.of(players.look())
        if (player == null) {
            if (order != MediaOrder.Play) return MediaAnswer.NO_TRACK
            players.pressPlay()
            return MediaAnswer.DONE
        }
        return if (players.tell(player, order)) MediaAnswer.DONE else MediaAnswer.FAILED
    }

    private companion object {
        /** What belongs together has come by then, in ms, and nobody has noticed the wait. */
        const val SETTLED = 150L

        /** So long a new track waits for its cover. */
        const val PATIENCE = 400L
    }
}

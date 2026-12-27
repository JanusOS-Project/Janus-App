// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.watch

import io.github.troymitchell.janus.model.Ability
import io.github.troymitchell.janus.model.Cover
import io.github.troymitchell.janus.model.CoverLimits
import io.github.troymitchell.janus.model.LinkState
import io.github.troymitchell.janus.model.MediaOrder
import io.github.troymitchell.janus.model.Outcome
import io.github.troymitchell.janus.model.Playing
import io.github.troymitchell.janus.protocol.MediaService
import io.github.troymitchell.janus.protocol.PhoneService
import io.github.troymitchell.janus.protocol.RefusedException
import io.github.troymitchell.janus.protocol.Status
import janus.companion.v1.Limits
import janus.companion.v1.MediaAction
import janus.companion.v1.MediaState
import janus.companion.v1.MediaStatus
import java.io.ByteArrayOutputStream
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the watch hears of the phone's player, and what it can do with it. */
@OptIn(ExperimentalCoroutinesApi::class)
class MediaRemoteTest {
    private val song = Playing.Track(
        title = "Song",
        artist = "Singer",
        player = "Player",
        playing = true,
        length = 240_000,
        volume = 40,
        canNext = true,
        canPrevious = true,
    )

    private suspend fun World.playing(track: Playing.Track? = song): World {
        media.track.value = track?.copy(at = media.clock())
        paired()
        pass(1.milliseconds)
        return this
    }

    private val World.heard get() = watch.played
    private val World.last get() = watch.played.last()

    private fun World.change(change: Playing.Track.() -> Playing.Track) {
        media.track.update { it?.change() }
        pass(1.milliseconds)
    }

    private suspend fun refusal(what: suspend () -> Unit): Status? = try {
        what()
        null
    } catch (e: RefusedException) {
        e.status
    }

    @Test
    fun `the state comes after each Hello, whatever it is`() = runTest {
        val world = World(this).playing(null)
        assertEquals(listOf(MediaState(status = MediaStatus.MEDIA_STATUS_NOTHING)), world.heard)
        world.media.allowed.value = false
        runCurrent()
        assertEquals(MediaState(status = MediaStatus.MEDIA_STATUS_NOT_ALLOWED), world.last)
        world.media.allowed.value = true
        world.media.track.value = song.copy(at = world.media.clock())
        runCurrent()
        assertEquals(MediaStatus.MEDIA_STATUS_TRACK, world.last.status)
        assertEquals("Song", world.last.title)
        val before = world.heard.size
        world.watch.lose()
        world.pass(5.seconds)
        world.assertConnected()
        assertEquals("the same track again, for the new session", before + 1, world.heard.size)
        assertEquals("Song", world.last.title)
    }

    @Test
    fun `a watch that does not list it hears nothing, and nobody listens to players`() = runTest {
        val world = World(this)
        world.watch.services -= MediaService.ID
        world.playing()
        world.pass(1.minutes)
        assertEquals(0, world.media.listeners)
        assertEquals(emptyList<MediaState>(), world.heard)
        assertEquals(Ability.entries.toSet() - Ability.MEDIA, world.snapshot.abilities)
        // It may still be a remote control that shows nothing
        world.watch.services += MediaService.ID
        world.watch.lose()
        world.pass(5.seconds)
        assertEquals(Ability.entries.toSet(), world.snapshot.abilities)
        assertEquals(1, world.media.listeners)
    }

    @Test
    fun `players are listened to while a watch is connected, and only then`() = runTest {
        val world = World(this).playing()
        assertEquals(1, world.media.listeners)
        world.radio.take(world.watch)
        runCurrent()
        assertEquals(0, world.media.listeners)
        world.pass(1.hours)
        assertEquals(0, world.media.listeners)
        world.radio.bring(world.watch)
        world.pass(1.seconds)
        assertEquals(1, world.media.listeners)
        world.center.keepConnected(false)
        runCurrent()
        assertEquals(LinkState.Off, world.link)
        assertEquals(0, world.media.listeners)
    }

    @Test
    fun `a track that goes on is not told again, however long`() = runTest {
        val world = World(this).playing()
        world.watch.follow(true)
        runCurrent()
        val before = world.heard.size
        val began = world.media.track.value!!.at
        world.pass(3.minutes)
        // The player says the same again, from another moment
        world.change { copy(position = world.media.clock() - began + 400, at = world.media.clock()) }
        assertEquals(before, world.heard.size)
    }

    @Test
    fun `half as fast again is no jump either`() = runTest {
        val world = World(this).playing(song.copy(speed = 1.5f))
        world.watch.follow(true)
        runCurrent()
        val before = world.heard.size
        val began = world.media.track.value!!.at
        world.pass(1.minutes)
        world.change { copy(position = (world.media.clock() - began) * 3 / 2, at = world.media.clock()) }
        assertEquals(before, world.heard.size)
    }

    @Test
    fun `while nobody looks only what a glance shows is told`() = runTest {
        val world = World(this).playing()
        val before = world.heard.size
        world.change { copy(line = "la la") }
        world.change { copy(volume = 41) }
        world.change { copy(length = 239_000) }
        world.change { copy(speed = 2f) }
        world.change { copy(position = 100_000, at = world.media.clock()) }
        assertEquals(before, world.heard.size)
        // And each of these at once
        val changes = listOf<Playing.Track.() -> Playing.Track>(
            { copy(playing = false) },
            { copy(title = "Other") },
            { copy(artist = "Another") },
            { copy(player = "Radio") },
            { copy(canNext = false) },
            { copy(canPrevious = false) },
            { copy(cover = Cover(7, ByteArray(10))) },
        )
        changes.forEachIndexed { index, change ->
            world.change(change)
            assertEquals("$index", before + index + 1, world.heard.size)
        }
        // With all of the rest, as it is by then
        with(world.last) {
            assertEquals("la la", line)
            assertEquals(41, volume)
            assertEquals(239_000, duration_ms)
            assertEquals(200, rate_percent)
            assertEquals(7, cover)
        }
    }

    @Test
    fun `whoever looks hears of the rest too, until they look away`() = runTest {
        val world = World(this).playing()
        world.watch.follow(true)
        runCurrent()
        assertEquals("once more when it goes on", 2, world.heard.size)
        world.watch.follow(true)
        runCurrent()
        assertEquals("it was on", 2, world.heard.size)
        world.change { copy(line = "la la") }
        assertEquals("la la", world.last.line)
        world.change { copy(volume = 41) }
        assertEquals(41, world.last.volume)
        world.change { copy(volume = null) }
        assertNull(world.last.volume)
        world.change { copy(speed = 1.25f) }
        assertEquals(125, world.last.rate_percent)
        assertEquals(6, world.heard.size)
        world.watch.follow(false)
        world.change { copy(line = "lo lo") }
        assertEquals(6, world.heard.size)
        world.watch.follow(true)
        runCurrent()
        assertEquals("lo lo", world.last.line)
        assertEquals(7, world.heard.size)
        // A new session begins without anybody who looks
        world.watch.lose()
        world.pass(5.seconds)
        val before = world.heard.size
        world.change { copy(line = "hey") }
        assertEquals(before, world.heard.size)
    }

    @Test
    fun `a position is told if it is more than a second from where the watch counts`() = runTest {
        val world = World(this).playing()
        world.watch.follow(true)
        world.pass(10.seconds)
        suspend fun jump(by: Long): Boolean {
            val before = world.heard.size
            val counted = world.heard.last().position_ms + 10_000
            world.change { copy(position = counted + by, at = world.media.clock()) }
            val told = world.heard.size > before
            // Another start for the next one
            world.watch.follow(false)
            world.watch.follow(true)
            world.pass(10.seconds)
            return told
        }
        assertFalse(jump(900))
        assertTrue(jump(1_100))
        assertFalse(jump(-900))
        assertTrue(jump(-1_100))
        // Paused it stands still
        world.change { copy(playing = false, position = 50_000, at = world.media.clock()) }
        world.pass(1.minutes)
        val before = world.heard.size
        world.change { copy(position = 50_500) }
        assertEquals(before, world.heard.size)
        world.change { copy(position = 52_000) }
        assertEquals(52_000, world.last.position_ms)
    }

    @Test
    fun `one state waits for its answer at a time, and only the latest one follows`() = runTest {
        val world = World(this).playing()
        world.watch.follow(true)
        runCurrent()
        world.watch.script.listening = 2.seconds
        val before = world.watch.asked.count { it == "SetState" }
        for (line in 1..50) {
            world.change { copy(line = "$line") }
            world.pass(30.milliseconds)
        }
        assertEquals(before + 1, world.watch.asked.count { it == "SetState" })
        world.pass(10.seconds)
        assertEquals(before + 2, world.watch.asked.count { it == "SetState" })
        assertEquals(listOf("1", "50"), world.heard.takeLast(2).map { it.line })
        // What was changed and changed back meanwhile is no news
        world.change { copy(line = "a") }
        world.change { copy(line = "b") }
        world.change { copy(line = "a") }
        world.pass(10.seconds)
        assertEquals("a", world.last.line)
        assertEquals(before + 3, world.watch.asked.count { it == "SetState" })
    }

    @Test
    fun `a watch that refuses is asked three times with the latest, then with the next change`() = runTest {
        val world = World(this).playing()
        fun asked() = world.watch.asked.count { it == "SetState" }
        val before = asked()
        world.watch.script.refusals[MediaService.SET_STATE] = Status.BUSY
        world.change { copy(title = "A") }
        world.change { copy(title = "B") }
        assertEquals(before + 1, asked())
        world.pass(1.minutes)
        assertEquals(before + 3, asked())
        world.watch.script.refusals.clear()
        world.pass(1.hours)
        assertEquals(before + 3, asked())
        // Not one that a glance would show: but the watch has not taken any since
        world.change { copy(line = "la") }
        assertEquals("B", world.last.title)
        world.assertConnected()
    }

    @Test
    fun `a watch that is busy for a moment has the latest right after`() = runTest {
        val world = World(this).playing()
        world.watch.script.refusals[MediaService.SET_STATE] = Status.BUSY
        world.change { copy(title = "A") }
        world.watch.script.refusals.clear()
        world.change { copy(title = "B") }
        world.pass(2.seconds)
        assertEquals("B", world.last.title)
        assertFalse(world.heard.any { it.title == "A" })
    }

    @Test
    fun `a watch that does not answer is stuck, and a new session begins`() = runTest {
        val world = World(this).playing()
        world.watch.script.unanswered += MediaService.SET_STATE
        world.change { copy(title = "A") }
        world.watch.script.unanswered.clear()
        world.pass(9.seconds)
        assertEquals(1, world.watch.connections)
        world.pass(5.seconds)
        assertEquals(2, world.watch.connections)
        world.assertConnected()
        assertEquals("A", world.last.title)
    }

    @Test
    fun `the watch's buttons reach the player`() = runTest {
        val world = World(this).playing()
        world.watch.command(MediaAction.MEDIA_ACTION_PAUSE)
        runCurrent()
        assertFalse(world.last.playing)
        world.watch.command(MediaAction.MEDIA_ACTION_PLAY)
        world.watch.command(MediaAction.MEDIA_ACTION_NEXT)
        world.watch.command(MediaAction.MEDIA_ACTION_PREVIOUS)
        world.watch.command(MediaAction.MEDIA_ACTION_VOLUME, 0)
        world.watch.command(MediaAction.MEDIA_ACTION_VOLUME, 100)
        assertEquals(
            listOf(
                MediaOrder.Pause,
                MediaOrder.Play,
                MediaOrder.Next,
                MediaOrder.Previous,
                MediaOrder.Volume(0),
                MediaOrder.Volume(100),
            ),
            world.media.orders,
        )
        runCurrent()
        assertTrue(world.last.playing)
    }

    @Test
    fun `what cannot be done is refused in the words of the specification`() = runTest {
        val world = World(this).playing()
        val watch = world.watch
        assertEquals(Status.INVALID, refusal { watch.command(MediaAction.MEDIA_ACTION_VOLUME, 101) })
        assertEquals(Status.INVALID, refusal { watch.command(MediaAction.MEDIA_ACTION_VOLUME, -1) })
        assertEquals(Status.INVALID, refusal { watch.command(MediaAction.MEDIA_ACTION_UNSPECIFIED) })
        world.media.stuck = true
        assertEquals(Status.FAILED, refusal { watch.command(MediaAction.MEDIA_ACTION_VOLUME, 10) })
        world.media.stuck = false
        world.media.track.value = null
        assertEquals(Status.NOT_FOUND, refusal { watch.command(MediaAction.MEDIA_ACTION_PAUSE) })
        assertNull("the last one may begin again", refusal { watch.command(MediaAction.MEDIA_ACTION_PLAY) })
        world.media.allowed.value = false
        assertEquals(Status.DENIED, refusal { watch.command(MediaAction.MEDIA_ACTION_PLAY) })
        assertEquals(listOf<MediaOrder>(MediaOrder.Play), world.media.orders)
        // The other service of the phone is as it was
        world.mayRing = false
        assertEquals(Status.DENIED, refusal { watch.ring(5) })
        assertEquals(PhoneService.ID, PhoneService.RING.service)
    }

    @Test
    fun `covers are asked for as large as the watch can use, while it looks`() = runTest {
        val world = World(this).playing()
        assertNull(world.media.covers)
        world.watch.follow(true, edge = 200, bytes = 32_768)
        runCurrent()
        assertEquals(CoverLimits(200, 32_768), world.media.covers)
        world.watch.follow(true, edge = -1, bytes = -1)
        runCurrent()
        assertEquals("a uint32 of 4 billion", CoverLimits(1024, 512 * 1024), world.media.covers)
        world.watch.follow(true, edge = 0)
        runCurrent()
        assertNull("it looks and has no use for covers", world.media.covers)
        world.change { copy(line = "la") }
        assertEquals("la", world.last.line)
        world.watch.follow(true)
        world.watch.follow(false)
        runCurrent()
        assertNull(world.media.covers)
    }

    @Test
    fun `a cover is read piece by piece, whatever a message of the watch holds`() = runTest {
        val jpeg = ByteArray(9_001) { (it * 7).toByte() }
        for ((max, size, first) in listOf(Triple(2048, 1900, 1900), Triple(1024, 1900, 1000), Triple(8192, -1, 4000))) {
            val world = World(this)
            world.watch.script.limits = Limits(max_message = max, window = 8, max_requests = 4)
            world.playing(song.copy(cover = Cover(-5, jpeg)))
            assertEquals(-5, world.last.cover)
            val read = ByteArrayOutputStream()
            do {
                val piece = world.watch.readCover(-5, read.size(), size)
                assertEquals(jpeg.size, piece.total)
                if (read.size() == 0) assertEquals("$max", first, piece.data_.size)
                piece.data_.write(read)
            } while (read.size() < piece.total)
            assertArrayEquals(jpeg, read.toByteArray())
            assertEquals(Status.INVALID, refusal { world.watch.readCover(-5, jpeg.size) })
            assertEquals(Status.INVALID, refusal { world.watch.readCover(-5, -1) })
            assertEquals(Status.INVALID, refusal { world.watch.readCover(-5, 0, 0) })
            world.center.keepConnected(false)
            runCurrent()
        }
    }

    @Test
    fun `a cover that is another one by now is not found`() = runTest {
        val world = World(this).playing(song.copy(cover = Cover(1, ByteArray(5_000))))
        world.watch.readCover(1, 0)
        world.change { copy(cover = Cover(2, ByteArray(5_000))) }
        assertEquals(Status.NOT_FOUND, refusal { world.watch.readCover(1, 1900) })
        world.watch.readCover(2, 0)
        world.media.track.value = null
        runCurrent()
        assertEquals(Status.NOT_FOUND, refusal { world.watch.readCover(2, 0) })
        assertEquals(Status.NOT_FOUND, refusal { world.watch.readCover(0, 0) })
    }

    @Test
    fun `what plays disturbs nothing else`() = runTest {
        val world = World(this).playing()
        world.watch.follow(true)
        world.watch.script.listening = 3.seconds
        world.change { copy(line = "la la") }
        val started = currentTime
        val sync = async { world.center.sync() }
        assertEquals(Outcome.Done, sync.await())
        assertTrue("${currentTime - started} ms", currentTime - started < 1_000)
    }
}

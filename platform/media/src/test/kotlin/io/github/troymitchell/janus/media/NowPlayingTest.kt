// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.media

import io.github.troymitchell.janus.media.Player.Activity
import io.github.troymitchell.janus.model.CoverLimits
import io.github.troymitchell.janus.model.MediaAnswer
import io.github.troymitchell.janus.model.MediaOrder
import io.github.troymitchell.janus.model.Playing
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NowPlayingTest {
    /** Null once the access is gone. */
    private class FakePlayers : Players {
        val now = MutableStateFlow<List<Player>?>(emptyList())
        var listeners = 0
        var pressed = 0
        var able = true
        val told = mutableListOf<Pair<Any, MediaOrder>>()

        override val all: Flow<List<Player>> = flow {
            listeners++
            now.transformWhile { players -> (players != null).also { if (players != null) emit(players) } }
                .onCompletion { listeners-- }.collect(::emit)
        }

        override suspend fun look() = now.value.orEmpty()

        override suspend fun tell(player: Player, order: MediaOrder): Boolean {
            told += player.session to order
            return able
        }

        override fun pressPlay() {
            pressed++
        }
    }

    /** [look] says what is to be seen on it. */
    private inner class FakePicture(val look: String, val takes: Long = 0) : Picture {
        override fun sameAs(other: Picture) = (other as FakePicture).look == look

        override fun jpeg(limits: CoverLimits): ByteArray? {
            made++
            return if (look == "broken") null else "$look ${limits.edge}".toByteArray()
        }
    }

    private var made = 0
    private val players = FakePlayers()
    private val limits = MutableStateFlow<CoverLimits?>(null)
    private val told = mutableListOf<Playing>()
    private lateinit var listening: Job

    private val a = Player(
        "a",
        app = "app.a",
        name = "Player A",
        activity = Activity.PLAYING,
        position = 0,
        speed = 1f,
        title = "Song",
        artist = "Singer",
        length = 200_000,
        canNext = true,
        volume = 40,
    )

    private fun TestScope.listen() {
        val worker = StandardTestDispatcher(testScheduler)
        val nowPlaying = NowPlaying(players, worker) { currentTime }
        listening = backgroundScope.launch { nowPlaying.playing(limits).collect(told::add) }
        runCurrent()
    }

    private fun TestScope.pass(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    private fun TestScope.say(vararg all: Player) {
        players.now.value = all.toList()
        pass(500)
    }

    private val last get() = told.last() as Playing.Track

    @Test
    fun `nothing, then a track with all that is known of it`() = runTest {
        listen()
        pass(200)
        assertEquals(listOf<Playing>(Playing.Nothing), told)
        say(a)
        val track = Playing.Track(
            title = "Song",
            artist = "Singer",
            player = "Player A",
            playing = true,
            length = 200_000,
            volume = 40,
            canNext = true,
        )
        assertEquals(listOf(Playing.Nothing, track), told)
        // The same again, from another moment, is told: it is up to the listener what a jump is
        say(a.copy(activity = Activity.PAUSED, speed = 0f, position = 900, at = currentTime))
        assertFalse(last.playing)
        assertEquals(900, last.position)
        assertEquals("the speed it will go on with is not known", 1f, last.speed)
        say()
        assertEquals(Playing.Nothing, told.last())
    }

    @Test
    fun `what a player says step by step is one word`() = runTest {
        listen()
        say(a)
        val before = told.size
        players.now.value = listOf(a.copy(title = "Next", length = 180_000))
        pass(20)
        players.now.value = listOf(a.copy(title = "Next", length = 180_000, activity = Activity.PAUSED, speed = 0f))
        pass(50)
        players.now.value = listOf(a.copy(title = "Next", length = 180_000, position = 0, at = currentTime))
        pass(500)
        assertEquals(before + 1, told.size)
        assertEquals("Next", last.title)
        assertTrue(last.playing)
    }

    @Test
    fun `a player that never stops talking is heard all the same`() = runTest {
        listen()
        repeat(100) {
            players.now.value = listOf(a.copy(volume = it % 90))
            pass(40)
        }
        assertTrue("${told.size}", told.size in 15..40)
    }

    @Test
    fun `nobody listens to the players when nobody listens to this`() = runTest {
        listen()
        say(a)
        assertEquals(1, players.listeners)
        listening.cancel()
        runCurrent()
        assertEquals(0, players.listeners)
    }

    @Test
    fun `an access that is taken away ends it`() = runTest {
        listen()
        say(a)
        players.now.value = null
        runCurrent()
        assertTrue(listening.isCompleted)
        assertEquals(0, players.listeners)
    }

    @Test
    fun `lines are lines, and a guess is looked at again without a word of the player`() = runTest {
        listen()
        say(a)
        pass(20_000)
        say(a.copy(title = "la la la"))
        assertEquals("Song" to "la la la", last.title to last.line)
        val before = told.size
        pass(39_000)
        assertEquals(before, told.size)
        pass(1_000)
        assertEquals("la la la" to null, last.title to last.line)
        assertEquals(before + 1, told.size)
    }

    @Test
    fun `the title is still known after a connection was lost`() = runTest {
        val worker = StandardTestDispatcher(testScheduler)
        val nowPlaying = NowPlaying(players, worker) { currentTime }
        players.now.value = listOf(a)
        fun start() = backgroundScope.launch { nowPlaying.playing(limits).collect(told::add) }
        val first = start()
        pass(10_000)
        players.now.value = listOf(a.copy(title = "one"))
        pass(4_000)
        first.cancel()
        runCurrent()
        players.now.value = listOf(a.copy(title = "two"))
        pass(4_000)
        told.clear()
        start()
        pass(500)
        assertEquals("Song" to "two", last.title to last.line)
        // While another player had the word this one was heard as well
        val b = a.copy(session = "b", app = "app.b", title = "Other", length = 1_000_000)
        players.now.value = listOf(b, a.copy(title = "three", activity = Activity.PAUSED, speed = 0f))
        pass(500)
        assertEquals("Other", last.title)
        players.now.value = listOf(a.copy(title = "four", position = currentTime, at = currentTime))
        pass(500)
        assertEquals("Song" to "four", last.title to last.line)
    }

    @Test
    fun `a line is no title if the song began while nobody listened`() = runTest {
        val worker = StandardTestDispatcher(testScheduler)
        val nowPlaying = NowPlaying(players, worker) { currentTime }
        fun start() = backgroundScope.launch { nowPlaying.playing(limits).collect(told::add) }
        players.now.value = listOf(a)
        val first = start()
        pass(10_000)
        first.cancel()
        runCurrent()
        pass(100_000)
        val sung = a.copy(title = "one", length = 180_000, position = 60_000, at = currentTime)
        players.now.value = listOf(sung)
        start()
        pass(4_000)
        players.now.value = listOf(sung.copy(title = "two"))
        pass(500)
        assertEquals(null to "two", last.title to last.line)
    }

    // Covers

    private fun Playing.Track.cover() = cover?.jpeg?.decodeToString()

    private fun Player.with(look: String, takes: Long = 0) = copy(picture = FakePicture(look, takes))

    @Test
    fun `nobody looks and no cover is made`() = runTest {
        listen()
        say(a.with("red"))
        assertNull(last.cover)
        pass(100_000)
        assertEquals(0, made)
        limits.value = CoverLimits(200, 32_768)
        pass(100)
        assertEquals("red 200", last.cover())
        assertNotEquals(0, last.cover?.number)
        assertEquals(1, made)
    }

    @Test
    fun `a new track comes together with its cover`() = runTest {
        limits.value = CoverLimits(200, 32_768)
        listen()
        say(a.with("red"))
        assertEquals(listOf("red 200"), told.filterIsInstance<Playing.Track>().map { it.cover() })
        say(a.copy(title = "Next", length = 100_000).with("blue"))
        val tracks = told.filterIsInstance<Playing.Track>()
        assertEquals(listOf("red 200", "blue 200"), tracks.map { it.cover() })
        assertNotEquals(tracks[0].cover?.number, tracks[1].cover?.number)
    }

    @Test
    fun `the same picture is not made twice, whatever else changes`() = runTest {
        limits.value = CoverLimits(200, 32_768)
        listen()
        say(a.with("red"))
        val cover = last.cover
        pass(20_000)
        // Each line comes with a copy of the picture, or with none
        for (line in 1..20) {
            say(if (line % 5 == 0) a.copy(title = "$line") else a.copy(title = "$line").with("red"))
            assertSame(cover, last.cover)
            pass(3_000)
        }
        // The next track is of the same album
        say(a.copy(title = "Next", length = 100_000, position = 0, at = currentTime).with("red"))
        assertSame(cover, last.cover)
        assertTrue("never without it in between", told.filterIsInstance<Playing.Track>().all { it.cover === cover })
        assertEquals(1, made)
        // And one of its own has none
        say(a.copy(title = "Bare", length = 90_000, position = 0, at = currentTime))
        assertNull(last.cover)
    }

    @Test
    fun `whoever looks away keeps the cover, until there is another track`() = runTest {
        limits.value = CoverLimits(200, 32_768)
        listen()
        say(a.with("red"))
        val before = told.size
        limits.value = null
        pass(1_000)
        assertEquals("no other state for that", before, told.size)
        assertEquals("red 200", last.cover())
        say(a.copy(title = "Next", length = 100_000).with("blue"))
        assertNull(last.cover)
        assertEquals(1, made)
        limits.value = CoverLimits(200, 32_768)
        pass(1_000)
        assertEquals("blue 200", last.cover())
        // Another watch with another screen
        limits.value = CoverLimits(100, 32_768)
        pass(1_000)
        assertEquals("blue 100", last.cover())
    }

    @Test
    fun `a picture that cannot be read is no cover, and is not tried again and again`() = runTest {
        limits.value = CoverLimits(200, 32_768)
        listen()
        say(a.with("broken"))
        assertNull(last.cover)
        repeat(5) { say(a.copy(volume = it).with("broken")) }
        assertEquals(1, made)
    }

    @Test
    fun `a slow cover comes later, and the state does not wait for it`() = runTest {
        limits.value = CoverLimits(200, 32_768)
        val slow = object : Players by players {}
        // The worker is busy: nothing it was asked for is done before 3 s
        val worker = StandardTestDispatcher(testScheduler)
        backgroundScope.launch(worker) { delay(1) }
        val late = MutableStateFlow(false)
        val nowPlaying = NowPlaying(slow, LateDispatcher(worker, 3_000)) { currentTime }
        listening = backgroundScope.launch { nowPlaying.playing(limits).collect(told::add) }
        players.now.value = listOf(a.with("red"))
        late.update { true }
        pass(500)
        assertTrue("a moment for the cover", told.isEmpty())
        pass(200)
        assertEquals("Song", last.title)
        assertNull(last.cover)
        pass(9_000)
        assertNotNull(last.cover)
        assertEquals(2, told.size)
    }

    /** Runs everything so much later. */
    private class LateDispatcher(
        private val worker: kotlinx.coroutines.test.TestDispatcher,
        private val late: Long,
    ) : kotlinx.coroutines.CoroutineDispatcher() {
        private val scope = kotlinx.coroutines.CoroutineScope(worker)

        override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
            scope.launch {
                delay(late)
                block.run()
            }
        }
    }

    // Orders

    @Test
    fun `an order goes to the player that is shown`() = runTest {
        val nowPlaying = NowPlaying(players, StandardTestDispatcher(testScheduler)) { currentTime }
        val b = a.copy(session = "b", app = "app.b")
        players.now.value = listOf(a.copy(activity = Activity.PAUSED), b)
        assertEquals(MediaAnswer.DONE, nowPlaying.order(MediaOrder.Pause))
        players.now.value = listOf(a.copy(activity = Activity.PAUSED), b.copy(activity = Activity.PAUSED))
        assertEquals(MediaAnswer.DONE, nowPlaying.order(MediaOrder.Play))
        assertEquals(listOf("b" to MediaOrder.Pause, "b" to MediaOrder.Play), players.told)
        players.able = false
        assertEquals(MediaAnswer.FAILED, nowPlaying.order(MediaOrder.Volume(3)))
    }

    @Test
    fun `without a track only play means something`() = runTest {
        val nowPlaying = NowPlaying(players, StandardTestDispatcher(testScheduler)) { currentTime }
        players.now.value = listOf(a.copy(activity = Activity.NONE))
        for (order in listOf(MediaOrder.Pause, MediaOrder.Next, MediaOrder.Previous, MediaOrder.Volume(1))) {
            assertEquals(MediaAnswer.NO_TRACK, nowPlaying.order(order))
        }
        assertEquals(0, players.pressed)
        assertEquals(MediaAnswer.DONE, nowPlaying.order(MediaOrder.Play))
        assertEquals(1, players.pressed)
        assertTrue(players.told.isEmpty())
    }
}

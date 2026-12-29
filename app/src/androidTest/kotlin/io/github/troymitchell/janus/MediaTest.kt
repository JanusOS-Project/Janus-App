// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus

import android.app.ActivityManager
import android.content.Context
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.service.notification.NotificationListenerService
import android.view.KeyEvent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import io.github.troymitchell.janus.media.AndroidPhoneMedia
import io.github.troymitchell.janus.model.CoverLimits
import io.github.troymitchell.janus.model.MediaAnswer
import io.github.troymitchell.janus.model.MediaOrder
import io.github.troymitchell.janus.model.Playing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What another app plays, through the media sessions of a real Android: the other app is TestPlayer, in the
 * package with the tests. The access is given and taken by the shell, as the user does in the settings.
 */
@RunWith(AndroidJUnit4::class)
class MediaTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private val component = AndroidPhoneMedia.componentOf(context)
    private val access = component.flattenToString()
    private val media = AndroidPhoneMedia(context)
    private val limits = MutableStateFlow<CoverLimits?>(null)
    private val heard = MutableStateFlow<Playing?>(null)

    private fun shell(command: String): String = device.executeShellCommand(command)

    private fun allow(on: Boolean) =
        shell("cmd notification ${if (on) "allow_listener" else "disallow_listener"} $access")

    /** Until the app has heard of it: Android writes the list down a moment later, and never a change taken back. */
    private fun allowed(on: Boolean) = runBlocking {
        allow(on)
        withTimeout(WAIT) { media.allowed.first { it == on } }
    }

    /** Has no quotes: UiDevice hands the words over as they are. */
    private fun player(about: String = "") = shell("am start-foreground-service -n $PLAYER $about")

    @Before
    fun begin() {
        // As the app does once a watch has said that it takes music
        media.offer(true)
        allowed(true)
    }

    @After
    fun end() {
        shell("am stopservice -n $PLAYER")
        allowed(false)
        media.offer(false)
    }

    private fun listening(test: suspend () -> Unit) = runBlocking {
        val listening = launch(Dispatchers.Default) { media.playing(limits).collect { heard.value = it } }
        test()
        listening.cancel()
    }

    private suspend fun until(what: String, fits: (Playing?) -> Boolean): Playing? = try {
        withTimeout(WAIT) { heard.first(fits) }
    } catch (_: TimeoutCancellationException) {
        throw AssertionError("not in $WAIT ms: $what. It is ${heard.value}")
    }

    private suspend fun track(what: String, fits: (Playing.Track) -> Boolean) =
        until(what) { it is Playing.Track && fits(it) } as Playing.Track

    @Test
    fun itShowsWhatPlaysAndSteersIt() = listening {
        player()
        val first = track("the first song") { it.title == "Harbour lights" }
        assertEquals("The Night Ferries", first.artist)
        assertEquals("Test Player", first.player)
        assertEquals(200_000L, first.length)
        assertTrue(first.playing && first.canNext && first.canPrevious)
        assertEquals(MediaAnswer.DONE, media.order(MediaOrder.Pause))
        track("it pauses") { !it.playing }
        assertEquals(MediaAnswer.DONE, media.order(MediaOrder.Play))
        track("it goes on") { it.playing }
        assertEquals(MediaAnswer.DONE, media.order(MediaOrder.Next))
        track("the next song") { it.title == "Paper boats" && it.length == 210_000L }
        assertEquals(MediaAnswer.DONE, media.order(MediaOrder.Previous))
        track("the one before") { it.title == "Harbour lights" }
        shell("am stopservice -n $PLAYER")
        until("nothing plays") { it == Playing.Nothing }
        assertEquals(MediaAnswer.NO_TRACK, media.order(MediaOrder.Pause))
    }

    @Test
    fun theVolumeIsThatOfThePhoneOrOfTheOtherDevice() = listening {
        val audio = context.getSystemService(AudioManager::class.java)
        val before = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val most = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        try {
            player()
            track("a volume") { it.volume != null }
            assertEquals(MediaAnswer.DONE, media.order(MediaOrder.Volume(100)))
            track("all of it") { it.volume == 100 }
            assertEquals(most, audio.getStreamVolume(AudioManager.STREAM_MUSIC))
            // By the buttons of the phone, and nobody has asked. While nothing is heard, and the player here makes no
            // sound, Android takes the first presses as "show me the volume" only: so until one counts.
            withTimeoutOrNull(WAIT) {
                while (audio.getStreamVolume(AudioManager.STREAM_MUSIC) == most) {
                    device.pressKeyCode(KeyEvent.KEYCODE_VOLUME_DOWN)
                    delay(BETWEEN_PRESSES)
                }
            }
            track("less of it") { it.volume in 1..99 }
            val quieter = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
            player("--ez remote true")
            // 5 of 20
            track("the volume there") { it.volume == 25 }
            assertEquals(MediaAnswer.DONE, media.order(MediaOrder.Volume(60)))
            track("louder there") { it.volume == 60 }
            assertEquals("not the phone's", quieter, audio.getStreamVolume(AudioManager.STREAM_MUSIC))
        } finally {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, before, 0)
        }
    }

    @Test
    fun aCoverFitsTheWatchAndIsMadeOnlyForOneWhoLooks() = listening {
        player()
        assertEquals("nobody looks", null, track("the first song") { it.title == "Harbour lights" }.cover)
        limits.value = CoverLimits(EDGE, BYTES)
        val cover = requireNotNull(track("its cover") { it.cover != null }.cover)
        val jpeg = cover.jpeg
        assertTrue("${jpeg.size} bytes", jpeg.size <= BYTES)
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, size)
        assertEquals("image/jpeg", size.outMimeType)
        assertTrue("${size.outWidth} x ${size.outHeight}", maxOf(size.outWidth, size.outHeight) in EDGE / 2..EDGE)
        assertEquals("baseline, which is all that a watch decodes", 0xC0, frame(jpeg))
        media.order(MediaOrder.Next)
        val next = track("the cover of the next") { it.title == "Paper boats" && it.cover != null }.cover
        assertNotEquals(cover.number, next?.number)
    }

    /** The kind of the frame in a JPEG: 0xC0 is baseline, 0xC2 progressive. */
    private fun frame(jpeg: ByteArray): Int {
        var at = 2
        while (true) {
            val kind = jpeg[at + 1].toInt() and 0xFF
            if (kind in 0xC0..0xCF && kind != 0xC4 && kind != 0xCC) return kind
            at += 2 + ((jpeg[at + 2].toInt() and 0xFF) shl 8 or (jpeg[at + 3].toInt() and 0xFF))
        }
    }

    @Test
    fun aTitleThatTurnsIntoLinesStaysTheTitle() = listening {
        player()
        val song = track("the song") { it.title == "Harbour lights" }
        assertEquals(null, song.line)
        for (line in listOf("the-water-is-dark", "and-the-boats-are-in")) {
            player("--es line $line")
            assertEquals("Harbour lights", track(line) { it.line == line }.title)
        }
        media.order(MediaOrder.Next)
        assertEquals(null, track("the next song") { it.title == "Paper boats" }.line)
    }

    @Test
    fun withoutTheAccessItSaysSoAtOnce() = listening {
        player()
        track("the song") { it.title == "Harbour lights" }
        allow(false)
        until("the access is gone") { it == Playing.NotAllowed }
        assertEquals(MediaAnswer.NOT_ALLOWED, media.order(MediaOrder.Pause))
        allow(true)
        track("the song again") { it.playing }
    }

    /** What the texts of the app promise: the access is there, and no notification ever comes to the app. */
    @Test
    fun theAccessCountsWhileNobodyListensToNotifications() = listening {
        // Once the service has left, Android does not bind it again before a restart, unless it is asked to. Without
        // this there would be nothing to see here after any other test
        NotificationListenerService.requestRebind(component)
        player()
        track("the song") { it.title == "Harbour lights" }
        withTimeout(WAIT) { while (isBound()) delay(100) }
        shell("cmd notification post -t Title tag text")
        delay(1_000)
        assertTrue("Android does not bind it again for a notification", !isBound())
        assertEquals(MediaAnswer.DONE, media.order(MediaOrder.Pause))
        track("it still hears and steers") { !it.playing }
    }

    /**
     * Whether Android holds the service. An app may still ask this about its own. The dump for the shell is no answer:
     * whichever service it is asked for, it begins with the last one of any app that did not answer in time.
     */
    @Suppress("DEPRECATION")
    private fun isBound() = context.getSystemService(ActivityManager::class.java)
        .getRunningServices(Int.MAX_VALUE).any { it.service == component }

    private companion object {
        const val PLAYER = "io.github.troymitchell.janus.debug.test/io.github.troymitchell.janus.player.TestPlayer"

        /** No measure of the app: a slow emulator takes seconds to start the player. */
        const val WAIT = 30_000L

        /** More than a long press, for which Android waits before a press counts. */
        const val BETWEEN_PRESSES = 1_000L

        /** What the watch asks for. */
        const val EDGE = 200
        const val BYTES = 32 * 1024
    }
}

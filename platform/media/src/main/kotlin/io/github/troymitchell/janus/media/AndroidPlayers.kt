// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.media

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.VolumeProvider
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import io.github.troymitchell.janus.media.Player.Activity
import io.github.troymitchell.janus.model.MediaOrder
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

/** The media sessions of Android. [access] is the component whose access to notifications counts. */
internal class AndroidPlayers(private val context: Context, private val access: ComponentName) : Players {
    private val sessions = context.getSystemService(MediaSessionManager::class.java)
    private val audio = context.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())

    override val all: Flow<List<Player>> = callbackFlow {
        val listening = Listening(this)
        listening.begin()
        awaitClose(listening::end)
    }.buffer(Channel.CONFLATED).flowOn(Dispatchers.Main.immediate)

    override suspend fun look(): List<Player> = withContext(Dispatchers.Default) {
        controllers().map { Known(it).now() }
    }

    /** None as well if the access was taken away this very moment. */
    private fun controllers(): List<MediaController> = try {
        sessions.getActiveSessions(access).filter { it.packageName != context.packageName }
    } catch (_: SecurityException) {
        emptyList()
    }

    /** Everything runs on the main thread, where the callbacks come. */
    private inner class Listening(private val out: ProducerScope<List<Player>>) {
        private val known = mutableListOf<Known>()

        private val changed = MediaSessionManager.OnActiveSessionsChangedListener { take(it.orEmpty()) }

        /** Not in the documentation, but every version has it, and there is no other word of a changed volume. */
        private val volume = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = say()
        }

        fun begin() {
            try {
                sessions.addOnActiveSessionsChangedListener(changed, access, main)
            } catch (_: SecurityException) {
                // The access was taken away this very moment
                out.close()
                return
            }
            val filter = IntentFilter(VOLUME_CHANGED)
            ContextCompat.registerReceiver(context, volume, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            take(controllers())
        }

        fun end() {
            sessions.removeOnActiveSessionsChangedListener(changed)
            try {
                context.unregisterReceiver(volume)
            } catch (_: IllegalArgumentException) {
                // It did not get that far
            }
            known.forEach { it.controller.unregisterCallback(it) }
            known.clear()
        }

        private fun take(all: List<MediaController>) {
            val before = known.toList()
            known.clear()
            for (controller in all.filter { it.packageName != context.packageName }) {
                // Another object each time for the same session
                known += before.firstOrNull { it.controller.sessionToken == controller.sessionToken }
                    ?: Known(controller, ::say).also { controller.registerCallback(it, main) }
            }
            (before - known.toSet()).forEach { it.controller.unregisterCallback(it) }
            say()
        }

        private fun say() {
            out.trySend(known.map { it.now() })
        }
    }

    /** One session and what it has said last: to ask again would bring a copy of its picture each time. */
    private inner class Known(val controller: MediaController, private val onWord: () -> Unit = {}) :
        MediaController.Callback() {
        private val name = nameOf(controller.packageName)
        private var state = controller.playbackState
        private var track = controller.metadata?.let(::Track)

        override fun onPlaybackStateChanged(state: PlaybackState?) {
            this.state = state
            onWord()
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            track = metadata?.let(::Track)
            onWord()
        }

        override fun onAudioInfoChanged(info: MediaController.PlaybackInfo) = onWord()

        /** The list of sessions says so too, but perhaps later. */
        override fun onSessionDestroyed() {
            state = null
            track = null
            onWord()
        }

        fun now(): Player {
            val activity = state.activity(hasTrack = track != null)
            val actions = state?.actions ?: 0
            return Player(
                session = controller.sessionToken,
                app = controller.packageName,
                name = name,
                activity = activity,
                position = state?.position?.takeIf { it >= 0 },
                at = state?.lastPositionUpdateTime?.takeIf { it > 0 } ?: SystemClock.elapsedRealtime(),
                speed = state.speed(),
                title = track?.title,
                artist = track?.artist,
                album = track?.album,
                id = track?.id,
                length = track?.length,
                picture = track?.picture,
                canNext = actions and PlaybackState.ACTION_SKIP_TO_NEXT != 0L,
                canPrevious = actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L,
                volume = volumeOf(controller),
            )
        }
    }

    private inner class Track(metadata: MediaMetadata) {
        val title = metadata.text(MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
        val artist = metadata.text(
            MediaMetadata.METADATA_KEY_ARTIST,
            MediaMetadata.METADATA_KEY_ALBUM_ARTIST,
            MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE,
        )
        val album = metadata.text(MediaMetadata.METADATA_KEY_ALBUM)
        val id = metadata.text(MediaMetadata.METADATA_KEY_MEDIA_ID)
        val length = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION).takeIf { it > 0 }
        val picture = metadata.picture(context.contentResolver)
    }

    /** Android tells a name only of the apps that the manifest asks about. */
    private fun nameOf(app: String): String? = try {
        val packages = context.packageManager
        packages.getApplicationInfo(app, 0).loadLabel(packages).toString()
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    private fun volumeOf(controller: MediaController): Int? {
        val info = controller.playbackInfo
        if (info.playbackType == MediaController.PlaybackInfo.PLAYBACK_TYPE_REMOTE) {
            val settable = info.volumeControl == VolumeProvider.VOLUME_CONTROL_ABSOLUTE && info.maxVolume > 0
            return if (settable) percent(info.currentVolume, 0, info.maxVolume) else null
        }
        if (audio.isVolumeFixed) return null
        return percent(audio.getStreamVolume(MUSIC), audio.getStreamMinVolume(MUSIC), audio.getStreamMaxVolume(MUSIC))
    }

    override suspend fun tell(player: Player, order: MediaOrder): Boolean = withContext(Dispatchers.Default) {
        val controller = MediaController(context, player.session as MediaSession.Token)
        val buttons = controller.transportControls
        when (order) {
            MediaOrder.Play -> true.also { buttons.play() }
            MediaOrder.Pause -> true.also { buttons.pause() }
            MediaOrder.Next -> true.also { buttons.skipToNext() }
            MediaOrder.Previous -> true.also { buttons.skipToPrevious() }
            is MediaOrder.Volume -> player.volume != null && setVolume(controller, order.percent)
        }
    }

    private fun setVolume(controller: MediaController, percent: Int): Boolean {
        val info = controller.playbackInfo
        if (info.playbackType == MediaController.PlaybackInfo.PLAYBACK_TYPE_REMOTE) {
            controller.setVolumeTo(step(percent, 0, info.maxVolume), 0)
            return true
        }
        val wanted = step(percent, audio.getStreamMinVolume(MUSIC), audio.getStreamMaxVolume(MUSIC))
        return try {
            audio.setStreamVolume(MUSIC, wanted, 0)
            // Android may leave it as it is without a word: to protect the ears, or because nobody looks at this
            // app and no service of it runs
            audio.getStreamVolume(MUSIC) == wanted
        } catch (_: SecurityException) {
            // Do Not Disturb of the phone has a say as well
            false
        }
    }

    override fun pressPlay() {
        for (action in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            audio.dispatchMediaKeyEvent(KeyEvent(action, KeyEvent.KEYCODE_MEDIA_PLAY))
        }
    }

    private companion object {
        const val MUSIC = AudioManager.STREAM_MUSIC
        const val VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
    }
}

/** A volume of [least] to [most] as 0 to 100, and back to the nearest one there is. */
internal fun percent(volume: Int, least: Int, most: Int): Int =
    ((volume - least) * 100f / (most - least).coerceAtLeast(1)).roundToInt().coerceIn(0, 100)

internal fun step(percent: Int, least: Int, most: Int): Int = least + (percent * (most - least) / 100f).roundToInt()

internal fun PlaybackState?.activity(hasTrack: Boolean): Activity = when (this?.state) {
    PlaybackState.STATE_PLAYING,
    PlaybackState.STATE_BUFFERING,
    PlaybackState.STATE_CONNECTING,
    PlaybackState.STATE_FAST_FORWARDING,
    PlaybackState.STATE_REWINDING,
    PlaybackState.STATE_SKIPPING_TO_NEXT,
    PlaybackState.STATE_SKIPPING_TO_PREVIOUS,
    PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM,
    -> Activity.PLAYING

    // Many have such a session from their start on, with nothing in it
    PlaybackState.STATE_PAUSED -> if (hasTrack) Activity.PAUSED else Activity.NONE

    else -> Activity.NONE
}

/** The position stands still but while it plays. Some players leave the speed at 0 even then. */
internal fun PlaybackState?.speed(): Float = when (this?.state) {
    PlaybackState.STATE_PLAYING -> playbackSpeed.takeIf { it > 0 } ?: 1f
    PlaybackState.STATE_FAST_FORWARDING -> playbackSpeed
    PlaybackState.STATE_REWINDING -> playbackSpeed
    else -> 0f
}

private fun MediaMetadata.text(vararg keys: String): String? =
    keys.firstNotNullOfOrNull { key -> getText(key)?.toString()?.takeIf(String::isNotBlank) }

/** An address counts only if it is the player's own content on this phone. The app has no network to ask. */
private fun MediaMetadata.picture(resolver: ContentResolver): Picture? {
    val given = listOf(
        MediaMetadata.METADATA_KEY_ALBUM_ART,
        MediaMetadata.METADATA_KEY_ART,
        MediaMetadata.METADATA_KEY_DISPLAY_ICON,
    ).firstNotNullOfOrNull<String, Bitmap> { getBitmap(it) }
    if (given != null) return GivenPicture(given)
    return listOf(
        MediaMetadata.METADATA_KEY_ALBUM_ART_URI,
        MediaMetadata.METADATA_KEY_ART_URI,
        MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI,
    ).mapNotNull { getString(it) }.map(Uri::parse).firstOrNull { it.scheme == ContentResolver.SCHEME_CONTENT }
        ?.let { KeptPicture(resolver, it) }
}

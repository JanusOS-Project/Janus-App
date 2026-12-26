// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.media

import io.github.troymitchell.janus.model.CoverLimits
import io.github.troymitchell.janus.model.MediaOrder
import kotlinx.coroutines.flow.Flow

/** The players on this phone, as the system tells of them. Needs the user's access. */
internal interface Players {
    /**
     * All with a session, in the system's order, now and again after each word of one of them. Listens
     * while collected, and only then. Ends if the access is taken away.
     */
    val all: Flow<List<Player>>

    /** The same, once. */
    suspend fun look(): List<Player>

    /** Have [player] do it. Returns whether the system let this app ask. */
    suspend fun tell(player: Player, order: MediaOrder): Boolean

    /** Press the play button, as a headset would. The system knows who played last. */
    fun pressPlay()
}

/** One player at one moment. What it does not tell is null. */
internal data class Player(
    /** Equal for as long as it is the same session. */
    val session: Any,
    /** The package. What a player is known by when its session is gone. */
    val app: String,
    /** The app's name, in the phone's language. */
    val name: String? = null,
    val activity: Activity,
    /** In ms, [at] that moment of the clock since the start of the phone. */
    val position: Long? = null,
    val at: Long = 0,
    /** 0 while it stands still, also if that is for want of data. */
    val speed: Float = 0f,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val id: String? = null,
    val length: Long? = null,
    val picture: Picture? = null,
    val canNext: Boolean = false,
    val canPrevious: Boolean = false,
    /** 0 to 100, null if this app cannot set it. */
    val volume: Int? = null,
) {
    enum class Activity {
        /** Stopped, broken, or with nothing to play. */
        NONE,
        PAUSED,

        /** Also while it waits for data or skips to another track: its user has pressed play. */
        PLAYING,
    }

    fun position(now: Long): Long? = position?.plus(((now - at) * speed).toLong())
}

/** The picture that a player has for its track. */
internal interface Picture {
    /** To look at both may take a while. */
    fun sameAs(other: Picture): Boolean

    /** A baseline JPEG within [limits], null if there is none to be had. Blocks. */
    fun jpeg(limits: CoverLimits): ByteArray?
}

// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.model

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** What this phone plays, whichever app does, and a hand on its buttons. Any thread may call it. */
interface PhoneMedia {
    /** The phone's user lets this app see what plays. Only the system's settings change it. */
    val allowed: StateFlow<Boolean>

    /**
     * What plays, now and after each change. Listens to the players while collected, and only then. A
     * position that merely goes on is no change. To be collected once at a time.
     *
     * [covers] is what whoever looks can use. While it is null nobody does: no cover is made, and a
     * [Playing.Track] has the one that was made before or none.
     */
    fun playing(covers: StateFlow<CoverLimits?>): Flow<Playing>

    /** Returns when the player was told. What it makes of that comes with [playing]. */
    suspend fun order(order: MediaOrder): MediaAnswer

    /** The clock of [Playing.Track.at] in ms. It goes on while the phone sleeps, and nobody can set it. */
    fun clock(): Long
}

sealed interface Playing {
    /** Not [PhoneMedia.allowed]. */
    data object NotAllowed : Playing

    /** Nothing plays, and nothing is ready to. */
    data object Nothing : Playing

    data class Track(
        /** Null if it is not known, also if the player only tells the [line]. */
        val title: String?,
        val artist: String? = null,
        /** The line of the lyrics that is sung now. Null if there is none, or the player does not tell. */
        val line: String? = null,
        /** The name of the app that plays it. Null if the system does not tell. */
        val player: String? = null,
        /** False: paused. */
        val playing: Boolean,
        /** Where the track was [at] that moment, in ms. */
        val position: Long = 0,
        /** By [PhoneMedia.clock]. */
        val at: Long = 0,
        /** How fast it goes on from there while [playing]. 1 is as it was recorded. */
        val speed: Float = 1f,
        /** In ms. Null if it is not known, or the track has no end. */
        val length: Long? = null,
        /** 0 to 100. Null if this app cannot set it. */
        val volume: Int? = null,
        val canNext: Boolean = false,
        val canPrevious: Boolean = false,
        val cover: Cover? = null,
    ) : Playing
}

/** The largest cover that somebody can use: its longest [edge] in pixels, and its [bytes]. */
data class CoverLimits(val edge: Int, val bytes: Int)

/** A baseline JPEG. Another picture is another object and has another [number], which is never 0. */
class Cover(val number: Int, val jpeg: ByteArray)

sealed interface MediaOrder {
    /** Without a track too: the player that was used last may begin again. */
    data object Play : MediaOrder

    data object Pause : MediaOrder

    data object Next : MediaOrder

    data object Previous : MediaOrder

    /** 0 to 100. */
    data class Volume(val percent: Int) : MediaOrder
}

enum class MediaAnswer {
    /** The player was told. */
    DONE,
    NOT_ALLOWED,

    /** There is nothing that this could be done with. */
    NO_TRACK,

    /** The system does not let this app do it now. */
    FAILED,
}

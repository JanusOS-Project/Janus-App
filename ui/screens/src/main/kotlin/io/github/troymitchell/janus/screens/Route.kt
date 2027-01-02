// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.screens

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import io.github.troymitchell.janus.glass.theme.Springs
import io.github.troymitchell.janus.model.UpdateGroup

/**
 * Every screen there is. The three places stand in the order of the bar. Android keeps the open one by its name, for a
 * process that has ended: do not rename one.
 */
internal enum class Route {
    WELCOME,
    FIND,
    PAIRING,
    TODAY,
    ACTIVITY,
    WATCH,
    SETTINGS,
    ABOUT,

    /** Newer versions of what runs on the watch. */
    WATCH_UPDATES,
    MUSIC,

    /** Newer versions of this app, and of nothing else. */
    UPDATES,
    PRIVACY,
    LICENCES,

    /** The text of one of [LICENCES]. */
    LICENCE,

    /** The app's own rows, for who has no watch yet. With one they are on [WATCH]. */
    APP,
    DEVELOPER,

    /** Below [DEVELOPER], and only while the developer options are on. */
    FIRMWARE,

    /** All of the heart rate. Today leads to it, if the watch has one. */
    HEART,
}

internal val Places = listOf(Route.TODAY, Route.ACTIVITY, Route.WATCH)

/** The page one came from, if that was not one of the three places. */
internal val Route.above: Route?
    get() = when (this) {
        Route.LICENCE -> Route.LICENCES
        Route.FIRMWARE -> Route.DEVELOPER
        else -> null
    }

/** The page about newer versions of what is in a group. */
internal val UpdateGroup.route: Route
    get() = when (this) {
        UpdateGroup.APP -> Route.UPDATES
        UpdateGroup.WATCH -> Route.WATCH_UPDATES
    }

/** One step back from a page below a place, or below the welcome while there is no watch. */
internal fun Route.back(home: Boolean): Route? = above ?: Route.APP.takeIf { !home && this != it }

/**
 * What lies below what. The way to a watch is in [pairing], which outlives a screen; [place] and
 * [detail] are where one is with a watch. Back from any place leads to Today, and from there out. The pages of the
 * app itself are a [detail] of the welcome as well.
 */
internal fun routes(pairing: PairingView?, place: Route, detail: Route?): List<Route> = when (pairing) {
    is PairingView.Welcome -> listOfNotNull(
        Route.WELCOME,
        Route.APP.takeIf { detail != null && detail != it },
        detail?.above,
        detail,
    )

    PairingView.Find -> listOf(Route.WELCOME, Route.FIND)

    is PairingView.Running -> listOf(Route.WELCOME, Route.FIND, Route.PAIRING)

    null -> listOfNotNull(Route.TODAY, place.takeIf { it != Route.TODAY }, detail?.above, detail)
}

/** Between places one moves sideways, as they lie in the bar. Everything else lies deeper or higher. */
internal fun move(from: Route, to: Route, back: Boolean, mirrored: Boolean): ContentTransform {
    val end = if (mirrored) -1 else 1
    return when {
        from in Places && to in Places -> {
            val way = (if (to > from) 1 else -1) * end
            fadeIn(Springs.travel()) + slideInHorizontally(Springs.travel()) { way * it / 8 } togetherWith
                fadeOut(Springs.answer()) + slideOutHorizontally(Springs.travel()) { -way * it / 8 }
        }

        back -> fadeIn(Springs.travel()) + scaleIn(Springs.travel(), .94f) togetherWith
            fadeOut(Springs.travel()) + slideOutHorizontally(Springs.travel()) { end * it / 3 }

        else -> fadeIn(Springs.travel()) + slideInHorizontally(Springs.travel()) { end * it / 3 } togetherWith
            fadeOut(Springs.travel()) + scaleOut(Springs.travel(), .94f)
    }
}

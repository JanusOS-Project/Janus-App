// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.updates

import io.github.troymitchell.janus.model.Program
import io.github.troymitchell.janus.model.ProgramState
import io.github.troymitchell.janus.model.Release
import io.github.troymitchell.janus.model.Standing
import io.github.troymitchell.janus.model.Unknown
import io.github.troymitchell.janus.model.WatchIdentity

/** It installs JanusOS and its boot manager, and can ask a watch what it has. */
internal const val INSTALL_PAGE = "https://janusos-project.github.io/Janus-WebOTA/"

/** All releases of this app. */
internal const val APP_PAGE = "https://github.com/JanusOS-Project/Janus-App/releases"

private val ONE_RELEASE = Regex(Regex.escape(APP_PAGE) + "/tag/[0-9A-Za-z._+-]+")

/** [without] says why there is no [list], and is null if there is one. */
internal fun appState(list: ReleaseList?, installed: String, without: Unknown?): ProgramState {
    val newest = list?.app
    return ProgramState(
        installed = installed.ifEmpty { null },
        newest = newest,
        standing = standing(installed, newest, without),
        // It is for somebody to open, and leads to a release of this app whatever the list says
        page = list?.appPage?.takeIf(ONE_RELEASE::matches) ?: APP_PAGE,
    )
}

/** The same of a program on the [watch]. */
internal fun watchState(program: Program, list: ReleaseList?, watch: WatchIdentity?, without: Unknown?): ProgramState {
    val installed = if (program == Program.BOOT_MANAGER) watch?.bootManager else watch?.firmware
    val model = watch?.let { list?.modelOf(it.model) }
    val newest = model?.let { list?.newest(program, it) }
    val why = without ?: when {
        watch == null -> Unknown.NO_WATCH
        model == null -> Unknown.WATCH_NOT_LISTED
        else -> null
    }
    return ProgramState(installed?.ifEmpty { null }, newest, standing(installed, newest, why), INSTALL_PAGE)
}

/** Nothing is the newest unless there is a release to compare with, and a version that can be compared. */
private fun standing(installed: String?, newest: Release?, why: Unknown?): Standing {
    val release = newest?.let { Version.read(it.version) }
    val version = installed?.let(Version::read)
    return when {
        why != null -> Standing.NotKnown(why)
        release == null -> Standing.NotKnown(Unknown.NO_RELEASE)
        installed.isNullOrEmpty() -> Standing.NotKnown(Unknown.NOT_SAID)
        version == null -> Standing.NotKnown(Unknown.NOT_READABLE)
        version < release -> Standing.Behind
        else -> Standing.Newest
    }
}

// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.screens

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.troymitchell.janus.glass.control.ButtonKind
import io.github.troymitchell.janus.glass.control.FactRow
import io.github.troymitchell.janus.glass.control.Group
import io.github.troymitchell.janus.glass.control.LinkRow
import io.github.troymitchell.janus.glass.control.SolidButton
import io.github.troymitchell.janus.glass.theme.Space

/**
 * What the watch can do with music, and why Android asks about notifications for it. The user decides on
 * the system's page; whether they have is [allowed]. [onLock] is null where Android has no lock on it.
 */
@Composable
internal fun MusicScreen(allowed: Boolean, onOpen: () -> Unit, onLock: (() -> Unit)?) =
    Page(stringResource(R.string.music)) {
        Group(Modifier.padding(top = Space.small)) {
            Passage(R.string.music_what, R.string.music_what_text)
            Passage(R.string.music_why, R.string.music_why_text)
            FactRow(
                stringResource(R.string.music_access),
                stringResource(if (allowed) R.string.music_allowed else R.string.music_not_allowed),
            )
            if (allowed) LinkRow(stringResource(R.string.music_change), onOpen)
        }
        if (allowed) return@Page
        SolidButton(
            stringResource(R.string.music_open),
            onOpen,
            Modifier.fillMaxWidth().padding(top = Space.small),
            kind = ButtonKind.MAIN,
        )
        if (onLock != null) {
            Group(Modifier.padding(top = Space.medium), title = stringResource(R.string.music_locked)) {
                Passage(R.string.music_locked_how, R.string.music_locked_text)
                LinkRow(stringResource(R.string.music_locked_open), onLock)
            }
        }
    }

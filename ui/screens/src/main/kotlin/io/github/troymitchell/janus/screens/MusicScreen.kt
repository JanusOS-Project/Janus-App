// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.screens

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import io.github.troymitchell.janus.glass.control.ButtonKind
import io.github.troymitchell.janus.glass.control.FoldRow
import io.github.troymitchell.janus.glass.control.Group
import io.github.troymitchell.janus.glass.control.LinkRow
import io.github.troymitchell.janus.glass.control.SolidButton
import io.github.troymitchell.janus.glass.control.Text
import io.github.troymitchell.janus.glass.theme.Janus
import io.github.troymitchell.janus.glass.theme.Space

/**
 * What the watch can do with music, and the way to Android's page, where the user decides; whether they have is
 * [allowed]. What Android will say there comes before the button. [onLock] is null where Android has no lock on it.
 */
@Composable
internal fun MusicScreen(allowed: Boolean, onOpen: () -> Unit, onLock: (() -> Unit)?) =
    Page(stringResource(R.string.music)) {
        Group(Modifier.padding(top = Space.small)) {
            Text(stringResource(R.string.music_what), Modifier.fillMaxWidth().padding(Space.margin))
            FoldRow(stringResource(R.string.music_why), stringResource(R.string.music_why_text))
            if (allowed) {
                LinkRow(
                    stringResource(R.string.music_access),
                    onOpen,
                    value = stringResource(R.string.music_allowed),
                )
            }
        }
        if (allowed) return@Page
        Text(
            stringResource(R.string.music_ask),
            Modifier.fillMaxWidth().padding(start = Space.margin, top = Space.small, end = Space.margin),
            // Two short lines of about the same length, not a long one and a word
            Janus.type.body.copy(lineBreak = LineBreak.Heading),
            Janus.colors.quiet,
            TextAlign.Center,
        )
        SolidButton(stringResource(R.string.music_open), onOpen, Modifier.fillMaxWidth(), kind = ButtonKind.MAIN)
        if (onLock != null) {
            Group(Modifier.padding(top = Space.medium)) {
                FoldRow(stringResource(R.string.music_locked), stringResource(R.string.music_locked_text)) {
                    LinkRow(stringResource(R.string.music_locked_open), onLock)
                }
            }
        }
    }

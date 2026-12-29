// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.screens

import android.content.ActivityNotFoundException
import android.content.ContentResolver
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import io.github.troymitchell.janus.model.FirmwareFile
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What a package may be called: not every app that keeps files knows what a .zip is. */
private val Packages = arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")

/**
 * The system's own page to choose a file. It gives this app that one file and needs no permission. [onFile] gets the
 * way to read it, which gives null if that fails, also when the activity was made anew meanwhile.
 */
@Composable
internal fun filePicker(onFile: (suspend () -> ByteArray?) -> Unit): () -> Unit {
    val files = LocalContext.current.contentResolver
    val launcher = rememberLauncherForActivityResult(OpenDocument()) { file ->
        if (file != null) onFile { withContext(Dispatchers.IO) { files.read(file) } }
    }
    return remember(launcher, onFile) {
        {
            try {
                launcher.launch(Packages)
            } catch (_: ActivityNotFoundException) {
                onFile { null }
            }
        }
    }
}

/** Null if it cannot be read. Of a file that is larger than any package only as much as it takes to see that. */
private fun ContentResolver.read(file: Uri): ByteArray? = try {
    openInputStream(file)?.use { from ->
        val all = ByteArrayOutputStream()
        val part = ByteArray(64 * 1024)
        while (all.size() <= FirmwareFile.MOST_BYTES) {
            val size = from.read(part)
            if (size < 0) break
            all.write(part, 0, size)
        }
        all.toByteArray()
    }
} catch (@Suppress("TooGenericExceptionCaught") _: Exception) {
    // The file is with another app, which may fail in any way
    null
}

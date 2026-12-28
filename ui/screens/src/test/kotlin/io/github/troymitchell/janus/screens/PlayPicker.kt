// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.screens

import android.net.Uri
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.core.app.ActivityOptionsCompat
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** The system's page to choose a file. It answers at once, with one that has [bytes], or cannot be read. */
internal class PlayPicker(var bytes: ByteArray? = ByteArray(8)) : ActivityResultRegistryOwner {
    /** What the app has asked for. */
    val asked = mutableListOf<List<String>>()

    override val activityResultRegistry = object : ActivityResultRegistry() {
        override fun <I, O> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?,
        ) {
            asked += (input as Array<*>).map { it.toString() }
            val file = Uri.parse("content://play/${asked.size}")
            shadowOf(RuntimeEnvironment.getApplication().contentResolver).registerInputStreamSupplier(file) {
                bytes?.let(::ByteArrayInputStream) ?: object : InputStream() {
                    override fun read(): Int = throw IOException("scripted")
                }
            }
            dispatchResult(requestCode, file)
        }
    }
}

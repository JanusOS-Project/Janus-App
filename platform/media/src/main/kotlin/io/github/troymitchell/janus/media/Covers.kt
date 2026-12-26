// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.media

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.util.Size
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import io.github.troymitchell.janus.model.Cover
import io.github.troymitchell.janus.model.CoverLimits
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.zip.CRC32
import kotlin.math.roundToInt

/** Makes covers, one at a time, and none twice. Blocks: not for the main thread. */
internal class Covers {
    private class Made(val picture: Picture, val limits: CoverLimits, val cover: Cover?)

    private var last: Made? = null

    /** The cover of [picture]. Without [limits] nobody looks: only one that is there already. */
    fun of(picture: Picture, limits: CoverLimits?): Cover? {
        val made = last?.takeIf { picture.sameAs(it.picture) }
        if (limits == null || made?.limits == limits) return made?.cover
        val jpeg = picture.jpeg(limits)
        return jpeg?.let { Cover(numberOf(it), it) }.also { last = Made(picture, limits, it) }
    }

    /**
     * From the bytes, not counted: a watch that still has a cover from before this process began never
     * takes it for another one.
     */
    private fun numberOf(jpeg: ByteArray): Int {
        val sum = CRC32().apply { update(jpeg) }.value.toInt()
        // 0 says that there is none
        return if (sum == 0) 1 else sum
    }
}

/** A picture that the player has given. */
internal class GivenPicture(private val bitmap: Bitmap) : Picture {
    // Each word of the player comes with a copy of its own
    override fun sameAs(other: Picture) =
        other is GivenPicture && (other.bitmap === bitmap || other.bitmap.sameAs(bitmap))

    override fun jpeg(limits: CoverLimits): ByteArray? {
        // One in the memory of the graphics chip cannot be drawn here
        val readable = if (bitmap.config == Bitmap.Config.HARDWARE) {
            bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return null
        } else {
            bitmap
        }
        return readable.toJpeg(limits)
    }
}

/** A picture that the player keeps, and lets this app read. */
internal class KeptPicture(private val resolver: ContentResolver, private val uri: Uri) : Picture {
    override fun sameAs(other: Picture) = other is KeptPicture && other.uri == uri

    override fun jpeg(limits: CoverLimits): ByteArray? = try {
        // Another app gives it: neither too long nor of too many pixels
        resolver.openInputStream(uri)?.use { it.readUpTo(LARGEST) }?.let { decode(it, limits.edge) }?.toJpeg(limits)
    } catch (_: IOException) {
        null
    } catch (_: RuntimeException) {
        // No access, or whatever happens in the provider of another app
        null
    }

    private fun decode(bytes: ByteArray, edge: Int): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val size = info.size.within(edge)
            decoder.setTargetSize(size.width, size.height)
        }

    private companion object {
        /** More than any cover, and little enough to hold. */
        const val LARGEST = 8 * 1024 * 1024
    }
}

/** All of it, or null if that is more than [most] bytes. `readNBytes` came with Android 13. */
private fun InputStream.readUpTo(most: Int): ByteArray? {
    val all = ByteArrayOutputStream()
    val piece = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        val read = read(piece)
        if (read < 0) return all.toByteArray()
        if (all.size() + read > most) return null
        all.write(piece, 0, read)
    }
}

/** Never larger than it is. */
private fun Size.within(edge: Int): Size {
    val scale = (edge.toFloat() / maxOf(width, height)).coerceAtMost(1f)
    return Size((width * scale).roundToInt().coerceAtLeast(1), (height * scale).roundToInt().coerceAtLeast(1))
}

/**
 * As good as [limits] allow. What is seen through becomes black: a JPEG has no such thing, and the watch's
 * page is black.
 */
private fun Bitmap.toJpeg(limits: CoverLimits): ByteArray? {
    var edge = limits.edge
    while (edge >= SMALLEST) {
        val size = Size(width, height).within(edge)
        val drawn = createBitmap(size.width, size.height)
        Canvas(drawn).apply {
            drawColor(Color.BLACK)
            drawBitmap(steppedDown(size), null, Rect(0, 0, size.width, size.height), Paint(Paint.FILTER_BITMAP_FLAG))
        }
        for (quality in QUALITIES) {
            val out = ByteArrayOutputStream()
            if (!drawn.compress(Bitmap.CompressFormat.JPEG, quality, out)) return null
            if (out.size() <= limits.bytes) return out.toByteArray()
        }
        // Nobody would want to see it worse than that. Smaller is better
        edge = minOf(edge, maxOf(size.width, size.height)) * 3 / 4
    }
    return null
}

/** By halves until it is less than twice as large: the filter looks at four pixels only and would miss the rest. */
private fun Bitmap.steppedDown(size: Size): Bitmap {
    var now = this
    while (now.width >= size.width * 2 && now.height >= size.height * 2) {
        now = now.scale(now.width / 2, now.height / 2)
    }
    return now
}

private val QUALITIES = intArrayOf(85, 75, 62, 48, 34, 20)
private const val SMALLEST = 16

// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.media

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import androidx.core.graphics.set
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.troymitchell.janus.model.CoverLimits
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CoversTest {
    /** Noise is what a JPEG has the most trouble with. */
    private fun picture(width: Int, height: Int, seed: Int = 1, noise: Boolean = true): Bitmap {
        val random = Random(seed)
        val bitmap = createBitmap(width, height)
        for (x in 0 until width) {
            for (y in 0 until height) {
                bitmap[x, y] =
                    if (noise) random.nextInt() or Color.BLACK else Color.RED
            }
        }
        return bitmap
    }

    private fun size(jpeg: ByteArray): Pair<Int, Int> =
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size).let { it.width to it.height }

    /** The marker of the frame (SOF0 is baseline) and its number of components. */
    private fun frame(jpeg: ByteArray): Pair<Int, Int> {
        var at = 2
        while (true) {
            val marker = jpeg[at + 1].toInt() and 0xff
            if (marker in 0xc0..0xcf && marker !in listOf(0xc4, 0xc8, 0xcc)) return marker to jpeg[at + 9].toInt()
            at += 2 + ((jpeg[at + 2].toInt() and 0xff) shl 8) + (jpeg[at + 3].toInt() and 0xff)
        }
    }

    @Test
    fun `a cover is a baseline JPEG that fits, in its own shape and never enlarged`() {
        for ((from, to) in listOf(
            (600 to 600) to (200 to 200),
            (640 to 360) to (200 to 113),
            (300 to 900) to (67 to 200),
            (90 to 60) to (90 to 60),
            (1 to 1) to (1 to 1),
            (3000 to 2) to (200 to 1),
        )) {
            val jpeg = GivenPicture(picture(from.first, from.second, noise = false)).jpeg(CoverLimits(200, 32_768))!!
            assertEquals("$from", to, size(jpeg))
            assertEquals("$from", 0xc0 to 3, frame(jpeg))
        }
    }

    @Test
    fun `it is made worse, and then smaller, until it fits`() {
        val noise = GivenPicture(picture(400, 400))
        var before = Int.MAX_VALUE
        for (bytes in listOf(100_000, 32_768, 10_000, 3_000, 1_000)) {
            val jpeg = checkNotNull(noise.jpeg(CoverLimits(200, bytes))) { "$bytes" }
            assertTrue("${jpeg.size} of $bytes", jpeg.size <= bytes)
            assertTrue("no smaller than need be: ${jpeg.size} of $bytes", jpeg.size > bytes / 4 || bytes > 50_000)
            assertTrue(jpeg.size <= before)
            before = jpeg.size
        }
        assertNull("nothing fits into so little", noise.jpeg(CoverLimits(200, 100)))
        assertNull(noise.jpeg(CoverLimits(8, 32_768)))
    }

    @Test
    fun `what can be seen through is black`() {
        val clear = createBitmap(100, 100)
        val jpeg = GivenPicture(clear).jpeg(CoverLimits(50, 32_768))!!
        assertEquals(Color.BLACK, BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)[25, 25])
    }

    @Test
    fun `the same picture is the same cover, and another one has another number`() {
        val covers = Covers()
        val limits = CoverLimits(200, 32_768)
        val first = covers.of(GivenPicture(picture(300, 300)), limits)
        assertNotNull(first)
        // Another object with the same pixels, as each word of a player has
        assertSame(first, covers.of(GivenPicture(picture(300, 300)), limits))
        assertSame("nobody looks", first, covers.of(GivenPicture(picture(300, 300)), null))
        assertNull("nobody looks", covers.of(GivenPicture(picture(300, 300, seed = 2)), null))
        val other = covers.of(GivenPicture(picture(300, 300, seed = 2)), limits)
        assertNotEquals(first!!.number, other!!.number)
        // After a restart of the app
        val again = Covers().of(GivenPicture(picture(300, 300)), limits)!!
        assertEquals(first.number, again.number)
        assertArrayEquals(first.jpeg, again.jpeg)
    }

    class Album : ContentProvider() {
        override fun onCreate() = true

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = when (uri.lastPathSegment) {
            "good" -> file(bytes)
            "text" -> file("this is no picture".toByteArray())
            "endless" -> file(bytes + ByteArray(9 * 1024 * 1024))
            "secret" -> throw SecurityException("not for you")
            "odd" -> error("a mistake in another app")
            else -> throw FileNotFoundException()
        }

        private fun file(bytes: ByteArray): ParcelFileDescriptor {
            val file = File.createTempFile("cover", null).apply { writeBytes(bytes) }
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }

        override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor? = null

        override fun getType(uri: Uri) = "image/png"

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0

        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0

        companion object {
            var bytes = ByteArray(0)
        }
    }

    @Test
    fun `a picture that the player keeps is read, and whatever goes wrong there is no cover`() {
        Robolectric.buildContentProvider(Album::class.java).create("album")
        Album.bytes = ByteArrayOutputStream().also {
            picture(500, 250, noise = false).compress(Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        val resolver = ApplicationProvider.getApplicationContext<android.content.Context>().contentResolver
        fun kept(name: String) = KeptPicture(resolver, Uri.parse("content://album/$name"))
        val limits = CoverLimits(200, 32_768)
        val good = kept("good").jpeg(limits)
        assertEquals(200 to 100, size(good!!))
        assertEquals(0xc0 to 3, frame(good))
        for (bad in listOf("text", "endless", "secret", "odd", "missing")) assertNull(bad, kept(bad).jpeg(limits))
        assertTrue(kept("good").sameAs(kept("good")))
        assertEquals(false, kept("good").sameAs(kept("other")))
        assertEquals(false, kept("good").sameAs(GivenPicture(picture(1, 1))))
    }
}

// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.firmware

import io.github.troymitchell.janus.model.FirmwareFile
import java.util.zip.DataFormatException
import java.util.zip.Deflater
import javax.crypto.AEADBadTagException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class VaultTest {
    private val vault = Vault()

    @Test
    fun `two sides come to the same secret`() {
        val (mine, theirs) = vault.newPair() to vault.newPair()
        val seen = vault.importPublic(vault.publicOf(theirs))
        assertEquals(65, vault.publicOf(mine).size)
        assertArrayEquals(vault.agree(mine, seen), vault.agree(theirs, vault.importPublic(vault.publicOf(mine))))
    }

    @Test
    fun `a point that is not on the curve is no key`() {
        val point = vault.publicOf(vault.newPair())
        for (bad in listOf(point.copyOf(64), ByteArray(65).also { it[0] = 4 }, point.copyOf().also { it[0] = 2 })) {
            assertThrows(IllegalArgumentException::class.java) { vault.importPublic(bad) }
        }
        point[64] = (point[64] + 1).toByte()
        assertThrows(IllegalArgumentException::class.java) { vault.importPublic(point) }
    }

    /** RFC 5869, A.1, whose first 32 bytes do not depend on how many are wanted. */
    @Test
    fun `a derived key is that of the standard`() {
        val key = vault.importSecret(ByteArray(22) { 0x0b })
        val derived = vault.derive(key, ByteArray(13) { it.toByte() }, ByteArray(10) { (0xf0 + it).toByte() })
        val same = vault.importSecret(
            "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf".hexToByteArray(),
        )
        assertArrayEquals(vault.sign(same, byteArrayOf(1)), vault.sign(derived, byteArrayOf(1)))
    }

    @Test
    fun `what was sealed opens, and nothing else does`() {
        val key = vault.importSecret(ByteArray(32) { it.toByte() })
        val nonce = ByteArray(12)
        val sealed = vault.seal(key, nonce, "a program".toByteArray())
        assertEquals("a program", vault.open(key, nonce, sealed).decodeToString())
        sealed[0] = (sealed[0] + 1).toByte()
        assertThrows(AEADBadTagException::class.java) { vault.open(key, nonce, sealed) }
    }

    @Test
    fun `a deflated file comes out whole, and one that is broken or endless does not`() {
        val packed = deflate(ByteArray(300_000) { (it / 7).toByte() })
        assertEquals(300_000, inflate(packed).size)
        assertThrows(DataFormatException::class.java) { inflate(packed.copyOf(packed.size / 2)) }
        assertThrows(DataFormatException::class.java) { inflate(deflate(ByteArray(FirmwareFile.MOST_BYTES + 1))) }
    }

    private fun deflate(data: ByteArray): ByteArray = Deflater(Deflater.BEST_COMPRESSION, true).run {
        setInput(data)
        finish()
        val out = ByteArray(data.size)
        out.copyOf(deflate(out)).also { end() }
    }
}

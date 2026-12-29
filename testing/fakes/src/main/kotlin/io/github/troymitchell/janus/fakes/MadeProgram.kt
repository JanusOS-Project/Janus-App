// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.fakes

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random

/** Files as the tools of JanusOS make them, with programs that nobody could run. */
object MadeProgram {
    /** Like a program: one half of it does not get smaller, and its [name] and version are near its end. */
    fun bytes(name: String = "JanusOS 0.0.9", size: Int = 60_000): ByteArray = ByteArray(size).also {
        val random = Random(7)
        for (at in 0 until size - 4096 step 4096) random.nextBytes(2048).copyInto(it, at)
        "$name\u0000".toByteArray().copyInto(it, size - 2000)
    }

    /** A package to run [program] from RAM: `mkpkg.mjs --ram`. */
    fun forRam(program: ByteArray = bytes(), model: String? = "hk10promaxplus") =
        zip("ota/ctrl_packet.bin" to Random(1).nextBytes(172), "ota/ram.bin" to packets(program), ini(model))

    /** One that is to be installed. */
    fun toInstall(program: ByteArray = bytes()) = zip(
        "ota/ctrl_packet.bin" to Random(1).nextBytes(172),
        "ota/outapp.bin" to packets(program),
        "ota/res.bin" to packets(ByteArray(9000)),
        ini("hk10promaxplus"),
    )

    fun zip(vararg files: Pair<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
            for ((name, bytes) in files) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }.toByteArray()

    private fun ini(model: String?): Pair<String, ByteArray> {
        val ours = if (model == null) "" else "[janus]\nmodel=$model\n"
        return "ota/ota.ini" to "[ota]\ncpu_mode=0\n$ours".toByteArray()
    }

    /** 2048 bytes each, after their checksum and their place. */
    private fun packets(image: ByteArray) = ByteArrayOutputStream().also {
        for (at in image.indices step 2048) {
            val place = ByteArray(4) { i -> (at shr (8 * i)).toByte() }
            val part = place + image.copyOfRange(at, minOf(at + 2048, image.size))
            it.write(SerialCrypto.sha256(part))
            it.write(part)
        }
    }.toByteArray()
}

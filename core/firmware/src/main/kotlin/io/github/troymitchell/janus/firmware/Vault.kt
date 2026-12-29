// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.firmware

import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PublicKey
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECFieldFp
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The cryptography of one task, and its keys. The script has a number for each. All of this throws what the
 * system throws, which fails the call in the script: crypto.js.
 */
internal class Vault(private val random: SecureRandom = SecureRandom()) {
    private val keys = mutableListOf<Any>()

    private fun keep(key: Any): Int {
        keys += key
        return keys.lastIndex
    }

    private fun secret(id: Int) = keys[id] as ByteArray

    fun random(size: Int) = ByteArray(size).also(random::nextBytes)

    fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    fun importSecret(bytes: ByteArray) = keep(bytes)

    fun newPair(): Int = keep(
        KeyPairGenerator.getInstance("EC").run {
            initialize(ECGenParameterSpec(CURVE), random)
            generateKeyPair()
        },
    )

    /** 65 bytes: 4, then both coordinates. */
    fun publicOf(id: Int): ByteArray {
        val point = ((keys[id] as? KeyPair)?.public ?: keys[id]) as ECPublicKey
        return byteArrayOf(4) + point.w.affineX.toBytes() + point.w.affineY.toBytes()
    }

    /** The same way in. A point that is not on the curve is refused. */
    fun importPublic(bytes: ByteArray): Int {
        require(bytes.size == 1 + 2 * COORDINATE && bytes[0] == 4.toByte()) { "no point" }
        val x = BigInteger(1, bytes.copyOfRange(1, 1 + COORDINATE))
        val y = BigInteger(1, bytes.copyOfRange(1 + COORDINATE, bytes.size))
        val curve = AlgorithmParameters.getInstance("EC").run {
            init(ECGenParameterSpec(CURVE))
            getParameterSpec(ECParameterSpec::class.java)
        }
        // Not every system looks for itself, and a point off the curve gives the other side's secret away
        require(curve.has(x, y)) { "not on the curve" }
        return keep(KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(x, y), curve)))
    }

    /** ECDH: the first coordinate of what both sides come to. */
    fun agree(mine: Int, theirs: Int): ByteArray = KeyAgreement.getInstance("ECDH").run {
        init((keys[mine] as KeyPair).private)
        doPhase(keys[theirs] as PublicKey, true)
        generateSecret()
    }

    fun sign(id: Int, data: ByteArray) = hmac(secret(id), data)

    /** HKDF with SHA-256, for a key of 32 bytes. */
    fun derive(id: Int, salt: ByteArray, info: ByteArray) =
        keep(hmac(hmac(salt, secret(id)), info + 1.toByte()))

    fun seal(id: Int, nonce: ByteArray, data: ByteArray) = gcm(Cipher.ENCRYPT_MODE, id, nonce, data)

    fun open(id: Int, nonce: ByteArray, sealed: ByteArray) = gcm(Cipher.DECRYPT_MODE, id, nonce, sealed)

    private fun gcm(mode: Int, id: Int, nonce: ByteArray, data: ByteArray): ByteArray =
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(mode, SecretKeySpec(secret(id), "AES"), GCMParameterSpec(TAG_BITS, nonce))
            doFinal(data)
        }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray = Mac.getInstance(HMAC).run {
        init(SecretKeySpec(key, HMAC))
        doFinal(data)
    }

    private companion object {
        const val CURVE = "secp256r1"
        const val HMAC = "HmacSHA256"
        const val COORDINATE = 32
        const val TAG_BITS = 128

        /** Without the sign that Java may put ahead, and with the zeros it leaves out. */
        fun BigInteger.toBytes(): ByteArray {
            val bytes = toByteArray().takeLast(COORDINATE).toByteArray()
            return ByteArray(COORDINATE - bytes.size) + bytes
        }

        fun ECParameterSpec.has(x: BigInteger, y: BigInteger): Boolean {
            val p = (curve.field as ECFieldFp).p
            return x < p && y < p && (y * y - (x * x * x + curve.a * x + curve.b)).mod(p) == BigInteger.ZERO
        }
    }
}

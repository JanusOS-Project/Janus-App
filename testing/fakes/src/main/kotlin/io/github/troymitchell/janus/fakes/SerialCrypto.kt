// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.fakes

import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PublicKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The watch's side of the cryptography on the serial service, as docs/architecture/link-session.md of JanusOS
 * has it. Written apart from the phone's, so that a mistake is not made on both sides at once.
 */
internal object SerialCrypto {
    private const val CURVE = "secp256r1"

    fun sha256(vararg parts: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").run {
        parts.forEach(::update)
        digest()
    }

    fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key, "HmacSHA256"))
        parts.forEach(::update)
        doFinal()
    }

    fun hkdf(secret: ByteArray, salt: ByteArray, info: ByteArray) =
        hmac(hmac(salt, secret), info, byteArrayOf(1))

    fun seal(key: ByteArray, number: ByteArray, data: ByteArray): ByteArray =
        gcm(Cipher.ENCRYPT_MODE, key, number, data)

    /** Null: it was not sealed with this key. */
    fun open(key: ByteArray, number: ByteArray, sealed: ByteArray): ByteArray? = try {
        gcm(Cipher.DECRYPT_MODE, key, number, sealed)
    } catch (_: AEADBadTagException) {
        null
    }

    private fun gcm(mode: Int, key: ByteArray, number: ByteArray, data: ByteArray): ByteArray =
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, ByteArray(4) + number))
            doFinal(data)
        }

    fun newPair(): KeyPair = KeyPairGenerator.getInstance("EC").run {
        initialize(ECGenParameterSpec(CURVE))
        generateKeyPair()
    }

    fun point(key: PublicKey): ByteArray =
        (key as ECPublicKey).w.let { byteArrayOf(4) + it.affineX.toBytes() + it.affineY.toBytes() }

    fun agree(mine: KeyPair, theirs: ByteArray): ByteArray {
        val curve = AlgorithmParameters.getInstance("EC").run {
            init(ECGenParameterSpec(CURVE))
            getParameterSpec(ECParameterSpec::class.java)
        }
        val point = ECPoint(BigInteger(1, theirs.copyOfRange(1, 33)), BigInteger(1, theirs.copyOfRange(33, 65)))
        return KeyAgreement.getInstance("ECDH").run {
            init(mine.private)
            doPhase(KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(point, curve)), true)
            generateSecret()
        }
    }

    private fun BigInteger.toBytes(): ByteArray {
        val bytes = toByteArray().takeLast(32).toByteArray()
        return ByteArray(32 - bytes.size) + bytes
    }
}

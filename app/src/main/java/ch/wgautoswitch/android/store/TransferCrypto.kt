package ch.wgautoswitch.android.store

import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECFieldFp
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
 * End-to-end encryption for the phone-to-phone transfer by QR code, without a password.
 *
 * 1. The new phone creates a one-time P-256 key pair and shows its public key as a QR code.
 * 2. The old phone scans it, creates its own one-time key pair, derives a shared secret with
 *    ECDH and encrypts the backup for exactly that new phone. It shows the result as QR codes.
 * 3. Only the new phone holds the private key that can open them. A photo of either screen is
 *    useless; the key pairs live in memory only and are discarded when the screen closes.
 *
 * - Key: HKDF-SHA256 (RFC 5869) over the ECDH secret; salt = SHA-256(receiver ‖ sender public
 *   key), info = "wgas-transfer-v1".
 * - Cipher: AES-256-GCM, random nonce; magic, version and both public keys are authenticated.
 * - A received public key is checked to lie on the curve before it is used.
 *
 * Blob: "WGASTX" (6) | version=1 (1) | sender public key, uncompressed (65) | nonce (12) | ciphertext + tag
 *
 * No Android imports: unit-testable on the JVM.
 */
object TransferCrypto {

    const val PUBLIC_KEY_BYTES = 65
    private val MAGIC = "WGASTX".toByteArray(Charsets.US_ASCII)
    private const val VERSION: Byte = 1
    private const val NONCE_BYTES = 12
    private const val TAG_BITS = 128
    private val HEADER_BYTES = MAGIC.size + 1 + PUBLIC_KEY_BYTES + NONCE_BYTES
    private val INFO = "wgas-transfer-v1".toByteArray(Charsets.US_ASCII)

    /** Not a transfer blob, or a version this app does not know. */
    class Invalid : GeneralSecurityException("invalid transfer data")

    /** Authentication failed: encrypted for another key pair, or modified. */
    class WrongKey : GeneralSecurityException("not for this device or modified")

    fun newKeyPair(): KeyPair = KeyPairGenerator.getInstance("EC").run {
        initialize(ECGenParameterSpec("secp256r1"), SecureRandom())
        generateKeyPair()
    }

    /** Uncompressed SEC1 point: 0x04 ‖ x ‖ y. */
    fun encodePublic(key: ECPublicKey): ByteArray {
        val out = ByteArray(PUBLIC_KEY_BYTES)
        out[0] = 4
        fixed32(key.w.affineX).copyInto(out, 1)
        fixed32(key.w.affineY).copyInto(out, 33)
        return out
    }

    /** @throws Invalid if [bytes] is not an uncompressed point on P-256. */
    fun decodePublic(bytes: ByteArray, params: ECParameterSpec): ECPublicKey {
        if (bytes.size != PUBLIC_KEY_BYTES || bytes[0].toInt() != 4) throw Invalid()
        val x = BigInteger(1, bytes.copyOfRange(1, 33))
        val y = BigInteger(1, bytes.copyOfRange(33, 65))
        val p = (params.curve.field as ECFieldFp).p
        if (x >= p || y >= p) throw Invalid()
        // y² = x³ + ax + b (mod p): rejects invalid-curve points before ECDH
        val lhs = y.multiply(y).mod(p)
        val rhs = x.modPow(BigInteger.valueOf(3), p).add(params.curve.a.multiply(x)).add(params.curve.b).mod(p)
        if (lhs != rhs) throw Invalid()
        return try {
            KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(x, y), params)) as ECPublicKey
        } catch (_: GeneralSecurityException) {
            throw Invalid()
        }
    }

    /** Encrypts [plain] for the receiver whose public key was scanned. */
    fun seal(plain: ByteArray, receiverPublic: ByteArray, random: SecureRandom = SecureRandom()): ByteArray {
        val sender = newKeyPair()
        val senderPublic = encodePublic(sender.public as ECPublicKey)
        val receiver = decodePublic(receiverPublic, (sender.public as ECPublicKey).params)
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val header = ByteBuffer.allocate(HEADER_BYTES).put(MAGIC).put(VERSION).put(senderPublic).put(nonce).array()
        val key = deriveKey(sender, receiver, receiverPublic, senderPublic)
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
            cipher.updateAAD(header)
            cipher.updateAAD(receiverPublic)
            return header + cipher.doFinal(plain)
        } finally {
            key.fill(0)
        }
    }

    /** @throws Invalid or [WrongKey]. */
    fun open(blob: ByteArray, receiver: KeyPair): ByteArray {
        if (blob.size < HEADER_BYTES + TAG_BITS / 8) throw Invalid()
        if (!blob.copyOfRange(0, MAGIC.size).contentEquals(MAGIC) || blob[MAGIC.size] != VERSION) throw Invalid()
        val senderPublic = blob.copyOfRange(MAGIC.size + 1, MAGIC.size + 1 + PUBLIC_KEY_BYTES)
        val nonce = blob.copyOfRange(MAGIC.size + 1 + PUBLIC_KEY_BYTES, HEADER_BYTES)
        val receiverPublicKey = receiver.public as ECPublicKey
        val receiverPublic = encodePublic(receiverPublicKey)
        val sender = decodePublic(senderPublic, receiverPublicKey.params)
        val key = deriveKey(receiver, sender, receiverPublic, senderPublic)
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
            cipher.updateAAD(blob, 0, HEADER_BYTES)
            cipher.updateAAD(receiverPublic)
            return cipher.doFinal(blob, HEADER_BYTES, blob.size - HEADER_BYTES)
        } catch (_: AEADBadTagException) {
            throw WrongKey()
        } finally {
            key.fill(0)
        }
    }

    private fun deriveKey(own: KeyPair, other: ECPublicKey, receiverPublic: ByteArray, senderPublic: ByteArray): ByteArray {
        val ka = KeyAgreement.getInstance("ECDH")
        ka.init(own.private)
        ka.doPhase(other, true)
        val secret = ka.generateSecret()
        try {
            val salt = MessageDigest.getInstance("SHA-256").digest(receiverPublic + senderPublic)
            return hkdfSha256(secret, salt, INFO, 32)
        } finally {
            secret.fill(0)
        }
    }

    /** RFC 5869 with HMAC-SHA256. */
    internal fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(salt.takeIf { it.isNotEmpty() } ?: ByteArray(32), "HmacSHA256"))
        val prk = mac.doFinal(ikm)
        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        val out = ByteArray(length)
        var t = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < length) {
            mac.update(t)
            mac.update(info)
            mac.update(counter.toByte())
            t = mac.doFinal()
            val n = minOf(t.size, length - offset)
            t.copyInto(out, offset, 0, n)
            offset += n
            counter++
        }
        prk.fill(0)
        return out
    }

    private fun fixed32(v: BigInteger): ByteArray {
        val raw = v.toByteArray()
        return when {
            raw.size == 32 -> raw
            raw.size == 33 && raw[0].toInt() == 0 -> raw.copyOfRange(1, 33)
            raw.size < 32 -> ByteArray(32 - raw.size) + raw
            else -> throw IllegalArgumentException("coordinate too large")
        }
    }

    private const val TRANSFORMATION = "AES/GCM/NoPadding"
}

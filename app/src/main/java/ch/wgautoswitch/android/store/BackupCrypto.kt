package ch.wgautoswitch.android.store

import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.text.Normalizer
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Password encryption for the full backup (tunnels with private keys + rules), used to move
 * everything to a new phone. Unlike [TunnelCrypto] the key cannot live in the Keystore: it
 * must be reproducible on another device, so it is derived from the user's password.
 *
 * - KDF: PBKDF2-HMAC-SHA256 (RFC 8018) with 600 000 iterations (OWASP 2023), 16-byte salt.
 *   Implemented here on top of HmacSHA256 so the bytes are identical on every device and on
 *   the JVM (the platform's SecretKeyFactory differs between Android versions in how it
 *   encodes the password). The password is NFC-normalized and UTF-8 encoded.
 * - Cipher: AES-256-GCM, random 12-byte nonce, the whole header is authenticated (AAD), so
 *   neither the iteration count nor the salt can be changed unnoticed.
 * - A file with an absurd iteration count is rejected before any work is done.
 *
 * Format (version 1):
 * ```
 * "WGASBAK" (7) | format=1 (1) | kdf=1 (1) | iterations u32 BE (4) | salt (16) | nonce (12) | ciphertext + tag (16)
 * ```
 * No Android imports: unit-testable on the JVM.
 */
object BackupCrypto {

    /** Minimum password length; the file can be attacked offline, so short passwords are refused. */
    const val MIN_PASSWORD_LENGTH = 12

    const val ITERATIONS = 600_000
    private const val MIN_ITERATIONS = 100_000
    private const val MAX_ITERATIONS = 10_000_000

    private val MAGIC = "WGASBAK".toByteArray(Charsets.US_ASCII)
    private const val FORMAT: Byte = 1
    private const val KDF_PBKDF2_SHA256: Byte = 1
    private const val SALT_BYTES = 16
    private const val NONCE_BYTES = 12
    private const val TAG_BITS = 128
    private const val KEY_BYTES = 32
    private val HEADER_BYTES = MAGIC.size + 1 + 1 + 4 + SALT_BYTES + NONCE_BYTES

    sealed class OpenException(message: String) : GeneralSecurityException(message)

    /** Not a WG-AutoSwitch backup at all (wrong magic or too short). */
    class NotABackup : OpenException("not a backup")

    /** A backup from a newer app version (unknown format or KDF). */
    class Unsupported : OpenException("unsupported backup format")

    /** Header values outside the accepted range. */
    class Damaged : OpenException("damaged backup")

    /** Authentication failed: wrong password, or the file was modified. Both look the same. */
    class WrongPassword : OpenException("wrong password or modified file")

    /** true if [blob] starts like a backup file (cheap check before asking for the password). */
    fun looksLikeBackup(blob: ByteArray): Boolean =
        blob.size >= MAGIC.size && blob.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)

    fun isAcceptablePassword(password: String): Boolean =
        password.codePointCount(0, password.length) >= MIN_PASSWORD_LENGTH && password.isNotBlank()

    /**
     * Random password "xxxxx-xxxxx-xxxxx-xxxxx-xxxxx" from 32 unambiguous characters
     * (no 0/o, 1/l): 125 bits, easy to copy by hand onto the new phone.
     */
    fun generatePassword(random: SecureRandom = SecureRandom()): String =
        (0 until 5).joinToString("-") {
            (0 until 5).map { PASSWORD_ALPHABET[random.nextInt(PASSWORD_ALPHABET.length)] }.joinToString("")
        }

    private const val PASSWORD_ALPHABET = "abcdefghijkmnpqrstuvwxyz23456789"

    fun seal(
        plain: ByteArray,
        password: String,
        iterations: Int = ITERATIONS,
        random: SecureRandom = SecureRandom(),
    ): ByteArray {
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) { "iterations out of range" }
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val header = ByteBuffer.allocate(HEADER_BYTES)
            .put(MAGIC).put(FORMAT).put(KDF_PBKDF2_SHA256).putInt(iterations).put(salt).put(nonce)
            .array()
        val key = deriveKey(password, salt, iterations)
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
            cipher.updateAAD(header)
            return header + cipher.doFinal(plain)
        } finally {
            key.fill(0)
        }
    }

    /** @throws OpenException if the blob is not a backup, unsupported, damaged or the password is wrong. */
    fun open(blob: ByteArray, password: String): ByteArray {
        if (!looksLikeBackup(blob)) throw NotABackup()
        if (blob.size < HEADER_BYTES + TAG_BITS / 8) throw Damaged()
        val buf = ByteBuffer.wrap(blob, MAGIC.size, HEADER_BYTES - MAGIC.size)
        if (buf.get() != FORMAT || buf.get() != KDF_PBKDF2_SHA256) throw Unsupported()
        val iterations = buf.getInt()
        if (iterations !in MIN_ITERATIONS..MAX_ITERATIONS) throw Damaged()
        val salt = ByteArray(SALT_BYTES).also { buf.get(it) }
        val nonce = ByteArray(NONCE_BYTES).also { buf.get(it) }
        val key = deriveKey(password, salt, iterations)
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
            cipher.updateAAD(blob, 0, HEADER_BYTES)
            return cipher.doFinal(blob, HEADER_BYTES, blob.size - HEADER_BYTES)
        } catch (_: AEADBadTagException) {
            throw WrongPassword()
        } finally {
            key.fill(0)
        }
    }

    internal fun deriveKey(password: String, salt: ByteArray, iterations: Int): ByteArray {
        val pw = Normalizer.normalize(password, Normalizer.Form.NFC).toByteArray(Charsets.UTF_8)
        try {
            return pbkdf2HmacSha256(pw, salt, iterations, KEY_BYTES)
        } finally {
            pw.fill(0)
        }
    }

    /** RFC 8018 section 5.2 with HMAC-SHA256. */
    internal fun pbkdf2HmacSha256(password: ByteArray, salt: ByteArray, iterations: Int, length: Int): ByteArray {
        require(password.isNotEmpty()) { "empty password" }
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(password, "HmacSHA256"))
        val hLen = mac.macLength
        val out = ByteArray(length)
        var block = 1
        var offset = 0
        val u = ByteArray(hLen)
        val t = ByteArray(hLen)
        while (offset < length) {
            mac.update(salt)
            mac.update(ByteBuffer.allocate(4).putInt(block).array())
            mac.doFinal(u, 0)
            u.copyInto(t)
            for (i in 1 until iterations) {
                mac.update(u)
                mac.doFinal(u, 0)
                for (j in 0 until hLen) t[j] = (t[j].toInt() xor u[j].toInt()).toByte()
            }
            val n = minOf(hLen, length - offset)
            t.copyInto(out, offset, 0, n)
            offset += n
            block++
        }
        u.fill(0)
        t.fill(0)
        return out
    }

    private const val TRANSFORMATION = "AES/GCM/NoPadding"
}

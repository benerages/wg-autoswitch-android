package ch.wgautoswitch.android.store

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * AES-256-GCM with a key in the Android Keystore (project brief, section Security).
 *
 * - The key never leaves the Keystore (not exportable); StrongBox is used where available.
 * - No user authentication on the key: the service must decrypt in the background.
 * - Every blob is bound to its purpose via AAD (e.g. the tunnel name), so a file cannot
 *   be swapped for another one unnoticed.
 * - Uninstalling the app deletes the key; leftover files would be unreadable.
 * - androidx.security:security-crypto is deliberately not used (deprecated).
 *
 * Blob format: [version=1][iv length][iv][ciphertext + 16-byte tag]
 */
internal object TunnelCrypto {
    private const val KEYSTORE = "AndroidKeyStore"
    private const val ALIAS = "wgas-tunnels-v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val FORMAT: Byte = 1
    private const val TAG_BITS = 128

    fun encrypt(plain: ByteArray, aad: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())        // Keystore picks a fresh random IV
        cipher.updateAAD(aad)
        val ct = cipher.doFinal(plain)
        val iv = cipher.iv
        return byteArrayOf(FORMAT, iv.size.toByte()) + iv + ct
    }

    /** @throws GeneralSecurityException if the blob is damaged, tampered with or belongs to another [aad]. */
    fun decrypt(blob: ByteArray, aad: ByteArray): ByteArray {
        if (blob.size < 2 || blob[0] != FORMAT) throw GeneralSecurityException("unknown format")
        val ivLen = blob[1].toInt()
        if (ivLen !in 12..16 || blob.size < 2 + ivLen + TAG_BITS / 8) throw GeneralSecurityException("truncated")
        val iv = blob.copyOfRange(2, 2 + ivLen)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(aad)
        return cipher.doFinal(blob, 2 + ivLen, blob.size - 2 - ivLen)
    }

    @Synchronized
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return try {
            generate(strongBox = true)
        } catch (_: StrongBoxUnavailableException) {
            generate(strongBox = false)
        } catch (_: ProviderException) {
            generate(strongBox = false)
        }
    }

    private fun generate(strongBox: Boolean): SecretKey {
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .setIsStrongBoxBacked(strongBox)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).run {
            init(spec)
            generateKey()
        }
    }
}

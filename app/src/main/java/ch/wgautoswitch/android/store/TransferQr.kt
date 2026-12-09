package ch.wgautoswitch.android.store

import java.security.MessageDigest

/**
 * Text inside the QR codes of the phone-to-phone transfer. Only characters of the QR
 * alphanumeric set are used (Base45, digits, upper case, ':'), so codes stay small.
 *
 * - Key code (new phone):  `WGK1:<Base45 public key>`
 * - Data codes (old phone): `WGT1:<id>:<index>:<count>:<Base45 chunk>`; the old phone shows them one
 *   after another in a loop, the new phone collects them in any order. `id` (hex, from SHA-256 of
 *   the whole blob) keeps codes of two different transfers apart and checks the reassembled blob.
 *
 * No Android imports: unit-testable on the JVM.
 */
object TransferQr {

    private const val KEY_PREFIX = "WGK1:"
    private const val FRAME_TAG = "WGT1"

    /** Bytes per data code: about 450 characters, a QR code a phone camera reads quickly. */
    const val FRAME_BYTES = 300

    /**
     * Above this many tunnels the app recommends the file instead: every tunnel adds about one
     * code, and scanning a long series of codes takes patience.
     */
    const val RECOMMENDED_MAX_TUNNELS = 5

    /** 64 × 300 bytes is far more than 16 tunnels and 32 rules need after compression. */
    const val MAX_FRAMES = 64

    fun keyText(publicKey: ByteArray): String = KEY_PREFIX + Base45.encode(publicKey)

    /** @return the public key bytes, or null if [text] is not a key code. */
    fun parseKey(text: String): ByteArray? {
        if (!text.startsWith(KEY_PREFIX)) return null
        return Base45.decode(text.substring(KEY_PREFIX.length))?.takeIf { it.size == TransferCrypto.PUBLIC_KEY_BYTES }
    }

    /** @return null if [blob] needs more than [MAX_FRAMES] codes. */
    fun frames(blob: ByteArray): List<String>? {
        val count = (blob.size + FRAME_BYTES - 1) / FRAME_BYTES
        if (count == 0 || count > MAX_FRAMES) return null
        val id = idOf(blob)
        return (0 until count).map { i ->
            val chunk = blob.copyOfRange(i * FRAME_BYTES, minOf(blob.size, (i + 1) * FRAME_BYTES))
            "$FRAME_TAG:$id:${i + 1}:$count:${Base45.encode(chunk)}"
        }
    }

    private fun idOf(blob: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(blob).take(3).joinToString("") { "%02X".format(it) }

    /** Collects data codes in any order; a code of another transfer starts over. */
    class Assembler {
        sealed interface Result {
            data object NotAFrame : Result
            data class Progress(val received: Int, val total: Int) : Result
            data class Complete(val blob: ByteArray) : Result
        }

        private var id: String? = null
        private var parts: Array<ByteArray?> = emptyArray()

        val received: Int get() = parts.count { it != null }
        val total: Int get() = parts.size

        fun add(text: String): Result {
            val f = text.split(':', limit = 5)
            if (f.size != 5 || f[0] != FRAME_TAG || f[1].length != 6) return Result.NotAFrame
            val index = f[2].toIntOrNull() ?: return Result.NotAFrame
            val count = f[3].toIntOrNull() ?: return Result.NotAFrame
            if (count !in 1..MAX_FRAMES || index !in 1..count) return Result.NotAFrame
            val data = Base45.decode(f[4])?.takeIf { it.isNotEmpty() && it.size <= FRAME_BYTES } ?: return Result.NotAFrame
            if (f[1] != id || count != parts.size) {
                id = f[1]
                parts = arrayOfNulls(count)
            }
            parts[index - 1] = data
            if (parts.any { it == null }) return Result.Progress(received, total)
            val blob = parts.fold(ByteArray(0)) { acc, p -> acc + p!! }
            if (idOf(blob) != id) {
                // Two transfers with the same short id mixed up: start over
                id = null
                parts = emptyArray()
                return Result.NotAFrame
            }
            return Result.Complete(blob)
        }
    }
}

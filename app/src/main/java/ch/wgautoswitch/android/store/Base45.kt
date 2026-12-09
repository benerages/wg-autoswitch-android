package ch.wgautoswitch.android.store

/**
 * Base45 (RFC 9285). Its 45 characters are exactly the QR code alphanumeric set, so a
 * QR encoder stores them at 5.5 bits each: about 30 % denser than Base64 in byte mode.
 *
 * No Android imports: unit-testable on the JVM.
 */
object Base45 {

    private const val ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ \$%*+-./:"

    fun encode(bytes: ByteArray): String {
        val sb = StringBuilder((bytes.size + 1) / 2 * 3)
        var i = 0
        while (i + 1 < bytes.size) {
            var n = (bytes[i].toInt() and 0xff) * 256 + (bytes[i + 1].toInt() and 0xff)
            repeat(3) {
                sb.append(ALPHABET[n % 45])
                n /= 45
            }
            i += 2
        }
        if (i < bytes.size) {
            var n = bytes[i].toInt() and 0xff
            repeat(2) {
                sb.append(ALPHABET[n % 45])
                n /= 45
            }
        }
        return sb.toString()
    }

    /** @return null if [text] is not valid Base45. */
    fun decode(text: String): ByteArray? {
        if (text.length % 3 == 1) return null
        val out = ByteArray(text.length / 3 * 2 + if (text.length % 3 == 2) 1 else 0)
        var o = 0
        var i = 0
        while (i < text.length) {
            val chunk = minOf(3, text.length - i)
            var n = 0
            for (k in chunk - 1 downTo 0) {
                val d = ALPHABET.indexOf(text[i + k])
                if (d < 0) return null
                n = n * 45 + d
            }
            if (chunk == 3) {
                if (n > 0xffff) return null
                out[o++] = (n shr 8).toByte()
                out[o++] = n.toByte()
            } else {
                if (n > 0xff) return null
                out[o++] = n.toByte()
            }
            i += chunk
        }
        return out
    }
}

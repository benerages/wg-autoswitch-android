package ch.wgautoswitch.android.store

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BackupCryptoTest {

    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    /** Fast iteration count for tests (the lowest a file may use). */
    private val fast = 100_000

    @Test fun pbkdf2MatchesRfc7914Vectors() {
        assertContentEquals(
            hex("55ac046e56e3089fec1691c22544b605f94185216dde0465e68b9d57c20dacbc49ca9cccf179b645991664b39d77ef317c71b845b1e30bd509112041d3a19783"),
            BackupCrypto.pbkdf2HmacSha256("passwd".toByteArray(), "salt".toByteArray(), 1, 64),
        )
        assertContentEquals(
            hex("4ddcd8f60b98be21830cee5ef22701f9641a4418d04c0414aeff08876b34ab56a1d425a1225833549adb841b51c9b3176a272bdebba1d078478f62b397f33c8d"),
            BackupCrypto.pbkdf2HmacSha256("Password".toByteArray(), "NaCl".toByteArray(), 80_000, 64),
        )
    }

    @Test fun passwordIsNfcNormalizedUtf8() {
        val salt = "0123456789abcdef".toByteArray()
        val expected = hex("24b158175a77c5410107f4750f53c242faede5362cbaec69fddc273729c53ba0")
        assertContentEquals(expected, BackupCrypto.deriveKey("pässwörd", salt, 2))
        // Same word typed with combining marks (another keyboard) gives the same key
        assertContentEquals(expected, BackupCrypto.deriveKey("pässwörd", salt, 2))
    }

    @Test fun roundTrip() {
        val plain = "secret payload".toByteArray()
        val blob = BackupCrypto.seal(plain, "correct horse battery", fast)
        assertTrue(BackupCrypto.looksLikeBackup(blob))
        assertContentEquals(plain, BackupCrypto.open(blob, "correct horse battery"))
    }

    @Test fun sealIsRandomized() {
        val plain = "same".toByteArray()
        assertFalse(BackupCrypto.seal(plain, "correct horse battery", fast).contentEquals(BackupCrypto.seal(plain, "correct horse battery", fast)))
    }

    @Test fun wrongPasswordIsRejected() {
        val blob = BackupCrypto.seal("x".toByteArray(), "correct horse battery", fast)
        assertFailsWith<BackupCrypto.WrongPassword> { BackupCrypto.open(blob, "correct horse batterY") }
    }

    @Test fun everyModifiedByteIsDetected() {
        val blob = BackupCrypto.seal("payload".toByteArray(), "correct horse battery", fast)
        // Salt, nonce, ciphertext and tag (the iteration count is covered by tamperedIterations)
        for (i in 13 until blob.size step 7) {
            val bad = blob.copyOf().also { it[i] = (it[i].toInt() xor 1).toByte() }
            assertFailsWith<BackupCrypto.WrongPassword>("byte $i") { BackupCrypto.open(bad, "correct horse battery") }
        }
    }

    @Test fun tamperedIterationsAreRejected() {
        val blob = BackupCrypto.seal("payload".toByteArray(), "correct horse battery", fast)
        // Raising the count within range is caught by the authenticated header …
        val raised = blob.copyOf().also { it[11] = (it[11] + 1).toByte() }
        assertFailsWith<BackupCrypto.WrongPassword> { BackupCrypto.open(raised, "correct horse battery") }
        // … an absurd count is refused before deriving anything
        val absurd = blob.copyOf().also { it[9] = 0x7f }
        assertFailsWith<BackupCrypto.Damaged> { BackupCrypto.open(absurd, "correct horse battery") }
    }

    @Test fun otherFilesAreNotBackups() {
        assertFalse(BackupCrypto.looksLikeBackup("[Interface]".toByteArray()))
        assertFailsWith<BackupCrypto.NotABackup> { BackupCrypto.open("{}".toByteArray(), "correct horse battery") }
        assertFailsWith<BackupCrypto.NotABackup> { BackupCrypto.open(ByteArray(0), "correct horse battery") }
        assertFailsWith<BackupCrypto.Damaged> { BackupCrypto.open("WGASBAK".toByteArray() + ByteArray(10), "correct horse battery") }
    }

    @Test fun newerFormatIsUnsupported() {
        val blob = BackupCrypto.seal("payload".toByteArray(), "correct horse battery", fast)
        val newer = blob.copyOf().also { it[7] = 2 }
        assertFailsWith<BackupCrypto.Unsupported> { BackupCrypto.open(newer, "correct horse battery") }
    }

    @Test fun headerLayout() {
        val blob = BackupCrypto.seal(ByteArray(5), "correct horse battery", fast)
        assertEquals("WGASBAK", String(blob, 0, 7, Charsets.US_ASCII))
        assertEquals(1, blob[7].toInt())
        assertEquals(1, blob[8].toInt())
        assertEquals(fast, java.nio.ByteBuffer.wrap(blob, 9, 4).int)
        assertEquals(41 + 5 + 16, blob.size)
    }

    @Test fun generatedPasswordsAreAcceptableAndUnambiguous() {
        val p = BackupCrypto.generatePassword()
        assertTrue(Regex("[a-z2-9]{5}(-[a-z2-9]{5}){4}").matches(p), p)
        assertTrue(p.none { it in "01lo" }, p)
        assertTrue(BackupCrypto.isAcceptablePassword(p))
        assertFalse(p == BackupCrypto.generatePassword())
    }

    @Test fun passwordPolicy() {
        assertFalse(BackupCrypto.isAcceptablePassword("short"))
        assertFalse(BackupCrypto.isAcceptablePassword("            "))
        assertFalse(BackupCrypto.isAcceptablePassword("12345678901"))
        assertTrue(BackupCrypto.isAcceptablePassword("123456789012"))
        // Counted in code points, not UTF-16 units
        assertFalse(BackupCrypto.isAcceptablePassword("🔑".repeat(6)))
    }
}

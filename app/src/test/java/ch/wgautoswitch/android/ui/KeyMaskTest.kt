package ch.wgautoswitch.android.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class KeyMaskTest {
    private val key = "yAnz5TF+lXXJte14tji3zlMNq+hd2rYUIgJBgB3fBmk="
    private val text = "[Interface]\nPrivateKey = $key\nAddress = 10.0.0.2/32\n\n[Peer]\nPublicKey = abc=\n"

    @Test fun masksOnlyThePrivateKey() {
        val masked = KeyMask.mask(text)
        assertFalse(key in masked)
        assertEquals("PrivateKey = ${KeyMask.MASK}", masked.lines()[1])
        assertEquals("PublicKey = abc=", masked.lines()[5])
    }

    @Test fun roundTrip() {
        assertEquals(text, KeyMask.unmask(KeyMask.mask(text), key))
    }

    @Test fun caseAndSpacingTolerant() {
        val t = "  privatekey=$key  \n"
        assertEquals(key, KeyMask.privateKey(t))
        assertFalse(key in KeyMask.mask(t))
    }

    @Test fun noKeyNoChange() {
        val t = "[Peer]\nPublicKey = abc=\n"
        assertNull(KeyMask.privateKey(t))
        assertEquals(t, KeyMask.mask(t))
    }

    @Test fun masksAndUnmasksPresharedKeyToo() {
        val psk = "presharedSecretKeyValue12345678901234567890="
        val withPsk = text + "PresharedKey = $psk\n"
        val (masked, entries) = KeyMask.maskEntries(withPsk)
        assertEquals(listOf(key, psk), KeyMask.secrets(withPsk))
        assertFalse(key in masked)
        assertFalse(psk in masked)
        assertEquals(withPsk, KeyMask.unmaskEntries(masked, entries))
    }

    @Test fun addingOrRemovingKeyLineWhileMaskedPreservesOtherSecrets() {
        val psk1 = "presharedKeyOne1111111111111111111111111111="
        val psk2 = "presharedKeyTwo2222222222222222222222222222="
        val original = "[Interface]\nPrivateKey = $key\n\n[Peer]\nPresharedKey = $psk1\n\n[Peer]\nPresharedKey = $psk2\n"
        val (masked, entries) = KeyMask.maskEntries(original)

        // Inserting a new PresharedKey above the masked PrivateKey must not corrupt PrivateKey
        val inserted = "PresharedKey = newInlineKey=\n$masked"
        val unmaskedInserted = KeyMask.unmaskEntries(inserted, entries)
        assertEquals("PresharedKey = newInlineKey=\n$original", unmaskedInserted)

        // Deleting PrivateKey and the first PresharedKey must still restore the second PresharedKey accurately
        val pruned = masked.lines()
            .filterNot { it.startsWith("PrivateKey =") || it == "PresharedKey = ${KeyMask.MASK}" }
            .joinToString("\n")
        val unmaskedPruned = KeyMask.unmaskEntries(pruned, entries)
        assertFalse(key in unmaskedPruned)
        assertFalse(psk1 in unmaskedPruned)
        assertEquals("[Interface]\n\n[Peer]\n\n[Peer]\nPresharedKey = $psk2\n", unmaskedPruned)
    }

    @Test fun unmaskOnlyReplacesSecretKeyLines() {
        val withNote = "# ${KeyMask.MASK}\nPrivateKey = ${KeyMask.MASK}\n"
        assertEquals("# ${KeyMask.MASK}\nPrivateKey = $key\n", KeyMask.unmask(withNote, key))
    }
}

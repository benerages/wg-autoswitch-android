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
}

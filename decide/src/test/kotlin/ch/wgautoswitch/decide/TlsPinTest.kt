package ch.wgautoswitch.decide

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class TlsPinTest {
    private val hex = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

    @Test fun roundTripIpv4HostnameAndIpv6() {
        for (pin in listOf(
            TlsPin("192.168.1.1", 443, hex),
            TlsPin("opnsense.home.lan", 8443, hex),
            TlsPin("fe80::1", 443, hex),
        )) {
            assertEquals(pin, TlsPin.parse(pin.format()))
        }
    }

    @Test fun parsesEndpointVariants() {
        assertEquals("192.168.1.1" to 443, TlsPin.parseEndpoint("192.168.1.1"))
        assertEquals("192.168.1.1" to 8443, TlsPin.parseEndpoint("https://192.168.1.1:8443/ui/core"))
        assertEquals("router.home.lan" to 443, TlsPin.parseEndpoint("  router.home.lan  "))
        assertEquals("fe80::1" to 443, TlsPin.parseEndpoint("fe80::1"))
        assertEquals("fe80::1" to 8443, TlsPin.parseEndpoint("[fe80::1]:8443"))
    }

    @Test fun rejectsInvalidPinsAndEndpoints() {
        assertNull(TlsPin.parse("pin1"))
        assertNull(TlsPin.parse("192.168.1.1#sha256=$hex"))          // port missing
        assertNull(TlsPin.parse("192.168.1.1:443#sha256=short"))
        assertNull(TlsPin.parse("192.168.1.1:0#sha256=$hex"))
        assertNull(TlsPin.parse("192.168.1.1:70000#sha256=$hex"))
        assertNull(TlsPin.parseEndpoint(""))
        assertNull(TlsPin.parseEndpoint("bad host:443"))
        assertNull(TlsPin.parseEndpoint("[fe80::1:443"))
    }

    @Test fun shortFingerprintIsReadable() {
        val pin = assertNotNull(TlsPin.parse("192.168.1.1:443#sha256=${hex.uppercase()}"))
        assertEquals(hex, pin.sha256Hex)
        assertEquals("01:23:45:67:…:89:ab:cd:ef", pin.shortFingerprint())
    }
}

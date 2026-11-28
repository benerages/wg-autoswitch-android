package ch.wgautoswitch.decide

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RuleStrengthTest {
    private val bssid = Mac.parse("00:11:22:33:44:55")!!

    @Test fun regelOhneMerkmalIstUngueltig() {
        assertFalse(ruleStrongEnough(Rule("x", Kind.WIFI, tunnel = "wg-home")))
        assertFalse(ruleStrongEnough(Rule("x", Kind.WIFI, tunnel = null)))
    }

    @Test fun einschaltRegelDarfEinMerkmalHaben() {
        assertTrue(ruleStrongEnough(Rule("x", Kind.WIFI, tunnel = "wg-home", ssid = "Cafe")))
    }

    @Test fun ssidAlleinReichtNichtZumAusschalten() {
        assertFalse(ruleStrongEnough(Rule("x", Kind.WIFI, tunnel = null, ssid = "MeinWLAN")))
    }

    @Test fun wlanBrauchtSsidBssidUndSicherheit() {
        val full = Rule("x", Kind.WIFI, tunnel = null, ssid = "MeinWLAN", bssids = listOf(bssid), security = Security.WPA2)
        assertTrue(ruleStrongEnough(full))
        assertFalse(ruleStrongEnough(full.copy(ssid = null)))
        assertFalse(ruleStrongEnough(full.copy(bssids = emptyList())))
        assertFalse(ruleStrongEnough(full.copy(security = null)))
        assertFalse(ruleStrongEnough(full.copy(security = Security.OWE)))
        assertFalse(ruleStrongEnough(full.copy(security = Security.WEP)))
    }

    @Test fun ethernetBrauchtDomaeneUndGateway() {
        val full = Rule("x", Kind.ETHERNET, tunnel = null, dnsSuffix = "home.lan", gatewayIp = "192.168.1.1")
        assertTrue(ruleStrongEnough(full))
        assertFalse(ruleStrongEnough(full.copy(gatewayIp = null)))
        assertFalse(ruleStrongEnough(full.copy(dnsSuffix = null, dhcpServer = "192.168.1.1")))
    }

    @Test fun tlsPlusEinMerkmalReicht() {
        assertTrue(ruleStrongEnough(Rule("x", Kind.WIFI, tunnel = null, ssid = "MeinWLAN", tlsPin = "p")))
        assertFalse(ruleStrongEnough(Rule("x", Kind.WIFI, tunnel = null, tlsPin = "p")))
    }

    @Test fun mobilfunkRegelKannNieAusschalten() {
        assertFalse(ruleStrongEnough(Rule("x", Kind.MOBILE, tunnel = null, gatewayIp = "10.0.0.1", tlsPin = "p")))
    }

    @Test fun zuSchwacheRegelWirdBeimEntscheidUebersprungen() {
        val weak = Rule("weak", Kind.WIFI, tunnel = null, ssid = "MeinWLAN")
        val f = Iface(1, Kind.WIFI, ssid = "MeinWLAN", security = Security.WPA2)
        assertNull(matchRule(listOf(weak), f))
    }
}

class MacTest {
    @Test fun parstBeideSchreibweisen() {
        assertEquals(Mac.parse("00:11:22:aa:bb:cc"), Mac.parse("00-11-22-AA-BB-CC"))
    }

    @Test fun lehntFalscheFormateAb() {
        for (s in listOf("", "00:11:22:33:44", "00:11:22:33:44:55:66", "0:11:22:33:44:55", "00:11:22:33:44:gg", "00112233445 5")) {
            assertNull(Mac.parse(s), s)
        }
    }

    @Test fun praefixNurWennErlaubt() {
        assertNull(Mac.parse("00:11:22:33:44"))
        assertNotNull(Mac.parse("00:11:22:33:44", allowPrefix = true))
        assertNull(Mac.parse("00:11:22", allowPrefix = true))   // OUI allein ist zu breit
    }
}

class FingerprintTest {
    private val wifi = Iface(1, Kind.WIFI, ssid = "MeinWLAN", bssid = Mac.parse("00:11:22:33:44:55"),
        security = Security.WPA3, gatewayIp = "192.168.1.1", dnsDomains = listOf("home.lan"))

    @Test fun roamingAendertNichts() {
        assertEquals(netFingerprint(listOf(wifi)), netFingerprint(listOf(wifi.copy(bssid = Mac.parse("00:11:22:33:44:66")))))
    }

    @Test fun validierungsflatternAendertNichts() {
        assertEquals(netFingerprint(listOf(wifi)), netFingerprint(listOf(wifi.copy(validated = false, captive = true))))
    }

    @Test fun reihenfolgeAendertNichts() {
        val lan = Iface(2, Kind.ETHERNET, gatewayIp = "192.168.1.1")
        assertEquals(netFingerprint(listOf(wifi, lan)), netFingerprint(listOf(lan, wifi)))
    }

    @Test fun anderesNetzAendertWert() {
        assertNotEquals(netFingerprint(listOf(wifi)), netFingerprint(listOf(wifi.copy(ssid = "Andere"))))
        assertNotEquals(netFingerprint(listOf(wifi)), netFingerprint(listOf(wifi.copy(handle = 7))))
        assertNotEquals(netFingerprint(listOf(wifi)), netFingerprint(emptyList()))
    }

    @Test fun dnsOhneGrossKleinAendertNichts() {
        assertEquals(netFingerprint(listOf(wifi)), netFingerprint(listOf(wifi.copy(dnsDomains = listOf("HOME.LAN")))))
    }

    @Test fun dockAendertWert() {
        val lan = Iface(2, Kind.ETHERNET, gatewayIp = "192.168.1.1")
        assertNotEquals(netFingerprint(listOf(wifi)), netFingerprint(listOf(wifi, lan)))
    }
}

class PlanTest {
    @Test fun neuesNetzSofortBlockDannEntscheid() {
        assertEquals(Plan(Target.BLOCK, Target.OFF), plan(Target.OFF, Target.OFF, networkChanged = true))
        assertEquals(Plan(null, Target.ON), plan(Target.BLOCK, Target.ON, networkChanged = true))
    }

    @Test fun neuesNetzAusOnBleibtOn() {
        // ON ist schon geschützt: kein Abbruch, Entscheid (evtl. anderer Tunnel) nach Entprellung
        assertEquals(Plan(null, Target.ON), plan(Target.ON, Target.ON, networkChanged = true))
        assertEquals(Plan(null, Target.OFF), plan(Target.ON, Target.OFF, networkChanged = true))
        assertEquals(Plan(Target.BLOCK, null), plan(Target.ON, Target.BLOCK, networkChanged = true))
    }

    @Test fun blockImmerSofort() {
        for (cur in Target.entries) {
            val p = plan(cur, Target.BLOCK, networkChanged = false)
            assertNull(p.later)
            assertEquals(if (cur == Target.BLOCK) null else Target.BLOCK, p.now)
        }
    }

    @Test fun mehrSchutzSofortWenigerSchutzVerzoegert() {
        assertEquals(Plan(Target.BLOCK, Target.ON), plan(Target.OFF, Target.ON, networkChanged = false))
        assertEquals(Plan(null, Target.OFF), plan(Target.ON, Target.OFF, networkChanged = false))
        assertEquals(Plan(null, Target.OFF), plan(Target.BLOCK, Target.OFF, networkChanged = false))
    }

    @Test fun keinSofortigerSchrittSenktDenSchutz() {
        for (cur in Target.entries) for (dec in Target.entries) for (ch in listOf(true, false)) {
            val now = plan(cur, dec, ch).now
            assertTrue(now == null || now == Target.BLOCK, "$cur → $dec ($ch)")
        }
    }

    @Test fun gleicherZustandNichtsTun() {
        assertEquals(Plan(null, null), plan(Target.ON, Target.ON, networkChanged = false))
    }

    @Test fun backoffStufen() {
        assertEquals(listOf(30_000L, 120_000L, 600_000L, 600_000L), (0..3).map { backoffMs(it) })
    }
}

class ValidateTest {
    private val s = Settings(defaultTunnel = "wg-home", tunnels = setOf("wg-home"))

    @Test fun tunnelnamen() {
        assertTrue(isValidTunnelName("wg-home"))
        assertTrue(isValidTunnelName("a_b=c+d.e-f"))
        assertFalse(isValidTunnelName(""))
        assertFalse(isValidTunnelName("none"))
        assertFalse(isValidTunnelName("NONE"))
        assertFalse(isValidTunnelName("sechzehn-zeichen"))
        assertFalse(isValidTunnelName("wg home"))
        assertFalse(isValidTunnelName("wg/home"))
        assertFalse(isValidTunnelName("..\\x"))
        assertTrue(isValidTunnelName("123456789012345"))    // 15 Zeichen
    }

    @Test fun regelnamen() {
        assertTrue(isValidRuleName("home-wlan"))
        assertFalse(isValidRuleName("home wlan"))
        assertFalse(isValidRuleName("x".repeat(48)))
    }

    @Test fun ssidLaengeInBytes() {
        assertTrue(isValidSsid("x".repeat(32)))
        assertFalse(isValidSsid("x".repeat(33)))
        assertFalse(isValidSsid("ä".repeat(17)))   // 34 Byte
        assertFalse(isValidSsid("a\u0000b"))
    }

    @Test fun ipAdressen() {
        for (ok in listOf("192.168.1.1", "0.0.0.0", "fe80::1", "::1", "2001:db8:0:0:0:0:0:1", "::")) assertTrue(isValidIp(ok), ok)
        for (bad in listOf("", "192.168.1", "192.168.1.256", "01.2.3.4", "router.lan", "1::2::3", "12345::1", "1:2:3:4:5:6:7")) {
            assertFalse(isValidIp(bad), bad)
        }
    }

    @Test fun beispielKonfigurationIstGueltig() {
        val rules = listOf(
            Rule("home-wlan", Kind.WIFI, null, ssid = "MeinWLAN", bssids = listOfNotNull(Mac.parse("00:11:22:33:44:55")), security = Security.WPA3),
            Rule("home-lan", Kind.ETHERNET, null, dnsSuffix = "home.lan", gatewayIp = "192.168.1.1"),
        )
        assertEquals(emptyList(), validate(rules, s))
    }

    @Test fun fehlerWerdenGemeldet() {
        val rules = listOf(
            Rule("dup", Kind.WIFI, null, ssid = "X"),                         // zu schwach
            Rule("DUP", Kind.WIFI, "fehlt", ssid = "X"),                      // doppelt, Tunnel fehlt
            Rule("lan", Kind.ETHERNET, null, ssid = "X", gatewayIp = "kaputt", dnsSuffix = "a b"),
        )
        val e = validate(rules, s.copy(defaultTunnel = "weg"))
        assertTrue(e.any { "Standardtunnel" in it }, e.toString())
        assertTrue(e.any { "mehrfach" in it }, e.toString())
        assertTrue(e.any { "zu schwach" in it }, e.toString())
        assertTrue(e.any { "existiert nicht" in it && "fehlt" in it }, e.toString())
        assertTrue(e.any { "Gateway-IP" in it }, e.toString())
        assertTrue(e.any { "DNS" in it }, e.toString())
        assertTrue(e.any { "WLAN-Merkmale" in it }, e.toString())
    }
}

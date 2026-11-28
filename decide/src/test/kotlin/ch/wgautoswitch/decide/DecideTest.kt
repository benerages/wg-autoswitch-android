package ch.wgautoswitch.decide

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/*
 * Testfälle: Verhalten von decide.h (Windows) übertragen, ergänzt um BLOCK,
 * Modus strikt und die Android-Merkmale (BSSID-Präfix, Sicherheitstyp, Hotspot,
 * geschwärzte SSID, Mobilfunk als Backup).
 */

private fun mac(s: String) = Mac.parse(s, allowPrefix = true)!!

private val HOME_BSSID = mac("00:11:22:33:44:55")

/** Heim-WLAN, wie im Beispiel der Projektanweisung. */
private fun homeWifi(handle: Long = 1, bssid: Mac? = HOME_BSSID) = Iface(
    handle = handle, kind = Kind.WIFI, ssid = "MeinWLAN", bssid = bssid,
    security = Security.WPA3, dnsDomains = listOf("home.lan"), gatewayIp = "192.168.1.1",
)

private fun homeLan(handle: Long = 2) = Iface(
    handle = handle, kind = Kind.ETHERNET, dnsDomains = listOf("home.lan"), gatewayIp = "192.168.1.1",
)

private fun hotelWifi(handle: Long = 3) = Iface(
    handle = handle, kind = Kind.WIFI, ssid = "Hotel-Gast", bssid = mac("aa:bb:cc:dd:ee:ff"),
    security = Security.OPEN, gatewayIp = "172.16.0.1",
)

private fun mobile(handle: Long = 4, carriesTraffic: Boolean = true) =
    Iface(handle = handle, kind = Kind.MOBILE, carriesTraffic = carriesTraffic)

private val RULE_HOME_WLAN = Rule(
    name = "home-wlan", kind = Kind.WIFI, tunnel = null,
    ssid = "MeinWLAN", bssids = listOf(HOME_BSSID), security = Security.WPA3,
)
private val RULE_HOME_LAN = Rule(
    name = "home-lan", kind = Kind.ETHERNET, tunnel = null, dnsSuffix = "home.lan", gatewayIp = "192.168.1.1",
)
private val RULES = listOf(RULE_HOME_WLAN, RULE_HOME_LAN)

private val SETTINGS = Settings(defaultTunnel = "wg-home", tunnels = setOf("wg-home", "wg-office"))
private val STRICT = SETTINGS.copy(mode = Mode.STRIKT)

class DecideTest {

    // ---------------------------------------------------------- F2/F3: Grundfälle

    @Test fun vertrautesWlanErgibtOff() {
        val d = decide(listOf(homeWifi()), RULES, SETTINGS)
        assertEquals(Target.OFF, d.target)
        assertEquals(Reason.TRUSTED, d.reason)
        assertEquals("home-wlan", d.verdicts.single().rule)
    }

    @Test fun vertrautesEthernetErgibtOff() {
        assertEquals(Target.OFF, decide(listOf(homeLan()), RULES, SETTINGS).target)
    }

    @Test fun unbekanntesNetzErgibtStandardtunnel() {
        val d = decide(listOf(hotelWifi()), RULES, SETTINGS)
        assertEquals(Target.ON, d.target)
        assertEquals("wg-home", d.tunnel)
        assertEquals(Reason.UNTRUSTED, d.reason)
    }

    @Test fun keinNetzErgibtOff() {
        val d = decide(emptyList(), RULES, SETTINGS)
        assertEquals(Target.OFF, d.target)
        assertEquals(Reason.NO_NETWORK, d.reason)
    }

    @Test fun keinNetzMitNoNetworkOnErgibtOn() {
        val d = decide(emptyList(), RULES, SETTINGS.copy(noNetworkOn = true))
        assertEquals(Target.ON, d.target)
        assertEquals("wg-home", d.tunnel)
    }

    @Test fun ersteRegelGewinnt() {
        val office = Rule("office-first", Kind.WIFI, tunnel = "wg-office", ssid = "MeinWLAN")
        val d = decide(listOf(homeWifi()), listOf(office) + RULES, SETTINGS)
        assertEquals(Target.ON, d.target)
        assertEquals("wg-office", d.tunnel)
        assertEquals("office-first", d.verdicts.single().rule)
    }

    @Test fun alleMerkmaleMuessenPassen() {
        val otherGw = homeLan().copy(gatewayIp = "192.168.1.254")
        assertEquals(Target.ON, decide(listOf(otherGw), RULES, SETTINGS).target)
    }

    @Test fun regelArtMussPassen() {
        // Ethernet-Regel darf nicht auf ein WLAN mit gleicher Domäne und gleichem Gateway passen
        val wifi = homeWifi().copy(ssid = "Fremd", bssid = mac("11:11:11:11:11:11"))
        assertEquals(Target.ON, decide(listOf(wifi), RULES, SETTINGS).target)
    }

    @Test fun dnsVergleichOhneGrossKleinUndPunkt() {
        val lan = homeLan().copy(dnsDomains = listOf("other.lan", "HOME.LAN."))
        assertEquals(Target.OFF, decide(listOf(lan), RULES, SETTINGS).target)
    }

    @Test fun ssidVergleichExakt() {
        val wifi = homeWifi().copy(ssid = "meinwlan")
        assertEquals(Target.ON, decide(listOf(wifi), RULES, SETTINGS).target)
    }

    // ---------------------------------------------------------- F4: Fail-safe

    @Test fun zustandUnklarErgibtStandardtunnel() {
        val d = decide(listOf(homeWifi()), RULES, SETTINGS, stateKnown = false)
        assertEquals(Target.ON, d.target)
        assertEquals("wg-home", d.tunnel)
        assertTrue(d.failSafe)
    }

    @Test fun zustandUnklarOhneTunnelErgibtBlock() {
        val d = decide(listOf(homeWifi()), RULES, SETTINGS.copy(defaultTunnel = null), stateKnown = false)
        assertEquals(Target.BLOCK, d.target)
        assertTrue(d.failSafe)
    }

    @Test fun geschwaerzteSsidGiltAlsUnbekannt() {
        // Standortberechtigung fehlt: SSID und BSSID sind nicht lesbar
        val wifi = homeWifi(bssid = null).copy(ssid = null)
        val d = decide(listOf(wifi), RULES, SETTINGS)
        assertEquals(Target.ON, d.target)
        assertNull(d.verdicts.single().rule)
    }

    @Test fun ethernetRegelFunktioniertOhneStandort() {
        val d = decide(listOf(homeWifi(bssid = null).copy(ssid = null), homeLan()), RULES, SETTINGS)
        assertEquals(Target.ON, d.target)   // WLAN unbekannt → nach F5 Tunnel
        assertEquals(Target.OFF, decide(listOf(homeLan()), RULES, SETTINGS).target)
    }

    // ---------------------------------------------------------- BLOCK statt OFF

    @Test fun schutzNoetigAberKeinStandardtunnelErgibtBlock() {
        val d = decide(listOf(hotelWifi()), RULES, SETTINGS.copy(defaultTunnel = null))
        assertEquals(Target.BLOCK, d.target)
        assertEquals(Reason.NO_TUNNEL, d.reason)
    }

    @Test fun regelMitUnbekanntemTunnelErgibtBlock() {
        val r = Rule("x", Kind.WIFI, tunnel = "gibt-es-nicht", ssid = "Hotel-Gast")
        assertEquals(Target.BLOCK, decide(listOf(hotelWifi()), listOf(r), SETTINGS).target)
    }

    // ---------------------------------------------------------- F5: mehrere Netze

    @Test fun mehrereNetzeAlleVertrautErgibtOff() {
        assertEquals(Target.OFF, decide(listOf(homeWifi(), homeLan()), RULES, SETTINGS).target)
    }

    @Test fun mehrereNetzeEinesUnbekanntErgibtTunnel() {
        val d = decide(listOf(homeLan(), hotelWifi()), RULES, SETTINGS)
        assertEquals(Target.ON, d.target)
        assertEquals("wg-home", d.tunnel)
    }

    @Test fun verschiedeneTunnelErgebenStandardtunnel() {
        val office = Rule("office", Kind.WIFI, tunnel = "wg-office", ssid = "Hotel-Gast")
        val lanWithTunnel = Iface(handle = 9, kind = Kind.ETHERNET, gatewayIp = "10.9.9.1")
        val d = decide(listOf(hotelWifi(), lanWithTunnel), listOf(office), SETTINGS)
        assertEquals(Target.ON, d.target)
        assertEquals("wg-home", d.tunnel)
        assertEquals(Reason.CONFLICT, d.reason)
    }

    @Test fun bueroPlusVertrautesHeimnetzErgibtBuerotunnel() {
        // Windows: «Buero + vertrautes Heimnetz -> wg-office»
        val office = Rule("office", Kind.ETHERNET, tunnel = "wg-office", dnsSuffix = "corp.example", gatewayIp = "10.1.0.1")
        val officeLan = Iface(handle = 8, kind = Kind.ETHERNET, dnsDomains = listOf("corp.example"), gatewayIp = "10.1.0.1")
        val d = decide(listOf(officeLan, homeWifi()), listOf(office) + RULES, SETTINGS)
        assertEquals(Target.ON, d.target)
        assertEquals("wg-office", d.tunnel)
    }

    @Test fun bueroPlusUnbekanntErgibtStandardtunnel() {
        // Windows: «Konflikt Buero + unbekannt -> Standardtunnel»
        val office = Rule("office", Kind.ETHERNET, tunnel = "wg-office", dnsSuffix = "corp.example", gatewayIp = "10.1.0.1")
        val officeLan = Iface(handle = 8, kind = Kind.ETHERNET, dnsDomains = listOf("corp.example"), gatewayIp = "10.1.0.1")
        val d = decide(listOf(officeLan, mobile()), listOf(office) + RULES, SETTINGS)
        assertEquals("wg-home", d.tunnel)
        assertEquals(Reason.CONFLICT, d.reason)
    }

    @Test fun usbTetheringIstUnbekannt() {
        // Windows: «Hotspot vom Handy (Mobilfunk/USB) -> unbekannt -> Standardtunnel»
        val usb = Iface(handle = 6, kind = Kind.ETHERNET, gatewayIp = "192.168.42.129")
        assertEquals("wg-home", decide(listOf(usb), RULES, SETTINGS).tunnel)
    }

    @Test fun mobilfunkAlsBackupZaehltNicht() {
        val d = decide(listOf(homeWifi(), mobile(carriesTraffic = false)), RULES, SETTINGS)
        assertEquals(Target.OFF, d.target)
        assertEquals(1, d.verdicts.size)
    }

    @Test fun wlanOhneInternetVerkehrUeberMobilfunkErgibtOn() {
        val d = decide(listOf(homeWifi().copy(carriesTraffic = false), mobile()), RULES, SETTINGS)
        assertEquals(Target.ON, d.target)
    }

    @Test fun keinNetzTraegtVerkehrDannWerdenAlleBewertet() {
        val d = decide(listOf(hotelWifi().copy(carriesTraffic = false)), RULES, SETTINGS)
        assertEquals(Target.ON, d.target)
    }

    // ---------------------------------------------------------- nie vertraut

    @Test fun mobilfunkIstNieVertraut() {
        assertEquals(Target.ON, decide(listOf(mobile()), RULES, SETTINGS).target)
    }

    @Test fun offenesWlanIstNieVertrautAuchWennRegelPasst() {
        // Regel mit Sicherheitstyp OPEN wird schon als zu schwach verworfen ...
        val weak = RULE_HOME_WLAN.copy(security = Security.OPEN)
        assertFalse(ruleStrongEnough(weak))
        // ... und eine TLS-Regel greift auf offenem WLAN trotzdem nicht (zweite Linie)
        val tls = Rule("tls", Kind.WIFI, tunnel = null, ssid = "MeinWLAN", tlsPin = "pin1")
        val open = homeWifi().copy(security = Security.OPEN, tlsPinsOk = setOf("pin1"))
        assertEquals(Target.ON, decide(listOf(open), listOf(tls), SETTINGS).target)
    }

    @Test fun hotspotIstNieVertraut() {
        val hotspot = homeWifi().copy(metered = true)
        assertEquals(Target.ON, decide(listOf(hotspot), RULES, SETTINGS).target)
    }

    @Test fun fremdeBssidMitGleicherSsidIstUnvertraut() {
        val evilTwin = homeWifi(bssid = mac("de:ad:be:ef:00:01"))
        assertEquals(Target.ON, decide(listOf(evilTwin), RULES, SETTINGS).target)
    }

    @Test fun anderSicherheitstypIstUnvertraut() {
        val downgraded = homeWifi().copy(security = Security.WPA2)
        assertEquals(Target.ON, decide(listOf(downgraded), RULES, SETTINGS).target)
    }

    @Test fun meshMitBssidPraefix() {
        val mesh = RULE_HOME_WLAN.copy(bssids = listOf(mac("00:11:22:33:44")))
        assertEquals(Target.OFF, decide(listOf(homeWifi(bssid = mac("00:11:22:33:44:99"))), listOf(mesh), SETTINGS).target)
        assertEquals(Target.ON, decide(listOf(homeWifi(bssid = mac("00:11:22:33:45:99"))), listOf(mesh), SETTINGS).target)
    }

    @Test fun meshMitBssidListe() {
        val list = RULE_HOME_WLAN.copy(bssids = listOf(HOME_BSSID, mac("00:11:22:33:44:66")))
        assertEquals(Target.OFF, decide(listOf(homeWifi(bssid = mac("00:11:22:33:44:66"))), listOf(list), SETTINGS).target)
    }

    @Test fun tlsPruefungAlsVertrauensmerkmal() {
        val tls = Rule("tls", Kind.ETHERNET, tunnel = null, gatewayIp = "192.168.1.1", tlsPin = "pin1")
        assertEquals(Target.OFF, decide(listOf(homeLan().copy(tlsPinsOk = setOf("pin1"))), listOf(tls), SETTINGS).target)
        assertEquals(Target.ON, decide(listOf(homeLan()), listOf(tls), SETTINGS).target)
    }

    // ---------------------------------------------------------- Captive Portal

    @Test fun captivePortalErgibtBlock() {
        val portal = hotelWifi().copy(captive = true, validated = false)
        val d = decide(listOf(portal), RULES, SETTINGS)
        assertEquals(Target.BLOCK, d.target)
        assertTrue(d.captiveHold)
        assertEquals(Reason.CAPTIVE, d.reason)
    }

    @Test fun captivePortalMitErlaubterAnmeldungErgibtOff() {
        val portal = hotelWifi().copy(captive = true, validated = false)
        val d = decide(listOf(portal), RULES, SETTINGS, portalLoginAllowed = true)
        assertEquals(Target.OFF, d.target)
        assertEquals(Reason.CAPTIVE_LOGIN, d.reason)
    }

    @Test fun captivePortalNachAnmeldungErgibtOn() {
        val loggedIn = hotelWifi().copy(captive = false, validated = true)
        assertEquals(Target.ON, decide(listOf(loggedIn), RULES, SETTINGS).target)
    }

    @Test fun captivePortalImVertrautenNetzBleibtOff() {
        val home = homeWifi().copy(captive = true, validated = false)
        assertEquals(Target.OFF, decide(listOf(home), RULES, SETTINGS).target)
    }

    // ---------------------------------------------------------- Modus strikt

    @Test fun striktVertrautesNetzErgibtOn() {
        val d = decide(listOf(homeWifi()), RULES, STRICT)
        assertEquals(Target.ON, d.target)
        assertEquals(Reason.STRICT_TRUSTED, d.reason)
    }

    @Test fun striktKeinNetzErgibtBlock() {
        assertEquals(Target.BLOCK, decide(emptyList(), RULES, STRICT).target)
    }

    @Test fun striktPortalAnmeldungBleibtBlock() {
        val portal = hotelWifi().copy(captive = true, validated = false)
        assertEquals(Target.BLOCK, decide(listOf(portal), RULES, STRICT, portalLoginAllowed = true).target)
    }

    @Test fun striktErgibtNieOff() {
        val cases = listOf(
            emptyList(), listOf(homeWifi()), listOf(homeLan()), listOf(hotelWifi()),
            listOf(hotelWifi().copy(captive = true, validated = false)),
        )
        for (ifs in cases) for (known in listOf(true, false)) for (portal in listOf(true, false)) {
            for (s in listOf(STRICT, STRICT.copy(defaultTunnel = null), STRICT.copy(noNetworkOn = true))) {
                assertNotEquals(Target.OFF, decide(ifs, RULES, s, known, portal).target, "Fall $ifs / $known / $portal / $s")
            }
        }
    }

    // ---------------------------------------------------------- Sicherheit: nie OFF ohne Vertrauen

    @Test fun ohneVertrauensregelNieOff() {
        val nets = listOf(homeWifi(), homeLan(), hotelWifi(), mobile())
        for (n in nets) {
            assertNotEquals(Target.OFF, decide(listOf(n), emptyList(), SETTINGS).target)
            assertNotEquals(Target.OFF, decide(listOf(n), emptyList(), SETTINGS.copy(defaultTunnel = null)).target)
        }
    }
}

package ch.wgautoswitch.decide

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/*
 * Test cases: behaviour of decide.h (Windows, tests/test_decide.cpp) carried over and
 * extended with BLOCK, strict mode and the Android properties (BSSID prefix, security
 * type, hotspot, redacted SSID, mobile as backup).
 */

private fun mac(s: String) = Mac.parse(s, allowPrefix = true)!!

private val HOME_BSSID = mac("00:11:22:33:44:55")

/** Home Wi-Fi, as in the example of the project brief. */
private fun homeWifi(handle: Long = 1, bssid: Mac? = HOME_BSSID) = Iface(
    handle = handle, kind = Kind.WIFI, ssid = "MyWiFi", bssid = bssid,
    security = Security.WPA3, dnsDomains = listOf("home.lan"), gatewayIp = "192.168.1.1",
)

private fun homeLan(handle: Long = 2) = Iface(
    handle = handle, kind = Kind.ETHERNET, dnsDomains = listOf("home.lan"), gatewayIp = "192.168.1.1",
)

private fun hotelWifi(handle: Long = 3) = Iface(
    handle = handle, kind = Kind.WIFI, ssid = "Hotel-Guest", bssid = mac("aa:bb:cc:dd:ee:ff"),
    security = Security.OPEN, gatewayIp = "172.16.0.1",
)

private fun mobile(handle: Long = 4, carriesTraffic: Boolean = true) =
    Iface(handle = handle, kind = Kind.MOBILE, carriesTraffic = carriesTraffic)

private val RULE_HOME_WLAN = Rule(
    name = "home-wlan", kind = Kind.WIFI, tunnel = null,
    ssid = "MyWiFi", bssids = listOf(HOME_BSSID), security = Security.WPA3,
)
private val RULE_HOME_LAN = Rule(
    name = "home-lan", kind = Kind.ETHERNET, tunnel = null, dnsSuffix = "home.lan", gatewayIp = "192.168.1.1",
)
private val RULES = listOf(RULE_HOME_WLAN, RULE_HOME_LAN)

private val SETTINGS = Settings(defaultTunnel = "wg-home", tunnels = setOf("wg-home", "wg-office"))
private val STRICT = SETTINGS.copy(mode = Mode.STRICT)

class DecideTest {

    // ---------------------------------------------------------- F2/F3: basic cases

    @Test fun trustedWifiGivesOff() {
        val d = decide(listOf(homeWifi()), RULES, SETTINGS)
        assertEquals(Target.OFF, d.target)
        assertEquals(Reason.TRUSTED, d.reason)
        assertEquals("home-wlan", d.verdicts.single().rule)
    }

    @Test fun trustedEthernetGivesOff() {
        assertEquals(Target.OFF, decide(listOf(homeLan()), RULES, SETTINGS).target)
    }

    @Test fun unknownNetworkGivesDefaultTunnel() {
        val d = decide(listOf(hotelWifi()), RULES, SETTINGS)
        assertEquals(Target.ON, d.target)
        assertEquals("wg-home", d.tunnel)
        assertEquals(Reason.UNTRUSTED, d.reason)
    }

    @Test fun noNetworkGivesOff() {
        val d = decide(emptyList(), RULES, SETTINGS)
        assertEquals(Target.OFF, d.target)
        assertEquals(Reason.NO_NETWORK, d.reason)
    }

    @Test fun noNetworkWithNoNetworkOnGivesOn() {
        val d = decide(emptyList(), RULES, SETTINGS.copy(noNetworkOn = true))
        assertEquals(Target.ON, d.target)
        assertEquals("wg-home", d.tunnel)
    }

    @Test fun firstRuleWins() {
        val office = Rule("office-first", Kind.WIFI, tunnel = "wg-office", ssid = "MyWiFi")
        val d = decide(listOf(homeWifi()), listOf(office) + RULES, SETTINGS)
        assertEquals(Target.ON, d.target)
        assertEquals("wg-office", d.tunnel)
        assertEquals("office-first", d.verdicts.single().rule)
    }

    @Test fun allPropertiesMustMatch() {
        val otherGw = homeLan().copy(gatewayIp = "192.168.1.254")
        assertEquals(Target.ON, decide(listOf(otherGw), RULES, SETTINGS).target)
    }

    @Test fun ruleKindMustMatch() {
        // an Ethernet rule must not match a Wi-Fi with the same domain and gateway
        val wifi = homeWifi().copy(ssid = "Foreign", bssid = mac("11:11:11:11:11:11"))
        assertEquals(Target.ON, decide(listOf(wifi), RULES, SETTINGS).target)
    }

    @Test fun dnsCompareIgnoresCaseAndTrailingDot() {
        val lan = homeLan().copy(dnsDomains = listOf("other.lan", "HOME.LAN."))
        assertEquals(Target.OFF, decide(listOf(lan), RULES, SETTINGS).target)
    }

    @Test fun ipv6CompareMatchesCompressedAndExpanded() {
        val rule = RULE_HOME_LAN.copy(gatewayIp = "fe80::1")
        val lan = homeLan().copy(gatewayIp = "fe80:0:0:0:0:0:0:1")
        assertEquals(Target.OFF, decide(listOf(lan), listOf(rule), SETTINGS).target)
        assertEquals(netFingerprint(listOf(lan)), netFingerprint(listOf(homeLan().copy(gatewayIp = "FE80::0001"))))
    }

    @Test fun ssidCompareIsExact() {
        val wifi = homeWifi().copy(ssid = "meinwlan")
        assertEquals(Target.ON, decide(listOf(wifi), RULES, SETTINGS).target)
    }

    // ---------------------------------------------------------- F4: Fail-safe

    @Test fun unknownStateGivesDefaultTunnel() {
        val d = decide(listOf(homeWifi()), RULES, SETTINGS, stateKnown = false)
        assertEquals(Target.ON, d.target)
        assertEquals("wg-home", d.tunnel)
        assertTrue(d.failSafe)
    }

    @Test fun unknownStateWithoutTunnelGivesBlock() {
        val d = decide(listOf(homeWifi()), RULES, SETTINGS.copy(defaultTunnel = null), stateKnown = false)
        assertEquals(Target.BLOCK, d.target)
        assertTrue(d.failSafe)
    }

    @Test fun redactedSsidCountsAsUnknown() {
        // location permission missing: SSID and BSSID are unreadable
        val wifi = homeWifi(bssid = null).copy(ssid = null)
        val d = decide(listOf(wifi), RULES, SETTINGS)
        assertEquals(Target.ON, d.target)
        assertNull(d.verdicts.single().rule)
    }

    @Test fun ethernetRuleWorksWithoutLocation() {
        val d = decide(listOf(homeWifi(bssid = null).copy(ssid = null), homeLan()), RULES, SETTINGS)
        assertEquals(Target.ON, d.target)   // Wi-Fi unknown → tunnel per F5
        assertEquals(Target.OFF, decide(listOf(homeLan()), RULES, SETTINGS).target)
    }

    // ---------------------------------------------------------- BLOCK instead of OFF

    @Test fun protectionNeededButNoDefaultTunnelGivesBlock() {
        val d = decide(listOf(hotelWifi()), RULES, SETTINGS.copy(defaultTunnel = null))
        assertEquals(Target.BLOCK, d.target)
        assertEquals(Reason.NO_TUNNEL, d.reason)
    }

    @Test fun ruleWithUnknownTunnelGivesBlock() {
        val r = Rule("x", Kind.WIFI, tunnel = "does-not-exist", ssid = "Hotel-Guest")
        assertEquals(Target.BLOCK, decide(listOf(hotelWifi()), listOf(r), SETTINGS).target)
    }

    // ---------------------------------------------------------- F5: several networks

    @Test fun severalNetworksAllTrustedGivesOff() {
        assertEquals(Target.OFF, decide(listOf(homeWifi(), homeLan()), RULES, SETTINGS).target)
    }

    @Test fun severalNetworksOneUnknownGivesTunnel() {
        val d = decide(listOf(homeLan(), hotelWifi()), RULES, SETTINGS)
        assertEquals(Target.ON, d.target)
        assertEquals("wg-home", d.tunnel)
    }

    @Test fun differentTunnelsGiveDefaultTunnel() {
        val office = Rule("office", Kind.WIFI, tunnel = "wg-office", ssid = "Hotel-Guest")
        val lanWithTunnel = Iface(handle = 9, kind = Kind.ETHERNET, gatewayIp = "10.9.9.1")
        val d = decide(listOf(hotelWifi(), lanWithTunnel), listOf(office), SETTINGS)
        assertEquals(Target.ON, d.target)
        assertEquals("wg-home", d.tunnel)
        assertEquals(Reason.CONFLICT, d.reason)
    }

    @Test fun officePlusTrustedHomeGivesOfficeTunnel() {
        // Windows: "office + trusted home network -> wg-office"
        val office = Rule("office", Kind.ETHERNET, tunnel = "wg-office", dnsSuffix = "corp.example", gatewayIp = "10.1.0.1")
        val officeLan = Iface(handle = 8, kind = Kind.ETHERNET, dnsDomains = listOf("corp.example"), gatewayIp = "10.1.0.1")
        val d = decide(listOf(officeLan, homeWifi()), listOf(office) + RULES, SETTINGS)
        assertEquals(Target.ON, d.target)
        assertEquals("wg-office", d.tunnel)
    }

    @Test fun officePlusUnknownGivesDefaultTunnel() {
        // Windows: "conflict office + unknown -> default tunnel"
        val office = Rule("office", Kind.ETHERNET, tunnel = "wg-office", dnsSuffix = "corp.example", gatewayIp = "10.1.0.1")
        val officeLan = Iface(handle = 8, kind = Kind.ETHERNET, dnsDomains = listOf("corp.example"), gatewayIp = "10.1.0.1")
        val d = decide(listOf(officeLan, mobile()), listOf(office) + RULES, SETTINGS)
        assertEquals("wg-home", d.tunnel)
        assertEquals(Reason.CONFLICT, d.reason)
    }

    @Test fun usbTetheringIsUnknown() {
        // Windows: "phone hotspot (mobile/USB) -> unknown -> default tunnel"
        val usb = Iface(handle = 6, kind = Kind.ETHERNET, gatewayIp = "192.168.42.129")
        assertEquals("wg-home", decide(listOf(usb), RULES, SETTINGS).tunnel)
    }

    @Test fun mobileAsBackupDoesNotCount() {
        val d = decide(listOf(homeWifi(), mobile(carriesTraffic = false)), RULES, SETTINGS)
        assertEquals(Target.OFF, d.target)
        assertEquals(1, d.verdicts.size)
    }

    @Test fun wifiWithoutInternetTrafficViaMobileGivesOn() {
        val d = decide(listOf(homeWifi().copy(carriesTraffic = false), mobile()), RULES, SETTINGS)
        assertEquals(Target.ON, d.target)
    }

    @Test fun noNetworkCarriesTrafficThenAllAreAssessed() {
        val d = decide(listOf(hotelWifi().copy(carriesTraffic = false)), RULES, SETTINGS)
        assertEquals(Target.ON, d.target)
    }

    // ---------------------------------------------------------- never trusted

    @Test fun mobileIsNeverTrusted() {
        assertEquals(Target.ON, decide(listOf(mobile()), RULES, SETTINGS).target)
    }

    @Test fun openWifiIsNeverTrustedEvenIfRuleMatches() {
        // a rule with security type OPEN is already rejected as too weak ...
        val weak = RULE_HOME_WLAN.copy(security = Security.OPEN)
        assertFalse(ruleStrongEnough(weak))
        // ... and a TLS rule still does not apply on open Wi-Fi (second line of defence)
        val pin = "192.168.1.1:443#sha256=" + "a".repeat(64)
        val tls = Rule("tls", Kind.WIFI, tunnel = null, ssid = "MyWiFi", tlsPin = pin)
        val open = homeWifi().copy(security = Security.OPEN, tlsPinsOk = setOf(pin))
        assertEquals(Target.ON, decide(listOf(open), listOf(tls), SETTINGS).target)
    }

    @Test fun hotspotIsNeverTrusted() {
        val hotspot = homeWifi().copy(metered = true)
        assertEquals(Target.ON, decide(listOf(hotspot), RULES, SETTINGS).target)
    }

    @Test fun foreignBssidWithSameSsidIsUntrusted() {
        val evilTwin = homeWifi(bssid = mac("de:ad:be:ef:00:01"))
        assertEquals(Target.ON, decide(listOf(evilTwin), RULES, SETTINGS).target)
    }

    @Test fun otherSecurityTypeIsUntrusted() {
        val downgraded = homeWifi().copy(security = Security.WPA2)
        assertEquals(Target.ON, decide(listOf(downgraded), RULES, SETTINGS).target)
    }

    @Test fun meshWithBssidPrefix() {
        val mesh = RULE_HOME_WLAN.copy(bssids = listOf(mac("00:11:22:33:44")))
        assertEquals(Target.OFF, decide(listOf(homeWifi(bssid = mac("00:11:22:33:44:99"))), listOf(mesh), SETTINGS).target)
        assertEquals(Target.ON, decide(listOf(homeWifi(bssid = mac("00:11:22:33:45:99"))), listOf(mesh), SETTINGS).target)
    }

    @Test fun meshWithBssidList() {
        val list = RULE_HOME_WLAN.copy(bssids = listOf(HOME_BSSID, mac("00:11:22:33:44:66")))
        assertEquals(Target.OFF, decide(listOf(homeWifi(bssid = mac("00:11:22:33:44:66"))), listOf(list), SETTINGS).target)
    }

    @Test fun tlsCheckAsTrustProperty() {
        val pin = "192.168.1.1:443#sha256=" + "a".repeat(64)
        val tls = Rule("tls", Kind.ETHERNET, tunnel = null, gatewayIp = "192.168.1.1", tlsPin = pin)
        assertEquals(Target.OFF, decide(listOf(homeLan().copy(tlsPinsOk = setOf(pin))), listOf(tls), SETTINGS).target)
        assertEquals(Target.ON, decide(listOf(homeLan()), listOf(tls), SETTINGS).target)
    }

    // ---------------------------------------------------------- captive portal

    @Test fun captivePortalGivesBlock() {
        val portal = hotelWifi().copy(captive = true, validated = false)
        val d = decide(listOf(portal), RULES, SETTINGS)
        assertEquals(Target.BLOCK, d.target)
        assertTrue(d.captiveHold)
        assertEquals(Reason.CAPTIVE, d.reason)
    }

    @Test fun captivePortalWithAllowedSignInGivesOff() {
        val portal = hotelWifi().copy(captive = true, validated = false)
        val d = decide(listOf(portal), RULES, SETTINGS, portalLoginAllowed = true)
        assertEquals(Target.OFF, d.target)
        assertEquals(Reason.CAPTIVE_LOGIN, d.reason)
    }

    @Test fun captivePortalAfterSignInGivesOn() {
        val loggedIn = hotelWifi().copy(captive = false, validated = true)
        assertEquals(Target.ON, decide(listOf(loggedIn), RULES, SETTINGS).target)
    }

    @Test fun captivePortalOnTrustedNetworkStaysOff() {
        val home = homeWifi().copy(captive = true, validated = false)
        assertEquals(Target.OFF, decide(listOf(home), RULES, SETTINGS).target)
    }

    // ---------------------------------------------------------- strict mode

    @Test fun strictTrustedNetworkGivesOn() {
        val d = decide(listOf(homeWifi()), RULES, STRICT)
        assertEquals(Target.ON, d.target)
        assertEquals(Reason.STRICT_TRUSTED, d.reason)
    }

    @Test fun strictNoNetworkGivesBlock() {
        assertEquals(Target.BLOCK, decide(emptyList(), RULES, STRICT).target)
    }

    @Test fun strictPortalSignInStaysBlock() {
        val portal = hotelWifi().copy(captive = true, validated = false)
        assertEquals(Target.BLOCK, decide(listOf(portal), RULES, STRICT, portalLoginAllowed = true).target)
    }

    @Test fun strictNeverGivesOff() {
        val cases = listOf(
            emptyList(), listOf(homeWifi()), listOf(homeLan()), listOf(hotelWifi()),
            listOf(hotelWifi().copy(captive = true, validated = false)),
        )
        for (ifs in cases) for (known in listOf(true, false)) for (portal in listOf(true, false)) {
            for (s in listOf(STRICT, STRICT.copy(defaultTunnel = null), STRICT.copy(noNetworkOn = true))) {
                assertNotEquals(Target.OFF, decide(ifs, RULES, s, known, portal).target, "case $ifs / $known / $portal / $s")
            }
        }
    }

    // ---------------------------------------------------------- safety: never OFF without trust

    @Test fun neverOffWithoutTrustRule() {
        val nets = listOf(homeWifi(), homeLan(), hotelWifi(), mobile())
        for (n in nets) {
            assertNotEquals(Target.OFF, decide(listOf(n), emptyList(), SETTINGS).target)
            assertNotEquals(Target.OFF, decide(listOf(n), emptyList(), SETTINGS.copy(defaultTunnel = null)).target)
        }
    }
}

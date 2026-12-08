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

    @Test fun ruleWithoutPropertyIsInvalid() {
        assertFalse(ruleStrongEnough(Rule("x", Kind.WIFI, tunnel = "wg-home")))
        assertFalse(ruleStrongEnough(Rule("x", Kind.WIFI, tunnel = null)))
    }

    @Test fun switchOnRuleMayHaveOneProperty() {
        assertTrue(ruleStrongEnough(Rule("x", Kind.WIFI, tunnel = "wg-home", ssid = "Cafe")))
    }

    @Test fun ssidAloneIsNotEnoughToSwitchOff() {
        assertFalse(ruleStrongEnough(Rule("x", Kind.WIFI, tunnel = null, ssid = "MyWiFi")))
    }

    @Test fun wifiNeedsSsidBssidAndSecurity() {
        val full = Rule("x", Kind.WIFI, tunnel = null, ssid = "MyWiFi", bssids = listOf(bssid), security = Security.WPA2)
        assertTrue(ruleStrongEnough(full))
        assertFalse(ruleStrongEnough(full.copy(ssid = null)))
        assertFalse(ruleStrongEnough(full.copy(bssids = emptyList())))
        assertFalse(ruleStrongEnough(full.copy(security = null)))
        assertFalse(ruleStrongEnough(full.copy(security = Security.OWE)))
        assertFalse(ruleStrongEnough(full.copy(security = Security.WEP)))
    }

    @Test fun ethernetNeedsDomainAndGateway() {
        val full = Rule("x", Kind.ETHERNET, tunnel = null, dnsSuffix = "home.lan", gatewayIp = "192.168.1.1")
        assertTrue(ruleStrongEnough(full))
        assertFalse(ruleStrongEnough(full.copy(gatewayIp = null)))
        assertFalse(ruleStrongEnough(full.copy(dnsSuffix = null, dhcpServer = "192.168.1.1")))
    }

    @Test fun tlsPlusOnePropertyIsEnough() {
        val validPin = "192.168.1.1:443#sha256=" + "a".repeat(64)
        assertTrue(ruleStrongEnough(Rule("x", Kind.WIFI, tunnel = null, ssid = "MyWiFi", tlsPin = validPin)))
        assertFalse(ruleStrongEnough(Rule("x", Kind.WIFI, tunnel = null, tlsPin = validPin)))
        assertFalse(ruleStrongEnough(Rule("x", Kind.WIFI, tunnel = null, ssid = "MyWiFi", tlsPin = "malformed")))
    }

    @Test fun mobileRuleCanNeverSwitchOff() {
        val validPin = "192.168.1.1:443#sha256=" + "a".repeat(64)
        assertFalse(ruleStrongEnough(Rule("x", Kind.MOBILE, tunnel = null, gatewayIp = "10.0.0.1", tlsPin = validPin)))
    }

    @Test fun tooWeakRuleIsSkippedWhenDeciding() {
        val weak = Rule("weak", Kind.WIFI, tunnel = null, ssid = "MyWiFi")
        val f = Iface(1, Kind.WIFI, ssid = "MyWiFi", security = Security.WPA2)
        assertNull(matchRule(listOf(weak), f))
    }
}

class MacTest {
    @Test fun parsesBothNotations() {
        assertEquals(Mac.parse("00:11:22:aa:bb:cc"), Mac.parse("00-11-22-AA-BB-CC"))
    }

    @Test fun rejectsWrongFormats() {
        for (s in listOf("", "00:11:22:33:44", "00:11:22:33:44:55:66", "0:11:22:33:44:55", "00:11:22:33:44:gg", "00112233445 5")) {
            assertNull(Mac.parse(s), s)
        }
    }

    @Test fun prefixOnlyWhenAllowed() {
        assertNull(Mac.parse("00:11:22:33:44"))
        assertNotNull(Mac.parse("00:11:22:33:44", allowPrefix = true))
        assertNull(Mac.parse("00:11:22", allowPrefix = true))   // an OUI alone is too broad
    }
}

class FingerprintTest {
    private val wifi = Iface(1, Kind.WIFI, ssid = "MyWiFi", bssid = Mac.parse("00:11:22:33:44:55"),
        security = Security.WPA3, gatewayIp = "192.168.1.1", dnsDomains = listOf("home.lan"))

    @Test fun roamingChangesNothing() {
        assertEquals(netFingerprint(listOf(wifi)), netFingerprint(listOf(wifi.copy(bssid = Mac.parse("00:11:22:33:44:66")))))
    }

    @Test fun validationFlappingChangesNothing() {
        assertEquals(netFingerprint(listOf(wifi)), netFingerprint(listOf(wifi.copy(validated = false, captive = true))))
    }

    @Test fun orderChangesNothing() {
        val lan = Iface(2, Kind.ETHERNET, gatewayIp = "192.168.1.1")
        assertEquals(netFingerprint(listOf(wifi, lan)), netFingerprint(listOf(lan, wifi)))
    }

    @Test fun otherNetworkChangesValue() {
        assertNotEquals(netFingerprint(listOf(wifi)), netFingerprint(listOf(wifi.copy(ssid = "Other"))))
        assertNotEquals(netFingerprint(listOf(wifi)), netFingerprint(listOf(wifi.copy(handle = 7))))
        assertNotEquals(netFingerprint(listOf(wifi)), netFingerprint(emptyList()))
    }

    @Test fun dnsCaseChangesNothing() {
        assertEquals(netFingerprint(listOf(wifi)), netFingerprint(listOf(wifi.copy(dnsDomains = listOf("HOME.LAN")))))
    }

    @Test fun dockChangesValue() {
        val lan = Iface(2, Kind.ETHERNET, gatewayIp = "192.168.1.1")
        assertNotEquals(netFingerprint(listOf(wifi)), netFingerprint(listOf(wifi, lan)))
    }
}

class PlanTest {
    @Test fun newNetworkBlocksAtOnceThenDecides() {
        assertEquals(Plan(Target.BLOCK, Target.OFF), plan(Target.OFF, Target.OFF, networkChanged = true))
        assertEquals(Plan(null, Target.ON), plan(Target.BLOCK, Target.ON, networkChanged = true))
    }

    @Test fun newNetworkFromOnStaysOn() {
        // ON is already protected: no teardown, decision (maybe another tunnel) after debouncing
        assertEquals(Plan(null, Target.ON), plan(Target.ON, Target.ON, networkChanged = true))
        assertEquals(Plan(null, Target.OFF), plan(Target.ON, Target.OFF, networkChanged = true))
        assertEquals(Plan(Target.BLOCK, null), plan(Target.ON, Target.BLOCK, networkChanged = true))
    }

    @Test fun blockAlwaysAtOnce() {
        for (cur in Target.entries) {
            val p = plan(cur, Target.BLOCK, networkChanged = false)
            assertNull(p.later)
            assertEquals(if (cur == Target.BLOCK) null else Target.BLOCK, p.now)
        }
    }

    @Test fun moreProtectionAtOnceLessProtectionDelayed() {
        assertEquals(Plan(Target.BLOCK, Target.ON), plan(Target.OFF, Target.ON, networkChanged = false))
        assertEquals(Plan(null, Target.OFF), plan(Target.ON, Target.OFF, networkChanged = false))
        assertEquals(Plan(null, Target.OFF), plan(Target.BLOCK, Target.OFF, networkChanged = false))
    }

    @Test fun noImmediateStepLowersProtection() {
        for (cur in Target.entries) for (dec in Target.entries) for (ch in listOf(true, false)) {
            val now = plan(cur, dec, ch).now
            assertTrue(now == null || now == Target.BLOCK, "$cur → $dec ($ch)")
        }
    }

    @Test fun sameStateDoesNothing() {
        assertEquals(Plan(null, null), plan(Target.ON, Target.ON, networkChanged = false))
    }

    @Test fun backoffSteps() {
        assertEquals(listOf(30_000L, 120_000L, 600_000L, 600_000L), (0..3).map { backoffMs(it) })
    }
}

class ValidateTest {
    private val s = Settings(defaultTunnel = "wg-home", tunnels = setOf("wg-home"))

    @Test fun tunnelNames() {
        assertTrue(isValidTunnelName("wg-home"))
        assertTrue(isValidTunnelName("a_b=c+d.e-f"))
        assertFalse(isValidTunnelName(""))
        assertFalse(isValidTunnelName("none"))
        assertFalse(isValidTunnelName("NONE"))
        assertFalse(isValidTunnelName("sechzehn-zeichen"))
        assertFalse(isValidTunnelName("wg home"))
        assertFalse(isValidTunnelName("wg/home"))
        assertFalse(isValidTunnelName("..\\x"))
        assertTrue(isValidTunnelName("123456789012345"))    // 15 characters
    }

    @Test fun ruleNames() {
        assertTrue(isValidRuleName("home-wlan"))
        assertFalse(isValidRuleName("home wlan"))
        assertFalse(isValidRuleName("x".repeat(48)))
    }

    @Test fun ssidLengthInBytes() {
        assertTrue(isValidSsid("x".repeat(32)))
        assertFalse(isValidSsid("x".repeat(33)))
        assertFalse(isValidSsid("ä".repeat(17)))   // 34 bytes
        assertFalse(isValidSsid("a\u0000b"))
    }

    @Test fun ipAddresses() {
        for (ok in listOf("192.168.1.1", "0.0.0.0", "fe80::1", "::1", "2001:db8:0:0:0:0:0:1", "::", "1::")) assertTrue(isValidIp(ok), ok)
        for (bad in listOf("", "192.168.1", "192.168.1.256", "01.2.3.4", "router.lan", "1::2::3", "12345::1", "1:2:3:4:5:6:7", ":1::2", "1::2:", "1:2:3:4:5:6:7::8")) {
            assertFalse(isValidIp(bad), bad)
        }
    }

    @Test fun exampleConfigurationIsValid() {
        val rules = listOf(
            Rule("home-wlan", Kind.WIFI, null, ssid = "MyWiFi", bssids = listOfNotNull(Mac.parse("00:11:22:33:44:55")), security = Security.WPA3),
            Rule("home-lan", Kind.ETHERNET, null, dnsSuffix = "home.lan", gatewayIp = "192.168.1.1"),
        )
        assertEquals(emptyList(), validate(rules, s))
    }

    @Test fun errorsAreReported() {
        val rules = listOf(
            Rule("dup", Kind.WIFI, null, ssid = "X"),                         // too weak
            Rule("DUP", Kind.WIFI, "missing", ssid = "X"),                    // duplicate, tunnel missing
            Rule("lan", Kind.ETHERNET, null, ssid = "X", gatewayIp = "broken", dnsSuffix = "a b"),
            Rule("empty", Kind.WIFI, "wg-home"),                              // no property at all
            Rule("badpin", Kind.WIFI, "wg-home", ssid = "X", tlsPin = "not-a-pin"),
        )
        val e = validate(rules, s.copy(defaultTunnel = "gone"))
        fun has(code: ConfigError.Code, subject: String? = null) =
            assertTrue(e.any { it.code == code && (subject == null || it.subject == subject) }, "$code / $subject in $e")
        has(ConfigError.Code.DEFAULT_TUNNEL_MISSING, "gone")
        has(ConfigError.Code.DUPLICATE_RULE_NAME, "dup")
        has(ConfigError.Code.RULE_TOO_WEAK, "dup")
        has(ConfigError.Code.RULE_TUNNEL_MISSING, "DUP")
        assertEquals("missing", e.first { it.code == ConfigError.Code.RULE_TUNNEL_MISSING }.detail)
        has(ConfigError.Code.INVALID_GATEWAY_IP, "lan")
        has(ConfigError.Code.INVALID_DNS_SUFFIX, "lan")
        has(ConfigError.Code.WIFI_PROPERTIES_ON_NON_WIFI_RULE, "lan")
        has(ConfigError.Code.RULE_EMPTY, "empty")
        has(ConfigError.Code.INVALID_TLS_PIN, "badpin")
    }
}

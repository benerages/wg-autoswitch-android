package ch.wgautoswitch.decide

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SuggestTest {
    private val wifi = Iface(
        1, Kind.WIFI, ssid = "My WiFi 5G", bssid = Mac.parse("00:11:22:33:44:55"),
        security = Security.WPA3, gatewayIp = "192.168.1.1", dnsDomains = listOf("home.lan"),
    )
    private val lan = Iface(2, Kind.ETHERNET, dnsDomains = listOf("Home.LAN."), gatewayIp = "192.168.1.1")
    private val settings = Settings(defaultTunnel = "wg-home", tunnels = setOf("wg-home"))

    private fun rule(f: Iface, names: Collection<String> = emptyList()) =
        assertIs<Suggestion.Ok>(suggestTrustRule(f, names)).rule

    private fun why(f: Iface) = assertIs<Suggestion.NotPossible>(suggestTrustRule(f, emptyList())).why

    @Test fun wifiRuleUsesRequiredPropertiesAndGateway() {
        val r = rule(wifi)
        assertEquals("wifi-My-WiFi-5G", r.name)
        assertEquals(listOf(wifi.bssid!!), r.bssids)
        assertEquals(Security.WPA3, r.security)
        assertEquals("192.168.1.1", r.gatewayIp)
        assertTrue(ruleStrongEnough(r))
    }

    @Test fun suggestedRuleMakesTheNetworkTrusted() {
        for (f in listOf(wifi, lan)) {
            assertEquals(Target.OFF, decide(listOf(f), listOf(rule(f)), settings).target, f.toString())
        }
    }

    @Test fun suggestedRuleIsValid() {
        assertEquals(emptyList(), validate(listOf(rule(wifi), rule(lan)), settings))
    }

    @Test fun ethernetRuleUsesDomainAndGateway() {
        val r = rule(lan)
        assertEquals("lan-home.lan", r.name)
        assertEquals("home.lan", r.dnsSuffix)
        assertTrue(ruleStrongEnough(r))
    }

    @Test fun namesAreUnique() {
        assertEquals("wifi-My-WiFi-5G-3", rule(wifi, listOf("wifi-my-wifi-5g", "wifi-My-WiFi-5G-2")).name)
    }

    @Test fun refusesUntrustableNetworks() {
        assertEquals(Suggestion.Why.NEVER_TRUSTED_KIND, why(Iface(3, Kind.MOBILE)))
        assertEquals(Suggestion.Why.WIFI_IDENTITY_MISSING, why(wifi.copy(ssid = null)))
        assertEquals(Suggestion.Why.WIFI_IDENTITY_MISSING, why(wifi.copy(bssid = null)))
        assertEquals(Suggestion.Why.UNPROTECTED_WIFI, why(wifi.copy(security = Security.OPEN)))
        assertEquals(Suggestion.Why.UNPROTECTED_WIFI, why(wifi.copy(security = null)))
        assertEquals(Suggestion.Why.METERED_WIFI, why(wifi.copy(metered = true)))
        assertEquals(Suggestion.Why.DOMAIN_MISSING, why(lan.copy(dnsDomains = emptyList())))
        assertEquals(Suggestion.Why.GATEWAY_MISSING, why(lan.copy(gatewayIp = null)))
    }

    @Test fun mobileNextToValidatedWifiIsBackup() {
        val mobile = Iface(4, Kind.MOBILE)
        val marked = markMobileBackup(listOf(wifi, mobile))
        assertEquals(listOf(true, false), marked.map { it.carriesTraffic })
    }

    @Test fun mobileStaysPrimaryIfWifiIsNotValidated() {
        val mobile = Iface(4, Kind.MOBILE)
        val marked = markMobileBackup(listOf(wifi.copy(validated = false), mobile))
        assertEquals(listOf(true, true), marked.map { it.carriesTraffic })
        assertEquals(Target.ON, decide(marked, listOf(rule(wifi)), settings).target)
    }

    // ------------------------------------------------------------ access points / bands

    private val apA = Mac.parse("00:00:5e:00:53:64")!!
    private val home = Rule(
        "wifi-Nordlicht", Kind.WIFI, null, ssid = "Nordlicht", bssids = listOf(apA),
        security = Security.WPA3, gatewayIp = "192.0.2.1",
    )
    private fun net(bssid: String, ssid: String = "Nordlicht", gw: String = "192.0.2.1", sec: Security = Security.WPA3) =
        Iface(1, Kind.WIFI, ssid = ssid, bssid = Mac.parse(bssid), security = sec, gatewayIp = gw)

    @Test fun otherBandOfTheSameApBecomesAPrefix() {
        val s = assertIs<Suggestion.AddAccessPoint>(suggestForNetwork(net("00:00:5e:00:53:62"), listOf(home)))
        assertEquals("wifi-Nordlicht", s.rule.name)
        assertEquals(listOf(Mac.parse("00:00:5e:00:53", allowPrefix = true)), s.rule.bssids)
        assertTrue(ruleMatches(s.rule, net("00:00:5e:00:53:66")))        // 6 GHz later: no question
        assertTrue(ruleStrongEnough(s.rule))
    }

    @Test fun secondAccessPointIsAddedToTheList() {
        val s = assertIs<Suggestion.AddAccessPoint>(suggestForNetwork(net("7e:11:22:33:44:01"), listOf(home)))
        assertEquals(listOf(apA, Mac.parse("7e:11:22:33:44:01")), s.rule.bssids)
    }

    @Test fun differentGatewayOrSecurityIsANewRule() {
        assertIs<Suggestion.Ok>(suggestForNetwork(net("7e:11:22:33:44:01", gw = "192.168.1.1"), listOf(home)))
        assertIs<Suggestion.Ok>(suggestForNetwork(net("7e:11:22:33:44:01", sec = Security.WPA2), listOf(home)))
        assertIs<Suggestion.Ok>(suggestForNetwork(net("7e:11:22:33:44:01", ssid = "Nordlicht-Guest"), listOf(home)))
    }

    @Test fun openWifiWithTheSameNameIsNeverAdded() {
        val s = suggestForNetwork(net("7e:11:22:33:44:01", sec = Security.OPEN), listOf(home))
        assertIs<Suggestion.NotPossible>(s)
    }

    @Test fun addBssidKeepsExistingPrefixAndDuplicates() {
        val pre = Mac.parse("00:00:5e:00:53", allowPrefix = true)!!
        assertEquals(listOf(pre), addBssid(listOf(pre), Mac.parse("00:00:5e:00:53:70")!!))
        assertEquals(listOf(apA), addBssid(listOf(apA), apA))
    }

    @Test fun shadowedTrustRuleAlreadyMatchingBssidIsNotSuggestedAsNewAp() {
        val override = Rule("force-vpn", Kind.WIFI, "wg-home", ssid = "Nordlicht")
        val s = suggestForNetwork(net("00:00:5e:00:53:64"), listOf(override, home))
        assertIs<Suggestion.Ok>(s)
    }

    @Test fun parseScanCapabilitiesDetectsTransitionAndOpen() {
        assertEquals(setOf(Security.WPA3, Security.WPA2), parseScanCapabilities("[WPA2-PSK+SAE-CCMP][RSN-PSK+SAE-CCMP][ESS]"))
        assertEquals(setOf(Security.ENTERPRISE), parseScanCapabilities("[WPA2-EAP-CCMP][ESS]"))
        assertEquals(setOf(Security.OPEN), parseScanCapabilities("[ESS]"))
        assertEquals(setOf(Security.OWE), parseScanCapabilities("[RSN-OWE-CCMP][ESS]"))
    }

    @Test fun groupMatchingApsCollapsesBandsAndFiltersUnprotected() {
        val scanned = listOf(
            VisibleAp(Mac.parse("00:00:5e:00:53:64")!!, "Nordlicht", setOf(Security.WPA2, Security.WPA3), 5180, -52),
            VisibleAp(Mac.parse("00:00:5e:00:53:62")!!, "Nordlicht", setOf(Security.WPA2, Security.WPA3), 2437, -48),
            VisibleAp(Mac.parse("7e:11:22:33:44:01")!!, "Nordlicht", setOf(Security.WPA3), 6115, -65),
            VisibleAp(Mac.parse("de:ad:be:ef:00:01")!!, "Nordlicht", setOf(Security.OPEN), 2412, -30),
            VisibleAp(Mac.parse("aa:bb:cc:dd:ee:01")!!, "Other", setOf(Security.WPA3), 5180, -40),
        )
        val groups = groupMatchingAps("Nordlicht", Security.WPA3, scanned)
        assertEquals(2, groups.size)
        assertEquals(Mac.parse("00:00:5e:00:53", allowPrefix = true), groups[0].mac)
        assertEquals(setOf(WifiBand.GHZ_2_4, WifiBand.GHZ_5), groups[0].bands)
        assertEquals(Mac.parse("7e:11:22:33:44:01"), groups[1].mac)
        assertEquals(setOf(WifiBand.GHZ_6), groups[1].bands)
    }

    @Test fun mergeBssidsCollapsesSiblingsAndDropsCovered() {
        val merged = mergeBssids(
            listOf(Mac.parse("00:00:5e:00:53:64")!!),
            listOf(Mac.parse("00:00:5e:00:53:62")!!, Mac.parse("00:00:5e:00:53:66")!!, Mac.parse("7e:11:22:33:44:01")!!),
        )
        assertEquals(
            listOf(Mac.parse("00:00:5e:00:53", allowPrefix = true), Mac.parse("7e:11:22:33:44:01")),
            merged,
        )
    }
}

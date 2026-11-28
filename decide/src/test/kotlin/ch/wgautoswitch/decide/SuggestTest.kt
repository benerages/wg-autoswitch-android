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
}

package ch.wgautoswitch.android.ui

import ch.wgautoswitch.android.ui.RuleForm.Error
import ch.wgautoswitch.decide.Kind
import ch.wgautoswitch.decide.Mac
import ch.wgautoswitch.decide.Rule
import ch.wgautoswitch.decide.Security
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class RuleFormTest {
    private val tunnels = setOf("wg-home")
    private val home = RuleForm(
        name = "wifi-Nordlicht", ssid = "Nordlicht", bssids = "00:00:5e:00:53\n7e:11:22:33:44:01",
        security = Security.WPA3, gatewayIp = "192.0.2.1",
    )

    private fun errors(f: RuleForm, others: List<String> = emptyList()) =
        assertIs<RuleForm.Result.Invalid>(f.toRule(others, tunnels)).errors

    @Test fun validTrustedWifiRule() {
        val r = assertIs<RuleForm.Result.Ok>(home.toRule(emptyList(), tunnels)).rule
        assertEquals(listOf(Mac.parse("00:00:5e:00:53", allowPrefix = true), Mac.parse("7e:11:22:33:44:01")), r.bssids)
        assertEquals(null, r.tunnel)
        assertEquals(null, r.dnsSuffix)
    }

    @Test fun roundTripKeepsEverything() {
        val validPin = "192.168.1.1:443#sha256=" + "a".repeat(64)
        val rule = Rule(
            "lan", Kind.ETHERNET, "wg-home", dnsSuffix = "home.lan", gatewayIp = "192.168.1.1",
            dhcpServer = "192.168.1.1", tlsPin = validPin,
        )
        assertEquals(rule, assertIs<RuleForm.Result.Ok>(RuleForm.of(rule).toRule(emptyList(), tunnels)).rule)
    }

    @Test fun trustedWifiNeedsBssidAndProtectedSecurity() {
        assertEquals(setOf(Error.TOO_WEAK), errors(home.copy(bssids = "")))
        assertEquals(setOf(Error.TOO_WEAK), errors(home.copy(security = Security.OPEN)))
        assertEquals(setOf(Error.TOO_WEAK), errors(home.copy(security = null)))
    }

    @Test fun tunnelRuleMayHaveASingleProperty() {
        val r = RuleForm(name = "office", tunnel = "wg-home", ssid = "Office")
        assertIs<RuleForm.Result.Ok>(r.toRule(emptyList(), tunnels))
        assertEquals(setOf(Error.EMPTY), errors(r.copy(ssid = "")))
        assertEquals(setOf(Error.TUNNEL_MISSING), errors(r.copy(tunnel = "gone")))
    }

    @Test fun fieldErrors() {
        assertTrue(Error.BSSID_INVALID in errors(home.copy(bssids = "00:00:5e\nzz:11:22:33:44:55")))
        assertEquals(setOf(Error.NAME_INVALID), errors(home.copy(name = "mit Leerzeichen")))
        assertEquals(setOf(Error.NAME_TAKEN), errors(home, others = listOf("WIFI-nordlicht")))
        assertEquals(setOf(Error.GATEWAY_INVALID), errors(home.copy(gatewayIp = "router.local")))
        assertEquals(setOf(Error.DNS_INVALID), errors(home.copy(dnsSuffix = "ä.lan")))
        assertEquals(setOf(Error.SSID_INVALID), errors(home.copy(ssid = "x".repeat(33))))
    }

    @Test fun ethernetDropsWifiFields() {
        val r = assertIs<RuleForm.Result.Ok>(
            home.copy(kind = Kind.ETHERNET, dnsSuffix = "home.example").toRule(emptyList(), tunnels),
        ).rule
        assertEquals(null, r.ssid)
        assertTrue(r.bssids.isEmpty())
        assertEquals(null, r.security)
    }

    @Test fun bssidsAcceptCommaAndSemicolonSeparators() {
        val r = assertIs<RuleForm.Result.Ok>(
            home.copy(bssids = "00:00:5e:00:53, 7e:11:22:33:44:01; aa:bb:cc:dd:ee:ff").toRule(emptyList(), tunnels),
        ).rule
        assertEquals(3, r.bssids.size)
    }

    @Test fun tlsPinAloneWithSsidIsStrongEnoughWithoutBssids() {
        val tls = RuleForm(
            name = "office-wifi",
            kind = Kind.WIFI,
            tunnel = null,
            ssid = "CorpWiFi",
            tlsPin = "192.168.1.1:443#sha256=" + "a".repeat(64),
        )
        assertIs<RuleForm.Result.Ok>(tls.toRule(emptyList(), tunnels))
    }

    @Test fun malformedTlsPinIsRejected() {
        val bad = RuleForm(
            name = "office-wifi",
            kind = Kind.WIFI,
            tunnel = null,
            ssid = "CorpWiFi",
            tlsPin = "sha256/not-valid",
        )
        val errs = errors(bad)
        assertTrue(Error.TLS_PIN_INVALID in errs)
        assertTrue(Error.TOO_WEAK in errs)
    }
}

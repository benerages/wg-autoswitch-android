package ch.wgautoswitch.android.store

import ch.wgautoswitch.android.store.TunnelImport.Failure
import ch.wgautoswitch.android.store.TunnelImport.Result
import ch.wgautoswitch.android.store.TunnelImport.Warning
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Dummy keys (32 bytes, base64) – never used for a real connection. */
private const val PRIV = "yAnz5TF+lXXJte14tji3zlMNq+hd2rYUIgJBgB3fBmk="
private const val PUB = "xTIBA5rboUvnH4htodjb6e697QjLERt1NAB4mZqp8Dg="

/** Shape of a full-tunnel config as exported by OPNsense (WireGuard peer export). */
private val GOOD = """
    [Interface]
    PrivateKey = $PRIV
    Address = 10.10.10.2/32, fd00:10::2/128
    DNS = 10.10.10.1

    [Peer]
    PublicKey = $PUB
    AllowedIPs = 0.0.0.0/0, ::/0
    Endpoint = 203.0.113.10:51820
""".trimIndent()

class TunnelImportTest {

    private fun ok(text: String): Result.Ok = assertIs<Result.Ok>(TunnelImport.parse(text))

    @Test fun fullTunnelConfigHasNoWarnings() {
        val r = ok(GOOD)
        assertEquals(emptyList(), r.warnings)
        assertEquals(1, r.config.peers.size)
    }

    @Test fun emptyAndTooLargeAreRejected() {
        assertEquals(Failure.EMPTY, assertIs<Result.Failed>(TunnelImport.parse("  \n")).failure)
        val big = GOOD + "\n#" + "x".repeat(TunnelImport.MAX_BYTES)
        assertEquals(Failure.TOO_LARGE, assertIs<Result.Failed>(TunnelImport.parse(big)).failure)
    }

    @Test fun controlCharactersAreRejected() {
        assertEquals(Failure.NOT_TEXT, assertIs<Result.Failed>(TunnelImport.parse(GOOD + "\u0000")).failure)
    }

    @Test fun brokenKeyIsRejected() {
        val bad = GOOD.replace(PRIV, "notbase64")
        val f = assertIs<Result.Failed>(TunnelImport.parse(bad))
        assertEquals(Failure.INVALID_CONFIG, f.failure)
        assertTrue(f.detail!!.contains("INTERFACE"), f.detail)
    }

    @Test fun configWithoutPeerIsRejected() {
        val noPeer = GOOD.substringBefore("[Peer]")
        assertEquals(Failure.NO_PEER, assertIs<Result.Failed>(TunnelImport.parse(noPeer)).failure)
    }

    @Test fun keepaliveIsWarned() {
        val r = ok("$GOOD\nPersistentKeepalive = 25")
        assertTrue(Warning.KeepaliveSet(25) in r.warnings, r.warnings.toString())
    }

    @Test fun keepaliveWarnsOnSmallestIntervalAcrossPeers() {
        val secondPub = "aTIBA5rboUvnH4htodjb6e697QjLERt1NAB4mZqp8Dg="
        val twoPeers = """
            $GOOD
            PersistentKeepalive = 60

            [Peer]
            PublicKey = $secondPub
            AllowedIPs = 10.20.0.0/16
            Endpoint = 203.0.113.11:51820
            PersistentKeepalive = 15
        """.trimIndent()
        val r = ok(twoPeers)
        assertTrue(Warning.KeepaliveSet(15) in r.warnings, r.warnings.toString())
    }

    @Test fun keepaliveZeroIsNotWarned() {
        assertEquals(emptyList(), ok("$GOOD\nPersistentKeepalive = 0").warnings)
        assertFalse(TunnelImport.hasPositiveKeepalive("$GOOD\nPersistentKeepalive = 0"))
    }

    @Test fun stripKeepaliveRemovesPositiveLinesAndClearsWarning() {
        val withKeepalive = "$GOOD\nPersistentKeepalive = 25\n"
        assertTrue(TunnelImport.hasPositiveKeepalive(withKeepalive))
        val stripped = TunnelImport.stripKeepalive(withKeepalive)
        assertFalse(TunnelImport.hasPositiveKeepalive(stripped))
        assertEquals(emptyList(), ok(stripped).warnings)
    }

    @Test fun stripKeepaliveRoundTripsFromParsedConfig() {
        val initial = ok("${GOOD.replace("203.0.113.10", "vpn.example.org")}\nPersistentKeepalive = 25\n")
        assertTrue(Warning.KeepaliveSet(25) in initial.warnings)
        assertTrue(Warning.EndpointIsHostname("vpn.example.org") in initial.warnings)
        val stripped = ok(TunnelImport.stripKeepalive(initial.config.toWgQuickString()))
        assertTrue(stripped.warnings.none { it is Warning.KeepaliveSet }, stripped.warnings.toString())
        assertEquals(listOf(Warning.EndpointIsHostname("vpn.example.org")), stripped.warnings)
    }

    @Test fun hostnameEndpointIsWarned() {
        val r = ok(GOOD.replace("203.0.113.10", "vpn.example.org"))
        assertTrue(Warning.EndpointIsHostname("vpn.example.org") in r.warnings, r.warnings.toString())
    }

    @Test fun ipv6EndpointIsNotAHostname() {
        val r = ok(GOOD.replace("203.0.113.10:51820", "[2001:db8::10]:51820"))
        assertTrue(r.warnings.none { it is Warning.EndpointIsHostname }, r.warnings.toString())
    }

    @Test fun splitTunnelIsWarned() {
        val r = ok(GOOD.replace("0.0.0.0/0, ::/0", "10.0.0.0/8"))
        assertTrue(Warning.NotFullTunnel(missingIpv4 = true, missingIpv6 = true) in r.warnings, r.warnings.toString())
        val v4only = ok(GOOD.replace("0.0.0.0/0, ::/0", "0.0.0.0/0"))
        assertTrue(Warning.NotFullTunnel(missingIpv4 = false, missingIpv6 = true) in v4only.warnings)
    }

    @Test fun appFiltersAndMissingDnsAreWarned() {
        val r = ok(GOOD.replace("DNS = 10.10.10.1", "ExcludedApplications = com.example.a, com.example.b"))
        assertTrue(Warning.ExcludedApps(2) in r.warnings, r.warnings.toString())
        assertTrue(Warning.NoDns in r.warnings, r.warnings.toString())
    }

    @Test fun nameSuggestion() {
        assertEquals("wg-home", TunnelImport.suggestName("wg-home.conf"))
        assertEquals("homeoffice", TunnelImport.suggestName("/sdcard/Download/home office.conf"))
        assertEquals("a-very-long-nam", TunnelImport.suggestName("a-very-long-name-indeed.conf"))
        assertNull(TunnelImport.suggestName("none.conf"))
        assertNull(TunnelImport.suggestName("äöü.conf"))
    }
}

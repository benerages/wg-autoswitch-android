package ch.wgautoswitch.android.store

import ch.wgautoswitch.android.store.RulesCodec.Code
import ch.wgautoswitch.android.store.RulesCodec.Result
import ch.wgautoswitch.decide.Kind
import ch.wgautoswitch.decide.Mac
import ch.wgautoswitch.decide.Mode
import ch.wgautoswitch.decide.Rule
import ch.wgautoswitch.decide.Security
import ch.wgautoswitch.decide.validate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** The example from the project brief, in format version 1. */
private val EXAMPLE = """
{
  "version": 1,
  "general": { "default_tunnel": "wg-home", "debounce_ms": 2500,
               "no_network": "off", "unknown": "on", "mode": "frugal" },
  "rules": [
    { "name": "home-wlan", "type": "wifi", "tunnel": "none",
      "ssid": "MyWiFi", "bssid": "00:11:22:33:44:55", "security": "wpa3" },
    { "name": "home-lan", "type": "ethernet", "tunnel": "none",
      "dns_suffix": "home.lan", "gateway_ip": "192.168.1.1" }
  ]
}
"""

class RulesCodecTest {

    private fun ok(text: String) = assertIs<Result.Ok>(RulesCodec.decode(text)).file
    private fun failed(text: String) = assertIs<Result.Failed>(RulesCodec.decode(text))

    @Test fun decodesTheExample() {
        val f = ok(EXAMPLE)
        assertEquals("wg-home", f.defaultTunnel)
        assertEquals(2500L, f.debounceMs)
        assertEquals(Mode.FRUGAL, f.mode)
        assertEquals(2, f.rules.size)
        val wifi = f.rules[0]
        assertEquals(Rule("home-wlan", Kind.WIFI, null, ssid = "MyWiFi",
            bssids = listOfNotNull(Mac.parse("00:11:22:33:44:55")), security = Security.WPA3), wifi)
        assertEquals("home.lan", f.rules[1].dnsSuffix)
        // and the result passes decide's semantic checks
        assertEquals(emptyList(), validate(f.rules, f.settings(setOf("wg-home"), lockdown = false)))
    }

    @Test fun roundTrip() {
        val f = ok(EXAMPLE).let {
            it.copy(
                noNetworkOn = true, mode = Mode.STRICT, autoPortalLogin = true, defaultTunnel = null,
                rules = it.rules + Rule("mesh", Kind.WIFI, "wg-home", ssid = "Mesh",
                    bssids = listOfNotNull(Mac.parse("00:11:22:33:44", true), Mac.parse("aa:bb:cc:dd:ee:ff")),
                    dhcpServer = "fe80::1", tlsPin = "pin1"),
            )
        }
        assertEquals(f, ok(RulesCodec.encode(f)))
    }

    @Test fun emptyFileIsValid() {
        assertEquals(RulesCodec.RulesFile(), ok("""{"version":1}"""))
    }

    @Test fun lockdownForcesStrict() {
        assertEquals(Mode.STRICT, ok(EXAMPLE).settings(emptySet(), lockdown = true).mode)
    }

    @Test fun rejectsGarbage() {
        assertEquals(Code.NOT_JSON, failed("not json").code)
        assertEquals(Code.NOT_JSON, failed("[1,2]").code)
        assertEquals(Code.TOO_LARGE, failed(" ".repeat(RulesCodec.MAX_CHARS + 1)).code)
    }

    @Test fun rejectsWrongVersion() {
        assertEquals(Code.MISSING_KEY, failed("{}").code)
        assertEquals(Code.UNSUPPORTED_VERSION, failed("""{"version":2}""").code)
    }

    @Test fun typoInKeyIsAnError() {
        val f = failed(EXAMPLE.replace("\"bssid\"", "\"bsid\""))
        assertEquals(Code.UNKNOWN_KEY, f.code)
        assertEquals("rules[0].bsid", f.path)
    }

    @Test fun wrongTypesAndValuesAreErrors() {
        assertEquals(Code.WRONG_TYPE, failed(EXAMPLE.replace("2500", "\"2500\"")).code)
        assertEquals("rules[0].security", failed(EXAMPLE.replace("wpa3", "wpa4")).path)
        assertEquals("rules[0].bssid", failed(EXAMPLE.replace("00:11:22:33:44:55", "00:11")).path)
        assertEquals("general.unknown", failed(EXAMPLE.replace("\"unknown\": \"on\"", "\"unknown\": \"off\"")).path)
        assertEquals("rules[1].type", failed(EXAMPLE.replace("ethernet", "lan")).path)
        assertEquals(Code.INVALID_VALUE, failed(EXAMPLE.replace("\"MyWiFi\"", "\"\"")).code)
    }

    @Test fun missingRequiredKeysAreErrors() {
        val f = failed(EXAMPLE.replace("\"tunnel\": \"none\",\n      \"ssid\"", "\"ssid\""))
        assertEquals(Code.MISSING_KEY, f.code)
        assertEquals("rules[0].tunnel", f.path)
    }

    @Test fun bssidListIsSupported() {
        val f = ok(EXAMPLE.replace("\"00:11:22:33:44:55\"", "[\"00:11:22:33:44:55\", \"00:11:22:33:44\"]"))
        assertEquals(2, f.rules[0].bssids.size)
        assertEquals(Code.INVALID_VALUE, failed(EXAMPLE.replace("\"00:11:22:33:44:55\"", "[]")).code)
    }

    @Test fun autoPortalLoginRequiresBoolean() {
        assertEquals(false, ok(EXAMPLE).autoPortalLogin)
        val enabled = ok(EXAMPLE.replace("\"mode\": \"frugal\"", "\"mode\": \"frugal\", \"auto_portal_login\": true"))
        assertEquals(true, enabled.autoPortalLogin)
        val bad = failed(EXAMPLE.replace("\"mode\": \"frugal\"", "\"mode\": \"frugal\", \"auto_portal_login\": \"yes\""))
        assertEquals(Code.WRONG_TYPE, bad.code)
        assertEquals("general.auto_portal_login", bad.path)
    }
}

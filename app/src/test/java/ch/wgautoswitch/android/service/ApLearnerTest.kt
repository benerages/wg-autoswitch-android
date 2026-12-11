package ch.wgautoswitch.android.service

import ch.wgautoswitch.decide.Iface
import ch.wgautoswitch.decide.Kind
import ch.wgautoswitch.decide.Mac
import ch.wgautoswitch.decide.Rule
import ch.wgautoswitch.decide.Security
import ch.wgautoswitch.decide.VisibleAp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ApLearnerTest {
    private var now = 1_000L
    private val learner = ApLearner { now }
    private val ap1 = Mac.parse("00:00:5e:00:53:64")!!
    private val homeRule = Rule(
        name = "wifi-Home",
        kind = Kind.WIFI,
        tunnel = null,
        ssid = "Home",
        bssids = listOf(ap1),
        security = Security.WPA3,
        gatewayIp = "192.168.1.1",
    )

    @Test fun collectsMatchingApsAndRejectsMismatchedGatewayOrOpenWifi() {
        val started = assertNotNull(learner.start(homeRule))
        assertFalse(started.expired)
        assertEquals(emptyList(), started.found)

        // Matching sibling band + second AP
        val ap1Band2 = Mac.parse("00:00:5e:00:53:62")!!
        val ap2 = Mac.parse("7e:11:22:33:44:01")!!
        val evil = Mac.parse("de:ad:be:ef:00:01")!!
        learner.observeIfaces(
            listOf(
                Iface(1, Kind.WIFI, ssid = "Home", bssid = ap1Band2, security = Security.WPA3, gatewayIp = "192.168.1.1"),
                Iface(2, Kind.WIFI, ssid = "Home", bssid = ap2, security = Security.WPA3, gatewayIp = "192.168.1.1"),
                // Wrong gateway → ignored
                Iface(3, Kind.WIFI, ssid = "Home", bssid = evil, security = Security.WPA3, gatewayIp = "10.0.0.1"),
                // Open Wi-Fi → ignored
                Iface(4, Kind.WIFI, ssid = "Home", bssid = evil, security = Security.OPEN, gatewayIp = "192.168.1.1"),
                // Metered hotspot → ignored
                Iface(5, Kind.WIFI, ssid = "Home", bssid = evil, security = Security.WPA3, gatewayIp = "192.168.1.1", metered = true),
            ),
        )
        val snap = assertNotNull(learner.snapshot())
        assertEquals(listOf(ap1Band2, ap2), snap.found)
    }

    @Test fun observeScanGroupsMultiBandAps() {
        learner.start(homeRule)
        learner.observeScan(
            listOf(
                VisibleAp(Mac.parse("7e:11:22:33:44:01")!!, "Home", setOf(Security.WPA3), 5180, -50),
                VisibleAp(Mac.parse("7e:11:22:33:44:02")!!, "Home", setOf(Security.WPA3), 2437, -55),
                VisibleAp(ap1, "Home", setOf(Security.WPA3), 5180, -45), // already covered
            ),
        )
        assertEquals(listOf(Mac.parse("7e:11:22:33:44", allowPrefix = true)!!), learner.snapshot()?.found)
    }

    @Test fun expiresAfterDurationAndStopsCollecting() {
        learner.start(homeRule, durationMs = 60_000L)
        now += 60_000L
        val snap = assertNotNull(learner.snapshot())
        assertTrue(snap.expired)
        learner.observeIfaces(
            listOf(Iface(1, Kind.WIFI, ssid = "Home", bssid = Mac.parse("7e:11:22:33:44:01"), security = Security.WPA3, gatewayIp = "192.168.1.1")),
        )
        assertEquals(emptyList(), learner.snapshot()?.found)
    }

    @Test fun refusesNonWifiOrTunnelRules() {
        assertNull(learner.start(homeRule.copy(tunnel = "wg-home")))
        assertNull(learner.start(homeRule.copy(kind = Kind.ETHERNET)))
    }
}

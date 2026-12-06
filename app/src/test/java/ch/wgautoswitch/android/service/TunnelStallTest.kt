package ch.wgautoswitch.android.service

import ch.wgautoswitch.decide.Iface
import ch.wgautoswitch.decide.Kind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TunnelStallTest {
    private var now = 0L
    private val tracker = TunnelStallTracker { now }

    private val validatedWifi = Iface(1, Kind.WIFI, carriesTraffic = true, validated = true, captive = false, ssid = "Hotel")
    private val unvalidatedWifi = Iface(1, Kind.WIFI, carriesTraffic = true, validated = false, captive = false, ssid = "Hotel")
    private val mobile = Iface(2, Kind.MOBILE, carriesTraffic = true, validated = true)

    @Test fun idleTunnelNeverReportsStall() {
        tracker.reset(TunnelStats("wg-home", rxBytes = 0, txBytes = 0, lastHandshakeMillis = null))
        now = 60_000L
        assertNull(tracker.observe(TunnelStats("wg-home", 0, 0, null), listOf(validatedWifi), backgroundCheck = true))
        assertNull(tracker.observe(TunnelStats("wg-home", 0, 0, null), listOf(validatedWifi), backgroundCheck = false))
    }

    @Test fun backgroundCheckDetectsStallOnValidatedWifi() {
        tracker.reset(TunnelStats("wg-home", rxBytes = 0, txBytes = 0, lastHandshakeMillis = null))
        now = 20_000L
        val stall = tracker.observe(TunnelStats("wg-home", rxBytes = 0, txBytes = 296, lastHandshakeMillis = null), listOf(validatedWifi), backgroundCheck = true)
        assertNotNull(stall)
        assertEquals("wg-home", stall.tunnel)
        assertTrue(stall.onWifi)
        assertTrue(stall.onValidatedWifi)
    }

    @Test fun distinguishesUnvalidatedWifiAndMobile() {
        tracker.reset(TunnelStats("wg-home", 0, 0, null))
        now = 20_000L
        val unval = tracker.observe(TunnelStats("wg-home", 0, 148, null), listOf(unvalidatedWifi), backgroundCheck = true)
        assertNotNull(unval)
        assertTrue(unval.onWifi)
        assertFalse(unval.onValidatedWifi)

        tracker.reset(TunnelStats("wg-home", 0, 0, null))
        now += 20_000L
        val mob = tracker.observe(TunnelStats("wg-home", 0, 148, null), listOf(mobile), backgroundCheck = true)
        assertNotNull(mob)
        assertFalse(mob.onWifi)
        assertFalse(mob.onValidatedWifi)
    }

    @Test fun foregroundWaitsTenSecondsAfterFirstTxEvenIfPreviouslyIdle() {
        tracker.reset(TunnelStats("wg-home", 0, 0, null))
        // Tunnel sat idle for 5 minutes
        now = 300_000L
        assertNull(tracker.observe(TunnelStats("wg-home", 0, 148, null), listOf(validatedWifi), backgroundCheck = false))
        now = 309_000L
        assertNull(tracker.observe(TunnelStats("wg-home", 0, 296, null), listOf(validatedWifi), backgroundCheck = false))
        now = 310_000L
        val stall = tracker.observe(TunnelStats("wg-home", 0, 444, null), listOf(validatedWifi), backgroundCheck = false)
        assertNotNull(stall)
    }

    @Test fun recoveryClearsStallWhenRxOrHandshakeArrives() {
        tracker.reset(TunnelStats("wg-home", 0, 0, null))
        now = 20_000L
        assertNotNull(tracker.observe(TunnelStats("wg-home", 0, 296, null), listOf(validatedWifi), backgroundCheck = true))
        // Response arrives
        now = 25_000L
        assertNull(tracker.observe(TunnelStats("wg-home", 120, 400, 1_700_000_000_000L), listOf(validatedWifi), backgroundCheck = false))
        assertNull(tracker.state)
    }

    @Test fun roamingOntoBlockingWifiTracksDeltaFromExistingCounters() {
        // Tunnel was already running on mobile with existing traffic & handshake
        tracker.reset(TunnelStats("wg-home", rxBytes = 50_000, txBytes = 20_000, lastHandshakeMillis = 1_700_000_000_000L))
        now = 20_000L
        // After roaming onto a blocking Wi-Fi: tx grew, rx and handshake stayed frozen
        val stall = tracker.observe(
            TunnelStats("wg-home", rxBytes = 50_000, txBytes = 20_592, lastHandshakeMillis = 1_700_000_000_000L),
            listOf(validatedWifi),
            backgroundCheck = true,
        )
        assertNotNull(stall)
        assertTrue(stall.onValidatedWifi)

        tracker.clear()
        assertNull(tracker.state)
    }
}

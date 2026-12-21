package ch.wgautoswitch.android.service

import ch.wgautoswitch.decide.Iface
import ch.wgautoswitch.decide.Kind
import ch.wgautoswitch.decide.Mac
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val PIN = "pin"
private val AP1 = Iface(1, Kind.WIFI, ssid = "MyWiFi", bssid = Mac.parse("00:11:22:33:44:55"), gatewayIp = "192.0.2.1")
private val AP2 = AP1.copy(bssid = Mac.parse("00:11:22:33:44:66"))

class TlsPinTrackerTest {
    private val tracker = TlsPinTracker()

    private fun begin() = assertNotNull(tracker.begin(1, PIN))

    private fun verifiedOn(f: Iface) {
        tracker.onNetworks(listOf(f))
        assertEquals(TlsPinTracker.Result(changed = true, retryInMs = null), tracker.finish(begin(), ok = true))
    }

    private fun trusted(f: Iface) = PIN in tracker.withPins(listOf(f)).single().tlsPinsOk

    @Test fun verifiedPinIsNotProbedAgain() {
        verifiedOn(AP1)
        assertTrue(trusted(AP1))
        assertEquals(mapOf(1L to setOf(PIN)), tracker.verified())
        assertFalse(tracker.onNetworks(listOf(AP1.copy(validated = false))))
        assertNull(tracker.begin(1, PIN))
    }

    @Test fun onlyOneProbeAtATime() {
        tracker.onNetworks(listOf(AP1))
        begin()
        assertNull(tracker.begin(1, PIN))
    }

    @Test fun failuresAreRetriedTwiceThenGivenUp() {
        tracker.onNetworks(listOf(AP1))
        assertEquals(TlsPinTracker.Result(false, 5_000L), tracker.finish(begin(), ok = false))
        assertEquals(TlsPinTracker.Result(false, 15_000L), tracker.finish(begin(), ok = false))
        assertEquals(TlsPinTracker.Result(false, null), tracker.finish(begin(), ok = false))
        assertNull(tracker.begin(1, PIN))
        tracker.retryAll()
        begin()
    }

    @Test fun roamingVerifiesAgainAndKeepsTrustMeanwhile() {
        verifiedOn(AP1)
        tracker.onNetworks(listOf(AP2))
        assertTrue(trusted(AP2))
        assertEquals(TlsPinTracker.Result(changed = false, retryInMs = null), tracker.finish(begin(), ok = true))
        assertNull(tracker.begin(1, PIN))
    }

    @Test fun roamingToAnAccessPointWithoutTheCertificateEndsTrustAtTheFirstFailure() {
        verifiedOn(AP1)
        tracker.onNetworks(listOf(AP2))
        assertEquals(TlsPinTracker.Result(changed = true, retryInMs = 5_000L), tracker.finish(begin(), ok = false))
        assertFalse(trusted(AP2))
        assertEquals(emptyMap(), tracker.verified())
    }

    @Test fun roamingAgainBeforeTheResultEndsTrust() {
        verifiedOn(AP1)
        assertFalse(tracker.onNetworks(listOf(AP2)))
        begin()
        assertTrue(tracker.onNetworks(listOf(AP1)))
        assertFalse(trusted(AP1))
        assertEquals(TlsPinTracker.Result(changed = true, retryInMs = null), tracker.finish(begin(), ok = true))
        assertTrue(trusted(AP1))
    }

    @Test fun resultOfTheOldAccessPointDoesNotCount() {
        tracker.onNetworks(listOf(AP1))
        val old = begin()
        tracker.onNetworks(listOf(AP2))
        val new = begin()
        assertNull(tracker.finish(old, ok = true))
        assertFalse(trusted(AP2))
        assertNotNull(tracker.finish(new, ok = true))
        assertTrue(trusted(AP2))
    }

    @Test fun lateResultAfterTheDeadlineDoesNotCount() {
        verifiedOn(AP1)
        tracker.onNetworks(listOf(AP2))
        val probe = begin()
        assertNotNull(tracker.finish(probe, ok = false))           // deadline
        assertNull(tracker.finish(probe, ok = true))
        assertFalse(trusted(AP2))
    }

    @Test fun otherGatewayVerifiesAgain() {
        verifiedOn(AP1)
        tracker.onNetworks(listOf(AP1.copy(gatewayIp = "192.0.2.254")))
        begin()
    }

    @Test fun unknownValuesAreNoRoamingButTheNextKnownOneIsCompared() {
        verifiedOn(AP1)
        tracker.onNetworks(listOf(AP1.copy(bssid = null, gatewayIp = null)))
        assertNull(tracker.begin(1, PIN))
        tracker.onNetworks(listOf(AP1))
        assertNull(tracker.begin(1, PIN))
        tracker.onNetworks(listOf(AP1.copy(bssid = null)))
        tracker.onNetworks(listOf(AP2))
        begin()
    }

    @Test fun lostNetworkDropsItsPins() {
        verifiedOn(AP1)
        assertTrue(tracker.onNetworks(emptyList()))
        assertEquals(emptyMap(), tracker.verified())
        assertNull(tracker.begin(1, PIN))
        assertFalse(tracker.onNetworks(listOf(AP1)))
        assertFalse(trusted(AP1))
    }
}
